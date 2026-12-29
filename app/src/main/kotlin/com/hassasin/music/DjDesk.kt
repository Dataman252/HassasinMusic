package com.hassasin.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlin.math.atan2
import kotlin.math.hypot

/** The desk for mixing by hand: held sideways, a turntable under each hand and the mixer between them. */
@Composable
internal fun Desk(frame: State<Long>, back: () -> Unit, pick: (Int) -> Unit) {
    // What covers each record; "" = the record itself.
    val open = remember { mutableStateListOf("", "") }
    var planning by remember { mutableStateOf(false) }; var remixing by remember { mutableStateOf(false) }; var wording by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color(0xFF08090B))) {
        BoxWithConstraints(Modifier.fillMaxSize().displayCutoutPadding()) {
            if (maxWidth < maxHeight) return@BoxWithConstraints // the phone is still turning
            val low = maxHeight < 350.dp; val foot = if (low) 50.dp else 58.dp
            Column(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Column(Modifier.fillMaxWidth().screen(RoundedCornerShape(8.dp)).padding(vertical = 2.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { DeskLine(0, frame, Modifier.weight(1f)) { pick(0) }; DeskLine(1, frame, Modifier.weight(1f)) { pick(1) }; PlainIconButton(I.Close, "Leave the decks", back, C.TextMid, 34.dp, 17.dp) }
                    val h = if (low) 17.dp else 20.dp
                    Box { Column { Lane(0, frame, h); Spacer(Modifier.height(2.dp)); Lane(1, frame, h) }; Needle(frame, h * 2 + 2.dp) }
                }
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    @Composable fun side(d: Int, m: Modifier) = Row(m.fillMaxHeight().plate(RoundedCornerShape(10.dp), true, false).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // The outer edge, under the thumb: what the record makes room for.
                        val tools: @Composable () -> Unit = { Column(Modifier.width(46.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf("pads" to "PADS", "eq" to "EQ", "fx" to "FX", "loop" to "LOOP", "cues" to "CUES", "tempo" to "BEAT").forEach { (id, name) -> Slab(name, open[d] == id, if (id == "pads") C.Violet else deckColor(d), "Deck ${"AB"[d]} $name${if (open[d] == id) ", back to the record" else ""}", Modifier.fillMaxWidth().weight(1f), small = true) { open[d] = if (open[d] == id) "" else id } }
                        } }
                        if (d == 0) tools()
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            if (open[d].isEmpty()) Turntable(d, frame, Modifier.fillMaxWidth().weight(1f), pick)
                            else Box(Modifier.fillMaxWidth().weight(1f).padding(bottom = 4.dp)) { when (open[d]) { "pads" -> PadBoard(d, frame, Modifier.fillMaxSize()); "eq" -> EqPanel(d, frame); "fx" -> FxPanel(d, frame); "loop" -> LoopPanel(d, frame); "cues" -> CuePanel(d); else -> TempoPanel(d, frame) } }
                            Row(Modifier.fillMaxWidth().height(foot).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                val on by remember(d) { derivedStateOf { frame.value; Dj.engine.decks[d].sync } }
                                val keys = listOf<@Composable () -> Unit>({ PlayKey(d, foot - 4.dp, pick) }, { CueKey(d, foot - 10.dp, pick) }, { Slab("SYNC", on, deckColor(d), "Deck ${"AB"[d]} sync to deck ${"BA"[d]}", Modifier.size(82.dp, 42.dp)) { Dj.sync(d) } })
                                // Play is always under the outer thumb.
                                (if (d == 0) keys else keys.reversed()).forEach { it() }
                            }
                        }
                        if (d == 1) tools()
                    }
                    side(0, Modifier.weight(1f)); Mixer(frame, low, pick, { remixing = true }, { wording = true; planning = true }) { wording = false; planning = true }; side(1, Modifier.weight(1f))
                }
            }
            MixPanel(planning, frame, wording, { wording = it }, pick) { planning = false }
            RemixPanel(remixing, frame) { remixing = false }
        }
    }
}

/** Songs that go on with a word of the one that plays: which word, and when. A tap puts the song on the other deck and sets the mix on that word. */
@Composable
private fun Words(say: List<Dj.WordPick>, b: Track?, now: Int, v: Double) {
    say.forEach { p -> val gone = p.at < now + 2; val set = b?.id == p.track.id; val s = RoundedCornerShape(10.dp)
                            Row(Modifier.fillMaxWidth().height(50.dp).then(if (set) Modifier.border(1.5.dp, C.Violet, s) else Modifier).clip(s).clickable { Dj.onWord(p) }.padding(horizontal = 6.dp).semantics { contentDescription = "Mix into ${p.track.title} on the word ${p.word} at ${mmss(p.at)}" }, verticalAlignment = Alignment.CenterVertically) {
                                ArtBox(albumOf(p.track), 36.dp, 8.dp); Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) { Text(p.track.title, style = body(12.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text("“${p.word}” at ${mmss(p.at)}", style = body(11.sp, FontWeight.Bold, lerpColor(C.Violet, Color.White, 0.35f)), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                Text(if (Dj.wordFor == p.track.id) "setting…" else if (gone) "gone by" else "in " + mmss((p.at - now) / v), style = mono(11.sp, FontWeight.Bold, C.TextHi), maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                            }
                        }
}

/** Where to go over to the other song: every good place in the song that plays, the best one lit, and where the other one comes in. */
@Composable
private fun MixPanel(show: Boolean, frame: State<Long>, words: Boolean, turn: (Boolean) -> Unit, pick: (Int) -> Unit, close: () -> Unit) {
    AnimatedVisibility(show, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) { Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)).clickable(remember { MutableInteractionSource() }, null, onClick = close)) }
    AnimatedVisibility(show, enter = fadeIn(tween(160)) + scaleIn(tween(200), 0.94f), exit = fadeOut(tween(120)) + scaleOut(tween(120), 0.96f)) {
        BackHandler(onBack = close)
        val e = Dj.engine; val c = Dj.current(); val n = 1 - c; val a = Dj.tracks[c]; val b = Dj.tracks[n]
        val ia by remember(c) { derivedStateOf { frame.value; e.decks[c].info } }; val ib by remember(n) { derivedStateOf { frame.value; e.decks[n].info } }
        val now by remember(c) { derivedStateOf { frame.value; e.decks[c].sec.toInt() } }
        val v = e.decks[c].speed.coerceAtLeast(0.3)
        val fit = if (b == null) null else Dj.match(c, b)
        val list = Dj.spots.filter { it.sec > now + 1.5 }; val best = Dj.bestOf(list, now.toDouble())
        val others = remember(a?.id, b?.id, Dj.known.size) { Dj.fitting(c, 4) }
        val shape = RoundedCornerShape(22.dp); val say = Dj.wordy; val words = words && b != null
        fun go(s: DjSpot?) { Dj.mixAt(s); close() }
        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Row(Modifier.fillMaxHeight().fillMaxWidth(0.94f).raised(shape).border(1.dp, C.Violet.copy(alpha = 0.35f), shape).clickable(remember { MutableInteractionSource() }, null) {}.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1.45f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (b == null && say.isNotEmpty()) "These go on with a word of this song" else "Where to bring in ${b?.title ?: "the next song"}", style = body(15.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        @Composable fun place(time: String, why: String, how: String, tag: String, lit: Boolean, desc: String, tap: () -> Unit) {
                            val s = RoundedCornerShape(13.dp)
                            Row(Modifier.fillMaxWidth().height(48.dp).then(if (lit) Modifier.shadow(14.dp, s, ambientColor = C.Violet, spotColor = C.Violet).background(Brush.verticalGradient(listOf(lerpColor(C.Violet, Color.Black, 0.35f), lerpColor(C.Violet, Color.Black, 0.62f))), s).border(1.5.dp, C.Violet, s) else Modifier.raised(s, 4.dp)).clip(s).clickable(onClick = tap).padding(horizontal = 12.dp).semantics { contentDescription = desc }, verticalAlignment = Alignment.CenterVertically) {
                                Text(time, style = mono(13.sp, FontWeight.Bold), maxLines = 1, modifier = Modifier.width(62.dp))
                                Column(Modifier.weight(1f)) { Text(why, style = body(13.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(how, style = body(10.sp, color = if (lit) C.TextHi else C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                if (tag.isNotEmpty()) Text(tag, style = body(12.sp, FontWeight.Bold))
                            }
                        }
                        val brought = Dj.brought(n)
                        fun into(s: Double) = "“${"AB"[n]}” from ${if (brought) mmss(e.decks[n].sec) + ", where you put it" else mmss(s)}"
                        if (b == null && say.isNotEmpty()) Words(say, null, now, v)
                        else if (b == null || ib == null) Text(if (b == null) "Choose the next song first." else "Reading the next song…", style = body(13.sp, color = C.TextMid))
                        else {
                            val set = Dj.plan?.startA
                            fun tag(s: DjSpot, t: String) = if (set != null && abs(set - s.sec) < 0.3) "Set" else t
                            if (best != null) place("in " + mmss((best.sec - now) / v), best.why, "${best.style.label}, ${into(best.into)}", tag(best, "Best"), true, "Mix at the best place: ${best.why}") { go(best) }
                            place("now", "At the next bar", "Straight away", "", best == null, "Mix now") { go(null) }
                            list.filter { it !== best }.forEach { s -> place("in " + mmss((s.sec - now) / v), s.why, "${s.style.label}, ${into(s.into)}", tag(s, ""), false, "Mix at ${s.why}") { go(s) } }
                            if (list.isEmpty()) Text("No better place is left in this song.", style = body(12.sp, color = C.TextMid))
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val x = ia; val y = ib
                            Text(if (fit == null) "Match" else "$fit% match", style = display(18.sp), maxLines = 1)
                            if (x != null && y != null) {
                                val off = abs(DjInfo.tempoRatio(y.rateAt(y.introEnd.toDouble()), x.rateAt(x.outroStart.toDouble())) - 1) * 100
                                val beat = if (!x.sure || !y.sure) "no clear beat" else if (off <= 5) "tempos fit" else if (off <= 10) "tempos can meet" else "tempos ${off.toInt()}% apart"
                                val key = DjInfo.keyDistance(x.key, y.key); val feel = DjSound.distance(x.sound, y.sound)
                                Text("$beat, ${if (key <= 0.1f) "keys fit" else if (key <= 0.5f) "keys close" else "keys clash"}, ${if (feel < 0.65f) "same feel" else if (feel < 1f) "different feel" else "very different"}", style = body(11.sp, color = C.TextMid), maxLines = 2)
                            }
                        }
                        PlainIconButton(I.Close, "Close", close, C.TextMid, 40.dp, 18.dp)
                    }
                    if (b != null) Row(Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Slab("Word play" + (if (say.isNotEmpty()) " ${say.size}" else ""), words, C.Violet, "Songs that go on with a word of this one", Modifier.weight(1f).fillMaxHeight()) { turn(true) }; Slab("Best match", !words, deckColor(n), "Songs that fit best", Modifier.weight(1f).fillMaxHeight()) { turn(false) } }
                    Text(if (words) wordLine() else if (others.isEmpty()) "Songs that fit show up here once they are read." else if (fit != null && (Dj.match(c, others[0]) ?: 0) > fit + 5) "These fit “${a?.title ?: ""}” better" else "Others that could follow “${a?.title ?: ""}”", style = body(12.sp, color = C.TextMid), maxLines = if (words) 2 else 1, overflow = TextOverflow.Ellipsis)
                    Column(Modifier.fillMaxWidth().weight(1f).recessed(RoundedCornerShape(14.dp)).padding(5.dp).verticalScroll(rememberScrollState())) {
                        if (words) Words(say, b, now, v)
                        else others.forEach { t ->
                            Row(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(10.dp)).clickable { Dj.put(n, t, false) }.padding(horizontal = 6.dp).semantics { contentDescription = "Put ${t.title} on deck ${"AB"[n]}" }, verticalAlignment = Alignment.CenterVertically) {
                                ArtBox(albumOf(t), 34.dp, 8.dp); Spacer(Modifier.width(9.dp))
                                Text(t.title, style = body(12.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text("${Dj.match(c, t) ?: 0}%", style = mono(12.sp, FontWeight.Bold, deckText(n)), modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pad("All songs", false, n, Modifier.weight(1f), "choose another song", 40.dp) { close(); pick(n) }
                        if (Dj.plan != null) Pad("Call off", false, n, Modifier.weight(1f), "call off the mix", 40.dp) { Dj.callOff(); close() }
                    }
                }
            }
        }
    }
}

/** Name, tempo, key and the whole song of one deck, in one line. */
@Composable
private fun DeskLine(d: Int, frame: State<Long>, modifier: Modifier, pick: () -> Unit) {
    val t = Dj.tracks[d]; val deck = Dj.engine.decks[d]
    val info by remember(d) { derivedStateOf { frame.value; deck.info } }
    val bpm by remember(d) { derivedStateOf { frame.value; deck.info?.let { if (it.sure) "%.1f".format(it.bpm * deck.tempo) else "no beat" } ?: "" } }
    val time by remember(d) { derivedStateOf { frame.value; deck.info?.let { "-" + mmss((it.durSec - deck.sec) / deck.speed.coerceAtLeast(0.2)) } ?: "" } }
    Row(modifier.height(26.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).clickable(onClick = pick).semantics { contentDescription = "Deck ${"AB"[d]}: choose a song" }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).background(deckColor(d), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) { Text("AB"[d].toString(), style = mono(11.sp, FontWeight.Bold, Color(0xFF07080D))) }
            Spacer(Modifier.width(7.dp))
            val f = Dj.loading[d]
            Text(if (t == null) "Choose a song" else if (f >= 0f && info == null) "${(f * 100).toInt()}%  ${t.title}" else t.title, style = body(12.sp, FontWeight.Bold, if (t == null) C.TextMid else C.TextHi), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        info?.takeIf { t != null }?.let { i ->
            Text(bpm, style = mono(15.sp, FontWeight.Bold, deckText(d)), maxLines = 1); Text(i.camelot, style = mono(11.sp, FontWeight.Bold, deckText(d)), maxLines = 1)
            Text(time, style = mono(13.sp, color = C.TextHi), textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(50.dp))
        }
    }
}

// ---- the mixer ----

@Composable
private fun Mixer(frame: State<Long>, low: Boolean, pick: (Int) -> Unit, remix: () -> Unit, words: () -> Unit, places: () -> Unit) {
    Column(Modifier.width(146.dp).fillMaxHeight().plate(RoundedCornerShape(10.dp), false, false).padding(horizontal = 6.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().weight(1f)) { Channel(0, frame, Modifier.weight(1f).fillMaxHeight()); Spacer(Modifier.width(4.dp)); Channel(1, frame, Modifier.weight(1f).fillMaxHeight()) }
        val s by AppState.settings.collectAsState()
        if (DjStems.able || s.djWords) Row(Modifier.fillMaxWidth().padding(top = 4.dp).height(if (low) 34.dp else 40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (DjStems.able) RemixKey(frame, Modifier.weight(1f).fillMaxHeight(), remix)
            if (s.djWords) { val n = Dj.wordy.size; Slab(if (n > 0) "WORDS $n" else "WORDS", n > 0, C.Violet, if (n > 0) "Word play: $n songs go on with a word of this one" else "Word play", Modifier.weight(1f).fillMaxHeight(), small = true, onClick = words) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp).height(if (low) 42.dp else 48.dp).zIndex(2f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { MixKey(frame, Modifier.weight(1f).fillMaxHeight(), pick, places); if (DjStems.ready) PeakKey(frame, Modifier.weight(1f).fillMaxHeight()) }
        Cross(frame, Modifier.fillMaxWidth().height(if (low) 46.dp else 54.dp))
    }
}

/** Bass, middle, treble and the filter of a deck. The key under a slider takes that part out; another tap brings it back. */
@Composable
private fun EqPanel(d: Int, frame: State<Long>) {
    val k = Dj.engine.decks[d]; val v by remember(d) { derivedStateOf { frame.value; listOf(k.eqLow, k.eqMid, k.eqHigh, k.filter) } }
    Row(Modifier.fillMaxSize().screen(RoundedCornerShape(12.dp)).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("BASS", "MID", "TREBLE").forEachIndexed { n, name -> val set = { x: Float -> when (n) { 0 -> k.eqLow = x; 1 -> k.eqMid = x; else -> k.eqHigh = x } }; val off = v[n] < 0.01f; Tall(name, d, v[n] / 2, eqText(v[n]), off, Modifier.weight(1f).fillMaxHeight(), if (off) "$name back in" else "$name out", { set(if (off) 1f else 0f) }) { set(it * 2) } }
        val f = v[3]; Tall("FILTER", d, (f + 1) / 2, if (abs(f) < .01f) "off" else if (f > 0) "thin" else "dull", false, Modifier.weight(1f).fillMaxHeight(), null, {}) { k.filter = it * 2 - 1 }
    }
}

/** What the song is played as; opens the genres. */
@Composable
private fun RemixKey(frame: State<Long>, modifier: Modifier, open: () -> Unit) {
    val now by remember { derivedStateOf { frame.value; Dj.engine.decks[Dj.current()].layer?.now?.genre?.name } }; val want = Dj.remix.isNotEmpty()
    Slab(now?.uppercase() ?: if (want) "REMIX…" else "REMIX", now != null, C.Violet, "Remix: ${now ?: if (want) "coming" else "the original plays"}. Choose a genre", modifier, small = true, onClick = open)
}

/** The genres, over the desk. */
@Composable
private fun RemixPanel(show: Boolean, frame: State<Long>, close: () -> Unit) {
    AnimatedVisibility(show, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) { Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)).clickable(remember { MutableInteractionSource() }, null, onClick = close)) }
    AnimatedVisibility(show, enter = fadeIn(tween(160)) + scaleIn(tween(200), 0.94f), exit = fadeOut(tween(120)) + scaleOut(tween(120), 0.96f)) {
        BackHandler(onBack = close); val shape = RoundedCornerShape(22.dp)
        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth(0.9f).raised(shape).border(1.dp, C.Violet.copy(alpha = 0.35f), shape).clickable(remember { MutableInteractionSource() }, null) {}.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) { Text("Remix “${Dj.tracks[Dj.current()]?.title ?: "the song"}” as", style = body(15.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(remixLine(frame), style = body(12.sp, color = C.TextMid), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (Dj.remix.isNotEmpty()) { Masters(Modifier.width(280.dp), 40.dp); Slab("Original", false, C.Violet, "Back to the original", Modifier.size(80.dp, 38.dp), lamp = false) { Dj.remixAs("") } }
                    Slab("Studio", false, C.Violet, "Open the remix studio", Modifier.size(76.dp, 38.dp), lamp = false) { close(); Dj.work() }
                    PlainIconButton(I.Close, "Close", close, C.TextMid, 40.dp, 18.dp)
                }
                RemixKeys(frame, 4, Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), 56.dp)
            }
        }
    }
}

/** Opens all the good places to go over to the other song; while a mix is set it counts down to it. */
@Composable
private fun MixKey(frame: State<Long>, modifier: Modifier, pick: (Int) -> Unit, places: () -> Unit) {
    val e = Dj.engine; val c = Dj.current(); val sec by remember { derivedStateOf { frame.value; e.decks[Dj.current()].sec.toInt() } }
    val state by remember { derivedStateOf { frame.value; if (e.progress >= 0) 2 else if (e.mix != null) 1 else 0 } }; val left = mmss(((Dj.plan?.startA ?: 0.0) - sec) / e.decks[c].speed.coerceAtLeast(0.3))
    Slab(if (state == 2) "MIXING" else if (state == 1) "IN $left" else "MIX", state > 0, C.Violet, if (state == 2) "Mixing" else if (state == 1) "Mix planned in $left: change or call off" else "Mix: choose the place", modifier) { if (state == 1) places() else if (state == 0) { if (Dj.tracks[1 - c] == null) pick(1 - c) else if (!e.decks[c].playing) Dj.play(c) else places() } }
}

/** Held down, the best bit of another song joins in. A finger that slides to the left asks for its music, to the right for its vocals. */
@Composable
private fun PeakKey(frame: State<Long>, modifier: Modifier) {
    val now by remember { derivedStateOf { frame.value; Dj.engine.peak } }; val can = Dj.peak != null && Dj.peakReady && Dj.peak?.host == Dj.tracks[Dj.current()]?.id; val ways = listOf(2, 0, 1); val names = listOf("Music", "Auto", "Vocals")
    var way by remember { mutableStateOf(-1) }; DisposableEffect(Unit) { onDispose { if (way >= 0) Dj.peakUp() } }
    Box(modifier) {
        Box(Modifier.fillMaxSize().rubber(way >= 0, C.Violet, RoundedCornerShape(7.dp), 7.dp).alpha(if (can) 1f else 0.45f).pointerInput(Unit) {
            awaitEachGesture {
                val p = awaitFirstDown(); p.consume(); way = 1; Dj.peakDown(ways[1]); var end = p.uptimeMillis; var slid = false; var let = false
                try { while (true) { val e = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break; e.consume(); end = e.uptimeMillis; if (!e.pressed) { let = true; break }; val m = e.position.x - p.position.x; val w = if (m < -24.dp.toPx()) 0 else if (m > 24.dp.toPx()) 2 else 1; if (w != way) { way = w; slid = true; Dj.peakTurn(ways[w]) } } }
                finally { way = -1; Dj.peakUp(let && !slid && end - p.uptimeMillis <= 300) }
            }
        }.semantics { contentDescription = "Hold for Fill; slide left for music, right for vocals" }, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Lamp(now != 0, C.Violet); Text("FILL", style = body(12.sp, FontWeight.Bold, if (way >= 0) Color(0xFF07080D) else Color(0xFFE2E4EA)), modifier = Modifier.padding(top = 3.dp)) }
        }
        // What the finger can slide to.
        if (way >= 0) Row(Modifier.align(Alignment.TopEnd).offset(y = (-46).dp).requiredWidth(190.dp).height(40.dp).screen(RoundedCornerShape(9.dp)).border(1.dp, C.Violet.copy(alpha = .6f), RoundedCornerShape(9.dp)).padding(3.dp)) {
            names.forEachIndexed { n, t -> Box(Modifier.weight(1f).fillMaxHeight().then(if (n == way) Modifier.background(C.Violet, RoundedCornerShape(7.dp)) else Modifier), contentAlignment = Alignment.Center) { Text(t, style = body(12.sp, FontWeight.Bold, if (n == way) Color(0xFF07080D) else C.TextHi), maxLines = 1) } }
        }
    }
}

@Composable
private fun PlayKey(d: Int, size: Dp, pick: (Int) -> Unit) { val on = Dj.playing[d] && !Dj.paused; RoundKey(size, on, deckColor(d), "Deck ${"AB"[d]} ${if (on) "pause" else "play"}", { if (Dj.tracks[d] != null) Dj.play(d) else pick(d) }) { Ico(if (on) I.Pause else I.Play, it, size * .36f, filled = true) } }

@Composable
private fun CueKey(d: Int, size: Dp, pick: (Int) -> Unit) = RoundKey(size, false, deckColor(d), "Deck ${"AB"[d]} cue", { if (Dj.tracks[d] != null) Dj.cue(d) else pick(d) }) { Text("CUE", style = mono(11.sp, FontWeight.Bold, it)) }

// ---- the tools ----

/** A pad that works only while a finger is on it. */
@Composable
private fun Hold(text: String, d: Int, modifier: Modifier, desc: String, down: () -> Unit, up: () -> Unit) {
    var on by remember { mutableStateOf(false) }; val c = deckColor(d); val shape = RoundedCornerShape(9.dp)
    DisposableEffect(Unit) { onDispose { if (on) up() } }
    Box(
        modifier.rubber(on, c, shape).pointerInput(Unit) { detectTapGestures(onPress = { on = true; down(); tryAwaitRelease(); on = false; up() }) }
            .semantics { contentDescription = "Deck ${"AB"[d]} $desc, hold" },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = body(13.sp, FontWeight.Bold, if (on) Color(0xFF07080D) else C.TextHi), maxLines = 1) }
}

@Composable
private fun Cells(n: Int, cols: Int, modifier: Modifier, cell: @Composable (Int, Modifier) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (r in 0 until n / cols) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (c in 0 until cols) cell(r * cols + c, Modifier.weight(1f).fillMaxHeight()) }
    }
}

@Composable
private fun TempoPanel(d: Int, frame: State<Long>) {
    val k = Dj.engine.decks[d]
    val pct by remember(d) { derivedStateOf { frame.value; Math.round((k.tempo - 1) * 1000) / 10f } }
    val bpm by remember(d) { derivedStateOf { frame.value; k.info?.takeIf { it.sure }?.let { "%.1f".format(it.bpm * k.tempo) } ?: "–" } }
    var lock by remember(d) { mutableStateOf(k.keyLock) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(bpm, style = mono(24.sp, FontWeight.Bold, deckText(d))); Text(" BPM", style = body(11.sp, color = C.TextMid), modifier = Modifier.padding(bottom = 4.dp).weight(1f))
            Text("%+.1f%%".format(pct), style = mono(14.sp, FontWeight.Bold, if (abs(pct) < 0.05) C.TextMid else C.TextHi), modifier = Modifier.padding(bottom = 3.dp))
        }
        // Held for a moment, like a hand on the edge of the record: lines the beats up without changing the tempo.
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Bend("Hold back", d, -0.04, Modifier.weight(1f)); Bend("Push", d, 0.04, Modifier.weight(1f)) }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Rub("Key lock", lock, d, Modifier.weight(1f).fillMaxHeight(), "key lock") { lock = !lock; k.keyLock = lock }
            Rub("Reset", false, d, Modifier.weight(1f).fillMaxHeight(), "original tempo") { k.sync = false; k.tempo = 1.0 }
        }
    }
}

@Composable
private fun Bend(text: String, d: Int, by: Double, modifier: Modifier) {
    val k = Dj.engine.decks[d]; var on by remember { mutableStateOf(false) }; val shape = RoundedCornerShape(9.dp); val c = deckColor(d)
    Box(
        modifier.fillMaxHeight().rubber(on, c, shape)
            .pointerInput(d) { awaitEachGesture { awaitFirstDown().consume(); on = true; k.nudge = by; try { waitForUpOrCancellation() } finally { k.nudge = 0.0; on = false } } }
            .semantics { contentDescription = "Deck ${"AB"[d]} $text" },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = body(13.sp, FontWeight.Bold, if (on) Color(0xFF07080D) else C.TextHi)) }
}

@Composable
private fun CuePanel(d: Int) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Cells(8, 4, Modifier.weight(1f)) { n, m -> val at = Dj.cues[d][n]; Rub(at?.let { mmss(it) } ?: "Set ${n + 1}", at != null, d, m, "cue ${n + 1}", onLong = { Dj.cues[d][n] = null }) { Dj.hot(d, n) } }
        Text("Tap to set, tap again to jump there. Hold to clear.", style = body(11.sp, color = C.TextMid), maxLines = 1)
    }
}

private val BEATS = listOf(0.25 to "1/4", 0.5 to "1/2", 1.0 to "1", 2.0 to "2", 4.0 to "4", 8.0 to "8", 16.0 to "16", 32.0 to "32")

@Composable
private fun LoopPanel(d: Int, frame: State<Long>) {
    val k = Dj.engine.decks[d]
    val now by remember(d) { derivedStateOf { frame.value; val i = k.info; if (!k.loopOn || i == null) 0.0 else i.beatAt(k.loopOut) - i.beatAt(k.loopIn) } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Held: the song goes on underneath and is where it should be when the finger lifts.
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Hold to roll", style = body(11.sp, color = C.TextMid), modifier = Modifier.weight(0.9f))
            listOf(1.0 to "1", 0.5 to "1/2", 0.25 to "1/4", 0.125 to "1/8").forEach { (b, t) -> Hold(t, d, Modifier.weight(1f).fillMaxHeight(), "roll $t beat", { Dj.roll(d, b) }) { Dj.rollOff(d) } }
        }
        Cells(8, 4, Modifier.weight(2f)) { n, m -> Rub(BEATS[n].second, abs(now - BEATS[n].first) < 0.02, d, m, "loop ${BEATS[n].second} beats") { Dj.loop(d, BEATS[n].first) } }
        Cells(4, 4, Modifier.weight(1f)) { n, m ->
            when (n) {
                0 -> Rub("In", Dj.loopStart[d] != null, d, m, "loop start") { Dj.loopIn(d) }
                1 -> Rub(if (now > 0) "Exit" else "Out", now > 0, d, m, if (now > 0) "leave the loop" else "loop end") { Dj.loopOut(d) }
                2 -> Rub("Half", false, d, m, "half the loop") { Dj.loopScale(d, 0.5) }
                else -> Rub("Double", false, d, m, "double the loop") { Dj.loopScale(d, 2.0) }
            }
        }
    }
}

@Composable
private fun FxPanel(d: Int, frame: State<Long>) {
    val k = Dj.engine.decks[d]
    val on by remember(d) { derivedStateOf { frame.value; if (k.fxOn) k.fx else "" } }
    val amount by remember(d) { derivedStateOf { frame.value; k.fxAmount } }
    val beats by remember(d) { derivedStateOf { frame.value; k.fxBeats } }
    val all = listOf("echo" to "Echo", "reverb" to "Reverb", "flanger" to "Flanger", "gate" to "Gate"); val speeds = listOf(1f, 0.5f, 0.25f); var lock by remember(d) { mutableStateOf(k.fxOn) }; var now by remember(d) { mutableStateOf(k.fx) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth().height(42.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { all.forEach { (id, name) -> Slab(name, now == id, deckColor(d), "Deck ${"AB"[d]} $name", Modifier.weight(1f).fillMaxHeight(), small = true) { now = id; k.fx = id } } }
        fun set(x: Float, y: Float) { k.fxAmount = x; k.fxBeats = speeds[(y * 3).toInt().coerceIn(0, 2)] }
        Touch(d, amount, (speeds.indexOf(beats).coerceAtLeast(0) + 0.5f) / 3, on.isNotEmpty(), listOf("1", "1/2", "1/4"), Modifier.fillMaxWidth().weight(1f), { x, y -> k.fx = now; set(x, y); k.fxOn = true }, ::set) { if (!lock) k.fxOn = false }
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) { Text(if (lock) "Stays on" else "On while you touch the plate", style = body(12.sp, color = C.TextMid), modifier = Modifier.weight(1f).padding(start = 4.dp)); Slab("Lock", lock, deckColor(d), "Deck ${"AB"[d]} keep the effect on", Modifier.width(76.dp).fillMaxHeight(), small = true) { lock = !lock; k.fxOn = lock } }
    }
}
