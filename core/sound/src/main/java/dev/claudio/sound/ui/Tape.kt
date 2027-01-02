package dev.claudio.sound.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.claudio.design.TeColors
import dev.claudio.design.TeType
import dev.claudio.sound.Loud
import dev.claudio.sound.Outline
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor

/** From a whisper to a shout. */
private val Heat = arrayOf(Color(0xFF8A5CFF), Color(0xFF2E6BFF), Color(0xFF00B4FF), Color(0xFF2BD94A), Color(0xFFFFC21A), Color(0xFFFF4F00), Color(0xFFFF2E2E))
private val Cold = Array(Heat.size) { lerp(Color.Black, Heat[it], .42f) }
private fun step(l: Float) = (l * 8).toInt().coerceIn(0, Heat.size - 1)

/** The tape: [A_SECOND] bars for each second, as wide as the sound is loud. */
private const val A_SECOND = 10
private val Step = 7.dp
private val Thick = 4.4.dp
/** At its widest, of the whole screen. */
private const val WIDE = .28f

/** Follows a place that is told in steps, as the sound goes out in blocks, so that the eye sees it run evenly. In seconds. */
class Glide {
    var at = Double.NaN
        private set

    /** [pace]: seconds of sound in a second. [quick]: a finger is on it, and must not wait. */
    fun move(dt: Float, to: Double, pace: Double, quick: Boolean = false): Double {
        val next = at + pace * dt
        at = if (at.isNaN() || abs(to - next) > .3) to else next + (to - next) * (1 - exp(-dt / if (quick) .02 else .12))
        return at
    }
    fun put(to: Double) { at = to }
}

private fun DrawScope.bar(cx: Float, y: Float, l: Float, color: Color) { val w = maxOf(5.dp.toPx(), l * size.width * WIDE); drawRect(color, Offset(cx - w / 2, y), Size(w, Thick.toPx())) }

private val pennant = Path()
/** A little flag to the right of [x], hanging from [y]. */
private fun DrawScope.pennant(x: Float, y: Float, long: Float, tall: Float, color: Color) { pennant.rewind(); pennant.moveTo(x, y); pennant.lineTo(x + long, y + tall / 2); pennant.lineTo(x, y + tall); pennant.close(); drawPath(pennant, color) }

/** A line across the tape, a flag and what it says beside it. */
private fun DrawScope.mark(y: Float, text: String, measure: TextMeasurer, color: Color) {
    val half = size.width * WIDE / 2; val cx = size.width / 2; val x = cx + half + 8.dp.toPx()
    drawRect(color, Offset(cx - half - 4.dp.toPx(), y - 1.dp.toPx()), Size(half * 2 + 12.dp.toPx(), 2.dp.toPx()))
    drawRect(color, Offset(x, y - 1.dp.toPx()), Size(2.dp.toPx(), 17.dp.toPx())); pennant(x, y - 1.dp.toPx(), 15.dp.toPx(), 10.dp.toPx(), color)
    drawText(measure.measure(text, TeType.label.copy(fontSize = 11.sp, letterSpacing = 0.sp)), color, Offset(x + 20.dp.toPx(), y - 3.dp.toPx()))
}

/** While recording: what is heard is written on the line at the bottom, and goes up. Nothing on it yet: only where it will run. [peak]: see [dev.claudio.sound.Trail]. */
@Composable
fun LiveTape(peak: (Int) -> Int, at: () -> Double, marks: List<Long>, on: Boolean, modifier: Modifier) {
    val measure = rememberTextMeasurer(16)
    Canvas(modifier.clipToBounds().semantics { contentDescription = "Tape" }) {
        val now = at(); val cx = size.width / 2; val step = Step.toPx(); val line = size.height - 16.dp.toPx()
        val first = floor(now * A_SECOND).toInt(); val part = ((now * A_SECOND) - first).toFloat()
        var i = 0
        while (true) {
            val q = first - i; val y = line - (i + part) * step - Thick.toPx(); i++
            if (y < -step) break
            if (q < 0) drawRect(KeyLine, Offset(cx - 1.5.dp.toPx(), y), Size(3.dp.toPx(), 3.dp.toPx()))
            else { val v = maxOf(peak(q * 2), peak(q * 2 + 1)); if (v >= 0) { val l = Loud.Live[v]; bar(cx, y, l, Heat[step(l)]) } }
        }
        for (m in marks) { val y = line - ((now - m / 1000.0) * A_SECOND * step).toFloat(); if (y > 4.dp.toPx() && y <= line) mark(y, clock(m), measure, Color.White) }
        val half = size.width * WIDE / 2 + 14.dp.toPx()
        drawRect(if (on) TeColors.Signal else KeyLine, Offset(cx - half, line), Size(half * 2, 3.dp.toPx()))
    }
}
private val KeyLine = Color(0xFF3C3C3C)

/**
 * In the player: it runs up through the white line, where the sound is now. What is to come is below, darker. [open], from 0 to 1: the
 * recording's own colour gives way to those of the sound, from the line outwards. Outside of [cut] there is no colour.
 * A finger pulls it: [pull] is told the seconds; [tap] where it was only touched, in ms from the line.
 */
@Composable
fun RunningTape(wave: ByteArray?, loud: Loud, ms: Long, own: Color, at: () -> Double, open: () -> Float, marks: List<Long>, cut: LongRange?, hold: (Boolean) -> Unit, pull: (Double) -> Unit, tap: (Long) -> Unit, tick: () -> Unit, modifier: Modifier) {
    val measure = rememberTextMeasurer(16)
    val held by rememberUpdatedState(hold); val pulled by rememberUpdatedState(pull); val tapped by rememberUpdatedState(tap)
    Canvas(modifier.clipToBounds().semantics { contentDescription = "Tape" }.pointerInput(Unit) {
        val second = Step.toPx() * A_SECOND
        awaitEachGesture {
            val down = awaitFirstDown(); down.consume(); held(true)
            var y = down.position.y; var far = 0f; var since = 0f; var last = down.uptimeMillis
            try {
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    e.consume(); last = e.uptimeMillis; if (!e.pressed || e.changedToUp()) break
                    val d = e.position.y - y; y = e.position.y; far += abs(d); since += abs(d)
                    if (d != 0f) pulled(-d / second.toDouble())
                    if (since > second) { since = 0f; tick() }
                }
            } finally { held(false) }
            if (far < viewConfiguration.touchSlop && last - down.uptimeMillis < 400) tapped(((down.position.y - size.height * LINE) / second * 1000).toLong())
        }
    }) {
        val now = at(); val cx = size.width / 2; val step = Step.toPx(); val line = size.height * LINE; val k = open()
        val first = floor(now * A_SECOND).toInt(); val part = ((now * A_SECOND) - first).toFloat()
        val n = ms * A_SECOND / 1000 + 1; val up = (line / step).toInt() + 2; val below = ((size.height - line) / step).toInt() + 2
        if (wave != null) for (i in -up..below) {
            val q = first + i.toLong(); if (q < 0 || q >= n) continue
            val l = loud[Loud.peak(wave, q, n)]; val s = step(l); val gone = i <= 0
            val t = q * 1000 / A_SECOND
            val c = if (cut != null && t !in cut) TeColors.Line else if (k >= 1f) (if (gone) Heat[s] else Cold[s]) else {
                val own1 = if (gone) own else lerp(Color.Black, own, .42f)
                lerp(own1, if (gone) Heat[s] else Cold[s], ((k * 1.5f - abs(i) / up.toFloat()) * 2f).coerceIn(0f, 1f))
            }
            bar(cx, line + (i - part) * step, l, c)
        }
        fun place(t: Long) = line + ((t / 1000.0 - now) * A_SECOND * step).toFloat()
        for (m in marks) { val y = place(m); if (y > 4.dp.toPx() && y < size.height - 14.dp.toPx()) mark(y, clock(m), measure, if (m / 1000.0 <= now + .05) Color.White else Color(0xFF9A9A9A)) }
        if (cut != null) { mark(place(cut.first), "START", measure, own); mark(place(cut.last), "END", measure, own) }
        val half = size.width * WIDE / 2 + 14.dp.toPx(); val g = 11.dp.toPx()
        drawRect(Color.White, Offset(cx - half, line - 1.5.dp.toPx()), Size(half * 2, 3.dp.toPx())); pennant(cx - half - g, line - g * .65f, g, g * 1.3f, Color.White)
    }
}
/** How far down the line is. */
private const val LINE = .48f
private const val SHORT = 300L

/** The whole recording, upright and small, in its own colour: touch it to go there. Flags pull a finger that lands close. When cutting, the ends can be dragged. */
@Composable
fun WholeTape(wave: ByteArray?, marks: List<Long>, ms: Long, own: Color, at: () -> Double, cut: LongRange?, onCut: (LongRange) -> Unit, go: (Long) -> Unit, modifier: Modifier) {
    val now by rememberUpdatedState(cut); val then by rememberUpdatedState(onCut); val jump by rememberUpdatedState(go)
    val edge = 12.dp; val outline = remember(wave) { Outline(wave) }
    Canvas(modifier.semantics { contentDescription = "Whole recording" }.pointerInput(ms, marks) {
        val e0 = edge.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(); down.consume()
            val long = size.height - 2 * e0
            fun time(y: Float) = ((y - e0) / long * ms).toLong().coerceIn(0, ms)
            fun y(v: Long) = e0 + v.toFloat() / ms * long
            val near = 24.dp.toPx(); val c = now
            val end = if (c == null) 0 else { val a = abs(down.position.y - y(c.first)); val b = abs(down.position.y - y(c.last)); if (minOf(a, b) > near) 0 else if (a < b) 1 else 2 }
            fun move(p: Float) {
                val r = now
                if (end == 1 && r != null) then(time(p).coerceAtMost(r.last - SHORT).coerceAtLeast(0)..r.last)
                else if (end == 2 && r != null) then(r.first..time(p).coerceAtLeast(r.first + SHORT).coerceAtMost(ms))
                else jump(marks.minByOrNull { abs(y(it) - p) }?.takeIf { abs(y(it) - p) < 8.dp.toPx() } ?: time(p).coerceAtMost(maxOf(0, ms - 1)))
            }
            move(down.position.y)
            while (true) { val e = awaitPointerEvent().changes.first(); if (e.position != e.previousPosition) move(e.position.y); e.consume(); if (!e.pressed) break }
        }
    }) {
        if (ms <= 0) return@Canvas
        val e0 = edge.toPx(); val long = size.height - 2 * e0; val cx = size.width / 2; val n = (long / 4.dp.toPx()).toInt().coerceAtLeast(1); val bars = outline.of(n)
        val pos = (at() * 1000 / ms).toFloat(); val dim = lerp(Color.Black, own, .38f); val wide = 26.dp.toPx()
        for (i in 0 until n) {
            val w = maxOf(2.dp.toPx(), bars[i] * wide); val f = (i + .5f) / n
            drawRect(if (cut != null && (f * ms).toLong() !in cut) TeColors.Line else if (f < pos) own else dim, Offset(cx - w / 2, e0 + i * long / n), Size(w, 2.6.dp.toPx()))
        }
        for (m in marks) { val y = e0 + m.toFloat() / ms * long; drawRect(Color.White, Offset(cx - wide / 2 - 1.dp.toPx(), y - 1.dp.toPx()), Size(wide + 2.dp.toPx(), 2.dp.toPx())); pennant(cx + wide / 2 + 1.dp.toPx(), y - 5.dp.toPx(), 8.dp.toPx(), 8.dp.toPx(), Color.White) }
        if (cut != null) for (v in listOf(cut.first, cut.last)) { val y = e0 + v.toFloat() / ms * long; drawRect(own, Offset(0f, y - 2.5.dp.toPx()), Size(size.width, 5.dp.toPx())) }
        drawRect(Color.White, Offset(cx - wide / 2 - 5.dp.toPx(), e0 + pos.coerceIn(0f, 1f) * long - 1.5.dp.toPx()), Size(wide + 10.dp.toPx(), 3.dp.toPx()))
    }
}

/** In the list: lying down, in one colour, with its flags. [at], from 0 to 1: how far it has been played, or less than 0 if it isn't on the player. */
@Composable
fun LyingTape(wave: ByteArray?, marks: List<Long>, ms: Long, own: Color, at: () -> Float, modifier: Modifier) {
    val outline = remember(wave) { Outline(wave) }
    Canvas(modifier) {
        val n = (size.width / 5.dp.toPx()).toInt().coerceAtLeast(1); val bars = outline.of(n); val h = size.height - 12.dp.toPx(); val mid = size.height / 2 + 2.dp.toPx(); val pos = at(); val dim = lerp(Color.Black, own, .4f)
        for (i in 0 until n) {
            val b = maxOf(2.dp.toPx(), bars[i] * h)
            drawRect(if (pos < 0 || (i + .5f) / n < pos) own else dim, Offset(i * size.width / n, mid - b / 2), Size(3.2.dp.toPx(), b))
        }
        if (ms > 0) for (m in marks) { val x = m.toFloat() / ms * size.width; drawRect(Color.White, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height)); pennant(x + 1.dp.toPx(), 0f, 8.dp.toPx(), 7.dp.toPx(), Color.White) }
        if (pos >= 0) drawRect(Color.White, Offset((pos * size.width - 1.dp.toPx()).coerceAtLeast(0f), 4.dp.toPx()), Size(2.dp.toPx(), size.height - 4.dp.toPx()))
    }
}
