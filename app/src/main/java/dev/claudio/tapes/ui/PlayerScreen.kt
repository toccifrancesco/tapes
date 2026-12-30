package dev.claudio.tapes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.claudio.design.TeColors
import dev.claudio.design.TeLabel
import dev.claudio.design.TeType
import dev.claudio.design.quietClickable
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.audio.Player
import dev.claudio.tapes.store.Tape
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun PlayerScreen(app: TapesApp, t: Tape, act: Actions) {
    val player = app.player
    val loaded by player.state.collectAsStateWithLifecycle()
    val on = loaded?.takeIf { it.address == t.address }
    val ms = on?.ms?.takeIf { it > 0 } ?: t.ms
    val playing = on?.playing == true
    val color = Color(t.shade)
    var hand by remember { mutableStateOf(false) }
    var push by remember { mutableFloatStateOf(0f) }
    var cut by remember(t.address) { mutableStateOf<LongRange?>(null) }
    BackHandler(cut != null) { cut = null }
    val frame = frames({ playing || hand || push != 0f || player.velocity != 0.0 }) {}
    val at = { frame.longValue; if (on != null) player.ms else t.position }
    val shown by remember(on, t.position) { derivedStateOf { at() / 1000 } }
    // Touched while it isn't on the player: it goes on it, still.
    val ready = { if (player.state.value?.address != t.address) player.load(t.address, t.position, play = false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(40.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().quietClickable { act.go(Screen.List) }.padding(horizontal = 16.dp), Alignment.Center) { TeLabel("‹ List", color = TeColors.White) }
            TeLabel(if (on?.failed == true) "Can't be played" else "−" + clock(ms - shown * 1000), Modifier.padding(end = 16.dp), if (on?.failed == true) TeColors.Signal else TeColors.Dim)
        }
        val text = clock(shown * 1000)
        Digits(text, if (text.length > 5) 72.dp else 88.dp, Modifier.padding(start = 12.dp).height(88.dp))
        Text(t.title, Modifier.padding(16.dp, 6.dp, 16.dp, 0.dp), style = TeType.title.copy(fontSize = 16.sp), color = TeColors.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().padding(16.dp, 5.dp, 16.dp, 8.dp), Arrangement.SpaceBetween) {
            TeLabel("${whenWas(t.startedAt)} · ${t.sort}")
            if (t.place != null) TeLabel("Map ›", Modifier.quietClickable { act.map(t) }, TeColors.White)
        }
        Wave(t, ms, color, at, cut, { cut = it }) { ready(); player.jump(it) }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            val d = minOf(maxWidth - 40.dp, maxHeight - 20.dp)
            Rocker(Modifier.align(Alignment.CenterStart), push) { if (it != 0f) ready(); push = it; player.wind(it) }
            Box(Modifier.size(d).spin({ ready(); hand = true; player.hold(true) }, { player.turn(it * 4.0) }, { hand = false; player.hold(false) }, act::tick).semantics { contentDescription = "Disc" }) {
                BigDisc(color, { frame.longValue; if (on != null) player.angle.toFloat() else 0f }, { frame.longValue; player.level }, Modifier.fillMaxSize())
            }
        }
        val c = cut
        Row(Modifier.fillMaxWidth().height(50.dp)) {
            val speed = on?.speed ?: 1f
            if (c == null) {
                Key(speedText(speed), null, Modifier.weight(1f).fillMaxHeight(), if (speed != 1f) color else KeyGrey, holdLabel = "Normal speed", onHold = { act.tick(); player.speed(1f) }) { ready(); player.speed(Player.SPEEDS[(Player.SPEEDS.indexOf(speed) + 1) % Player.SPEEDS.size]) }
                Key("Trim", null, Modifier.weight(1f).fillMaxHeight()) { cut = 0L..ms }
                Key("Text", null, Modifier.weight(1f).fillMaxHeight()) { act.go(Screen.Text) }
            } else {
                Key("Start here", null, Modifier.weight(1f).fillMaxHeight()) { act.tick(); val now = at(); cut = if (now < c.last - SHORT) now..c.last else c }
                Key("End here", null, Modifier.weight(1f).fillMaxHeight()) { act.tick(); val now = at(); cut = if (now > c.first + SHORT) c.first..now else c }
            }
        }
        Row(Modifier.fillMaxWidth().height(98.dp)) {
            val key = Modifier.weight(1f).fillMaxHeight()
            if (c == null) Key("10", Glyph.Back, key, holdLabel = "Flag before", onHold = { act.tick(); ready(); player.jump(t.marks.lastOrNull { it < at() - 1_000 } ?: 0) }) { ready(); player.by(-10_000) }
            else Key("Cancel", Glyph.No, key) { cut = null }
            Key(if (playing) "Pause" else "Play", if (playing) Glyph.Pause else Glyph.Play, key, color, holdLabel = "Stop", onHold = { act.stopPlaying() }) { if (on != null) player.toggle() else act.play(t) }
            if (c == null) {
                Key("10", Glyph.On, key, holdLabel = "Next flag", onHold = { act.tick(); ready(); t.marks.firstOrNull { it > at() + 200 }?.let(player::jump) }) { ready(); player.by(10_000) }
                Key("Flag", Glyph.Flag, key, holdLabel = "Remove this flag", onHold = { act.unflag(t, at()) }) { act.flag(t, at()) }
            } else {
                Key("Hear it", Glyph.In, key) { ready(); player.jump(c.first); player.play() }
                Key("Save copy", Glyph.Yes, key, if (c.first == 0L && c.last >= ms) KeyGrey else TeColors.White, if (c.first == 0L && c.last >= ms) TeColors.Dim else TeColors.Black) { if (c.first != 0L || c.last < ms) { cut = null; act.trim(t, c.first, c.last) } }
            }
        }
    }
}

private const val SHORT = 300L

private fun speedText(v: Float) = (if (v * 2 % 1 == 0f) "%.1f" else "%.2f").format(java.util.Locale.ROOT, v) + "×"

/** The whole recording: touch it to go there. Flags are white marks on top, and pull a finger that lands close. When cutting, the ends can be dragged. */
@Composable
private fun Wave(t: Tape, ms: Long, color: Color, at: () -> Long, cut: LongRange?, onCut: (LongRange) -> Unit, go: (Long) -> Unit) {
    val now by rememberUpdatedState(cut); val then by rememberUpdatedState(onCut); val jump by rememberUpdatedState(go)
    // Its ends are at the edges of the screen, where Android listens for "back": not here.
    Canvas(Modifier.fillMaxWidth().height(64.dp).systemGestureExclusion().semantics { contentDescription = "Waveform" }.pointerInput(t.address, ms, t.flags) {
        awaitEachGesture {
            val down = awaitFirstDown(); down.consume()
            fun time(x: Float) = (x / size.width * ms).toLong().coerceIn(0, maxOf(0, ms - 1))
            fun x(v: Long) = v.toFloat() / ms * size.width
            val near = 24.dp.toPx(); val c = now
            val end = if (c == null) 0 else { val a = abs(down.position.x - x(c.first)); val b = abs(down.position.x - x(c.last)); if (minOf(a, b) > near) 0 else if (a < b) 1 else 2 }
            fun move(px: Float) {
                val r = now
                if (end == 1 && r != null) then(time(px).coerceAtMost(r.last - SHORT).coerceAtLeast(0)..r.last)
                else if (end == 2 && r != null) then(r.first..(px / size.width * ms).toLong().coerceIn(r.first + SHORT, ms))
                else jump(t.marks.minByOrNull { abs(x(it) - px) }?.takeIf { abs(x(it) - px) < 8.dp.toPx() } ?: time(px))
            }
            move(down.position.x)
            while (true) { val e = awaitPointerEvent().changes.first(); if (e.position != e.previousPosition) move(e.position.x); e.consume(); if (!e.pressed) break }
        }
    }) {
        val n = 78; val w = size.width; val h = size.height; val pos = if (ms > 0) at().toFloat() / ms else 0f; val wave = t.wave
        // As tall as its own loudest moment lets it be: quiet recordings have a shape too.
        val top = maxOf(48, wave?.maxOfOrNull { it.toInt() and 255 } ?: 0).toFloat()
        for (i in 0 until n) {
            var m = 0
            if (wave != null && wave.isNotEmpty()) for (k in i * wave.size / n..maxOf(i * wave.size / n, (i + 1) * wave.size / n - 1)) m = maxOf(m, wave[k.coerceAtMost(wave.size - 1)].toInt() and 255)
            val b = maxOf(1.5.dp.toPx(), m / top * h * .86f); val mid = (i + .5f) / n
            val inside = cut == null || mid * ms in cut.first.toFloat()..cut.last.toFloat()
            drawRect(if (!inside) TeColors.Line else if (mid < pos) color else Color(0xFF6A6A6A), Offset(i * w / n + .5.dp.toPx(), (h - b) / 2), Size(w / n - 1.dp.toPx(), b))
        }
        for (f in t.marks) drawRect(Color.White, Offset(f.toFloat() / ms * w - .75.dp.toPx(), 0f), Size(1.5.dp.toPx(), h * .2f))
        if (cut != null) for ((k, v) in listOf(cut.first, cut.last).withIndex()) { val x = (v.toFloat() / ms * w); val g = 5.dp.toPx(); drawRect(color, Offset(if (k == 0) x else x - g, 0f), Size(g, h)) }
        drawRect(Color.White, Offset((pos * w - 1.dp.toPx()).coerceIn(0f, w - 2.dp.toPx()), 0f), Size(2.dp.toPx(), h))
    }
}

/** On the left edge: push it up to go forwards, down to go back. It springs back by itself. */
@Composable
private fun Rocker(modifier: Modifier, push: Float, onPush: (Float) -> Unit) {
    val to by rememberUpdatedState(onPush)
    Box(modifier.offset(y = (-70).dp).size(44.dp, 130.dp).systemGestureExclusion().semantics { contentDescription = "Wind" }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(); down.consume()
            while (true) { val e = awaitPointerEvent().changes.first(); e.consume(); if (!e.pressed) break; to(((down.position.y - e.position.y) / 70.dp.toPx()).coerceIn(-1f, 1f)) }
            to(0f)
        }
    }) { Box(Modifier.align(Alignment.CenterStart).offset { IntOffset(0, (-push * 16.dp.toPx()).roundToInt()) }.size(16.dp, 104.dp).background(TeColors.White)) }
}

/** A finger turning the disc. [turn] is told in turns. */
@Composable
private fun Modifier.spin(onStart: () -> Unit, turn: (Double) -> Unit, end: () -> Unit, tick: () -> Unit): Modifier {
  val start by rememberUpdatedState(onStart)
  return pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val c = Offset(size.width / 2f, size.height / 2f)
        if (hypot(down.position.x - c.x, down.position.y - c.y) > size.width / 2f) return@awaitEachGesture
        down.consume(); start()
        fun angle(o: Offset) = atan2(o.y - c.y, o.x - c.x).toDouble()
        var a = angle(down.position); var since = 0.0
        try {
            while (true) {
                val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                e.consume(); if (!e.pressed || e.changedToUp()) break
                val b = angle(e.position); var d = b - a; if (d > PI) d -= 2 * PI; if (d < -PI) d += 2 * PI
                a = b; turn(d / (2 * PI)); since += abs(d)
                if (since > PI / 12) { since = 0.0; tick() }
            }
        } finally { end() }
    }
}
}
