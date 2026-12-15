package com.hassasin.music

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Per-app volume (vivo "App-specific volume"): the phone's volume panel has one slider per app that plays music.
 * Takeover slides the other apps' sliders to 0, so only Hassasin is heard and it can play on the normal Media
 * channel at full loudness. Android has no way for an app to do that, so the Volume helper (an accessibility
 * service) moves the sliders in the panel. Each slider's level is remembered and put back when Takeover stops.
 */
object AppVolume {
    private const val PANEL = "com.vivo.systemuiplugin"
    private const val SETTING = "app_volume_adjust_individual"

    @Volatile internal var service: AppVolumeService? = null

    /** Sliders Takeover moved, label to the level it found (put back later). Kept on disk in case the app is closed. */
    val saved = MutableStateFlow<Map<String, Int>>(emptyMap())
    private var loaded = false

    data class Result(val ok: Boolean, val apps: List<String>, val why: String)

    /** 1 on, 0 off, -1 this phone has no per-app volume. */
    fun phoneSetting(ctx: Context): Int = runCatching { Settings.System.getInt(ctx.contentResolver, SETTING) }.getOrDefault(-1)

    fun helperOn(ctx: Context): Boolean =
        Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.any { it.startsWith(ctx.packageName + "/") && it.endsWith("AppVolumeService") } == true

    /** Everything is in place for Takeover to use per-app volume. */
    fun ready(ctx: Context) = phoneSetting(ctx) == 1 && helperOn(ctx)

    fun openHelperSettings(ctx: Context) {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun openSoundSettings(ctx: Context) {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /**
     * Names of the apps on the phone. The expanded panel also has sliders for Media, Alarm, Ringtone and Notification,
     * built the same way; only sliders named after an app are per-app sliders, so only those are ever moved.
     */
    fun appLabels(ctx: Context): Set<String> = runCatching {
        val pm = ctx.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .flatMap { listOf(it.loadLabel(pm).toString(), it.activityInfo.applicationInfo.loadLabel(pm).toString()) }
            .map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }.getOrDefault(emptySet())

    fun ownLabel(ctx: Context): String = runCatching { ctx.applicationInfo.loadLabel(ctx.packageManager).toString() }.getOrDefault("Hassasin Music")

    /** Per-app levels last seen in the panel (label to %), and when (uptime ms). */
    val levels = MutableStateFlow<Map<String, Int>>(emptyMap())
    val levelsAt = MutableStateFlow(0L)

    /** Reads every playing app's level (opens the panel for a moment). */
    fun read(ctx: Context, done: (Result) -> Unit = {}) = run(ctx, Job.Kind.READ, done)

    /** Sets one app's level (the panel moves in 10 % steps). A level set by hand is no longer put back by Takeover. */
    fun set(ctx: Context, label: String, pct: Int, done: (Result) -> Unit = {}) =
        run(ctx, Job.Kind.SET, done, mapOf(label to ((pct + 5) / 10 * 10).coerceIn(0, 100)))

    /** Slides every other app's slider to 0. [done] runs on the main thread. */
    fun silence(ctx: Context, done: (Result) -> Unit) = run(ctx, Job.Kind.SILENCE, done)

    /** Puts back every slider Takeover moved (those of apps still playing; the rest the next time they show). */
    fun restore(ctx: Context, done: (Result) -> Unit = {}) {
        load(ctx)
        if (saved.value.isEmpty()) { Handler(Looper.getMainLooper()).post { done(Result(true, emptyList(), "nothing to put back")) }; return }
        run(ctx, Job.Kind.RESTORE, done)
    }

    private fun run(ctx: Context, kind: Job.Kind, done: (Result) -> Unit, targets: Map<String, Int> = emptyMap()) {
        load(ctx)
        val s = service
        if (s == null) {
            // Android sometimes reconnects the helper for a moment (screen-share prompt, app updates): wait for it.
            if (helperOn(ctx) && waited < 16) { waited++; Handler(Looper.getMainLooper()).postDelayed({ run(ctx, kind, done, targets) }, 250); return }
            waited = 0
            Handler(Looper.getMainLooper()).post { done(Result(false, emptyList(), "the Volume helper is off")) }; return
        }
        waited = 0
        s.start(Job(kind, ownLabel(ctx), appLabels(ctx), done, targets))
        // Opens the panel without changing the volume (the helper then expands it to the per-app sliders).
        val am = ctx.getSystemService(AudioManager::class.java)
        runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI) }
    }

    private var waited = 0

    internal fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val raw = ctx.getSharedPreferences("app_volume", Context.MODE_PRIVATE).getString("saved", "").orEmpty()
        val apps = appLabels(ctx)
        saved.value = raw.lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to (it[1].toIntOrNull() ?: return@mapNotNull null) } }.toMap()
            .filterKeys { it in apps }
    }

    internal fun store(ctx: Context, m: Map<String, Int>) {
        saved.value = m
        ctx.getSharedPreferences("app_volume", Context.MODE_PRIVATE).edit().putString("saved", m.entries.joinToString("\n") { "${it.key}\t${it.value}" }).apply()
    }

    internal fun isPanel(pkg: String?) = pkg == PANEL

    internal class Job(val kind: Kind, val own: String, val apps: Set<String>, val done: (Result) -> Unit, val targets: Map<String, Int> = emptyMap()) {
        enum class Kind { SILENCE, RESTORE, READ, SET }
        val started = SystemClock.uptimeMillis()
        var expandedAt = 0L
        var finished = false
        var listed = false
    }
}

/** The Volume helper: moves the per-app sliders in the phone's volume panel, only when Takeover asks. */
class AppVolumeService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var job: AppVolume.Job? = null
    private var moving = false
    private val moved = mutableListOf<String>()
    private var failed = ""

    override fun onServiceConnected() {
        AppVolume.service = this
        AppVolume.load(this)
        log("helper on")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (AppVolume.service === this) AppVolume.service = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (AppVolume.service === this) AppVolume.service = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    internal fun start(j: AppVolume.Job) {
        main.post {
            job?.let { finish(false, "replaced by a newer request") }
            job = j; moving = false; moved.clear(); failed = ""
            // No panel, or nothing to move, within a few seconds: report what happened.
            main.postDelayed({ if (job === j && !j.finished) timeout(j) }, 7000)
            main.postDelayed({ if (job === j) drive() }, 400)
        }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        e ?: return
        if (!AppVolume.isPanel(e.packageName?.toString())) return
        if (job != null) { drive(); return }
        // The user opened the panel with the volume keys while sliders are still waiting to be put back.
        // Not on the helper's own panel (it closes a few seconds after a job), and at most once in 20 s.
        val t = SystemClock.uptimeMillis()
        if (AppVolume.saved.value.isNotEmpty() && t - lastEvLog > 2000) { lastEvLog = t; log("panel event ${e.eventType}: takeover ${Takeover.active}, waiting ${AppVolume.saved.value.keys}, own panel ${t <= ownPanelUntil}, last auto ${(t - lastAuto) / 1000} s ago") }
        if (!Takeover.active && AppVolume.saved.value.isNotEmpty() && t > ownPanelUntil && t - lastAuto > 20_000) {
            lastAuto = t
            main.postDelayed({ AppVolume.restore(this) { r -> log("put back on its own: ${r.apps} ${r.why}") } }, 1500)
        }
    }
    private var lastAuto = 0L
    private var lastEvLog = 0L
    private var ownPanelUntil = 0L

    private fun panelRoots(): List<AccessibilityNodeInfo> = runCatching { windows.mapNotNull { it.root }.filter { AppVolume.isPanel(it.packageName?.toString()) } }.getOrDefault(emptyList())

    private fun all(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo> = mutableListOf(), d: Int = 0): MutableList<AccessibilityNodeInfo> {
        out += n
        if (d < 30) for (i in 0 until n.childCount) n.getChild(i)?.let { all(it, out, d + 1) }
        return out
    }

    /** "80 percent,YouTube" → (80, "YouTube"). */
    private fun parse(n: AccessibilityNodeInfo): Pair<Int, String>? {
        if (n.className?.toString() != "android.widget.SeekBar") return null
        val d = n.contentDescription?.toString() ?: return null
        val label = d.substringAfter(',', "").trim().ifEmpty { return null }
        val pct = Regex("\\d+").find(d.substringBefore(','))?.value?.toIntOrNull() ?: n.rangeInfo?.current?.toInt() ?: return null
        return pct to label
    }

    private fun sliders(): List<Pair<AccessibilityNodeInfo, Pair<Int, String>>> =
        panelRoots().flatMap { all(it) }.mapNotNull { n -> parse(n)?.let { n to it } }

    private fun drive() {
        val j = job ?: return
        if (j.finished || moving) return
        val roots = panelRoots()
        if (roots.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        if (j.expandedAt == 0L) {
            val b = roots.firstNotNullOfOrNull { it.findAccessibilityNodeInfosByViewId("com.vivo.systemuiplugin:id/volume_expand_button")?.firstOrNull() }
            if (b != null) { j.expandedAt = now; log("expand ${b.performAction(AccessibilityNodeInfo.ACTION_CLICK)}") }
            else if (sliders().isNotEmpty()) j.expandedAt = now
            main.postDelayed({ drive() }, 700)
            return
        }
        if (now - j.expandedAt < 600) { main.postDelayed({ drive() }, 650 - (now - j.expandedAt)); return }
        // Only per-app sliders (named after an app), never Media, Alarm, Ringtone or Notification.
        val list = sliders().filter { it.second.second in j.apps }
        val saved = AppVolume.saved.value
        AppVolume.levels.value = list.associate { it.second.second to it.second.first }; AppVolume.levelsAt.value = SystemClock.uptimeMillis()
        if (!j.listed) { j.listed = true; log("${j.kind}: sliders ${list.joinToString { "${it.second.second} ${it.second.first}%" }}, saved $saved") }
        val todo = when (j.kind) {
            AppVolume.Job.Kind.SILENCE -> list.filter { (_, p) -> p.second != j.own && p.first > 0 && p.second !in moved }
            AppVolume.Job.Kind.RESTORE -> list.filter { (_, p) -> saved[p.second]?.let { it != p.first } == true && p.second !in moved }
            AppVolume.Job.Kind.SET -> list.filter { (_, p) -> j.targets[p.second]?.let { it != p.first } == true && p.second !in moved }
            AppVolume.Job.Kind.READ -> emptyList()
        }
        if (todo.isEmpty()) {
            if (j.kind == AppVolume.Job.Kind.READ || j.kind == AppVolume.Job.Kind.SET) {
                val missing = j.targets.keys.filter { k -> list.none { it.second.second == k } }
                finish(failed.isEmpty() && missing.isEmpty(), when {
                    failed.isNotEmpty() -> failed
                    missing.isNotEmpty() -> "${missing.joinToString()} is not playing"
                    list.isEmpty() -> "no app is playing"
                    else -> "done"
                })
            } else if (j.kind == AppVolume.Job.Kind.SILENCE) {
                val others = list.filter { it.second.second != j.own }
                finish(failed.isEmpty(), if (others.isEmpty()) "no other app is playing" else failed.ifEmpty { "done" })
            } else {
                // Sliders already back where they were count as put back.
                val back = list.filter { (_, p) -> saved[p.second] == p.first }.map { it.second.second }
                if (back.isNotEmpty()) AppVolume.store(this, saved - back.toSet())
                finish(failed.isEmpty(), failed.ifEmpty { if (AppVolume.saved.value.isEmpty()) "done" else "waiting for ${AppVolume.saved.value.keys.joinToString()} to play" })
            }
            return
        }
        val (node, p) = todo.first()
        val target = when (j.kind) { AppVolume.Job.Kind.SILENCE -> 0; AppVolume.Job.Kind.SET -> j.targets[p.second] ?: p.first; else -> saved[p.second] ?: 100 }
        if (j.kind == AppVolume.Job.Kind.SILENCE && p.second !in saved) AppVolume.store(this, saved + (p.second to p.first))
        move(node, p.second, p.first, target) { ok ->
            moved += p.second
            if (!ok) failed = "the ${p.second} slider did not move"
            if (ok && (j.kind == AppVolume.Job.Kind.RESTORE || j.kind == AppVolume.Job.Kind.SET) && p.second in AppVolume.saved.value) AppVolume.store(this, AppVolume.saved.value - p.second)
            drive()
        }
    }

    /** 10 % a step (the panel's own step), a moment apart; a drag if the steps do nothing. */
    private fun move(node: AccessibilityNodeInfo, label: String, from: Int, to: Int, done: (Boolean) -> Unit) {
        moving = true
        val owner = job
        val up = to > from
        val act = if (up) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        var last = from; var stuck = 0
        fun now(): Int? { node.refresh(); return parse(node)?.first }
        fun reached(v: Int) = if (up) v >= to else v <= to
        fun step(n: Int) {
            // The request ended (timed out or replaced): stop here, never move a slider for nobody.
            if (job !== owner) return
            lastStep = SystemClock.uptimeMillis()
            val v = now()
            if (v == null) { moving = false; log("$label slider gone at $last"); done(false); return }
            if (reached(v)) { moving = false; log("$label $from -> $v in $n steps"); done(true); return }
            if (v == last && n > 0) stuck++ else stuck = 0
            last = v
            if (stuck >= 3 || n > 14) { drag(node, up) { moving = false; val w = now() ?: last; log("$label drag -> $w"); done(w == to || reached(w)) }; return }
            node.performAction(act)
            main.postDelayed({ step(n + 1) }, 160)
        }
        step(0)
    }

    private var lastStep = 0L

    private fun drag(node: AccessibilityNodeInfo, up: Boolean, then: () -> Unit) {
        val r = Rect(); node.getBoundsInScreen(r)
        val vertical = r.height() > r.width()
        val path = Path().apply {
            moveTo(r.exactCenterX(), r.exactCenterY())
            if (vertical) lineTo(r.exactCenterX(), if (up) r.top - 40f else r.bottom + 40f)
            else lineTo(if (up) r.right + 40f else r.left - 40f, r.exactCenterY())
        }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 350)).build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { main.postDelayed(then, 200) }
            override fun onCancelled(d: GestureDescription?) { main.post(then) }
        }, null)
        if (!sent) main.post(then)
    }

    private fun timeout(j: AppVolume.Job) {
        if (job !== j) return
        // Still sliding (several apps take a while): give it more time.
        if (moving && SystemClock.uptimeMillis() - lastStep < 1500 && SystemClock.uptimeMillis() - j.started < 30_000) { main.postDelayed({ timeout(j) }, 2000); return }
        val why = when {
            panelRoots().isEmpty() && j.expandedAt == 0L -> "the volume panel did not open"
            j.expandedAt == 0L -> "the panel has no per-app sliders (turn on App-specific volume)"
            moving -> "a slider was still moving"
            else -> failed.ifEmpty { "no per-app sliders showed" }
        }
        finish(false, why)
    }

    private fun finish(ok: Boolean, why: String) {
        val j = job ?: return
        if (j.finished) return
        j.finished = true
        job = null; moving = false
        ownPanelUntil = SystemClock.uptimeMillis() + 6000
        val apps = moved.toList()
        log("${j.kind} ok=$ok apps=$apps ($why)")
        main.post { j.done(AppVolume.Result(ok, apps, why)) }
    }

    private fun log(m: String) {
        runCatching { val f = java.io.File(getExternalFilesDir(null), "takeover.log"); if (f.length() > 200_000) f.delete(); f.appendText("${System.currentTimeMillis() % 100000000} helper: $m\n") }
    }
}
