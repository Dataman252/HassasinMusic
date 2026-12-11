package com.hassasin.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.horizontalScroll
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One layer in the 3D layers editor: [mask] is 0–1 per pixel of the 640 px square cover. */
class EditLayer(var name: String, val kind: String, var depth: Float, var visible: Boolean, val mask: FloatArray)

/** The user's own layers for an album's cover. [off]: no 3D for this cover. */
class CoverEdit(val off: Boolean, val backDepth: Float, val layers: List<EditLayer>)

/** Saves and builds the user's layer edits, one set per album, kept on the phone. */
object CoverEdits {
    private const val TAG = "CoverEdits"
    private const val N = CoverLayers.SIZE
    private val offCache = HashMap<String, Boolean>()

    private fun dir(): File = File(AppState.appContext.filesDir, "cover-edits").apply { mkdirs() }
    private fun base(albumKey: String): File =
        File(dir(), MessageDigest.getInstance("MD5").digest(albumKey.toByteArray()).joinToString("") { "%02x".format(it) })

    fun has(albumKey: String) = File(base(albumKey).path + ".json").isFile

    fun load(albumKey: String): CoverEdit? = runCatching {
        val f = File(base(albumKey).path + ".json")
        if (!f.isFile) return null
        val o = JSONObject(f.readText())
        val arr = o.optJSONArray("layers") ?: JSONArray()
        val layers = (0 until arr.length()).mapNotNull { i ->
            val l = arr.getJSONObject(i)
            val bm = BitmapFactory.decodeFile(base(albumKey).path + ".m$i.png") ?: return@mapNotNull null
            val m = FloatArray(N * N)
            val px = IntArray(N * N); Bitmap.createScaledBitmap(bm, N, N, true).getPixels(px, 0, N, 0, 0, N, N)
            for (k in px.indices) m[k] = ((px[k] ushr 24) and 0xFF) / 255f
            EditLayer(l.optString("name"), l.optString("kind", "custom"), l.optDouble("depth", 10.0).toFloat(), l.optBoolean("visible", true), m)
        }
        CoverEdit(o.optBoolean("off"), o.optDouble("backDepth", -4.0).toFloat(), layers)
    }.onFailure { Log.w(TAG, "load: ${it.message}") }.getOrNull()

    fun save(albumKey: String, e: CoverEdit) {
        val b = base(albumKey)
        File(dir().path).listFiles()?.filter { it.name.startsWith(b.name + ".m") }?.forEach { it.delete() }
        val arr = JSONArray()
        e.layers.forEachIndexed { i, l ->
            arr.put(JSONObject().put("name", l.name).put("kind", l.kind).put("depth", l.depth.toDouble()).put("visible", l.visible))
            val bm = Bitmap.createBitmap(IntArray(N * N) { k -> (((l.mask[k] * 255).toInt().coerceIn(0, 255)) shl 24) or 0xFFFFFF }, N, N, Bitmap.Config.ARGB_8888)
            File(b.path + ".m$i.png").outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        File(b.path + ".json").writeText(JSONObject().put("off", e.off).put("backDepth", e.backDepth.toDouble()).put("layers", arr).toString())
        offCache[albumKey] = e.off
        CoverLayers.refresh(albumKey)
    }

    fun reset(albumKey: String) {
        val b = base(albumKey)
        dir().listFiles()?.filter { it.name.startsWith(b.name + ".") }?.forEach { it.delete() }
        offCache.remove(albumKey)
        CoverLayers.refresh(albumKey)
    }

    /** The cover split the way the edit says: each visible layer lifted, the background filled behind them. */
    fun build(cover: Bitmap, e: CoverEdit): CoverLayerSet? {
        val src = CoverLayers.square(cover)
        val px = IntArray(N * N); src.getPixels(px, 0, N, 0, 0, N, N)
        return build(px, e)
    }

    /** No pixel in two layers: going from the front back, each layer loses what a layer in front of it already holds. */
    fun exclusive(layers: List<EditLayer>) {
        val taken = FloatArray(N * N)
        for (l in layers.sortedByDescending { it.depth }) for (i in 0 until N * N) {
            val v = min(l.mask[i], 1f - taken[i]); l.mask[i] = v
            if (v > taken[i]) taken[i] = v
        }
    }

    fun build(px: IntArray, e: CoverEdit): CoverLayerSet? {
        val own = e.layers.map { EditLayer(it.name, it.kind, it.depth, it.visible, it.mask.copyOf()) }
        exclusive(own)
        val shown = own.filter { it.visible && it.mask.any { v -> v > 0.05f } }
        if (shown.isEmpty()) return null
        val union = FloatArray(N * N) { i -> shown.maxOf { it.mask[i] } }
        val grown = CoverLayers.blurMask(union, N, N)
        val hole = FloatArray(N * N) { (grown[it] * 2.2f).coerceIn(0f, 1f) }
        val fill = CoverLayers.pushPull(px, hole, N, N)
        val back = Bitmap.createBitmap(IntArray(N * N) { i -> val m = hole[i]; if (m <= 0f) px[i] else CoverLayers.mix(px[i], fill[i], m) }, N, N, Bitmap.Config.ARGB_8888)
        val layers = shown.map { l -> CoverLayer(Bitmap.createBitmap(IntArray(N * N) { i -> CoverLayers.withAlpha(px[i], l.mask[i]) }, N, N, Bitmap.Config.ARGB_8888), l.kind, l.depth, l.name) }
        return CoverLayerSet(back, layers, e.backDepth)
    }

    /**
     * Circle to cut: finds the thing inside the loop the user drew (the subject finder, run on just that area,
     * so it finds whatever is circled), keeps it within the loop and snaps the outline to the picture's edges.
     * When nothing stands out inside the loop, the loop itself is used, snapped to the edges.
     */
    fun snap(px: IntArray, loop: List<Offset>): FloatArray {
        val poly = rasterize(loop)
        val polyArea = poly.count { it > 0.5f }
        if (polyArea < 50) return FloatArray(N * N)
        // A little room around the loop, so a loose circle still keeps the whole thing.
        val near = CoverLayers.box(poly, N, N, 8).let { b -> FloatArray(N * N) { if (b[it] > 0.02f) 1f else 0f } }
        var l = N; var t = N; var r = 0; var b = 0
        for (i in poly.indices) if (poly[i] > 0.5f) { val x = i % N; val y = i / N; l = min(l, x); t = min(t, y); r = max(r, x); b = max(b, y) }
        val mx = ((r - l) * 0.15f).toInt() + 8; val my = ((b - t) * 0.15f).toInt() + 8
        l = max(0, l - mx); t = max(0, t - my); r = min(N - 1, r + mx); b = min(N - 1, b + my)
        val cw = r - l + 1; val ch = b - t + 1
        var found: FloatArray? = null
        runCatching {
            val crop = Bitmap.createBitmap(IntArray(cw * ch) { k -> px[(t + k / cw) * N + l + k % cw] }, cw, ch, Bitmap.Config.ARGB_8888)
            val seg = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build())
            val res = Tasks.await(seg.process(InputImage.fromBitmap(crop, 0)), 20, TimeUnit.SECONDS)
            seg.close()
            val buf = res.foregroundConfidenceMask ?: return@runCatching
            buf.rewind()
            val m = FloatArray(N * N)
            for (k in 0 until cw * ch) m[(t + k / cw) * N + l + k % cw] = buf.get() * near[(t + k / cw) * N + l + k % cw]
            if (m.count { it > 0.5f } >= polyArea * 0.12f) found = m
        }.onFailure { Log.w(TAG, "snap: ${it.message}") }
        val base = found ?: poly
        val refined = CoverLayers.refine(px, base, N, N)
        return FloatArray(N * N) { refined[it] * near[it] }
    }

    /** A Magic selection: the subject finder's confidence (when a person or thing was tapped) or a colour patch, at a [reach]. */
    class MagicCut(val mask: FloatArray, internal val conf: FloatArray?, internal val x: Int, internal val y: Int, val reach: Float)

    /**
     * Tap to select: the person or thing under the finger, whole (the subject finder, one mask per subject);
     * otherwise the patch of similar colour around the finger (a magic wand). [reach] widens (+) or tightens (−) it:
     * for a subject it takes in less certain edges, for a colour patch it lets in colours further from the one tapped.
     */
    fun magic(px: IntArray, x: Int, y: Int, reach: Float): MagicCut {
        runCatching {
            val bmp = Bitmap.createBitmap(px, N, N, Bitmap.Config.ARGB_8888)
            val seg = SubjectSegmentation.getClient(
                SubjectSegmenterOptions.Builder()
                    .enableMultipleSubjects(SubjectSegmenterOptions.SubjectResultOptions.Builder().enableConfidenceMask().build()).build(),
            )
            val res = Tasks.await(seg.process(InputImage.fromBitmap(bmp, 0)), 20, TimeUnit.SECONDS)
            seg.close()
            for (s in res.subjects) {
                val cm = s.confidenceMask ?: continue
                val sx = s.startX; val sy = s.startY; val w = s.width; val h = s.height
                if (x !in sx until sx + w || y !in sy until sy + h) continue
                cm.rewind()
                val m = FloatArray(N * N)
                for (k in 0 until w * h) { val yy = sy + k / w; val xx = sx + k % w; val v = cm.get(); if (yy in 0 until N && xx in 0 until N) m[yy * N + xx] = v }
                if (m[y * N + x] > 0.5f) return MagicCut(fromConf(px, m, reach), m, x, y, reach)
            }
        }.onFailure { Log.w(TAG, "magic: ${it.message}") }
        return MagicCut(flood(px, x, y, 32f + reach), null, x, y, reach)
    }

    /** The same Magic tap at another reach (no new search). */
    fun remagic(px: IntArray, c: MagicCut, reach: Float): MagicCut =
        MagicCut(if (c.conf != null) fromConf(px, c.conf, reach) else flood(px, c.x, c.y, 32f + reach), c.conf, c.x, c.y, reach)

    private fun fromConf(px: IntArray, conf: FloatArray, reach: Float): FloatArray {
        val cut = (0.5f - reach / 180f).coerceIn(0.06f, 0.92f)
        val m = FloatArray(N * N) { ((conf[it] - cut) / 0.2f + 0.5f).coerceIn(0f, 1f) }
        return CoverLayers.refine(px, m, N, N)
    }

    /** Magic wand: grow from the finger while the colour stays within [tol] of where it started. */
    private fun flood(px: IntArray, x: Int, y: Int, tol: Float): FloatArray {
        val seed = px[y * N + x]
        val sr = (seed shr 16) and 0xFF; val sg = (seed shr 8) and 0xFF; val sb = seed and 0xFF
        val t = max(4f, tol)
        val lim = t * t * 3
        val m = FloatArray(N * N)
        val q = IntArray(N * N); var head = 0; var tail = 0
        q[tail++] = y * N + x; m[y * N + x] = 1f
        while (head < tail) {
            val i = q[head++]; val cx = i % N; val cy = i / N
            for (d in 0 until 4) {
                val nx = cx + (if (d == 0) 1 else if (d == 1) -1 else 0); val ny = cy + (if (d == 2) 1 else if (d == 3) -1 else 0)
                if (nx !in 0 until N || ny !in 0 until N) continue
                val j = ny * N + nx
                if (m[j] > 0f) continue
                val c = px[j]
                val dr = ((c shr 16) and 0xFF) - sr; val dg = ((c shr 8) and 0xFF) - sg; val db = (c and 0xFF) - sb
                if (dr * dr + dg * dg + db * db <= lim) { m[j] = 1f; q[tail++] = j }
            }
        }
        return CoverLayers.refine(px, m, N, N)
    }

    /**
     * A Text only cut: the letters, the main colours inside the loop (most used first) and which of them count as
     * letters. [like] says how much every pixel of the cover looks like the chosen letter colours (for the text brush).
     */
    class TextCut(
        val mask: FloatArray, val readWords: Boolean, val like: FloatArray,
        val colors: List<Int>, val shares: List<Float>, val sel: Set<Int>, val reach: Float,
        internal val poly: FloatArray, internal val bounds: IntArray, internal val ground: List<Int>, internal val words: List<android.graphics.Rect>,
    )

    /**
     * Text only, whatever the font or how many colours it uses: the loop's own edge is the background (you draw around
     * the words), so its colours are learnt from a thin ring just inside the loop. The main colours inside the loop are
     * found; the letter colours are the ones that differ from the background and sit on the words the text reader finds
     * (or, with no words read, simply differ clearly). Each pixel is lettering when it is nearer a letter colour than
     * any other colour, with a soft edge between. Specks are removed. Pick other colours with [recolor].
     */
    fun textSnap(px: IntArray, loop: List<Offset>): TextCut? {
        val poly = rasterize(loop)
        var l = N; var t = N; var r = -1; var b = -1; var area = 0
        for (i in poly.indices) if (poly[i] > 0.5f) { area++; val x = i % N; val y = i / N; l = min(l, x); t = min(t, y); r = max(r, x); b = max(b, y) }
        if (area < 80) return null
        val bounds = intArrayOf(l, t, r, b)
        // 1. Background colours from the ring just inside the loop.
        val near = CoverLayers.box(poly, N, N, 5)
        val ring = ArrayList<Int>(); val inside = ArrayList<Int>()
        for (y in t..b) for (x in l..r) { val i = y * N + x; if (poly[i] > 0.5f) { inside += i; if (near[i] < 0.985f) ring += px[i] } }
        if (ring.size < 20) return null
        val ground = CoverLayers.palette(ring.filterIndexed { i, _ -> i % max(1, ring.size / 3000) == 0 }, 4)
        // 2. The main colours inside the loop (even ones used by only a few letters).
        val sample = inside.filterIndexed { i, _ -> i % max(1, inside.size / 6000) == 0 }.map { px[it] }
        val (colors, shares) = clusters(sample, 7)
        // 3. Which are letters: off the background, and (when words are read) gathered on the words.
        val words = readBoxes(px, l, t, r, b)
        val inWord = BooleanArray(N * N)
        for (w in words) {
            val g = (w.height() * 0.15f).toInt() + 1
            for (y in max(0, w.top - g)..min(N - 1, w.bottom + g)) for (x in max(0, w.left - g)..min(N - 1, w.right + g)) inWord[y * N + x] = true
        }
        val wordArea = inside.count { inWord[it] }.toFloat() / inside.size
        val hit = IntArray(colors.size); val cnt = IntArray(colors.size)
        if (words.isNotEmpty()) for ((k, i) in inside.withIndex()) {
            if (k % max(1, inside.size / 20000) != 0) continue
            val j = colors.indices.minBy { CoverLayers.dist(px[i], colors[it]) }
            cnt[j]++; if (inWord[i]) hit[j]++
        }
        val off = colors.map { c -> ground.minOf { CoverLayers.dist(c, it) } }
        var sel = colors.indices.filter { j ->
            if (words.isNotEmpty() && wordArea in 0.02f..0.85f && cnt[j] > 0) off[j] > 30f && hit[j].toFloat() / cnt[j] > min(0.9f, wordArea * 1.6f)
            else off[j] > 45f
        }.toSet()
        if (sel.isEmpty()) {
            val best = off.indices.maxByOrNull { off[it] } ?: return null
            if (off[best] < 22f) return null   // nothing stands out from what is behind it
            sel = setOf(best)
        }
        return textMask(px, poly, bounds, ground, colors, shares, words, sel, 0f)
    }

    /** The same Text only loop with other letter colours picked. */
    fun recolor(px: IntArray, c: TextCut, sel: Set<Int>, reach: Float = c.reach): TextCut? =
        if (sel.isEmpty()) null else textMask(px, c.poly, c.bounds, c.ground, c.colors, c.shares, c.words, sel, reach)

    private fun textMask(
        px: IntArray, poly: FloatArray, bounds: IntArray, ground: List<Int>, colors: List<Int>, shares: List<Float>,
        words: List<android.graphics.Rect>, sel: Set<Int>, reach: Float,
    ): TextCut? {
        val letter = sel.map { colors[it] }
        val other = colors.filterIndexed { i, _ -> i !in sel } + ground
        fun alpha(c: Int): Float {
            val dS = letter.minOf { CoverLayers.dist(c, it) }; val dO = other.minOf { CoverLayers.dist(c, it) }
            // [reach] leans the choice toward the letter colours, so shades further from them still count.
            val a = (0.5f + (dO - dS + reach) / 28f).coerceIn(0f, 1f)
            return a * a * (3 - 2 * a)
        }
        val (l, t, r, b) = bounds.toList()
        val m = FloatArray(N * N)
        for (y in t..b) for (x in l..r) { val i = y * N + x; if (poly[i] > 0.5f) m[i] = alpha(px[i]) }
        // Keep what is on or near the words the text reader finds (if it finds any).
        var read = false
        if (words.isNotEmpty()) {
            val keep = FloatArray(N * N)
            for (w in words) {
                val g = (w.height() * 0.3f).toInt() + 2
                for (y in max(0, w.top - g)..min(N - 1, w.bottom + g)) for (x in max(0, w.left - g)..min(N - 1, w.right + g)) keep[y * N + x] = 1f
            }
            val all = m.sum(); val inWords = m.indices.sumOf { (m[it] * keep[it]).toDouble() }
            if (all > 0 && inWords / all > 0.4) { read = true; for (i in m.indices) m[i] *= keep[i] }
        }
        // Drop specks: pieces far smaller than the letters.
        val seen = BooleanArray(N * N); val q = IntArray(N * N)
        val pieces = ArrayList<IntArray>()
        for (s0 in m.indices) {
            if (seen[s0] || m[s0] <= 0.5f) continue
            var head = 0; var tail = 0; q[tail++] = s0; seen[s0] = true
            while (head < tail) {
                val i = q[head++]; val x = i % N; val y = i / N
                for (dy in -1..1) for (dx in -1..1) {
                    val xx = x + dx; val yy = y + dy
                    if (xx !in 0 until N || yy !in 0 until N) continue
                    val j = yy * N + xx
                    if (!seen[j] && m[j] > 0.5f) { seen[j] = true; q[tail++] = j }
                }
            }
            pieces += q.copyOf(tail)
        }
        if (pieces.isEmpty()) return null
        val biggest = pieces.maxOf { it.size }
        val small = max(6, biggest / 60)
        for (pc in pieces) if (pc.size < small) for (i in pc) {
            val x = i % N; val y = i / N
            for (dy in -1..1) for (dx in -1..1) { val xx = x + dx; val yy = y + dy; if (xx in 0 until N && yy in 0 until N) m[yy * N + xx] = 0f }
        }
        val like = FloatArray(N * N) { alpha(px[it]) }
        return TextCut(m, read, like, colors, shares, sel, reach, poly, bounds, ground, words)
    }

    /** Up to [k] main colours of [c] with their shares, most used first; rare (<1.5%) and near-identical colours dropped. */
    private fun clusters(c: List<Int>, k: Int): Pair<List<Int>, List<Float>> {
        if (c.isEmpty()) return emptyList<Int>() to emptyList()
        fun rgb(x: Int) = floatArrayOf(((x shr 16) and 0xFF).toFloat(), ((x shr 8) and 0xFF).toFloat(), (x and 0xFF).toFloat())
        val pts = c.map(::rgb)
        fun d2(a: FloatArray, b: FloatArray) = (a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2])
        // Spread the starting colours out: each next one far from those already picked (ignoring the odd stray pixel).
        val cen = ArrayList<FloatArray>()
        cen += FloatArray(3) { ch -> pts.map { it[ch] }.sorted()[pts.size / 2] }
        while (cen.size < k) {
            val far = pts.map { p -> cen.minOf { d2(p, it) } }
            val order = far.indices.sortedBy { far[it] }
            cen += pts[order[(order.size * 0.995).toInt().coerceAtMost(order.lastIndex)]].copyOf()
        }
        val lab = IntArray(pts.size)
        repeat(8) {
            for (i in pts.indices) lab[i] = cen.indices.minBy { d2(pts[i], cen[it]) }
            val sum = Array(cen.size) { FloatArray(3) }; val n = IntArray(cen.size)
            for (i in pts.indices) { val j = lab[i]; n[j]++; for (ch in 0..2) sum[j][ch] += pts[i][ch] }
            for (j in cen.indices) if (n[j] > 0) cen[j] = FloatArray(3) { sum[j][it] / n[j] }
        }
        val n = IntArray(cen.size); for (j in lab) n[j]++
        val outC = ArrayList<FloatArray>(); val outS = ArrayList<Float>()
        for (j in cen.indices.sortedByDescending { n[it] }) {
            val share = n[j].toFloat() / pts.size
            if (share < 0.015f) continue
            val same = outC.indexOfFirst { d2(it, cen[j]) < 20f * 20f }
            if (same >= 0) outS[same] += share else { outC += cen[j]; outS += share }
        }
        return outC.map { (0xFF shl 24) or (it[0].toInt().coerceIn(0, 255) shl 16) or (it[1].toInt().coerceIn(0, 255) shl 8) or it[2].toInt().coerceIn(0, 255) } to outS
    }

    /** Word boxes the text readers (Latin and Devanagari) find in an area of the cover, enlarged first so small type is read. */
    private fun readBoxes(px: IntArray, l: Int, t: Int, r: Int, b: Int): List<android.graphics.Rect> {
        val cw = r - l + 1; val ch = b - t + 1
        if (cw < 8 || ch < 8) return emptyList()
        val k = (720f / max(cw, ch)).coerceIn(1f, 4f)
        val crop = Bitmap.createBitmap(IntArray(cw * ch) { i -> px[(t + i / cw) * N + l + i % cw] }, cw, ch, Bitmap.Config.ARGB_8888)
        val big = Bitmap.createScaledBitmap(crop, (cw * k).toInt(), (ch * k).toInt(), true)
        val out = ArrayList<android.graphics.Rect>()
        for (opts in listOf<Any>(TextRecognizerOptions.DEFAULT_OPTIONS, DevanagariTextRecognizerOptions.Builder().build())) runCatching {
            val rec = when (opts) { is TextRecognizerOptions -> TextRecognition.getClient(opts); else -> TextRecognition.getClient(opts as DevanagariTextRecognizerOptions) }
            val res = Tasks.await(rec.process(InputImage.fromBitmap(big, 0)), 20, TimeUnit.SECONDS)
            rec.close()
            for (bl in res.textBlocks) for (ln in bl.lines) {
                if (ln.text.count { it.isLetterOrDigit() } < 1 || ln.confidence < 0.4f) continue
                for (e in ln.elements) e.boundingBox?.let { bb ->
                    out += android.graphics.Rect(l + (bb.left / k).toInt(), t + (bb.top / k).toInt(), l + (bb.right / k).toInt(), t + (bb.bottom / k).toInt())
                }
            }
        }.onFailure { Log.w(TAG, "read: ${it.message}") }
        return out
    }

    fun rasterize(loop: List<Offset>): FloatArray {
        val bm = Bitmap.createBitmap(N, N, Bitmap.Config.ALPHA_8)
        val c = android.graphics.Canvas(bm)
        val p = android.graphics.Path()
        loop.forEachIndexed { i, o -> if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
        p.close()
        c.drawPath(p, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.FILL })
        val bytes = java.nio.ByteBuffer.allocate(N * N); bm.copyPixelsToBuffer(bytes)
        val a = bytes.array()
        return FloatArray(N * N) { (a[it].toInt() and 0xFF) / 255f }
    }
}

/** Opens the editor from the cover's bubble menu. */
object LayerEditorNav {
    var request by mutableStateOf<Album?>(null)
    var album: Album? = null
}

private sealed class Step {
    class Mask(val layer: EditLayer, val before: FloatArray) : Step()
    class Group(val steps: List<Step>) : Step()
    class Added(val layer: EditLayer) : Step()
    class Removed(val layer: EditLayer, val at: Int) : Step()
}

/**
 * The 3D layers editor, laid out like a photo editor's layers panel:
 * the cover on top (the picked layer outlined, the rest dimmed; tap the picture to pick the layer under your finger),
 * the tools under it, and a stack of layers with their own cut-out thumbnails, front on top, dragged by the handle to
 * change what sits in front. A loop drawn on the cover becomes a cut you look at first, then keep as a new layer,
 * add to the picked layer or remove from it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LayerEditorScreen(nav: Nav) {
    val album = LayerEditorNav.album ?: run { nav.back(); return }
    val settings = AppState.settings.collectAsState().value
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var cover by remember { mutableStateOf<Bitmap?>(null) }
    var px by remember { mutableStateOf<IntArray?>(null) }
    val layers = remember { mutableStateListOf<EditLayer>() }      // back to front
    var picked by remember { mutableStateOf<EditLayer?>(null) }
    var backDepth by remember { mutableStateOf(-4f) }
    var off by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf("lasso") }
    var brush by remember { mutableStateOf(18f) }
    var snapEdges by remember { mutableStateOf(true) }
    // Brush settings, as in a photo editor's cutout brush.
    var hardness by remember { mutableStateOf(0.5f) }
    var opacity by remember { mutableStateOf(1f) }
    var offsetDp by remember { mutableStateOf(0f) }
    var tolerance by remember { mutableStateOf(0f) }   // Magic reach
    // While a finger is down: where it is and where the brush is (the brush can sit above the finger).
    var finger by remember { mutableStateOf<Offset?>(null) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    var sqImg by remember { mutableStateOf<ImageBitmap?>(null) }
    var busy by remember { mutableStateOf<String?>("Splitting the cover…") }
    var preview by remember { mutableStateOf<CoverLayerSet?>(null) }
    var previewOn by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var dirty by remember { mutableStateOf(false) }
    // A fresh cut waiting for a choice: the edge-snapped one and the plain loop.
    var pending by remember { mutableStateOf<FloatArray?>(null) }
    var choices by remember { mutableStateOf<List<Triple<String, FloatArray, FloatArray?>>>(emptyList()) }   // ways to read the same loop (+ text guide)
    val guides = remember { HashMap<EditLayer, FloatArray>() }   // text layers: how letter-like each pixel is
    var textCut by remember { mutableStateOf<CoverEdits.TextCut?>(null) }   // the Text only reading of the loop, with its colours
    var magicCut by remember { mutableStateOf<CoverEdits.MagicCut?>(null) }   // the Magic selection, so Reach can redo it
    var textReach by remember { mutableStateOf(0f) }
    var reachJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var textAware by remember { mutableStateOf(true) }
    val pendUndo = remember { ArrayDeque<FloatArray>() }   // brush strokes on the cut, before it is kept
    val thumbs = remember { mutableStateMapOf<EditLayer, ImageBitmap>() }
    val undo = remember { ArrayDeque<Step>() }
    val redo = remember { ArrayDeque<Step>() }
    val n = CoverLayers.SIZE
    val overlay = remember { Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888) }

    /** Dims everything outside the shown cut and outlines it in white. */
    fun paintOverlay(l0: Int = 0, t0: Int = 0, r0: Int = n - 1, b0: Int = n - 1) {
        val l = max(0, l0 - 3); val t = max(0, t0 - 3); val r = min(n - 1, r0 + 3); val b = min(n - 1, b0 + 3)
        val m = pending ?: picked?.mask
        val w = r - l + 1; val h = b - t + 1
        if (w <= 0 || h <= 0) return
        val out = IntArray(w * h)
        if (m != null) for (y in t..b) for (x in l..r) {
            val i = y * n + x
            val v = m[i]
            val inside = v > 0.5f
            var edge = false
            if (inside) for (d in 1..2) {
                if (x - d < 0 || x + d >= n || y - d < 0 || y + d >= n ||
                    m[i - d] <= 0.5f || m[i + d] <= 0.5f || m[i - d * n] <= 0.5f || m[i + d * n] <= 0.5f) { edge = true; break }
            }
            out[(y - t) * w + (x - l)] = if (edge) 0xFFFFFFFF.toInt() else {
                val a = ((1f - v) * 150f + v * 40f).toInt()
                val rr = (0xFF * v).toInt(); val gg = (0xB4 * v).toInt(); val bb = (0x3C * v).toInt()
                (a shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
        }
        overlay.setPixels(out, 0, w, l, t, w, h)
        tick++
    }

    /** A small picture of just what the layer holds, cropped to it. */
    fun makeThumb(l: EditLayer): ImageBitmap? {
        val p = px ?: return null
        var x0 = n; var y0 = n; var x1 = -1; var y1 = -1
        for (i in l.mask.indices) if (l.mask[i] > 0.4f) { val x = i % n; val y = i / n; x0 = min(x0, x); y0 = min(y0, y); x1 = max(x1, x); y1 = max(y1, y) }
        if (x1 < 0) return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        val side = min(n, max(x1 - x0, y1 - y0) + 16)
        val left = ((x0 + x1) / 2 - side / 2).coerceIn(0, n - side); val top = ((y0 + y1) / 2 - side / 2).coerceIn(0, n - side)
        val s = 112
        val out = IntArray(s * s) { k ->
            val sx = left + (k % s) * side / s; val sy = top + (k / s) * side / s
            CoverLayers.withAlpha(p[sy * n + sx], l.mask[sy * n + sx])
        }
        return Bitmap.createBitmap(out, s, s, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    fun updateThumb(l: EditLayer) { scope.launch { withContext(Dispatchers.Default) { makeThumb(l) }?.let { thumbs[l] = it } } }

    fun pick(l: EditLayer?) { picked = l; paintOverlay(); Haptics.tick() }

    /** Keeps depth in the same order as the stack: what is higher in the list sits further in front. */
    fun fixDepths() {
        val ds = layers.map { it.depth }.sorted()
        layers.forEachIndexed { i, l -> l.depth = ds[i] }
        dirty = true; tick++
    }

    LaunchedEffect(album.key) {
        val bmp = ArtRepo.bitmap(album, 1000) ?: run { busy = "This album has no cover."; return@LaunchedEffect }
        cover = bmp
        val sq = CoverLayers.square(bmp)
        val p = IntArray(n * n); sq.getPixels(p, 0, n, 0, 0, n, n); px = p
        sqImg = sq.asImageBitmap()
        val edit = withContext(Dispatchers.IO) { CoverEdits.load(album.key) }
        if (edit != null) {
            CoverEdits.exclusive(edit.layers)
            layers.addAll(edit.layers.sortedBy { it.depth }); backDepth = edit.backDepth; off = edit.off
        } else {
            // Start from the automatic split.
            val key = album.key + "#" + java.lang.Long.toHexString(ArtRepo.dHash(bmp))
            val auto = withContext(Dispatchers.Default) { CoverLayers.get(key, bmp) }
            fun maskOf(b: Bitmap): FloatArray {
                val a = IntArray(n * n); Bitmap.createScaledBitmap(b, n, n, true).getPixels(a, 0, n, 0, 0, n, n)
                return FloatArray(n * n) { ((a[it] ushr 24) and 0xFF) / 255f }
            }
            auto?.subject?.let { layers += EditLayer("Subject", "subject", 8f, true, maskOf(it)) }
            auto?.text?.let { layers += EditLayer("Text", "text", 14f, true, maskOf(it)) }
        }
        picked = layers.lastOrNull()
        layers.forEach { updateThumb(it) }
        paintOverlay()
        busy = null
    }

    fun currentEdit() = CoverEdit(off, backDepth, layers.toList())

    fun refreshPreview() {
        val p = px ?: return
        val e = currentEdit()
        scope.launch { preview = withContext(Dispatchers.Default) { CoverEdits.build(p, e) } }
    }

    fun record(step: Step) { undo.addLast(step); if (undo.size > 12) undo.removeFirst(); redo.clear(); dirty = true }

    fun applyStep(s: Step, back: Boolean): Step = when (s) {
        is Step.Group -> Step.Group(s.steps.asReversed().map { applyStep(it, back) })
        is Step.Mask -> { val now = s.layer.mask.copyOf(); s.before.copyInto(s.layer.mask); updateThumb(s.layer); Step.Mask(s.layer, now) }
        is Step.Added -> if (back) { val i = layers.indexOf(s.layer); layers.remove(s.layer); Step.Removed(s.layer, max(0, i)) } else { layers += s.layer; Step.Added(s.layer) }
        is Step.Removed -> if (back) { layers.add(s.at.coerceAtMost(layers.size), s.layer); Step.Added(s.layer) } else { layers.remove(s.layer); Step.Removed(s.layer, s.at) }
    }

    fun afterHistory() { if (picked !in layers) picked = layers.lastOrNull(); paintOverlay(); dirty = true; if (previewOn) refreshPreview() }

    fun dropPending() { pendUndo.clear(); pending = null; choices = emptyList(); textCut = null; magicCut = null; paintOverlay() }

    /** The layer just cut or painted owns its pixels: they come out of every other layer. Returns the undo steps. */
    fun claim(owner: EditLayer, x0: Int = 0, y0: Int = 0, x1: Int = n - 1, y1: Int = n - 1): List<Step> {
        val out = ArrayList<Step>()
        for (l in layers) {
            if (l === owner) continue
            var before: FloatArray? = null
            for (y in max(0, y0)..min(n - 1, y1)) for (x in max(0, x0)..min(n - 1, x1)) {
                val i = y * n + x
                val v = min(l.mask[i], 1f - owner.mask[i])
                if (v < l.mask[i] - 0.001f) { if (before == null) before = l.mask.copyOf(); l.mask[i] = v }
            }
            before?.let { out += Step.Mask(l, it); updateThumb(l) }
        }
        return out
    }

    /** The letter-likeness map the brush follows now: the Text only cut being checked, or the picked text layer. */
    fun guideFor(): FloatArray? {
        val p = pending
        return if (p != null) choices.firstOrNull { it.second === p }?.third else picked?.let { guides[it] }
    }

    fun keepPending(how: String) {
        val m = pending ?: return
        val g = guideFor()
        when (how) {
            "new" -> {
                val front = layers.maxOfOrNull { it.depth } ?: 8f
                val l = EditLayer("Cut ${layers.count { it.kind == "custom" } + 1}", "custom", min(24f, front + 2f), true, m.copyOf())
                layers += l; picked = l; updateThumb(l)
                if (g != null) guides[l] = g
                record(Step.Group(listOf<Step>(Step.Added(l)) + claim(l)))
            }
            else -> picked?.let { l ->
                if (how == "add" && g != null && guides[l] == null) guides[l] = g
                val before = l.mask.copyOf()
                for (i in l.mask.indices) l.mask[i] = if (how == "add") max(l.mask[i], m[i]) else min(l.mask[i], 1f - m[i])
                record(Step.Group(listOf<Step>(Step.Mask(l, before)) + (if (how == "add") claim(l) else emptyList())))
                updateThumb(l)
            }
        }
        Haptics.click()
        dropPending()
        if (previewOn) refreshPreview()
    }

    /** Works out a cut off the main thread and shows it for checking; [make] gives the ways to read it, best first. */
    fun offerCut(msg: String, make: () -> List<Triple<String, FloatArray?, FloatArray?>>) {
        busy = msg
        scope.launch {
            val opts = withContext(Dispatchers.Default) { make() }
                .mapNotNull { (k, m, g) -> if (m != null && m.count { it > 0.5f } > 30) Triple(k, m, g) else null }
            pendUndo.clear()
            choices = opts
            pending = opts.firstOrNull()?.second
            paintOverlay(); busy = null
            if (pending != null) Haptics.tick() else busy = null
        }
    }

    Backdrop(Color(0xFF14162E)) {
        Tilt.Sensor()
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            Header("3D layers", { nav.back() }) {
                Box(
                    Modifier.clip(RoundedCornerShape(22.dp)).background(if (dirty) C.Amber else C.Amber.copy(alpha = 0.35f))
                        .clickable(enabled = busy == null) {
                            Haptics.click()
                            val e = currentEdit()
                            scope.launch {
                                withContext(Dispatchers.IO) { CoverEdits.save(album.key, e) }
                                if (settings.tilt3d != "layers") AppState.update { it.copy(tilt3d = "layers") }
                                dirty = false
                                nav.back()
                            }
                        }.padding(horizontal = 18.dp, vertical = 10.dp),
                ) { Text("Save", style = body(14.sp, FontWeight.Bold, C.OnAccent)) }
            }

            // The cover: the picked layer (or the fresh cut) outlined, or the live 3D preview.
            var size by remember { mutableStateOf(IntSize.Zero) }
            var loop by remember { mutableStateOf<List<Offset>>(emptyList()) }
            var strokeBox by remember { mutableStateOf(intArrayOf(n, n, 0, 0)) }
            var strokeBefore by remember { mutableStateOf<FloatArray?>(null) }
            // Pinch zoom: two fingers zoom and move the cover; one finger keeps drawing.
            var zoom by remember { mutableStateOf(1f) }
            var pan by remember { mutableStateOf(Offset.Zero) }
            Box(
                Modifier.padding(horizontal = 20.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp))
                    .background(Color.Black).onSizeChanged { size = it }
                    .pointerInput(previewOn) {
                        if (previewOn) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            do {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                if (ev.changes.count { it.pressed } >= 2) {
                                    val z = zoom
                                    val nz = (z * ev.calculateZoom()).coerceIn(1f, 5f)
                                    val cen = ev.calculateCentroid(useCurrent = true)
                                    val w = size.width.toFloat(); val h = size.height.toFloat()
                                    val t = cen - (cen - pan) * (nz / z) + ev.calculatePan()
                                    zoom = nz; pan = Offset(t.x.coerceIn(w - w * nz, 0f), t.y.coerceIn(h - h * nz, 0f))
                                    ev.changes.forEach { it.consume() }
                                }
                            } while (ev.changes.any { it.pressed })
                        }
                    },
            ) {
                val c = cover
                if (previewOn && preview != null) {
                    Image(c!!.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    LayeredCover(preview!!, "back,subject,text")
                } else if (c != null) {
                    Box(Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y; transformOrigin = TransformOrigin(0f, 0f) }) {
                    Image(c.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    Canvas(
                        Modifier.fillMaxSize()
                            // Tap: pick the front-most layer under the finger.
                            .pointerInput(size, layers.size, pending == null, tool, tolerance) {
                                detectTapGestures { o ->
                                    if (busy != null || pending != null || size.width == 0) return@detectTapGestures
                                    val x = (o.x / size.width * n).toInt().coerceIn(0, n - 1); val y = (o.y / size.height * n).toInt().coerceIn(0, n - 1)
                                    if (tool == "magic") {
                                        val p = px ?: return@detectTapGestures
                                        val tl = tolerance
                                        offerCut("Selecting…") {
                                            val mc = CoverEdits.magic(p, x, y, tl)
                                            magicCut = mc
                                            listOf(Triple<String, FloatArray?, FloatArray?>("Selection", mc.mask, null))
                                        }
                                    } else layers.lastOrNull { it.mask[y * n + x] > 0.5f }?.let { pick(it) }
                                }
                            }
                            .pointerInput(tool, picked, brush, snapEdges, size, layers.size, pending == null, hardness, opacity, offsetDp, zoom) {
                                fun img(o: Offset) = Offset(o.x / size.width * n, o.y / size.height * n)
                                val off = if (tool == "add" || tool == "erase") Offset(0f, offsetDp.dp.toPx() / zoom) else Offset.Zero
                                detectDragGestures(
                                    onDragStart = { o ->
                                        if (busy != null || tool == "magic" || (pending != null && tool != "add" && tool != "erase")) return@detectDragGestures
                                        finger = o; touch = o - off
                                        if (tool == "lasso") loop = listOf(o)
                                        else (pending ?: picked?.mask)?.let { strokeBefore = it.copyOf(); strokeBox = intArrayOf(n, n, 0, 0) }
                                    },
                                    onDragCancel = {
                                        // A second finger came down: undo the half-made stroke, it was the start of a pinch.
                                        strokeBefore?.let { b -> (pending ?: picked?.mask)?.let { m -> b.copyInto(m) } }
                                        touch = null; finger = null; loop = emptyList(); strokeBefore = null; paintOverlay()
                                    },
                                    onDragEnd = {
                                        touch = null; finger = null
                                        val p = px
                                        if (tool == "lasso" && loop.size > 8 && p != null) {
                                            val pts = loop.map(::img); loop = emptyList()
                                            offerCut("Finding its edges…") {
                                                val text = CoverEdits.textSnap(p, pts)
                                                textCut = text; magicCut = null; textReach = 0f
                                                val obj = Triple<String, FloatArray?, FloatArray?>("Object", CoverEdits.snap(p, pts), null)
                                                val txt = Triple<String, FloatArray?, FloatArray?>("Text only", text?.mask, text?.like)
                                                val raw = Triple<String, FloatArray?, FloatArray?>("Exactly my loop", CoverEdits.rasterize(pts), null)
                                                // Words read inside the loop: text first; otherwise the object.
                                                if (text?.readWords == true) listOf(txt, obj, raw) else listOf(obj, txt, raw)
                                            }
                                        } else if (tool != "lasso" && pending != null) {
                                            // Fine-tuning the cut before it is kept.
                                            val pm = pending; val before = strokeBefore
                                            if (pm != null && before != null && p != null) {
                                                pendUndo.addLast(before); if (pendUndo.size > 12) pendUndo.removeFirst()
                                                val bx = strokeBox
                                                val guided = textAware && guideFor() != null
                                                scope.launch {
                                                    if (snapEdges && !guided) withContext(Dispatchers.Default) {
                                                        val refined = CoverLayers.refine(p, pm, n, n)
                                                        val pad = brush.toInt() + 6
                                                        for (y in max(0, bx[1] - pad)..min(n - 1, bx[3] + pad)) for (x in max(0, bx[0] - pad)..min(n - 1, bx[2] + pad)) pm[y * n + x] = refined[y * n + x]
                                                    }
                                                    paintOverlay()
                                                }
                                            }
                                            strokeBefore = null
                                        } else if (tool != "lasso") {
                                            val layer = picked; val before = strokeBefore
                                            if (layer != null && before != null && p != null) {
                                                val bx = strokeBox
                                                val adding = tool == "add"
                                                val pad = brush.toInt() + 6
                                                val guided = textAware && guideFor() != null
                                                scope.launch {
                                                    if (snapEdges && !guided) withContext(Dispatchers.Default) {
                                                        val refined = CoverLayers.refine(p, layer.mask, n, n)
                                                        for (y in max(0, bx[1] - pad)..min(n - 1, bx[3] + pad)) for (x in max(0, bx[0] - pad)..min(n - 1, bx[2] + pad)) layer.mask[y * n + x] = refined[y * n + x]
                                                    }
                                                    // Painting into a layer takes those pixels out of the others.
                                                    val taken = if (adding) claim(layer, bx[0] - pad, bx[1] - pad, bx[2] + pad, bx[3] + pad) else emptyList()
                                                    record(Step.Group(listOf<Step>(Step.Mask(layer, before)) + taken))
                                                    paintOverlay(); updateThumb(layer)
                                                    if (previewOn) refreshPreview()
                                                }
                                            }
                                            strokeBefore = null
                                        }
                                        loop = emptyList()
                                    },
                                ) { change, _ ->
                                    change.consume()
                                    if (busy != null || tool == "magic" || (pending != null && tool != "add" && tool != "erase")) return@detectDragGestures
                                    finger = change.position; touch = change.position - off
                                    if (tool == "lasso") { loop = loop + change.position; return@detectDragGestures }
                                    val mask = pending ?: picked?.mask ?: return@detectDragGestures
                                    // Text-aware: the stroke only reaches pixels coloured like the letters, with their own soft edge.
                                    val guide = if (textAware) guideFor() else null
                                    // Paint a soft round dab along the finger (in the cover's own pixels).
                                    val a = img(change.previousPosition - off); val b = img(change.position - off)
                                    val r = brush
                                    val steps = max(1, (sqrt((b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y)) / (r / 3)).toInt())
                                    var l = n; var t = n; var rr = 0; var bb = 0
                                    for (s in 0..steps) {
                                        val cx = a.x + (b.x - a.x) * s / steps; val cy = a.y + (b.y - a.y) * s / steps
                                        val x0 = max(0, (cx - r).toInt()); val x1 = min(n - 1, (cx + r).toInt()); val y0 = max(0, (cy - r).toInt()); val y1 = min(n - 1, (cy + r).toInt())
                                        for (y in y0..y1) for (x in x0..x1) {
                                            val d = sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy)) / r
                                            if (d >= 1f) continue
                                            // Solid out to the hardness, then a smooth fall-off; opacity caps how far one stroke goes.
                                            val u = if (d <= hardness) 1f else ((1f - d) / max(0.001f, 1f - hardness)).coerceIn(0f, 1f)
                                            val i = y * n + x
                                            val f = u * u * (3f - 2f * u) * opacity * (guide?.get(i) ?: 1f)
                                            mask[i] = if (tool == "add") max(mask[i], f) else min(mask[i], 1f - f)
                                        }
                                        l = min(l, x0); t = min(t, y0); rr = max(rr, x1); bb = max(bb, y1)
                                    }
                                    strokeBox = intArrayOf(min(strokeBox[0], l), min(strokeBox[1], t), max(strokeBox[2], rr), max(strokeBox[3], bb))
                                    paintOverlay(l, t, rr, bb)
                                }
                            },
                    ) {
                        @Suppress("UNUSED_EXPRESSION") tick
                        drawImage(overlay.asImageBitmap(), dstSize = IntSize(this.size.width.toInt(), this.size.height.toInt()))
                        if (loop.size > 1) {
                            val path = Path().apply { loop.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
                            drawPath(path, Color.White, style = Stroke(3.dp.toPx() / zoom, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
                            drawPath(path, C.Amber, style = Stroke(1.5.dp.toPx() / zoom))
                        }
                        // The brush, and a dot under the finger when the brush sits above it.
                        val tp = touch
                        if (tp != null && (tool == "add" || tool == "erase")) {
                            val rr = brush / n * this.size.width
                            drawCircle(Color.Black.copy(alpha = 0.5f), rr + 1.5.dp.toPx() / zoom, tp, style = Stroke(1.dp.toPx() / zoom))
                            drawCircle(Color.White, rr, tp, style = Stroke(1.5.dp.toPx() / zoom))
                            finger?.let { f -> if (f != tp) drawCircle(Color.White.copy(alpha = 0.7f), 4.dp.toPx() / zoom, f) }
                        }
                    }
                    }
                    if (zoom > 1.01f) Text(
                        "${"%.1f".format(zoom)}×  ·  Reset", style = body(12.sp, FontWeight.Bold, C.TextHi),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xCC0B0D1C))
                            .clickable { zoom = 1f; pan = Offset.Zero; Haptics.tick() }.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    // Loupe: a 3× view of where you are drawing, in the corner away from your finger.
                    val tp = touch
                    val img = sqImg
                    if (tp != null && img != null && size.width > 0) {
                        val cs = size
                        val lpPx = with(density) { 132.dp.toPx() }
                        val fp = finger ?: tp
                        val fs = fp * zoom + pan   // where the finger is on screen
                        val right = fs.x < lpPx * 1.5f && fs.y < lpPx * 1.5f
                        Canvas(
                            Modifier.align(if (right) Alignment.TopEnd else Alignment.TopStart).padding(10.dp).size(132.dp)
                                .clip(CircleShape).background(Color.Black).border(2.dp, Color.White, CircleShape),
                        ) {
                            @Suppress("UNUSED_EXPRESSION") tick
                            val side = this.size.width
                            val scale = n / cs.width.toFloat()
                            val w = (side * scale / (3f * zoom)).coerceIn(8f, n.toFloat())
                            val cx = tp.x * scale; val cy = tp.y * scale
                            val sx = (cx - w / 2).coerceIn(0f, n - w); val sy = (cy - w / 2).coerceIn(0f, n - w)
                            val so = IntOffset(sx.toInt(), sy.toInt()); val ss = IntSize(w.toInt(), w.toInt()); val ds = IntSize(side.toInt(), side.toInt())
                            drawImage(img, srcOffset = so, srcSize = ss, dstSize = ds)
                            drawImage(overlay.asImageBitmap(), srcOffset = so, srcSize = ss, dstSize = ds)
                            val k = side / w
                            fun map(o: Offset) = Offset((o.x * scale - sx) * k, (o.y * scale - sy) * k)
                            val c0 = map(tp)
                            if (tool == "add" || tool == "erase") {
                                drawCircle(Color.Black.copy(alpha = 0.5f), brush * k + 1.5.dp.toPx(), c0, style = Stroke(1.dp.toPx()))
                                drawCircle(Color.White, brush * k, c0, style = Stroke(1.5.dp.toPx()))
                            } else if (loop.size > 1) {
                                val path = Path().apply { loop.forEachIndexed { i, o -> val m = map(o); if (i == 0) moveTo(m.x, m.y) else lineTo(m.x, m.y) } }
                                drawPath(path, C.Amber, style = Stroke(2.dp.toPx()))
                            }
                            val arm = 6.dp.toPx()
                            drawLine(Color.White, c0 - Offset(arm, 0f), c0 + Offset(arm, 0f), 1.dp.toPx())
                            drawLine(Color.White, c0 - Offset(0f, arm), c0 + Offset(0f, arm), 1.dp.toPx())
                        }
                    }
                    // Which layer is being edited.
                    val label = if (pending != null) "New cut" else picked?.name
                    if (label != null && touch == null) Row(
                        Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xCC0B0D1C)).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(C.Amber))
                        Spacer(Modifier.width(6.dp))
                        Text(label, style = body(12.sp, FontWeight.Bold, C.TextHi))
                    }
                }
                busy?.let { msg ->
                    Column(Modifier.align(Alignment.Center).clip(RoundedCornerShape(16.dp)).background(Color(0xCC0B0D1C)).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!msg.startsWith("This")) CircularProgressIndicator(color = C.Amber, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(msg, style = body(13.sp, FontWeight.SemiBold))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            // Edit / 3D preview, undo / redo.
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Edit", !previewOn) { previewOn = false }
                Chip("Preview 3D", previewOn) { previewOn = true; refreshPreview() }
                Spacer(Modifier.weight(1f))
                RoundButton(I.Undo, "Undo", {
                    val pm = pending
                    if (pm != null && pendUndo.isNotEmpty()) { pendUndo.removeLast().copyInto(pm); paintOverlay() }
                    else undo.removeLastOrNull()?.let { redo.addLast(applyStep(it, true)); afterHistory() }
                }, 40.dp, tint = if (undo.isEmpty() && (pending == null || pendUndo.isEmpty())) C.TextLow else C.TextHi)
                RoundButton(I.Redo, "Redo", {
                    redo.removeLastOrNull()?.let { undo.addLast(applyStep(it, false)); afterHistory() }
                }, 40.dp, tint = if (redo.isEmpty()) C.TextLow else C.TextHi)
            }
            if (previewOn) Text("Tilt the phone to see the layers move.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(start = 20.dp, top = 6.dp))

            val brushSettings: @Composable () -> Unit = {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    ParamSlider("Size", brush.toDouble(), 4.0..60.0, 1.0, { "${it.roundToInt()}" }) { brush = it.toFloat() }
                    ParamSlider("Hardness", hardness * 100.0, 0.0..100.0, 5.0, { "${it.roundToInt()}%" }) { hardness = (it / 100).toFloat() }
                    ParamSlider("Opacity", opacity * 100.0, 10.0..100.0, 5.0, { "${it.roundToInt()}%" }) { opacity = (it / 100).toFloat() }
                    ParamSlider("Offset", offsetDp.toDouble(), 0.0..80.0, 5.0, { if (it < 1) "Off" else "${it.roundToInt()} above finger" }) { offsetDp = it.toFloat() }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Snap to edges", style = body(13.sp, color = C.TextMid), modifier = Modifier.weight(1f))
                        Chip(if (snapEdges) "On" else "Off", snapEdges) { snapEdges = !snapEdges }
                    }
                    if (guideFor() != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Only letter colours", style = body(13.sp, color = C.TextMid), modifier = Modifier.weight(1f))
                            Chip(if (textAware) "On" else "Off", textAware) { textAware = !textAware }
                        }
                        Text(
                            if (textAware) "Brush and Erase only touch pixels coloured like the letters, so strokes follow each letter's edge." else "Brush and Erase paint everything under the brush.",
                            style = body(11.sp, color = C.TextLow),
                        )
                    }
                }
            }
            if (!previewOn) {
                Spacer(Modifier.height(14.dp))
                val pend = pending
                if (pend != null) {
                    // Step 2 of a cut: check it, then say where it goes.
                    Column(
                        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0x1AFFFFFF))
                            .border(1.dp, C.Amber.copy(alpha = 0.4f), RoundedCornerShape(18.dp)).padding(14.dp),
                    ) {
                        Text("Your cut", style = display(15.sp, FontWeight.Medium))
                        Text("Check the outline on the cover. Fine-tune it with Brush and Erase, then choose where it goes.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
                        if (choices.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            choices.forEach { (label, m, _) -> Chip(label, pend === m) { pending = m; pendUndo.clear(); paintOverlay() } }
                        }
                        // Text only: the main colours in the loop, most used first; tap to count one as letters or not.
                        val tc = textCut
                        if (tc != null && pend === tc.mask && tc.colors.size > 1) {
                            Spacer(Modifier.height(12.dp))
                            Text("Letter colours", style = body(13.sp, FontWeight.Bold, C.TextHi))
                            Text("The main colours in your loop, most used first. Tap one to count it as letters, or leave it out.", style = body(11.sp, color = C.TextLow), modifier = Modifier.padding(bottom = 8.dp))
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                tc.colors.forEachIndexed { j, col ->
                                    val on = j in tc.sel
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                                        val ns = if (on) tc.sel - j else tc.sel + j
                                        val p = px
                                        if (ns.isEmpty() || p == null || busy != null) return@clickable
                                        Haptics.tick()
                                        busy = "Picking the letters…"
                                        scope.launch {
                                            val nc = withContext(Dispatchers.Default) { CoverEdits.recolor(p, tc, ns) }
                                            busy = null
                                            if (nc != null) {
                                                choices = choices.map { if (it.second === tc.mask) Triple(it.first, nc.mask, nc.like) else it }
                                                textCut = nc; pending = nc.mask; pendUndo.clear(); paintOverlay()
                                            }
                                        }
                                    }.padding(4.dp)) {
                                        val c = Color(col)
                                        Box(
                                            Modifier.size(38.dp).clip(CircleShape).background(c)
                                                .border(if (on) 3.dp else 1.dp, if (on) C.Amber else Color(0x55FFFFFF), CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) { if (on) Ico(I.Check, if (c.luminance() > 0.5f) Color.Black else Color.White, 18.dp) }
                                        Text("${(tc.shares[j] * 100).roundToInt()}%", style = mono(10.sp, color = if (on) C.AmberText else C.TextLow), modifier = Modifier.padding(top = 3.dp))
                                    }
                                }
                            }
                        }
                        if (tc != null && pend === tc.mask) {
                            Spacer(Modifier.height(4.dp))
                            ParamSlider("Reach", textReach.toDouble(), -30.0..80.0, 5.0, { v -> if (v == 0.0) "Normal" else if (v > 0) "+${v.roundToInt()} wider" else "${v.roundToInt()} tighter" }) { v ->
                                val p = px ?: return@ParamSlider
                                textReach = v.toFloat()
                                reachJob?.cancel()
                                // Recut after a short pause, so dragging the slider stays smooth.
                                reachJob = scope.launch {
                                    delay(180)
                                    val nc = withContext(Dispatchers.Default) { CoverEdits.recolor(p, tc, tc.sel, v.toFloat()) } ?: return@launch
                                    choices = choices.map { if (it.second === tc.mask) Triple(it.first, nc.mask, nc.like) else it }
                                    textCut = nc; pending = nc.mask; pendUndo.clear(); paintOverlay()
                                }
                            }
                            Text("Wider takes in more shades of the letter colours (edges, shading); tighter keeps only the purest.", style = body(11.sp, color = C.TextLow))
                        }
                        val mc = magicCut
                        if (mc != null && pend === mc.mask) {
                            Spacer(Modifier.height(4.dp))
                            ParamSlider("Reach", tolerance.toDouble(), -30.0..80.0, 5.0, { v -> if (v == 0.0) "Normal" else if (v > 0) "+${v.roundToInt()} wider" else "${v.roundToInt()} tighter" }) { v ->
                                val p = px ?: return@ParamSlider
                                tolerance = v.toFloat()
                                reachJob?.cancel()
                                reachJob = scope.launch {
                                    delay(180)
                                    val nc = withContext(Dispatchers.Default) { CoverEdits.remagic(p, mc, v.toFloat()) }
                                    choices = choices.map { if (it.second === mc.mask) Triple(it.first, nc.mask, null) else it }
                                    magicCut = nc; pending = nc.mask; pendUndo.clear(); paintOverlay()
                                }
                            }
                            Text("Wider takes in more around what you tapped; tighter keeps less.", style = body(11.sp, color = C.TextLow))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ToolButton(I.Brush, "Brush", tool == "add", Modifier.weight(1f)) { tool = if (tool == "add") "lasso" else "add" }
                            ToolButton(I.Eraser, "Erase", tool == "erase", Modifier.weight(1f)) { tool = if (tool == "erase") "lasso" else "erase" }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionPill("New layer", true, Modifier.weight(1f)) { keepPending("new") }
                            ActionPill("Cancel", false, Modifier.weight(1f)) { dropPending() }
                        }
                        picked?.let { l ->
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ActionPill("Add to ${l.name}", false, Modifier.weight(1f)) { keepPending("add") }
                                ActionPill("Remove from ${l.name}", false, Modifier.weight(1f)) { keepPending("remove") }
                            }
                        }
                    }
                    if (tool == "add" || tool == "erase") { Spacer(Modifier.height(8.dp)); brushSettings() }
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolButton(I.Lasso, "Lasso", tool == "lasso", Modifier.weight(1f)) { tool = "lasso" }
                        ToolButton(I.Wand, "Magic", tool == "magic", Modifier.weight(1f)) { tool = "magic" }
                        ToolButton(I.Brush, "Brush", tool == "add", Modifier.weight(1f)) { tool = "add" }
                        ToolButton(I.Eraser, "Erase", tool == "erase", Modifier.weight(1f)) { tool = "erase" }
                    }
                    Text(
                        when (tool) {
                            "lasso" -> "Draw a loop around something to cut it. Tap the picture to pick a layer. Pinch with two fingers to zoom."
                            "magic" -> "Tap a person or thing to select it whole; elsewhere it picks the patch of similar colour."
                            "add" -> "Paint over what belongs in ${picked?.name ?: "the picked layer"}."
                            else -> "Paint over what should not be in ${picked?.name ?: "the picked layer"}."
                        },
                        style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
                    )
                    if (tool == "magic") Column(Modifier.padding(horizontal = 20.dp)) {
                        ParamSlider("Reach", tolerance.toDouble(), -30.0..80.0, 5.0, { v -> if (v == 0.0) "Normal" else if (v > 0) "+${v.roundToInt()} wider" else "${v.roundToInt()} tighter" }) { tolerance = it.toFloat() }
                        Text("Wider takes in more around what you tap (softer edges of a person or thing, more shades of a colour); tighter keeps less.", style = body(11.sp, color = C.TextLow))
                    }
                    if (tool == "add" || tool == "erase") brushSettings()
                }
            }

            // The layers stack: front on top, the background last. Drag the handle to move a layer forward or back.
            Spacer(Modifier.height(18.dp))
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.Bottom) {
                Text("Layers", style = display(15.sp, FontWeight.Medium), modifier = Modifier.weight(1f))
                Text("Top is in front · drag ⋮⋮ to reorder", style = body(11.sp, color = C.TextLow))
            }
            Spacer(Modifier.height(8.dp))
            val rowH = 68.dp
            val rowPx = with(density) { (rowH + 8.dp).toPx() }
            var dragging by remember { mutableStateOf<EditLayer?>(null) }
            var dragDy by remember { mutableStateOf(0f) }
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in layers.asReversed().toList()) key(l) {
                    val on = l === picked
                    val lifted = l === dragging
                    @Suppress("UNUSED_EXPRESSION") tick
                    Row(
                        Modifier.fillMaxWidth().height(rowH).zIndex(if (lifted) 1f else 0f)
                            .graphicsLayer { translationY = if (lifted) dragDy else 0f; val s = if (lifted) 1.03f else 1f; scaleX = s; scaleY = s }
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (on) C.Amber.copy(alpha = 0.16f) else Color(0x1AFFFFFF))
                            .border(1.5.dp, if (on) C.Amber else Color.Transparent, RoundedCornerShape(16.dp))
                            .clickable { pick(l) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Handle.
                        Box(
                            Modifier.width(40.dp).fillMaxHeight().pointerInput(l) {
                                detectDragGestures(
                                    onDragStart = { dragging = l; dragDy = 0f; Haptics.tick() },
                                    onDragEnd = { dragging = null; dragDy = 0f; fixDepths(); if (previewOn) refreshPreview() },
                                    onDragCancel = { dragging = null; dragDy = 0f; fixDepths() },
                                ) { ch, amt ->
                                    ch.consume()
                                    dragDy += amt.y
                                    val i = layers.indexOf(l)
                                    // Down the list = further back = lower index.
                                    if (dragDy > rowPx / 2 && i > 0) { layers.removeAt(i); layers.add(i - 1, l); dragDy -= rowPx; Haptics.tick() }
                                    else if (dragDy < -rowPx / 2 && i in 0 until layers.lastIndex) { layers.removeAt(i); layers.add(i + 1, l); dragDy += rowPx; Haptics.tick() }
                                }
                            },
                            contentAlignment = Alignment.Center,
                        ) { Ico(I.Grip, C.TextMid, 20.dp) }
                        Thumb(thumbs[l], if (l.visible) 1f else 0.35f)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.name, style = body(14.sp, FontWeight.Bold, if (on) C.AmberText else C.TextHi), maxLines = 1)
                            val pos = layers.size - layers.indexOf(l)
                            Text(
                                (if (pos == 1) "Front" else "Layer $pos") + " · depth " + (if (l.depth > 0) "+" else "") + l.depth.roundToInt() + (if (!l.visible) " · hidden" else ""),
                                style = body(11.sp, color = C.TextLow), maxLines = 1,
                            )
                        }
                        RoundButton(if (l.visible) I.Eye else I.EyeOff, if (l.visible) "Hide in 3D" else "Show in 3D", {
                            l.visible = !l.visible; dirty = true; tick++; if (previewOn) refreshPreview()
                        }, 40.dp, tint = if (l.visible) C.TextHi else C.TextLow)
                        RoundButton(I.Trash, "Delete layer", {
                            val at = layers.indexOf(l); layers.remove(l); record(Step.Removed(l, at))
                            if (picked === l) picked = layers.lastOrNull()
                            paintOverlay(); Haptics.click(); if (previewOn) refreshPreview()
                        }, 40.dp, tint = C.TextMid)
                        Spacer(Modifier.width(4.dp))
                    }
                }
                // The background always stays at the back.
                Row(
                    Modifier.fillMaxWidth().height(rowH).clip(RoundedCornerShape(16.dp)).background(Color(0x0DFFFFFF)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(40.dp))
                    Thumb(cover?.let { remember(it) { Bitmap.createScaledBitmap(CoverLayers.square(it), 112, 112, true).asImageBitmap() } }, 1f)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Background", style = body(14.sp, FontWeight.Bold, C.TextHi))
                        Text("Always at the back · depth ${backDepth.roundToInt()}", style = body(11.sp, color = C.TextLow))
                    }
                }
            }
            if (layers.isEmpty() && busy == null) Text("No layers yet: draw a loop around something on the cover to cut it out.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(20.dp))

            // Depths.
            Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                picked?.let { l ->
                    key(l, tick) {
                        ParamSlider("${l.name} depth", l.depth.toDouble(), -10.0..24.0, 1.0, { v -> if (v > 0) "+${v.roundToInt()} front" else if (v < 0) "${v.roundToInt()} back" else "flat" }) {
                            l.depth = it.toFloat()
                            // Keep the stack in depth order.
                            val sorted = layers.sortedBy { x -> x.depth }
                            if (sorted != layers.toList()) { layers.clear(); layers.addAll(sorted) }
                            dirty = true; tick++; if (previewOn) refreshPreview()
                        }
                    }
                }
                ParamSlider("Background depth", backDepth.toDouble(), -12.0..0.0, 1.0, { v -> if (v < 0) "${v.roundToInt()} back" else "flat" }) {
                    backDepth = it.toFloat(); dirty = true; if (previewOn) refreshPreview()
                }
            }

            // This cover only.
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(23.dp)).background(Color(0x22FFFFFF)).clickable {
                    scope.launch {
                        withContext(Dispatchers.IO) { CoverEdits.reset(album.key) }
                        Haptics.click(); nav.back()
                    }
                }, contentAlignment = Alignment.Center) { Text("Reset to automatic", style = body(13.sp, FontWeight.Bold)) }
                Box(Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(23.dp)).background(if (off) C.Amber.copy(alpha = 0.3f) else Color(0x22FFFFFF)).clickable {
                    off = !off; dirty = true; Haptics.tick()
                }, contentAlignment = Alignment.Center) { Text(if (off) "3D off for this cover" else "Turn 3D off here", style = body(13.sp, FontWeight.Bold, if (off) C.AmberText else C.TextHi)) }
            }
            if (settings.tilt3d != "layers") Text("3D tilt is set to ${if (settings.tilt3d == "off") "Off" else "Whole cover"}; saving switches it to Layers.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(20.dp))
            // Room for the mini player.
            Spacer(Modifier.height(140.dp))
        }
    }
}

/** A layer's cut-out on a checkerboard, so you can see exactly what it holds. */
@Composable
private fun Thumb(img: ImageBitmap?, alpha: Float) {
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(10.dp))) {
        Canvas(Modifier.fillMaxSize()) {
            val cell = this.size.width / 6f
            for (y in 0 until 6) for (x in 0 until 6) drawRect(if ((x + y) % 2 == 0) Color(0xFF3A3D52) else Color(0xFF2A2C3E), Offset(x * cell, y * cell), Size(cell, cell))
        }
        if (img != null) Image(img, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha })
    }
}

@Composable
private fun ActionPill(label: String, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(if (primary) C.Amber else Color(0x22FFFFFF))
            .clickable { onClick() }.padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = body(13.sp, FontWeight.Bold, if (primary) C.OnAccent else C.TextHi), maxLines = 1) }
}

@Composable
private fun ToolButton(icon: String, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(if (on) C.Amber.copy(alpha = 0.2f) else Color(0x1AFFFFFF))
            .border(1.5.dp, if (on) C.Amber else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable { Haptics.tick(); onClick() }.padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Ico(icon, if (on) C.AmberText else C.TextHi, 22.dp)
        Spacer(Modifier.height(4.dp))
        Text(label, style = body(12.sp, FontWeight.Bold, if (on) C.AmberText else C.TextHi))
    }
}
