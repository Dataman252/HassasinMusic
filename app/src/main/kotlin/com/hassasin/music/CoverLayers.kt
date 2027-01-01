package com.hassasin.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AColor
import android.util.Log
import android.util.LruCache
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A cover split into depths for the 3D tilt: [back] is the cover with the subject and its printed text filled
 * in behind, [subject] the main subject cut out, [text] the letters printed on the cover. Found on the phone
 * by Google's ML Kit (through Google Play services); worked out once per album and kept on the phone.
 */
class CoverLayer(val bmp: Bitmap, val kind: String, val depth: Float? = null, val name: String = kind) {
    /** Its soft shadow, blurred once into a small picture: a live blur would be worked out again for every frame. */
    val shadow: Bitmap by lazy { CoverLayers.softShadow(bmp) }
}

/** [backDepth] / a layer's depth: null = the automatic depth (and the "Layers that move" setting). */
class CoverLayerSet(val back: Bitmap, val layers: List<CoverLayer>, val backDepth: Float? = null) {
    constructor(back: Bitmap, subject: Bitmap?, text: Bitmap?) :
        this(back, listOfNotNull(subject?.let { CoverLayer(it, "subject") }, text?.let { CoverLayer(it, "text") }))
    val subject: Bitmap? get() = layers.firstOrNull { it.kind == "subject" }?.bmp
    val text: Bitmap? get() = layers.firstOrNull { it.kind == "text" }?.bmp
}

object CoverLayers {
    private const val TAG = "CoverLayers"
    internal const val SIZE = 640
    /** Bumped when the split gets better, so every cover is worked out again. */
    private const val VERSION = "v15:"
    private val memory = LruCache<String, CoverLayerSet>(6)
    private val none = HashSet<String>()
    /** What was shown last for an album, so a cover that comes back has its layers from the first frame. */
    private val seen = LruCache<String, Pair<Int, CoverLayerSet>>(6)
    fun last(albumKey: String?): CoverLayerSet? = albumKey?.let { seen.get(it) }?.takeIf { it.first == version }?.second
    fun keep(albumKey: String, s: CoverLayerSet?) { if (s == null) seen.remove(albumKey) else seen.put(albumKey, version to s) }

    internal fun softShadow(b: Bitmap): Bitmap {
        val n = 96; val s = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, n * 3, n * 3, true), n, n, true)
        val px = IntArray(n * n); s.getPixels(px, 0, n, 0, 0, n, n)
        var a = FloatArray(n * n) { (px[it] ushr 24).toFloat() }
        // Two even passes each way, about 10 dp on a full-width cover.
        repeat(2) { for (step in intArrayOf(1, n)) { val o = FloatArray(n * n); for (y in 0 until n) for (x in 0 until n) { var sum = 0f; val at = if (step == 1) x else y
            for (k in -2..2) { val p = at + k; if (p in 0 until n) sum += a[if (step == 1) y * n + p else p * n + x] }; o[y * n + x] = sum / 5f }; a = o } }
        return Bitmap.createBitmap(IntArray(n * n) { (a[it] * 0.45f).toInt().coerceIn(0, 255) shl 24 }, n, n, Bitmap.Config.ARGB_8888)
    }
    private val lock = Mutex()
    /** Bumped when a new split is ready, so covers waiting for it pick it up. */
    var version by mutableIntStateOf(0); private set

    private fun dir(): File = File(AppState.appContext.filesDir, "cover-layers").apply { mkdirs() }
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun cached(key: String): CoverLayerSet? = memory.get(key)

    /** The layers for this album: from memory, from the phone, or worked out now (null when the cover has none). */
    suspend fun get(key: String, cover: Bitmap): CoverLayerSet? {
        memory.get(key)?.let { return it }
        if (key in none) return null
        return lock.withLock {
            memory.get(key)?.let { return@withLock it }
            withContext(Dispatchers.Default) {
                val base = File(dir(), md5(VERSION + key))
                val noneFile = File(base.path + ".none")
                if (noneFile.exists()) { none += key; return@withContext null }
                val backFile = File(base.path + ".b.png")
                val t0 = android.os.SystemClock.elapsedRealtime()
                val set = if (backFile.exists()) load(base) else split(cover)?.also { save(base, it) }
                Log.i(TAG, "layers: ${if (set == null) "none" else "subject=${set.subject != null} text=${set.text != null}"} in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                if (set == null) { if (!backFile.exists()) runCatching { noneFile.createNewFile() }; none += key; return@withContext null }
                memory.put(key, set); version++
                set
            }
        }
    }

    /** Drops every split kept in memory for this album, so its covers pick up an edit. */
    fun refresh(albumKey: String) {
        memory.snapshot().keys.filter { it.startsWith("$albumKey#") || it == "edit:$albumKey" }.forEach { memory.remove(it) }
        none.removeAll { it.startsWith("$albumKey#") }
        version++
    }

    /** The layers to show for an album's cover: the user's edit when there is one, else the automatic split. */
    suspend fun forCover(key: String, albumKey: String, cover: Bitmap): CoverLayerSet? {
        val ek = "edit:$albumKey"
        memory.get(ek)?.let { return it }
        val edit = withContext(Dispatchers.IO) { CoverEdits.load(albumKey) }
        if (edit != null) {
            if (edit.off) return null
            return withContext(Dispatchers.Default) { CoverEdits.build(cover, edit) }?.also { memory.put(ek, it) }
        }
        return get(key, cover)
    }

    /** Forget every split (a cover was changed). */
    fun forget(key: String) {
        memory.remove(key); none -= key
        val base = File(dir(), md5(VERSION + key))
        listOf(".b.png", ".s.png", ".t.png", ".none").forEach { File(base.path + it).delete() }
    }

    private fun load(base: File): CoverLayerSet? = runCatching {
        val b = BitmapFactory.decodeFile(base.path + ".b.png") ?: return null
        val s = File(base.path + ".s.png").takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        val t = File(base.path + ".t.png").takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        CoverLayerSet(b, s, t)
    }.getOrNull()

    private fun save(base: File, set: CoverLayerSet) = runCatching {
        fun w(bm: Bitmap?, suffix: String) { if (bm != null) File(base.path + suffix).outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        w(set.back, ".b.png"); w(set.subject, ".s.png"); w(set.text, ".t.png")
    }

    // ---- The split ----

    private fun split(cover: Bitmap): CoverLayerSet? {
        val src = square(cover)
        val w = src.width; val h = src.height
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        val image = InputImage.fromBitmap(src, 0)

        // 1. The main subject: only its main piece (and pieces nearly as big), so stray bits never float off.
        var subjA: FloatArray? = null
        runCatching {
            val seg = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build())
            val r = Tasks.await(seg.process(image), 20, TimeUnit.SECONDS)
            val buf = r.foregroundConfidenceMask
            if (buf != null) {
                buf.rewind()
                val a = FloatArray(w * h) { buf.get() }
                val cleaned = refine(px, mainPieces(a, w, h), w, h)
                val share = cleaned.count { it > 0.5f }.toFloat() / cleaned.size
                // A subject filling almost the whole cover (or a speck) gives no depth worth having.
                if (share in 0.04f..0.82f) subjA = cleaned
            }
            seg.close()
        }.onFailure { Log.w(TAG, "subject: ${it.message}") }

        // 2. Text printed on the cover. Both readers run (Latin and Devanagari); only lines they are sure of count.
        //    Each letter is cut from its own box against the colours around its block.
        val textA = FloatArray(w * h)
        var anyText = false
        class Block(val box: android.graphics.Rect, val letters: List<android.graphics.Rect>)
        fun blocks(opts: Any): List<Block> = runCatching {
            val rec = when (opts) { is TextRecognizerOptions -> TextRecognition.getClient(opts); is DevanagariTextRecognizerOptions -> TextRecognition.getClient(opts); else -> return emptyList() }
            val r = Tasks.await(rec.process(image), 20, TimeUnit.SECONDS)
            rec.close()
            r.textBlocks.mapNotNull { b ->
                val good = b.lines.filter { l -> l.boundingBox != null && l.text.count { it.isLetterOrDigit() } >= 2 && l.confidence >= 0.6f && kotlin.math.abs(l.angle) < 20f }
                if (good.isEmpty()) return@mapNotNull null
                val letters = good.flatMap { l -> l.elements.flatMap { e -> e.symbols.mapNotNull { it.boundingBox }.ifEmpty { listOfNotNull(e.boundingBox) } } }
                val u = android.graphics.Rect(good[0].boundingBox!!); good.forEach { u.union(it.boundingBox!!) }
                Block(u, letters)
            }
        }.onFailure { Log.w(TAG, "text: ${it.message}") }.getOrDefault(emptyList())
        val all = blocks(TextRecognizerOptions.DEFAULT_OPTIONS) + blocks(DevanagariTextRecognizerOptions.Builder().build())
        // The two readers often find the same words: of two boxes that are the same text, keep the fuller one.
        val chosen = ArrayList<Block>()
        fun same(a: android.graphics.Rect, b: android.graphics.Rect): Boolean {
            val i = android.graphics.Rect()
            if (!i.setIntersect(a, b)) return false
            val inter = i.width().toFloat() * i.height()
            return inter / min(a.width().toFloat() * a.height(), b.width().toFloat() * b.height()) > 0.6f
        }
        for (bl in all.sortedByDescending { it.letters.size }) if (chosen.none { same(it.box, bl.box) }) chosen += bl
        // Text on a plain ground never belongs to the subject.
        val flat = FloatArray(w * h)
        for (bl in chosen) {
            val lineH = bl.letters.map { it.height() }.sorted().getOrElse(bl.letters.size / 2) { bl.box.height() }.coerceAtLeast(4)
            val pad = (lineH * 0.2f).toInt() + 2
            val l = max(0, bl.box.left - pad); val t = max(0, bl.box.top - pad); val r = min(w - 1, bl.box.right + pad); val b = min(h - 1, bl.box.bottom + pad)
            if (r - l < 6 || b - t < 6) continue
            val area = (r - l + 1).toFloat() * (b - t + 1) / (w * h)
            if (area < 0.002f || area > 0.4f) continue
            // The ground: the colours in a ring just outside the block, as up to three colours.
            val ring = ArrayList<Int>()
            for (x in l..r) { ring += px[t * w + x]; ring += px[b * w + x] }
            for (y in t..b) { ring += px[y * w + l]; ring += px[y * w + r] }
            val ground = palette(ring, 3)
            val groundSpread = ring.map { c -> ground.minOf { dist(c, it) } }.sorted()[ring.size * 9 / 10]
            // A busy ground (a photo behind the words) cannot be told apart cleanly: leave it as it is.
            if (groundSpread > 34f) continue
            for (y in t..b) for (x in l..r) flat[y * w + x] = 1f
            // Very small print (credits) cannot be cut cleanly: it stays flat on the picture.
            if (lineH < 11) continue
            val lo = max(22f, groundSpread * 1.4f); val hi = lo + 34f
            val blockA = HashMap<Int, Float>()
            var bad = 0
            for (s in bl.letters) {
                val sp = (s.height() * 0.15f).toInt() + 1
                val sl = max(l, s.left - sp); val st = max(t, s.top - sp); val sr = min(r, s.right + sp); val sb = min(b, s.bottom + sp)
                if (sr <= sl || sb <= st) continue
                var ink = 0; var n = 0
                for (y in st..sb) for (x in sl..sr) {
                    val i = y * w + x
                    val d = ground.minOf { dist(px[i], it) }
                    val a = ((d - lo) / (hi - lo)).coerceIn(0f, 1f)
                    n++; if (a > 0.5f) ink++
                    if (a > 0f) blockA[i] = max(blockA[i] ?: 0f, a)
                }
                val share = ink.toFloat() / n
                // A letter box with almost no ink, or nearly all ink, did not separate.
                if (share < 0.06f || share > 0.8f) bad++
            }
            if (bl.letters.isEmpty() || bad > bl.letters.size / 8) continue
            for ((i, a) in blockA) { textA[i] = max(textA[i], a); anyText = true }
        }
        // Letters get one pixel of their soft edge back, so no fringe stays on the background.
        if (anyText) {
            val grown = maxFilter(textA, w, h, 1)
            for (i in textA.indices) textA[i] = max(textA[i], grown[i] * 0.6f)
        }
        val flatSoft = if (flat.any { it > 0f }) box(box(flat, w, h, 3), w, h, 3).let { b -> FloatArray(w * h) { max(flat[it] * 0.999f, b[it]) } } else flat
        var subject = subjA?.let { sa -> FloatArray(w * h) { i -> sa[i] * (1f - flatSoft[i]) * (1f - textA[i]) } }
        if (subject?.let { s -> s.count { it > 0.5f } > w * h / 30 } != true) subject = null
        if (subject == null && !anyText) return null

        // 3. The cover with the subject and the letters filled in behind, from the colours around them.
        val mask = FloatArray(w * h) { max(subject?.get(it) ?: 0f, textA[it]) }
        val grown = blurMask(mask, w, h)
        // Plain-ground text areas keep their own pixels unless the letters themselves lifted off.
        val textGrown = if (anyText) blurMask(textA, w, h) else null
        val hole = FloatArray(w * h) { i ->
            val f = flatSoft[i]
            (((textGrown?.get(i) ?: 0f) * f + grown[i] * (1f - f)) * 2.2f).coerceIn(0f, 1f)
        }
        val fill = pushPull(px, hole, w, h)
        val backPx = IntArray(w * h) { i -> val m = hole[i]; if (m <= 0f) px[i] else mix(px[i], fill[i], m) }
        val back = Bitmap.createBitmap(backPx, w, h, Bitmap.Config.ARGB_8888)
        val subj = subject?.let { a -> Bitmap.createBitmap(IntArray(w * h) { i -> withAlpha(px[i], a[i]) }, w, h, Bitmap.Config.ARGB_8888) }
        val text = if (anyText) Bitmap.createBitmap(IntArray(w * h) { i -> withAlpha(px[i], textA[i]) }, w, h, Bitmap.Config.ARGB_8888) else null
        return CoverLayerSet(back, subj, text)
    }

    internal fun square(b: Bitmap): Bitmap {
        val s = min(b.width, b.height)
        val c = Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s)
        val out = Bitmap.createScaledBitmap(c, SIZE, SIZE, true)
        return if (out.config == Bitmap.Config.ARGB_8888) out else out.copy(Bitmap.Config.ARGB_8888, false)
    }

    /**
     * Fills the hole (weight 1 = missing) from the known pixels around it: averages down a pyramid that
     * ignores missing pixels, then back up with smooth (bilinear) steps, so the fill has no blocks or ghosts.
     */
    internal fun pushPull(px: IntArray, hole: FloatArray, w: Int, h: Int): IntArray {
        class Lv(val w: Int, val h: Int, val r: FloatArray, val g: FloatArray, val b: FloatArray, val k: FloatArray)
        val n = w * h
        val l0 = Lv(w, h, FloatArray(n), FloatArray(n), FloatArray(n), FloatArray(n))
        for (i in 0 until n) {
            val k = 1f - hole[i]; val c = px[i]
            l0.k[i] = k; l0.r[i] = AColor.red(c) * k; l0.g[i] = AColor.green(c) * k; l0.b[i] = AColor.blue(c) * k
        }
        val levels = arrayListOf(l0)
        while (levels.last().w > 1 && levels.last().h > 1) {
            val p = levels.last(); val nw = (p.w + 1) / 2; val nh = (p.h + 1) / 2
            val q = Lv(nw, nh, FloatArray(nw * nh), FloatArray(nw * nh), FloatArray(nw * nh), FloatArray(nw * nh))
            for (y in 0 until p.h) for (x in 0 until p.w) {
                val i = y * p.w + x; val j = (y / 2) * nw + x / 2
                q.r[j] += p.r[i]; q.g[j] += p.g[i]; q.b[j] += p.b[i]; q.k[j] += p.k[i]
            }
            // Keep colours as averages of what was known; weight saturates at 1 (fully known).
            for (j in 0 until nw * nh) { val k = q.k[j]; if (k > 0f) { val s = min(1f, k) / k; q.r[j] *= s; q.g[j] *= s; q.b[j] *= s; q.k[j] = min(1f, k) } }
            levels += q
        }
        // Back up: each level's missing part comes from the smoother level above it.
        for (li in levels.size - 2 downTo 0) {
            val f = levels[li]; val c = levels[li + 1]
            for (y in 0 until f.h) for (x in 0 until f.w) {
                val fx = ((x - 0.5f) / 2f).coerceIn(0f, (c.w - 1).toFloat()); val fy = ((y - 0.5f) / 2f).coerceIn(0f, (c.h - 1).toFloat())
                val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = min(x0 + 1, c.w - 1); val y1 = min(y0 + 1, c.h - 1)
                val ax = fx - x0; val ay = fy - y0
                fun s(a: FloatArray, kk: FloatArray): Float {
                    fun v(i: Int) = if (kk[i] > 0f) a[i] / kk[i] else 0f
                    return (v(y0 * c.w + x0) * (1 - ax) + v(y0 * c.w + x1) * ax) * (1 - ay) + (v(y1 * c.w + x0) * (1 - ax) + v(y1 * c.w + x1) * ax) * ay
                }
                val i = y * f.w + x
                val k = f.k[i]
                val cr = s(c.r, c.k); val cg = s(c.g, c.k); val cb = s(c.b, c.k)
                val kr = if (k > 0f) f.r[i] / k else 0f; val kg = if (k > 0f) f.g[i] / k else 0f; val kb = if (k > 0f) f.b[i] / k else 0f
                f.r[i] = kr * k + cr * (1 - k); f.g[i] = kg * k + cg * (1 - k); f.b[i] = kb * k + cb * (1 - k); f.k[i] = 1f
            }
        }
        return IntArray(n) { i -> AColor.rgb(l0.r[i].toInt().coerceIn(0, 255), l0.g[i].toInt().coerceIn(0, 255), l0.b[i].toInt().coerceIn(0, 255)) }
    }


    internal fun blurMask(m: FloatArray, w: Int, h: Int): FloatArray {
        // A box blur, twice, widens the mask's edge so no sliver of the subject stays behind.
        var a = m
        repeat(2) {
            val r = 6
            val tmp = FloatArray(w * h); val out = FloatArray(w * h)
            for (y in 0 until h) { var s = 0f; for (x in -r..r) s += a[y * w + x.coerceIn(0, w - 1)]; for (x in 0 until w) { tmp[y * w + x] = s / (2 * r + 1); s += a[y * w + (x + r + 1).coerceAtMost(w - 1)] - a[y * w + (x - r).coerceAtLeast(0)] } }
            for (x in 0 until w) { var s = 0f; for (y in -r..r) s += tmp[y.coerceIn(0, h - 1) * w + x]; for (y in 0 until h) { out[y * w + x] = s / (2 * r + 1); s += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x] } }
            a = FloatArray(w * h) { max(m[it], out[it]) }
        }
        return a
    }

    /**
     * Keeps the subject's main piece and any piece at least a third its size; small holes inside are filled.
     * Soft edge pixels stay only next to a kept piece.
     */
    private fun mainPieces(a: FloatArray, w: Int, h: Int): FloatArray {
        val n = w * h
        val label = IntArray(n) { -1 }
        val sizes = ArrayList<Int>()
        val stack = IntArray(n)
        fun flood(seed: Int, id: Int, inside: (Int) -> Boolean): Int {
            var sp = 0; stack[sp++] = seed; label[seed] = id; var count = 0
            while (sp > 0) {
                val i = stack[--sp]; count++
                val x = i % w; val y = i / w
                if (x > 0 && label[i - 1] == -1 && inside(i - 1)) { label[i - 1] = id; stack[sp++] = i - 1 }
                if (x < w - 1 && label[i + 1] == -1 && inside(i + 1)) { label[i + 1] = id; stack[sp++] = i + 1 }
                if (y > 0 && label[i - w] == -1 && inside(i - w)) { label[i - w] = id; stack[sp++] = i - w }
                if (y < h - 1 && label[i + w] == -1 && inside(i + w)) { label[i + w] = id; stack[sp++] = i + w }
            }
            return count
        }
        for (i in 0 until n) if (label[i] == -1 && a[i] > 0.5f) sizes += flood(i, sizes.size) { a[it] > 0.5f }
        if (sizes.isEmpty()) return FloatArray(n)
        val biggest = sizes.max()
        val keep = BooleanArray(sizes.size) { sizes[it] >= biggest / 3 }
        val kept = BooleanArray(n) { label[it] >= 0 && keep[label[it]] }
        // Holes: background pieces that never reach the edge and are small.
        val holeLabel = IntArray(n) { -1 }
        for (i in 0 until n) label[i] = if (kept[i]) -2 else -1
        var holeId = 0
        for (i in 0 until n) if (label[i] == -1) {
            val id = 100000 + holeId++
            var touches = false
            var sp = 0; stack[sp++] = i; label[i] = id; var count = 0
            val members = ArrayList<Int>()
            while (sp > 0) {
                val j = stack[--sp]; count++; members += j
                val x = j % w; val y = j / w
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) touches = true
                if (x > 0 && label[j - 1] == -1) { label[j - 1] = id; stack[sp++] = j - 1 }
                if (x < w - 1 && label[j + 1] == -1) { label[j + 1] = id; stack[sp++] = j + 1 }
                if (y > 0 && label[j - w] == -1) { label[j - w] = id; stack[sp++] = j - w }
                if (y < h - 1 && label[j + w] == -1) { label[j + w] = id; stack[sp++] = j + w }
            }
            if (!touches && count < n / 200) members.forEach { holeLabel[it] = 1 }
        }
        // Grow the kept area by 3 px so its soft edge is kept, then take the confidence inside it.
        val near = BooleanArray(n)
        val r = 3
        for (y in 0 until h) for (x in 0 until w) if (kept[y * w + x]) {
            for (dy in -r..r) { val yy = y + dy; if (yy !in 0 until h) continue
                for (dx in -r..r) { val xx = x + dx; if (xx in 0 until w) near[yy * w + xx] = true } }
        }
        return FloatArray(n) { i -> if (holeLabel[i] == 1) 1f else if (near[i]) a[i] else 0f }
    }

    /**
     * Snaps the subject's edge to the real edges in the picture (a guided filter on the cover's brightness),
     * so the cut follows hair, shoulders and outlines instead of the model's rough boundary.
     */
    internal fun refine(px: IntArray, m: FloatArray, w: Int, h: Int): FloatArray {
        val n = w * h
        val g = FloatArray(n) { val c = px[it]; (0.299f * AColor.red(c) + 0.587f * AColor.green(c) + 0.114f * AColor.blue(c)) / 255f }
        val p = FloatArray(n) { feather(m[it]) }
        val r = 5; val eps = 0.0008f
        val mI = box(g, w, h, r); val mP = box(p, w, h, r)
        val mIP = box(FloatArray(n) { g[it] * p[it] }, w, h, r); val mII = box(FloatArray(n) { g[it] * g[it] }, w, h, r)
        val av = FloatArray(n); val bv = FloatArray(n)
        for (i in 0 until n) {
            val v = mII[i] - mI[i] * mI[i]
            val cov = mIP[i] - mI[i] * mP[i]
            av[i] = cov / (v + eps); bv[i] = mP[i] - av[i] * mI[i]
        }
        val ma = box(av, w, h, r); val mb = box(bv, w, h, r)
        return FloatArray(n) { i ->
            val q = (ma[i] * g[i] + mb[i]).coerceIn(0f, 1f)
            // Crisp, but never a jagged step: a short ramp around the middle.
            val a = ((q - 0.25f) / 0.5f).coerceIn(0f, 1f)
            if (a < 0.04f) 0f else a * a * (3 - 2 * a)
        }
    }

    internal fun box(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val tmp = FloatArray(w * h); val out = FloatArray(w * h)
        val d = (2 * r + 1).toFloat()
        for (y in 0 until h) { var s = 0f; for (x in -r..r) s += a[y * w + x.coerceIn(0, w - 1)]; for (x in 0 until w) { tmp[y * w + x] = s / d; s += a[y * w + (x + r + 1).coerceAtMost(w - 1)] - a[y * w + (x - r).coerceAtLeast(0)] } }
        for (x in 0 until w) { var s = 0f; for (y in -r..r) s += tmp[y.coerceIn(0, h - 1) * w + x]; for (y in 0 until h) { out[y * w + x] = s / d; s += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x] } }
        return out
    }

    private fun maxFilter(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0f
            for (dy in -r..r) { val yy = y + dy; if (yy !in 0 until h) continue
                for (dx in -r..r) { val xx = x + dx; if (xx in 0 until w) m = max(m, a[yy * w + xx]) } }
            out[y * w + x] = m
        }
        return out
    }

    /** Up to [k] main colours of a set of pixels (a few rounds of k-means). */
    internal fun palette(c: List<Int>, k: Int): List<Int> {
        if (c.isEmpty()) return listOf(0)
        val sorted = c.sortedBy { AColor.red(it) + AColor.green(it) + AColor.blue(it) }
        var centres = (0 until k).map { sorted[(it * 2 + 1) * sorted.size / (2 * k)] }
        repeat(6) {
            val groups = c.groupBy { p -> centres.indices.minBy { dist(p, centres[it]) } }
            centres = centres.indices.map { j -> groups[j]?.let { median(it) } ?: centres[j] }
        }
        // A colour seen in only a few ring pixels is a stray letter edge, not the ground.
        val counts = c.groupingBy { p -> centres.indices.minBy { dist(p, centres[it]) } }.eachCount()
        return centres.filterIndexed { j, _ -> (counts[j] ?: 0) >= c.size / 8 }.ifEmpty { listOf(median(c)) }
    }

    private fun feather(a: Float) = ((a - 0.35f) / 0.4f).coerceIn(0f, 1f)
    internal fun withAlpha(c: Int, a: Float) = (((a * 255).toInt().coerceIn(0, 255)) shl 24) or (c and 0x00FFFFFF)
    internal fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) * (1 - t) + ((b shr s) and 0xFF) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    internal fun dist(a: Int, b: Int): Float {
        val dr = AColor.red(a) - AColor.red(b); val dg = AColor.green(a) - AColor.green(b); val db = AColor.blue(a) - AColor.blue(b)
        return sqrt((dr * dr + dg * dg + db * db).toFloat())
    }
    private fun median(c: List<Int>): Int {
        if (c.isEmpty()) return 0
        fun m(sel: (Int) -> Int) = c.map(sel).sorted()[c.size / 2]
        return AColor.rgb(m(AColor::red), m(AColor::green), m(AColor::blue))
    }
}

/**
 * The cover picture with 3D tilt: in "layers" mode the background, the subject (with a soft shadow), the printed
 * text and any layers made in the 3D layers editor each sit at their own depth; in "whole" mode it is the plain
 * picture (the frame turns around it). The plain picture always shows first; the layers fade in over it.
 * [counterRotate]: for a cover that spins (Soft disc), so the depth shifts stay true to the screen.
 */
@Composable
fun BoxScope.CoverPicture(bmp: Bitmap, albumKey: String?, counterRotate: (() -> Float)? = null) {
    val settings = AppState.settings.collectAsState().value
    val layered = settings.tilt3d == "layers" && albumKey != null
    // As large and as deep as the background layer that comes over it: the cover must not grow when its layers arrive.
    val plain = androidx.compose.runtime.remember(bmp) { bmp.asImageBitmap() }
    Image(plain, null, contentScale = ContentScale.Crop, modifier = if (layered) Modifier.fillMaxSize().depth(if ("back" in settings.tiltLayers.split(',')) -4f else 0f, overscan = LAYER_OVERSCAN, counterRotate = counterRotate) else Modifier.fillMaxSize())
    if (!layered || albumKey == null) return
    // The same album with a changed cover gets its own split.
    val version = CoverLayers.version
    val atOnce = androidx.compose.runtime.remember(albumKey) { CoverLayers.last(albumKey) }
    var set by androidx.compose.runtime.remember(albumKey) { androidx.compose.runtime.mutableStateOf(atOnce) }
    LaunchedEffect(albumKey, bmp, version) {
        val key = withContext(Dispatchers.Default) { albumKey + "#" + java.lang.Long.toHexString(ArtRepo.dHash(bmp)) }
        val s = CoverLayers.forCover(key, albumKey, bmp); CoverLayers.keep(albumKey, s)
        if (s != null && s !== set) withContext(Dispatchers.Default) { s.back.prepareToDraw(); s.layers.forEach { it.bmp.prepareToDraw(); if (it.kind != "text") it.shadow.prepareToDraw() } }
        set = s
    }
    val s = set ?: return
    LayeredCover(s, settings.tiltLayers, counterRotate, fadeKey = if (atOnce != null) null else albumKey)
}

/** How much larger than its frame a layered cover is drawn, so the edges never show when it tilts. */
internal const val LAYER_OVERSCAN = 1.07f

/** Draws a layer set at its depths (also the editor's live preview). */
@Composable
fun BoxScope.LayeredCover(s: CoverLayerSet, tiltLayers: String, counterRotate: (() -> Float)? = null, fadeKey: Any? = null) {
    val moving = tiltLayers.split(',').toSet()
    // A layer that is off stays flat: it moves with the background (or not at all).
    val backD = s.backDepth ?: if ("back" in moving) -4f else 0f
    fun depthOf(l: CoverLayer): Float = l.depth ?: when (l.kind) {
        "subject" -> if ("subject" in moving) 8f else backD
        "text" -> if ("text" in moving) 14f else backD
        else -> 10f
    }
    val shown = androidx.compose.runtime.remember(fadeKey ?: s) { androidx.compose.animation.core.Animatable(if (fadeKey == null) 1f else 0f) }
    LaunchedEffect(s) { shown.animateTo(1f, tween(450)) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) {
        Image(s.back.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().depth(backD, overscan = 1.07f, counterRotate = counterRotate))
        for (l in s.layers.sortedBy { depthOf(it) }) {
            val d = depthOf(l)
            val img = androidx.compose.runtime.remember(l) { l.bmp.asImageBitmap() }
            // A lifted shape (not text) casts a soft shadow on what is behind it.
            val under by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, l) { value = withContext(Dispatchers.Default) { l.shadow.asImageBitmap() } }
            if (l.kind != "text" && d > backD) under?.let { sh -> Image(sh, null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().depth((backD + d) / 2f, overscan = 1.07f, counterRotate = counterRotate).graphicsLayer { translationY = 6.dp.toPx() }) }
            Image(img, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().depth(d, overscan = 1.07f, counterRotate = counterRotate))
        }
    }
}
