package dev.claudio.tapes

import dev.claudio.tapes.audio.Pcm
import dev.claudio.tapes.audio.Reel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelTest {
    private val sr = 48_000

    private inner class Tone(seconds: Int, val hz: Int = 440, override val channels: Int = 2) : Pcm {
        override val rate = sr
        override val frames = seconds * sr.toLong()
        @Volatile var ready = true
        fun at(i: Long) = if (i in 0 until frames) (10_000 * sin(2 * PI * hz * i / sr)).toInt().toShort() else 0
        override fun read(from: Long, count: Int, into: ShortArray): Boolean {
            for (i in 0 until count) for (c in 0 until channels) into[i * channels + c] = if (ready) at(from + i) else 0
            return ready
        }
    }

    private fun Reel.run(seconds: Double, ch: Int = 2, each: (Int) -> Unit = {}): ShortArray {
        val out = ArrayList<Short>(); val b = ShortArray(block * ch)
        repeat((seconds * 50).toInt()) { each(it); next(b); for (i in b.indices step ch) out += b[i] }
        return out.toShortArray()
    }

    /** Rising through zero, per second. */
    private fun pitch(s: ShortArray): Double { var n = 0; for (i in 1 until s.size) if (s[i - 1] < 0 && s[i] >= 0) n++; return n * sr.toDouble() / s.size }
    /** The biggest step from a sample to the next: a click shows here. A 440 Hz tone at 10000 has 576. */
    private fun step(s: ShortArray) = (1 until s.size).maxOf { abs(s[it] - s[it - 1]) }

    @Test fun startsSteadyAndExact() {
        val t = Tone(10); val r = Reel(t).apply { playing = true }
        val s = r.run(2.0)
        assertTrue("it climbs", pitch(s.copyOf(2_400)) < 300); assertTrue(step(s) < 620)
        val at = r.position.toLong(); val b = ShortArray(r.block * 2); r.next(b)
        assertArrayEquals(ShortArray(r.block) { t.at(at + it) }, ShortArray(r.block) { b[it * 2] })
        assertEquals(1.0, r.velocity, 0.0)
        r.playing = false
        val end = r.run(1.5); assertTrue("no click", step(end) < 620); assertEquals(0, end.last().toInt()); assertTrue(r.still)
        assertTrue("it sags", pitch(end.copyOfRange(4_800, 9_600)) in 60.0..330.0)
    }

    @Test fun speedKeepsThePitch() {
        for (ch in 1..2) for (v in listOf(.5f, .75f, 1.25f, 1.5f, 2f, 3f)) {
            val r = Reel(Tone(30, channels = ch)).apply { playing = true }
            r.run(2.0, ch); r.speed = v
            val from = r.position; val s = r.run(4.0, ch)
            assertEquals("time at $v", 4.0 * v, (r.position - from) / sr, .05 * v)
            assertEquals("pitch at $v", 440.0, pitch(s), 4.0)
            assertTrue("clicks at $v: ${step(s)}", step(s) < 700)
            r.speed = 1f; val back = r.run(.5, ch); assertTrue(step(back) < 700)
        }
    }

    @Test fun likeARealTape() {
        val r = Reel(Tone(30)).apply { kept = false; playing = true; speed = 1.5f }
        r.run(2.0); assertEquals(660.0, pitch(r.run(2.0)), 5.0)
    }

    @Test fun byHand() {
        val r = Reel(Tone(60)).apply { jumpTo(sr * 20L); playing = true }
        r.run(2.0); r.held = true
        val stop = r.run(.6); assertTrue(step(stop) < 700); assertEquals(0.0, r.velocity, .001); assertFalse(r.still)
        // One turn back in two seconds: four seconds of sound.
        val from = r.position
        r.run(2.0) { r.turn(-.04) }; r.run(.5)
        assertEquals(-4.0, (r.position - from) / sr, .02)
        r.held = false; r.run(1.5); assertEquals(1.0, r.velocity, 0.0)
        // A flick runs on.
        r.playing = false; r.run(1.0); r.held = true; r.run(.3) { r.turn(.12) }; r.held = false
        val f = r.position; r.run(3.0); assertTrue((r.position - f) / sr in 2.0..8.0); assertTrue(r.still)
    }

    @Test fun winding() {
        val r = Reel(Tone(300)); r.wind = 1f; r.run(5.0); assertEquals(165.0, r.position / sr, 8.0)
        r.wind = -.2f; val p = r.position; r.run(2.0); assertTrue(r.position < p)
        r.wind = -1f; r.run(10.0); assertEquals(0.0, r.position, 0.0); r.wind = 0f; r.run(1.0); assertTrue(r.still)
    }

    @Test fun endAndWaiting() {
        val t = Tone(3); val r = Reel(t); r.jumpTo(sr * 2L); r.playing = true; t.ready = false
        val b = ShortArray(r.block * 2); repeat(20) { assertFalse(r.next(b)) }; assertEquals(sr * 2.0, r.position, 0.0)
        t.ready = true; r.run(1.5); assertTrue(r.ended); assertFalse(r.playing)
    }
}
