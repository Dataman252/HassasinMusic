package com.hassasin.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

/** Each deck has its own colour everywhere: the accent for A, teal for B. */
internal fun deckColor(d: Int) = if (d == 0) C.Amber else C.Teal
internal fun deckText(d: Int) = if (d == 0) C.AmberText else Color(0xFF9BEAF0)
internal fun mmss(s: Double): String { val v = s.coerceAtLeast(0.0).toInt(); return "%d:%02d".format(v / 60, v % 60) }

@Composable
fun DjScreen(nav: Nav) {
    var tab by rememberSaveable { mutableIntStateOf(if (!Dj.active) (if (Dj.carry != null) 1 else 0) else if (Dj.auto) 1 else 2) }
    var picking by remember { mutableIntStateOf(-1) }; var forPad by remember { mutableStateOf<((Track) -> Unit)?>(null) }
    val frame = remember { mutableLongStateOf(0L) }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Dj.init(ctx); while (true) withFrameNanos { frame.longValue = it } }
    LaunchedEffect(Dj.error) { if (Dj.error.isNotEmpty()) { delay(5000); Dj.error = "" } }
    DisposableEffect(Unit) { Dj.watched = true; onDispose { Dj.watched = false; Dj.carry = null } }
    val desk = tab == 2
    val under = remember { mutableIntStateOf(0) } // where the page starts, below the tabs
    // The desk is held sideways, also when the phone is set not to turn; everything else stays upright.
    val act = ctx as? android.app.Activity
    DisposableEffect(desk) {
        val bars = act?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView) }; val all = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        if (desk) { act?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; bars?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; bars?.hide(all) }
        onDispose { if (desk) { act?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; bars?.show(all) } }
    }
    BackHandler(desk) { tab = 1 }
    Backdrop(Color(0xFF14233F), C.Teal) {
        if (desk) Desk(frame, { tab = 1 }) { picking = it }
        else Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(I.Back, "Back", { nav.back() }, 40.dp)
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) { Segmented(listOf("Auto", "My songs", "Decks"), tab) { if (it == 0) openNaux(ctx, under.intValue) else Naux.close(ctx); tab = it } }
                Spacer(Modifier.width(12.dp))
                RoundButton(I.Settings, "DJ settings", { nav.go(Route.SettingsPage("dj")) }, 40.dp)
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).onGloballyPositioned { under.intValue = it.positionInWindow().y.toInt() })
            if (tab == 0) NauxPane(Modifier.weight(1f).fillMaxWidth(), under)
            else {
                Lanes(frame) { picking = it }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.weight(1f)) { AutoTab(frame) }
                Fader(frame)
            }
        }
        AnimatedVisibility(Dj.error.isNotEmpty(), Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 60.dp, start = 20.dp, end = 20.dp), enter = fadeIn(), exit = fadeOut()) {
            Text(Dj.error, style = body(13.sp, FontWeight.Medium), modifier = Modifier.glass(RoundedCornerShape(16.dp)).clickable { Dj.error = "" }.padding(14.dp))
        }
        StudioScreen(frame)
        BeatShop(frame)
        PadEditor(frame) { f -> forPad = f; picking = 0 }
        Picker(picking, forPad) { picking = -1; forPad = null }
    }
}

// ---- the two lanes: both songs run past one needle ----

@Composable
private fun Lanes(frame: State<Long>, pick: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().recessed(RoundedCornerShape(18.dp)).padding(vertical = 4.dp)) {
        SongLine(0, frame) { pick(0) }
        Box {
            Column { Lane(0, frame); Spacer(Modifier.height(2.dp)); Lane(1, frame) }
            Needle(frame, 146.dp)
        }
        SongLine(1, frame) { pick(1) }
    }
}

@Composable
internal fun Needle(frame: State<Long>, height: Dp) {
    // The needle both songs run past; it lights green while their beats fall together.
    Canvas(Modifier.fillMaxWidth().height(height)) {
        frame.value
        val e = Dj.engine; val a = e.decks[0]; val b = e.decks[1]
        val near = if (a.playing && b.playing && a.info?.sure == true && b.info?.sure == true) { val k = if (b.rate / a.rate < .71) .5 else if (b.rate / a.rate > 1.41) 2.0 else 1.0; val x = a.beat * k - b.beat; abs(x - Math.rint(x)) < 0.06 } else false
        val c = if (near) C.Ok else Color.White; val x = size.width / 2
        drawLine(c.copy(alpha = 0.18f), Offset(x, 0f), Offset(x, size.height), 9.dp.toPx())
        drawLine(c, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun SongLine(d: Int, frame: State<Long>, pick: () -> Unit) {
    val t = Dj.tracks[d]; val deck = Dj.engine.decks[d]
    val time by remember(d) { derivedStateOf { frame.value; val i = deck.info; if (i == null) "" else "-" + mmss((i.durSec - deck.sec) / deck.speed.coerceAtLeast(0.2)) } }
    val bpm by remember(d) { derivedStateOf { frame.value; val i = deck.info; if (i == null) "" else if (!i.sure) "no beat" else "%.1f".format(i.bpm * deck.tempo) } }
    val info by remember(d) { derivedStateOf { frame.value; deck.info } }
    Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = pick).padding(horizontal = 12.dp).semantics { contentDescription = "Deck ${"AB"[d]}: choose a song" }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(22.dp).background(deckColor(d), RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) { Text("AB"[d].toString(), style = mono(12.sp, FontWeight.Bold, Color(0xFF07080D))) }
        Spacer(Modifier.width(10.dp))
        val f = Dj.loading[d]
        Column(Modifier.weight(1f)) {
            Text(t?.title ?: "Choose a song", style = body(13.sp, FontWeight.Bold, if (t == null) C.TextMid else C.TextHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (t != null) (if (f >= 0f && info == null) "Reading the beat… ${(f * 100).toInt()}%" else t.artist.ifBlank { t.album }).takeIf { it.isNotBlank() }?.let { Text(it, style = body(11.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        info?.takeIf { t != null }?.let { i ->
            Text(bpm, style = mono(13.sp, FontWeight.Bold, deckText(d)))
            Text(" ${i.camelot}", style = mono(11.sp, color = C.TextMid))
            Text(time, style = mono(12.sp, color = C.TextHi), textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
        }
    }
}

/** 7 seconds of the song around the needle. A finger holds the record: drag to scratch or to find a place. */
@Composable
internal fun Lane(d: Int, frame: State<Long>, height: Dp = 72.dp) {
    val deck = Dj.engine.decks[d]; val col = deckColor(d); val span = 7.0
    val soft = remember { android.graphics.Paint().apply { isAntiAlias = false } }
    val lines = remember { Array(3) { FloatArray(4 * 1200) } }
    Canvas(
        Modifier.fillMaxWidth().height(height)
            .pointerInput(d) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!deck.loaded) return@awaitEachGesture
                    val perPx = span * deck.speed.coerceIn(0.5, 2.0) / size.width
                    deck.holdAt = deck.sec; deck.held = true; Dj.touched()
                    val end = deck.info?.durSec?.toDouble() ?: 0.0
                    horizontalDrag(down.id) { c -> deck.holdAt = (deck.holdAt - c.positionChange().x * perPx).coerceIn(0.0, end); c.consume() }
                    deck.held = false; Dj.moved()
                }
            }
            .semantics { contentDescription = "Deck ${"AB"[d]} waveform" },
    ) {
        frame.value
        val i = deck.info ?: return@Canvas
        val now = deck.sec - (if (deck.playing && !deck.held && !Dj.paused) Dj.lag * deck.speed else 0.0)
        // Both lanes show beats at the size they are heard, so matched songs line up.
        val v = deck.speed.takeIf { it > 0.5 && it < 2.0 && !deck.held } ?: deck.tempo
        val w = size.width; val h = size.height; val sec = span * v; val t0 = now - sec / 2; val perSec = w / sec
        if (deck.loopOn) { val a = ((deck.loopIn - t0) * perSec).toFloat(); val b = ((deck.loopOut - t0) * perSec).toFloat(); drawRect(col.copy(alpha = 0.22f), Offset(a, 0f), Size(b - a, h)) }
        if (i.beats.size > 8) {
            var k = Math.floor(i.beatAt(t0)).toInt()
            while (true) {
                val s = i.secAt(k.toDouble()); if (s > t0 + sec) break
                val x = ((s - t0) * perSec).toFloat(); val bar = i.isBar(k)
                if (s >= 0 && s <= i.durSec) drawLine(if (bar) col.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.16f), Offset(x, 0f), Offset(x, h), if (i.isPhrase(k)) 5f else if (bar) 2.5f else 1.5f)
                k++
            }
        }
        val step = 3f; val n = (w / step).toInt().coerceAtMost(1199); val m = h / 2
        val wave = i.wave; val cols = wave.size / 3
        for (c in 0..n) {
            val x = c * step; val a = ((t0 + x / perSec) * DjInfo.WAVE_RATE).toInt(); val z = ((t0 + (x + step) / perSec) * DjInfo.WAVE_RATE).toInt().coerceAtLeast(a + 1)
            for (b in 0..2) {
                var p = 0; for (q in a until z) if (q in 0 until cols) p = maxOf(p, wave[q * 3 + b].toInt() and 255)
                val e = p / 255f; val y = e * e * m * (if (b == 0) 0.96f else if (b == 1) 0.66f else 0.36f)
                val o = c * 4; lines[b][o] = x; lines[b][o + 1] = m - y; lines[b][o + 2] = x; lines[b][o + 3] = m + y
            }
        }
        drawIntoCanvas { cv ->
            soft.strokeWidth = step
            for (b in 0..2) { soft.color = (when (b) { 0 -> lerpColor(col, Color.Black, 0.45f); 1 -> col; else -> lerpColor(col, Color.White, 0.75f) }).toArgb(); cv.nativeCanvas.drawLines(lines[b], 0, (n + 1) * 4, soft) }
        }
        fun mark(s: Double, c: Color) { val x = ((s - t0) * perSec).toFloat(); if (x > -9 && x < w + 9) { drawLine(c, Offset(x, 0f), Offset(x, h), 3f); drawRoundRect(c, Offset(x - 5.dp.toPx(), 0f), Size(10.dp.toPx(), 9.dp.toPx()), CornerRadius(6f)) } }
        Dj.cues[d].forEach { it?.let { s -> mark(s, C.TextHi) } }
        if (d == Dj.current()) for (s in Dj.spots) { val x = ((s.sec - t0) * perSec).toFloat(); if (x > -9 && x < w + 9) { drawLine(C.Violet.copy(alpha = 0.45f), Offset(x, 0f), Offset(x, h), 3f); drawCircle(C.Violet, 4.dp.toPx(), Offset(x, h - 5.dp.toPx())) } }
        Dj.plan?.let { p -> val from = if (Dj.engine.progress >= 0) Dj.engine.from else Dj.current(); mark(if (d == from) p.startA else p.into, C.Violet) }
    }
}

// ---- crossfader ----

@Composable
internal fun Fader(frame: State<Long>, modifier: Modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 6.dp)) {
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(52.dp)
                .pointerInput(Unit) {
                    val pad = 30.dp.toPx()
                    fun at(x: Float) = ((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f)
                    awaitEachGesture { val c = awaitFirstDown(); Dj.cross(at(c.position.x)); horizontalDrag(c.id) { Dj.cross(at(it.position.x)); it.consume() } }
                }
                .semantics { contentDescription = "Crossfader" },
        ) {
            frame.value
            val e = Dj.engine; val p = e.progress
            val x = if (p >= 0) (if (e.from == 0) p else 1 - p) else e.cross
            val pad = 30.dp.toPx(); val m = size.height / 2; val w = size.width - 2 * pad
            for (k in 0..10) { val q = pad + w * k / 10; val l = if (k % 5 == 0) 15.dp.toPx() else 9.dp.toPx(); drawLine(Color.White.copy(alpha = if (k == 5) 0.35f else 0.14f), Offset(q, m - l), Offset(q, m + l), 2f) }
            drawRoundRect(Brush.verticalGradient(listOf(Color.Black, Color(0xFF1C1E2A)), m - 5.dp.toPx(), m + 5.dp.toPx()), Offset(pad, m - 4.dp.toPx()), Size(w, 8.dp.toPx()), CornerRadius(20f))
            drawRoundRect(Brush.horizontalGradient(listOf(C.Amber, C.Teal), pad, pad + w), Offset(pad, m - 1.5.dp.toPx()), Size(w, 3.dp.toPx()), CornerRadius(20f), alpha = 0.75f)
            val cx = pad + w * x; val kw = 34.dp.toPx(); val kh = 44.dp.toPx()
            drawRoundRect(Color.Black.copy(alpha = 0.5f), Offset(cx - kw / 2, m - kh / 2 + 5.dp.toPx()), Size(kw, kh), CornerRadius(16f))
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF6A6E7E), Color(0xFFE9EBF3), Color(0xFF8E92A3), Color(0xFF4A4D5C)), cx - kw / 2, cx + kw / 2), Offset(cx - kw / 2, m - kh / 2), Size(kw, kh), CornerRadius(16f))
            for (g in -2..2) if (g != 0) drawLine(Color.Black.copy(alpha = 0.28f), Offset(cx + g * 5.dp.toPx(), m - kh * 0.3f), Offset(cx + g * 5.dp.toPx(), m + kh * 0.3f), 3f)
            drawLine(lerpColor(C.Amber, C.Teal, x), Offset(cx, m - kh * 0.38f), Offset(cx, m + kh * 0.38f), 5f, StrokeCap.Round)
        }
    }
}

// ---- Auto ----

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth().raised(RoundedCornerShape(20.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

@Composable
private fun BigButton(text: String, icon: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Row(modifier.height(52.dp).shadow(16.dp, shape, ambientColor = C.Amber, spotColor = C.Amber).background(Brush.verticalGradient(listOf(C.AmberLight, C.Amber, C.AmberDeep)), shape).border(1.dp, Color.White.copy(alpha = 0.28f), shape).clip(shape).clickable(onClick = onClick).padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Ico(icon, C.OnAccent, 20.dp, filled = icon == I.Play || icon == I.Pause); Spacer(Modifier.width(10.dp)) }
        Text(text, style = body(15.sp, FontWeight.Bold, C.OnAccent))
    }
}

@Composable
private fun AutoTab(frame: State<Long>) {
    val s by AppState.settings.collectAsState()
    val lib by AppState.library.collectAsState()
    val stats by AppState.stats.collectAsState()
    val queue = Playback.state.collectAsState().value.queue.filter { !Takeover.isTakeover(it) }
    val lists = remember(lib) { Playlists.list() }
    var from by rememberSaveable { mutableStateOf("") }
    val sources = buildList {
        if (queue.size > 1) add(Triple("queue", "Your queue", queue.size))
        add(Triple("all", "All songs", lib.tracks.size))
        lib.tracks.count { (stats[it.id]?.rating ?: 0) >= 5 }.let { if (it > 1) add(Triple("loved", "Loved", it)) }
        lists.filter { it.paths.size > 1 }.forEach { add(Triple("p${it.id}", it.name, it.paths.size)) }
    }
    val pick = sources.firstOrNull { it.first == from } ?: sources.first()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!Dj.auto) {
            item {
                Card {
                    Text("Automix", style = display(20.sp))
                    Text("Picks songs that fit by tempo, key and energy, and mixes them on the beat. You don't have to touch anything.", style = body(13.sp, color = C.TextMid))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(sources, key = { it.first }) { src -> Chip("${src.second} · ${src.third}", src.first == pick.first) { from = src.first } } }
                    ArcPicker(s)
                    ReadSoFar()
                    BigButton("Start Automix", I.Play, Modifier.fillMaxWidth()) {
                        val songs = when { pick.first == "queue" -> queue; pick.first == "all" -> lib.tracks; pick.first == "loved" -> lib.tracks.filter { (stats[it.id]?.rating ?: 0) >= 5 }; else -> lists.firstOrNull { "p${it.id}" == pick.first }?.let { Playlists.tracks(it) }.orEmpty() }
                        Dj.startAuto(songs, pick.second, shuffled = pick.first != "queue" && s.djSmart)
                    }
                }
            }
            // Two songs on by hand: the same advice as in Automix.
            if (Dj.tracks.any { it != null }) { item { GoesWell() }; if (Dj.tracks.all { it != null }) item { Moments(frame) }; item { RemixCard(frame) }; item { PeakCard(frame) }; item { PadCard(frame) } }
        } else {
            item { NowMixing(frame) }
            item { GoesWell() }
            item { Moments(frame) }
            item { RemixCard(frame) }
            item { PeakCard(frame) }
            item { PadCard(frame) }
            if (s.djArc > 0) item { Card { ArcLine(frame, s.djArc) } }
            item { Column(Modifier.padding(start = 4.dp, top = 4.dp)) { Text("Coming up from ${Dj.source}", style = eyebrow()); if (Dj.steps.isNotEmpty()) Text("Best match first. % = how well it follows the song before it", style = body(12.sp, color = C.TextMid)) } }
            items(Dj.upcoming.take(30), key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).clickable { Dj.next(t) }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ArtBox(albumOf(t), 40.dp, 10.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.title, style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val word = Dj.steps[t.id]?.word
                        if (word != null) Text("goes on from “$word”", style = body(11.sp, FontWeight.Bold, C.Violet), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        else Text(t.artist, style = body(11.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Tags(t)
                    Dj.steps[t.id]?.let { Text("${it.match}%", style = mono(12.sp, FontWeight.Bold, C.Teal), modifier = Modifier.width(38.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End) }
                    PlainIconButton(I.Close, "Leave out ${t.title}", { Dj.remove(t) }, C.TextLow, 44.dp, 16.dp)
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

/** Held down, another song joins on the beat; let go, it leaves again. */
@Composable
private fun PeakCard(frame: State<Long>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current; LaunchedEffect(Unit) { DjStems.look(ctx) }
    if (!DjStems.able) return
    val p = Dj.peak?.takeIf { it.host == Dj.tracks[Dj.current()]?.id }; var list by remember { mutableStateOf(false) }
    Card {
        Text("Fill", style = display(18.sp))
        if (!DjStems.ready) {
            val n = DjStems.coming
            Text(DjStems.problem.ifEmpty { "Hold a button and the best bit of another song joins in on the beat: its strongest line, a two-bar loop of its music, or on Auto whichever is missing. Your song plays on untouched. To cut a voice out cleanly the app needs a model once (40 MB). It works on your phone, without the internet." }, style = body(12.sp, color = C.TextMid))
            Pad(if (n != null) "Getting it… ${(n * 100).toInt()}%" else "Get it (40 MB)", n != null, 0, Modifier.fillMaxWidth()) { DjStems.fetch(ctx) }
            return@Card
        }
        if (p == null) { Text(Dj.peakNote.ifEmpty { "Looking for a song that fits…" }, style = body(12.sp, color = C.TextMid)); return@Card }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ArtBox(albumOf(p.track), 48.dp, 12.dp); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.track.title, style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p.words.isNotEmpty()) Text("“${p.words}”", style = body(12.sp, FontWeight.Medium, C.Violet), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.why.ifEmpty { "On this beat" } + (if (p.shift != 0) ", key moved ${if (p.shift > 0) "up" else "down"} ${abs(p.shift)}" else ", keys fit"), style = body(11.sp, color = C.TextMid), maxLines = 1)
            }
            Chip("Other", false) { list = true }
        }
        PeakKeys(frame, Modifier.fillMaxWidth().height(76.dp))
        if (list) FillList(p.track.id) { list = false }
        Text(if (Dj.peakNote.isNotEmpty()) Dj.peakNote else if (Dj.peakReady) "Hold a button, or tap it to hear the clip once. Slide to another one while you hold." else "Cutting the clips…", style = body(12.sp, color = C.TextMid))
    }
}

/** The songs Fill can take its line and its loop from. The one in use is lit. */
@Composable
internal fun FillList(now: Long, close: () -> Unit) {
    val here = Dj.current(); val list by produceState<List<Track>?>(null, Dj.tracks[here]?.id, Dj.known.size / 8) { value = Dj.fillSongs() }; var q by remember { mutableStateOf("") }
    androidx.compose.ui.window.Dialog(close, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        val s = RoundedCornerShape(22.dp)
        Column(Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.86f).raised(s).border(1.dp, C.Violet.copy(alpha = 0.35f), s).clip(s).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).padding(start = 4.dp)) { Text("Fill from", style = display(18.sp)); Text("Songs on this beat and in a key that goes with it, best first", style = body(12.sp, color = C.TextMid), maxLines = 2) }; PlainIconButton(I.Close, "Close", close) }
            Row(Modifier.fillMaxWidth().height(46.dp).recessed().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) { Ico(I.Search, C.TextMid, 18.dp); Spacer(Modifier.width(10.dp)); Box(Modifier.weight(1f)) { if (q.isEmpty()) Text("Search", style = body(14.sp, color = C.TextMid)); BasicTextField(q, { q = it }, singleLine = true, textStyle = body(14.sp), cursorBrush = SolidColor(C.Amber), modifier = Modifier.fillMaxWidth()) } }
            val l = list; val w = q.trim().lowercase(); val got = l?.filter { w.isEmpty() || "${it.title} ${it.artist} ${it.album}".lowercase().contains(w) }
            if (got.isNullOrEmpty()) Text(if (l == null) "Looking…" else if (l.isEmpty()) "No song read so far goes over this one" else "None of the songs that fit is called that", style = body(13.sp, color = C.TextMid), modifier = Modifier.padding(8.dp))
            else LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) { items(got, key = { it.id }) { t ->
                val on = t.id == now; val r = RoundedCornerShape(12.dp)
                Row(Modifier.fillMaxWidth().height(56.dp).then(if (on) Modifier.raised(r, 4.dp).border(1.5.dp, C.Violet, r) else Modifier).clip(r).clickable { Dj.fillWith(t); close() }.padding(horizontal = 8.dp).semantics { contentDescription = "Fill from ${t.title}${if (on) ", in use" else ""}" }, verticalAlignment = Alignment.CenterVertically) {
                    ArtBox(albumOf(t), 42.dp, 10.dp); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(t.title, style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(t.artist, style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Tags(t); Text("${Dj.match(here, t) ?: 0}%", style = mono(13.sp, FontWeight.Bold, C.Violet), textAlign = TextAlign.End, modifier = Modifier.width(44.dp))
                } } }
        }
    }
}

/** The song that plays, in another genre. */
@Composable
private fun RemixCard(frame: State<Long>) {
    if (!DjStems.able) return
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Remix", style = display(18.sp), modifier = Modifier.weight(1f)); if (Dj.remix.isNotEmpty()) Chip("Original", false) { Dj.remixAs("") } }
        Text(remixLine(frame), style = body(12.sp, FontWeight.Medium, if (Dj.remix.isNotEmpty()) C.TextHi else C.TextMid), maxLines = 2)
        var more by remember { mutableStateOf(false) }
        Box(if (more) Modifier else Modifier.height(159.dp).clip(RoundedCornerShape(10.dp))) { RemixKeys(frame, 3, Modifier.fillMaxWidth(), 48.dp) }
        if (Dj.remix.isNotEmpty()) Masters(Modifier.fillMaxWidth(), 44.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip(if (more) "Fewer genres" else "All genres", more) { more = !more }; Chip("Open the studio", false) { Dj.work() } }
    }
}

/** The first eight pads, to play while Automix goes on. */
@Composable
private fun PadCard(frame: State<Long>) { if (DjStems.able && DjStems.ready) Card { Text("Pads", style = display(18.sp)); PadBoard(0, frame, Modifier.fillMaxWidth().height(216.dp)) } }

/** Three buttons to hold: Auto puts in whatever this song does not have right now, Music the other song's music, Vocals its voice. A finger may slide from one to the next. */
@Composable
internal fun PeakKeys(frame: State<Long>, modifier: Modifier, small: Boolean = false) {
    val now by remember { derivedStateOf { frame.value; Dj.engine.peak } }; val can = Dj.peak != null && Dj.peakReady && Dj.peak?.host == Dj.tracks[Dj.current()]?.id
    val ways = listOf(0, 2, 1); var down by remember { mutableStateOf(-1) }; var last by remember { mutableStateOf(0) }; DisposableEffect(Unit) { onDispose { if (down >= 0) Dj.peakUp() } }
    Row(
        modifier.alpha(if (can) 1f else 0.45f).pointerInput(Unit) {
            awaitEachGesture {
                fun at(x: Float) = ways[(x / size.width * 3).toInt().coerceIn(0, 2)]
                val d = awaitFirstDown(); d.consume(); down = at(d.position.x); last = down; Dj.peakDown(down); val t = d.uptimeMillis; var end = t; var slid = false; var let = false
                // A finger that wanders keeps holding: the page must not scroll away under it.
                try {
                    while (true) {
                        val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; end = e.changes.maxOf { it.uptimeMillis }; val p = e.changes.firstOrNull { it.id == d.id && it.pressed }; if (p == null) { let = true; break }
                        val w = at(p.position.x); if (w != down) { down = w; last = w; slid = true; Dj.peakTurn(w) }
                    }
                } finally { down = -1; Dj.peakUp(let && !slid && end - t <= 300) }
            }
        }, horizontalArrangement = Arrangement.spacedBy(if (small) 6.dp else 10.dp),
    ) {
        for (w in ways) {
            val on = now != 0 && last == w; val shape = RoundedCornerShape(16.dp); val ink = Color(0xFF07080D)
            val top = when (w) { 0 -> "Auto"; 1 -> "Vocals"; else -> "Music" }
            val under = when (w) { 0 -> if (on) (if (now == 1) "Their line" else "Their loop") else "Fills the gaps"; 1 -> if (down == 1 && now != 1) "On the beat…" else "Their best line"; else -> "Two-bar loop" }
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .then(if (on) Modifier.shadow(18.dp, shape, ambientColor = C.Violet, spotColor = C.Violet).background(Brush.verticalGradient(listOf(lerpColor(C.Violet, Color.White, 0.2f), lerpColor(C.Violet, Color.Black, 0.35f))), shape).border(1.dp, Color.White.copy(alpha = 0.35f), shape) else if (down == w) Modifier.recessed(shape).border(1.5.dp, C.Violet, shape) else Modifier.raised(shape, 6.dp).border(1.5.dp, C.Violet.copy(alpha = 0.7f), shape))
                    .clip(shape).semantics { contentDescription = "Hold for Fill: $top. $under" },
                contentAlignment = Alignment.Center,
            ) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(top, style = body(if (small) 12.sp else 15.sp, FontWeight.Bold, if (on) ink else C.TextHi), maxLines = 1); if (!small) Text(under, style = body(11.sp, FontWeight.Medium, if (on) ink else C.TextMid), maxLines = 1) } }
        }
    }
}

/** One line on the word play there is for the song on now. */
internal fun wordLine(): String = if (!DjEars.ready) (if (DjEars.able) "Needs the listening model once: get it under My songs" else "This phone's processor can't listen for words") else if (Dj.wordy.isNotEmpty()) (if (Dj.looking) "Listening for more…" else "On a word both sing, the next song takes over the sentence") else if (Dj.looking) "Listening for words other songs say too…"
    else when (Dj.hasWords) { null -> "Looking for the words of this song…"; false -> "No lyrics with the right times for this song, so there are no words to match"; true -> "No other song goes on with a word from here" }

/** What to play after the song that is on: the songs that say one of its words again, and the ones that fit best. A tap plays it next. */
@Composable
internal fun GoesWell() {
    val c = Dj.current(); val on = Dj.tracks[c] ?: return; val known = Dj.known.size / 8; val s by AppState.settings.collectAsState(); val words = Dj.wordy
    val fits by produceState(emptyList<Pair<Track, Int>>(), on.id, known) { value = withContext(Dispatchers.Default) { Dj.fitting(c, 24).mapNotNull { t -> Dj.match(c, t)?.let { t to it } } } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (s.djWords) {
            Text("Word play", style = display(18.sp), modifier = Modifier.padding(start = 4.dp))
            val ctx = androidx.compose.ui.platform.LocalContext.current; LaunchedEffect(Unit) { DjEars.look(ctx) }
            if (!DjEars.ready) {
                val on2 = DjEars.coming
                Text(if (!DjEars.able) "This phone's processor can't listen for words" else DjEars.problem.ifEmpty { "One singer comes to a word and the next song finishes the sentence. The app has to hear exactly where the words are, and for that it needs a listening model once (57 MB). It works on your phone, without the internet" }, style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(start = 4.dp))
                if (DjEars.able) Pad(if (on2 != null) "Getting it… ${(on2 * 100).toInt()}%" else "Get it (57 MB)", on2 != null, 0, Modifier.fillMaxWidth()) { DjEars.fetch(ctx) }
            } else Text(wordLine(),
                style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(start = 4.dp))
            if (words.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(words, key = { it.track.id }) { Pick(c, it.track, it.match, it.word, it.at) } }
        }
        if (fits.isNotEmpty()) {
            Text("Goes well after ${on.title}", style = display(18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(fits, key = { it.first.id }) { (t, m) -> Pick(c, t, m, null, 0.0) } }
        }
    }
}

@Composable
private fun Pick(c: Int, t: Track, m: Int?, w: String?, at: Double) {
    val shape = RoundedCornerShape(18.dp); val next = Dj.tracks[1 - c]?.id == t.id
    Column(Modifier.width(138.dp).then(if (next) Modifier.amberSelected(shape) else Modifier.raised(shape, 6.dp)).clip(shape).clickable { if (!Dj.auto) Dj.put(1 - c, t, false) else if (w != null) Dj.nextOnWord(t) else Dj.next(t) }.padding(10.dp).semantics { contentDescription = "Play ${t.title} next" + (if (w != null) ", on the word $w" else "") }) {
        ArtBox(albumOf(t), 118.dp, 12.dp); Spacer(Modifier.height(8.dp))
        if (w != null) Text("“$w” ${at.toInt() / 60}:${"%02d".format(at.toInt() % 60)}", style = body(13.sp, FontWeight.Bold, C.Violet), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(t.title, style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (w == null) Text(t.artist, style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) { Tags(t); Spacer(Modifier.weight(1f)); if (next) Text("next", style = body(12.sp, FontWeight.Bold, C.AmberText)) else if (m != null) Text("$m%", style = mono(12.sp, FontWeight.Bold, C.Teal)) }
    }
}

/** Songs are chosen by how they sound, so they have to be read once. */
@Composable
internal fun ReadSoFar() {
    val lib by AppState.library.collectAsState(); val all = remember(lib) { Dj.songs }
    val n = remember(Dj.known.size, all) { all.count { Dj.known[it.id] != null } }
    if (all.isEmpty() || n >= all.size) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("$n of ${all.size} songs read", style = body(12.sp, FontWeight.Bold))
        Box(Modifier.fillMaxWidth().height(6.dp).recessed(CircleShape)) { Box(Modifier.fillMaxWidth((n / all.size.toFloat()).coerceAtLeast(0.01f)).fillMaxHeight().background(Brush.horizontalGradient(listOf(C.AmberDeep, C.Amber)), CircleShape)) }
        Text("Once per song: beat, key and feel. The more are read, the better the choice. It goes on while DJ mode is open.", style = body(12.sp, color = C.TextMid))
    }
}

private val arcs = listOf(0 to "Off", 60 to "1 h", 120 to "2 h", 180 to "3 h", 240 to "4 h", 360 to "6 h")

@Composable
private fun ArcPicker(s: AppSettings) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Party arc", style = body(14.sp, FontWeight.Bold))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(arcs, key = { it.first }) { (m, name) -> Chip(name, s.djArc == m) { AppState.update { it.copy(djArc = m) } } } }
        Text(if (s.djArc == 0) "Off: each song is about as strong as the one before." else "Starts gently, builds up, peaks, gives everyone a breather and closes with songs you love.", style = body(12.sp, color = C.TextMid))
    }
}

/** The shape of the night with a light where it is now. Touch a part to go there. */
@Composable
private fun ArcLine(frame: State<Long>, minutes: Int) {
    val at by remember(minutes) { derivedStateOf { frame.value; (Dj.arcAt() * 500).toInt() / 500f } }
    val now = DjArc.stage(at)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(DjArc.stages[now].name, style = display(18.sp), modifier = Modifier.weight(1f))
            Text(if (at >= 1f) "party over, still playing" else "${mmss2(at * minutes)} of ${mmss2(minutes.toFloat())}", style = mono(12.sp, color = C.TextMid))
        }
        Canvas(Modifier.fillMaxWidth().height(64.dp).recessed(RoundedCornerShape(12.dp)).pointerInput(minutes) { detectTapGestures { p -> Dj.arcTo(DjArc.stage(p.x / size.width)) } }.semantics { contentDescription = "Party arc: ${DjArc.stages[now].name}" }) {
            val w = size.width; val h = size.height; fun y(p: Float) = h * (0.92f - 0.78f * DjArc.want(p))
            val st = DjArc.stages[now]
            drawRect(C.Amber.copy(alpha = 0.13f), Offset(st.from * w, 0f), Size((st.to - st.from) * w, h))
            DjArc.stages.drop(1).forEach { drawLine(Color.White.copy(alpha = 0.10f), Offset(it.from * w, 0f), Offset(it.from * w, h), 2f) }
            val n = 90
            for (k in 0 until n) { val a = k / n.toFloat(); val b = (k + 1) / n.toFloat(); val done = b <= at; val p0 = Offset(a * w, y(a)); val p1 = Offset(b * w, y(b)); if (done) drawLine(C.Amber.copy(alpha = 0.3f), p0, p1, 9.dp.toPx(), StrokeCap.Round); drawLine(if (done) C.Amber else Color(0xFF5A5F78), p0, p1, 3.dp.toPx(), StrokeCap.Round) }
            val c = Offset(at * w, y(at)); drawCircle(C.Amber.copy(alpha = 0.35f), 11.dp.toPx(), c); drawCircle(Color.White, 5.dp.toPx(), c)
        }
        Row(Modifier.fillMaxWidth()) {
            DjArc.stages.forEachIndexed { n, st ->
                Box(Modifier.weight(st.to - st.from).height(44.dp).clip(RoundedCornerShape(10.dp)).clickable { Dj.arcTo(n) }.semantics { contentDescription = "Go to ${st.name}" }, contentAlignment = Alignment.Center) { Text(st.name, style = body(if (st.to - st.from < 0.12f) 9.sp else 11.sp, if (n == now) FontWeight.Bold else FontWeight.Medium, if (n == now) C.AmberText else C.TextMid), maxLines = 1) }
            }
        }
        Text("Is the floor ahead of the plan, or behind it? Tap a part to go there.", style = body(12.sp, color = C.TextMid))
    }
}
private fun mmss2(m: Float) = "%d:%02d".format(m.toInt() / 60, m.toInt() % 60)

@Composable
private fun Tags(t: Track) {
    val i = Dj.known[t.id] ?: return
    Text(if (i.sure) "%.0f".format(i.bpm) else "—", style = mono(12.sp, FontWeight.Bold, C.TextHi))
    Text(" ${i.camelot}", style = mono(11.sp, color = C.TextMid), modifier = Modifier.padding(end = 4.dp))
}

/** Where a DJ would change over, all through the song. A tap mixes there. */
@Composable
private fun Moments(frame: State<Long>) {
    val e = Dj.engine
    val now by remember { derivedStateOf { frame.value; if (e.progress >= 0) -1 else e.decks[Dj.current()].sec.toInt() } }
    val all = if (now < 0) emptyList() else Dj.spots; val list = all.filter { it.sec > now + 1.5 }; val gone = all.filter { it.sec <= now + 1.5 }
    if (all.isEmpty()) return
    var earlier by remember(Dj.tracks[Dj.current()]?.id) { mutableStateOf(false) }
    val best = Dj.bestOf(list, now.toDouble()); val v = e.decks[Dj.current()].speed.coerceAtLeast(0.3)
    Card {
        Text("Good moments to mix", style = display(18.sp))
        Text("${list.size} still to come" + if (list.any { it.link != null }) ", ${list.count { it.link != null }} on a word" else "", style = body(12.sp, color = C.TextMid))
        list.forEach { s ->
            val set = Dj.plan?.let { abs(it.startA - s.sec) < 0.3 } == true; val shape = RoundedCornerShape(14.dp)
            Row(Modifier.fillMaxWidth().height(52.dp).then(if (set) Modifier.amberSelected(shape) else Modifier.raised(shape, 4.dp)).clip(shape).clickable { Dj.mixAt(s) }.padding(horizontal = 14.dp).semantics { contentDescription = "Mix at ${s.why}" }, verticalAlignment = Alignment.CenterVertically) {
                Text("in ${mmss((s.sec - now) / v)}", style = mono(13.sp, FontWeight.Bold, if (set) C.AmberText else C.TextHi), modifier = Modifier.width(72.dp))
                Column(Modifier.weight(1f)) { Text(s.why, style = body(13.sp, FontWeight.Bold), maxLines = 1); Text(s.style.label, style = body(11.sp, color = C.TextMid), maxLines = 1) }
                if (set || s === best) Text(if (set) "Set" else "Best", style = body(12.sp, FontWeight.Bold, if (set) C.AmberText else C.Violet))
            }
        }
        if (gone.isNotEmpty()) {
            val shape = RoundedCornerShape(14.dp)
            Row(Modifier.fillMaxWidth().height(48.dp).clip(shape).clickable { earlier = !earlier }.padding(horizontal = 14.dp).semantics { contentDescription = if (earlier) "Hide the moments already passed" else "Show the moments already passed" }, verticalAlignment = Alignment.CenterVertically) {
                Text("${gone.size} already passed", style = body(13.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.weight(1f)); Text(if (earlier) "Hide" else "Show", style = body(12.sp, FontWeight.Bold, C.AmberText))
            }
            if (earlier) gone.forEach { s ->
                Row(Modifier.fillMaxWidth().height(52.dp).recessed(shape).clip(shape).clickable { Dj.backTo(s) }.padding(horizontal = 14.dp).semantics { contentDescription = "Go back and mix at ${s.why}" }, verticalAlignment = Alignment.CenterVertically) {
                    Text(mmss(s.sec), style = mono(13.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.width(72.dp))
                    Column(Modifier.weight(1f)) { Text(s.why, style = body(13.sp, FontWeight.Bold), maxLines = 1); Text(s.style.label, style = body(11.sp, color = C.TextMid), maxLines = 1) }
                    Text("Go back", style = body(12.sp, FontWeight.Bold, C.TextMid))
                }
            }
        }
    }
}

@Composable
private fun NowMixing(frame: State<Long>) {
    val p = Dj.plan; val e = Dj.engine
    val left by remember { derivedStateOf { frame.value; val q = Dj.plan; val c = Dj.current(); if (q == null || e.progress >= 0) -1 else ((q.startA - e.decks[c].sec) / e.decks[c].speed.coerceAtLeast(0.3)).toInt().coerceAtLeast(0) } }
    val done by remember { derivedStateOf { frame.value; if (e.progress >= 0) (e.progress * 100).toInt() else -1 } }
    Card {
        val n = Dj.tracks[1 - Dj.current()]
        if (done >= 0) {
            Text("Mixing now", style = eyebrow(C.AmberText))
            Text(Dj.tracks[1 - e.from]?.title ?: "", style = display(18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth().height(8.dp).recessed(CircleShape)) { Box(Modifier.fillMaxWidth(done / 100f).fillMaxHeight().background(Brush.horizontalGradient(if (e.from == 0) listOf(C.Amber, C.Teal) else listOf(C.Teal, C.Amber)), CircleShape)) }
        } else if (p != null && n != null) {
            Text("Next in ${mmss(left.toDouble())}", style = eyebrow(C.AmberText))
            Text(n.title, style = display(18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Text("Automix", style = eyebrow(C.AmberText))
            Text(Dj.note.ifEmpty { "Getting the next song ready…" }, style = body(14.sp, FontWeight.Medium))
        }
        if (p != null) Text("${p.style.label}${if (p.beats > 4) ", ${p.beats} beats" else ""}. ${p.why}.", style = body(12.sp, color = C.TextMid))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(if (Dj.paused) I.Play else I.Pause, if (Dj.paused) "Play" else "Pause", { Dj.toggle() }, 48.dp)
            val shape = RoundedCornerShape(24.dp); val can = done < 0
            Box(Modifier.weight(1f).height(48.dp).alpha(if (can) 1f else 0.45f).amberSelected(shape).clip(shape).clickable(enabled = can) { Dj.mixNow() }, contentAlignment = Alignment.Center) { Text("Mix now", style = body(14.sp, FontWeight.Bold, C.AmberText)) }
            Box(Modifier.weight(1f).height(48.dp).alpha(if (can && p != null) 1f else 0.45f).raised(shape, 5.dp).clip(shape).clickable(enabled = can && p != null) { Dj.otherSong() }, contentAlignment = Alignment.Center) { Text("Other song", style = body(14.sp, FontWeight.Bold)) }
            RoundButton(I.Close, "Stop Automix", { Dj.stopAuto() }, 48.dp)
        }
    }
}

// ---- Decks ----

@Composable
internal fun Pad(text: String, on: Boolean, d: Int, modifier: Modifier = Modifier, desc: String = text, height: Dp = 46.dp, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp); val c = deckColor(d)
    Box(
        modifier.height(height)
            .then(if (on) Modifier.shadow(10.dp, shape, ambientColor = c, spotColor = c).background(Brush.verticalGradient(listOf(lerpColor(c, Color.White, 0.15f), lerpColor(c, Color.Black, 0.35f))), shape).border(1.dp, Color.White.copy(alpha = 0.25f), shape) else Modifier.raised(shape, 5.dp))
            .clip(shape).pointerInput(onLong != null) { detectTapGestures(onLongPress = onLong?.let { f -> { f() } }) { onClick() } }
            .semantics { contentDescription = "Deck ${"AB"[d]} $desc${if (on) ", on" else ""}" },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = body(13.sp, FontWeight.Bold, if (on) Color(0xFF07080D) else C.TextHi), maxLines = 1 + text.count { it == '\n' }, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

/** The whole song, small. Tap to go there. */
@Composable
internal fun Overview(d: Int, frame: State<Long>, modifier: Modifier = Modifier.fillMaxWidth(), height: Dp = 32.dp) {
    val deck = Dj.engine.decks[d]; val t = Dj.tracks[d]; val ready = Dj.loading[d]
    val bars = remember(t?.id, ready < 0f, deck.info) { deck.info?.let { i -> val n = i.wave.size / 3; FloatArray(64) { b -> var m = 0f; val a = b * n / 64; val z = (b + 1) * n / 64; for (q in a until z) m += (i.wave[q * 3].toInt() and 255) * 0.5f + (i.wave[q * 3 + 1].toInt() and 255) * 0.5f; (m / (z - a).coerceAtLeast(1) / 200f).coerceIn(0.04f, 1f) } } }
    Canvas(modifier.height(height).recessed(RoundedCornerShape(8.dp)).pointerInput(d) { detectTapGestures { p -> deck.info?.let { Dj.seek(d, (p.x / size.width) * it.durSec.toDouble()) } } }.semantics { contentDescription = "Deck ${"AB"[d]} whole song" }) {
        frame.value
        val b = bars ?: return@Canvas; val i = deck.info ?: return@Canvas
        val f = (deck.sec / i.durSec).toFloat(); val w = size.width / 64
        for (k in 0 until 64) { val h = b[k] * size.height * 0.86f; drawRoundRect(if ((k + 0.5f) / 64 <= f) deckColor(d) else Color(0xFF4A4E63), Offset(k * w + 1, (size.height - h) / 2), Size(w - 2, h), CornerRadius(w)) }
        if (d == Dj.current()) for (s in Dj.spots) drawCircle(C.Violet, 2.5.dp.toPx(), Offset((s.sec / i.durSec).toFloat() * size.width, size.height - 3.5.dp.toPx()))
        Dj.plan?.let { p -> val from = if (Dj.engine.progress >= 0) Dj.engine.from else Dj.current(); val x = ((if (d == from) p.startA else p.into) / i.durSec).toFloat() * size.width; drawLine(C.Violet, Offset(x, 0f), Offset(x, size.height), 5f) }
        drawLine(Color.White, Offset(f * size.width, 0f), Offset(f * size.width, size.height), 3f)
    }
}

internal fun eqText(g: Float) = if (g <= 0.005f) "off" else if (abs(g - 1) < 0.01f) "flat" else "%+.0f dB".format(20 * kotlin.math.log10(g))

// ---- choosing a song ----

@Composable
private fun androidx.compose.foundation.layout.BoxScope.Picker(deck: Int, /** Set when the song is for a pad, not for a deck. */ pad: ((Track) -> Unit)?, close: () -> Unit) {
    var last by remember { mutableIntStateOf(0) }; if (deck >= 0) last = deck
    AnimatedVisibility(deck >= 0, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) { Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null, onClick = close)) }
    AnimatedVisibility(deck >= 0, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(tween(260)) { it }, exit = slideOutVertically(tween(200)) { it }) {
        BackHandler(onBack = close)
        val lib by AppState.library.collectAsState(); var q by remember { mutableStateOf("") }; var fits by remember(deck >= 0) { mutableStateOf(Dj.known.size > 7) }; var said by remember(deck >= 0) { mutableStateOf(false) }
        val base = if (pad != null) Dj.tracks[Dj.current()] else Dj.tracks[1 - last]; val from = if (pad != null) Dj.current() else 1 - last; val other = base?.let { Dj.known[it.id] }
        val say = if (pad == null && from == Dj.current()) Dj.wordy else emptyList(); val byWord = said && say.isNotEmpty()
        val list = remember(q, fits, lib, Dj.known.size, base?.id, byWord, say) {
            val words = q.trim().lowercase(); if (byWord) return@remember say.map { it.track }.filter { "${it.title} ${it.artist} ${it.album}".lowercase().contains(words) }
            val l = if (words.isEmpty()) lib.tracks else lib.tracks.filter { "${it.title} ${it.artist} ${it.album}".lowercase().contains(words) }
            if (fits && other != null) l.filter { it.id != base.id }.mapNotNull { t -> Dj.match(from, t)?.let { t to it } }.sortedByDescending { it.second }.map { it.first } else l.sortedBy { it.title.lowercase() }
        }
        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.86f).clip(shape).background(Brush.verticalGradient(listOf(Color(0xFF181A26), Color(0xFF0B0C13)))).border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.Transparent)), shape).clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().imePadding()) {
            val wide = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
            @Composable fun chips() { Chip(if (pad != null) "Fits the song on now" else "Fits deck ${"AB"[1 - last]}", fits && !byWord) { fits = true; said = false }; if (say.isNotEmpty()) Chip("Word play ${say.size}", byWord) { said = true }; Chip("All", !fits && !byWord) { fits = false; said = false } }
            @Composable fun search(m: Modifier) = Row(m.height(48.dp).recessed().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Ico(I.Search, C.TextMid, 18.dp); Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) { if (q.isEmpty()) Text("Search your songs", style = body(14.sp, color = C.TextMid)); BasicTextField(q, { q = it }, singleLine = true, textStyle = body(14.sp), cursorBrush = SolidColor(C.Amber), modifier = Modifier.fillMaxWidth()) }
            }
            if (wide) Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (pad != null) "Pad" else "Deck ${"AB"[last]}", style = display(18.sp)); search(Modifier.weight(1f)); if (other != null) chips(); PlainIconButton(I.Close, "Close", close)
            } else {
                Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (pad != null) "Song for the pad" else "Song for deck ${"AB"[last]}", style = display(18.sp), modifier = Modifier.weight(1f)); PlainIconButton(I.Close, "Close", close)
                }
                search(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth())
                if (other != null) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
            }
            if (byWord) Text("These go on with a word of “${base?.title}”. The mix is set on that word.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            else if (fits && other != null) { val all = Dj.songs.size; val n = Dj.known.size; Text("Best match with “${base.title}” first${if (n < all) ", from the $n of $all songs read so far" else ""}.", style = body(12.sp, color = C.TextMid), modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
            if (list.isEmpty()) Text(if (q.isEmpty()) "Nothing read yet. Look under All." else "No song like that${if (fits && other != null) " among the ones read. Look under All" else ""}.", style = body(13.sp, color = C.TextMid), modifier = Modifier.padding(20.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.id }) { t ->
                    Row(Modifier.fillMaxWidth().height(58.dp).clickable { val w = if (byWord) say.firstOrNull { it.track.id == t.id } else null; if (w != null) Dj.onWord(w) else if (pad != null) pad(t) else Dj.put(last, t); close() }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        ArtBox(albumOf(t), 42.dp, 10.dp); Spacer(Modifier.width(12.dp))
                        val w = if (byWord) say.firstOrNull { it.track.id == t.id } else null
                        Column(Modifier.weight(1f)) { Text(t.title, style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(w?.let { "“${it.word}” at ${mmss(it.at)}" } ?: t.artist, style = body(12.sp, if (w != null) FontWeight.Bold else FontWeight.Normal, if (w != null) C.Violet else C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Tags(t)
                        if (other != null) Dj.match(from, t)?.let { Text("$it%", style = mono(13.sp, FontWeight.Bold, deckText(last)), textAlign = TextAlign.End, modifier = Modifier.width(44.dp)) }
                    }
                }
            }
        }
    }
}

// ---- elsewhere in the app ----

/** Replaces the mini player while DJ mode is on. */
@Composable
fun DjBar(nav: Nav) {
    val shape = RoundedCornerShape(22.dp); val on = !Dj.paused && Dj.playing.any { it }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth().height(68.dp).glass(shape).clip(shape).clickable { nav.go(Route.Dj) }.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Ico(I.Decks, C.AmberText, 26.dp); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(Dj.tracks[Dj.current()]?.title ?: "DJ mode", style = body(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (Dj.auto) "Automix${Dj.plan?.let { _ -> Dj.tracks[1 - Dj.current()]?.let { " · next ${it.title}" } } ?: ""}" else "DJ mode", style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PlainIconButton(if (on) I.Pause else I.Play, if (on) "Pause" else "Play", { Dj.toggle() }, C.TextHi, filled = true)
        PlainIconButton(I.Close, "End DJ mode", { Dj.close() }, C.TextMid)
    }
}

/** Settings › DJ mode. */
fun LazyListScope.djItems(nav: Nav, s: AppSettings) {
    fun set(f: (AppSettings) -> AppSettings) { AppState.update(f); Dj.applySettings() }
    item {
        Card {
            Text(if (Dj.active) "DJ mode is on" else "Two decks and a mixer", style = display(18.sp))
            Text("Auto runs party sets from naux.party. My songs lets Automix mix what is on your phone. Decks is for mixing by hand: sync, scratch, loops, cues, EQ and effects.", style = body(13.sp, color = C.TextMid))
            BigButton("Open DJ mode", I.Decks, Modifier.fillMaxWidth()) { nav.go(Route.Dj) }
            if (Dj.active) Chip("End DJ mode", false) { Dj.close() }
        }
    }
    item { Text("AUTOMIX", style = mono(11.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
    item { SettingRow("Smart order", "Next is the song that fits best by tempo, key and energy. Off: your list's own order", onClick = { set { it.copy(djSmart = !it.djSmart) } }) { Toggle(s.djSmart, "Smart order") { v -> set { it.copy(djSmart = v) } } } }
    item { ChoiceRow("Party arc", arcs.map { "${it.first}" to it.second }, "${s.djArc}", "How long the party is. The songs start gently, build up, peak, let people breathe and close with songs you love.") { v -> set { it.copy(djArc = v.toInt()) } } }
    item { ChoiceRow("Tricks", listOf("0" to "Never", "1" to "Now and then", "2" to "Often"), "${s.djTricks}", "Drop swaps, loop rolls and power cuts. Real DJs use them sparingly.") { v -> set { it.copy(djTricks = v.toInt()) } } }
    item { SettingRow("Match the energy", "The next song comes in where it is as strong as the one that leaves. Off: from its beginning, even when that is quiet", onClick = { set { it.copy(djEnergy = !it.djEnergy) } }) { Toggle(s.djEnergy, "Match the energy") { v -> set { it.copy(djEnergy = v) } } } }
    item { SettingRow("Word play", "This song says a word, and in the same instant the next one takes over with the same word. For songs with timed lyrics", onClick = { set { it.copy(djWords = !it.djWords) } }) { Toggle(s.djWords, "Word play") { v -> set { it.copy(djWords = v) } } } }
    item { ChoiceRow("Remix by itself", listOf("0" to "Never", "1" to "Every third song", "2" to "Every song"), "${s.djSelf}", "Never: a song is remixed only when you tap Remix. Otherwise Automix turns songs into remixes by itself: the singer and the tune stay, the drums and the bass are new. It takes the phone some power.") { v -> set { it.copy(djSelf = v.toInt()) } } }
    if (s.djSelf > 0) item { ChoiceRow("Remix as", listOf("journey" to "Journey", "auto" to "What suits") + DjGenre.all.map { it.id to it.name }, s.djRemixAs, "Journey: one song goes through several genres, a new one with every verse and every drop. What suits: one genre per song.") { v -> set { it.copy(djRemixAs = v) } } }
    item { ChoiceRow("Beat bridge", listOf("auto" to "Auto", "club" to "Club", "hiphop" to "Hip-hop", "dhol" to "Dhol", "off" to "Off"), s.djBeat, "When two tempos are too far apart, a drum beat comes in under the first song, moves to the new tempo and the next song lands on it. It also helps where a song has no drums.") { v -> set { it.copy(djBeat = v) }; Dj.engine.kit = v } }
    item { SettingRow("Keep singers apart", "Mixes are placed where only one song is being sung; if that can't be done, the old singer is turned down", onClick = { set { it.copy(djVoices = !it.djVoices) } }) { Toggle(s.djVoices, "Keep singers apart") { v -> set { it.copy(djVoices = v) } } } }
    item { SettingRow("Key lift", "Every few songs, one that is a step higher in key, for a lift in the room", onClick = { set { it.copy(djLift = !it.djLift) } }) { Toggle(s.djLift, "Key lift") { v -> set { it.copy(djLift = v) } } } }
    item { ChoiceRow("How much of each song", listOf("full" to "The whole song", "60" to "Best minute", "75" to "Best 75 s", "120" to "Best 2 min"), if (!s.djPart) "full" else "${s.djPartSec}", "The best part starts at the strongest phrase and leaves at the end of one.") { v -> set { if (v == "full") it.copy(djPart = false) else it.copy(djPart = true, djPartSec = v.toInt()) } } }
    item { ChoiceRow("Length of a mix", listOf("0" to "Smart", "1" to "Instant", "8" to "8 beats", "16" to "16", "32" to "32", "64" to "64"), "${s.djBeats}", "Smart: about 10 seconds, both beats together, then the bass changes over. Instant: nothing is heard of both, straight from one song to the other on the beat. Songs too far apart in tempo change over on a drum beat instead.") { v -> set { it.copy(djBeats = v.toInt()) } } }
    item { SettingRow("Same loudness", "Quiet and loud songs are brought to one level on the decks", onClick = { set { it.copy(djLevel = !it.djLevel) } }) { Toggle(s.djLevel, "Same loudness") { v -> set { it.copy(djLevel = v) } } } }
    item { Text("DECKS", style = mono(11.sp, FontWeight.Bold, C.TextMid), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
    item { SettingRow("Key lock", "Changing the tempo keeps the song's pitch. Off: like vinyl", onClick = { set { it.copy(djKeyLock = !it.djKeyLock) } }) { Toggle(s.djKeyLock, "Key lock") { v -> set { it.copy(djKeyLock = v) } } } }
    item { ChoiceRow("Crossfader", listOf("smooth" to "Smooth", "cut" to "Cut"), s.djCurve, "Cut keeps both songs at full level until the very ends, for scratching.") { v -> set { it.copy(djCurve = v) } } }
    item { ChoiceRow("Tempo slider", listOf("8" to "±8%", "16" to "±16%", "50" to "±50%"), "${s.djRange}") { v -> set { it.copy(djRange = v.toInt()) } } }
    item { SplitRow() }
}

@Composable
private fun SplitRow() {
    var on by remember { mutableStateOf(Dj.engine.split) }
    val flip = { on = !on; Dj.engine.split = on }
    SettingRow("Headphone preview (split cable)", "Left side: deck B alone, before the crossfader. Right side: the mix. Needs a DJ split cable", onClick = flip) { Toggle(on, "Headphone preview") { flip() } }
}

// ---- Auto: naux.party itself, opened inside the app ----

/**
 * The site signs people in with Google only, and Google refuses that in an app's own web view. A browser tab inside the app
 * is allowed, and it shares the browser's sign-in, so the login is remembered. The site plays through YouTube's own player.
 */
object Naux {
    private const val URL = "https://www.naux.party/"
    private const val CODE = 7421
    /** [top]: the page starts here (pixels from the top of the screen), so the tabs above it stay in view and in reach. */
    fun open(c: Context, top: Int): Boolean {
        val act = c as? android.app.Activity; val full = act?.window?.decorView?.height ?: 0
        val dark = CustomTabColorSchemeParams.Builder().setToolbarColor(0xFF0B0C13.toInt()).setNavigationBarColor(0xFF000000.toInt()).build()
        val tab = CustomTabsIntent.Builder().setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK).setDefaultColorSchemeParams(dark).setShowTitle(true).setShareState(CustomTabsIntent.SHARE_STATE_OFF)
            .apply { if (full > 0 && top in 1..full / 2) setInitialActivityHeightPx(full - top, CustomTabsIntent.ACTIVITY_HEIGHT_FIXED).setToolbarCornerRadiusDp(16).setBackgroundInteractionEnabled(true) }.build()
        // The usual browser if it can do this, else Chrome.
        tab.intent.setPackage(CustomTabsClient.getPackageName(c, listOf("com.android.chrome")))
        tab.intent.data = Uri.parse(URL)
        val ok = runCatching { if (act != null) act.startActivityForResult(tab.intent, CODE) else tab.launchUrl(c, Uri.parse(URL)) }.onFailure { Dj.dbg("naux: ${it.javaClass.simpleName}") }.isSuccess
        // No app can switch a browser tab to the desktop site; the browser does it once per phone and remembers it. Told the first two times.
        val told = c.getSharedPreferences("naux", Context.MODE_PRIVATE); val n = told.getInt("desktop", 0)
        if (ok && n < 2) { told.edit().putInt("desktop", n + 1).apply(); android.widget.Toast.makeText(c, "For the full desktop page: tap \u22EE at the top right, then Desktop site. It stays that way.", android.widget.Toast.LENGTH_LONG).show() }
        return ok
    }
    /** Another tab was chosen: the page goes away with its music. */
    fun close(c: Context) { (c as? android.app.Activity)?.finishActivity(CODE) }
}

private fun openNaux(c: Context, top: Int) {
    if (Dj.active && !Dj.paused) Dj.pause()
    if (Playback.isReady()) Playback.player.pause()
    if (!Naux.open(c, top)) Dj.error = "No browser on this phone can open naux.party inside the app. Install or turn on Chrome."
}

@Composable
private fun NauxPane(modifier: Modifier, under: State<Int>) {
    val ctx = LocalContext.current
    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.Center) {
        Card {
            Text("NAUX", style = display(28.sp))
            Text("Party sets that pick and mix themselves: Hindi, Punjabi and more. Choose the mood, then let it play.", style = body(14.sp, color = C.TextMid))
            BigButton("Start NAUX", I.Play, Modifier.fillMaxWidth()) { openNaux(ctx, under.value) }
            Text("Sign in with Google once and it stays signed in. For the full desktop page, tap ⋮ and Desktop site once: it stays that way on this phone. Needs internet: the songs come from YouTube, and they stop when the page is closed.", style = body(12.sp, color = C.TextMid))
        }
    }
}
