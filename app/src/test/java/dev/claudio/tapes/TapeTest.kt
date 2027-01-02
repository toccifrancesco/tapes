package dev.claudio.tapes

import dev.claudio.sound.Trail
import dev.claudio.sound.Loud
import dev.claudio.sound.Outline
import dev.claudio.sound.ui.Glide
import dev.claudio.tapes.domain.Names
import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.store.Tape
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the tape on the screen is drawn from. */
class TapeTest {
    @Test fun loudness() {
        for (l in listOf(Loud.Live, Loud.of(ByteArray(900) { (it % 200).toByte() }), Loud.of(null))) { assertEquals(1f, l[255], .001f); assertEquals(0f, l[0], 0f); for (i in 1..255) assertTrue(l[i] >= l[i - 1]) }
        // While recording: 7 dB from the most is still not at the top, 30 dB under is low. The level is the square of the byte.
        assertTrue(Loud.Live[170] < .76f); assertTrue(Loud.Live[45] < .25f)
        // Somebody who always speaks loud isn't all of one colour.
        val r = java.util.Random(2); val loud = ByteArray(2_000) { (150 + r.nextInt(100)).toByte() }; val l = Loud.of(loud); val seen = IntArray(8); for (b in loud) seen[(l[b.toInt() and 255] * 8).toInt().coerceAtMost(7)]++
        assertTrue(seen.toList().toString(), seen.count { it > 200 } >= 4)
        // One bang in a quiet recording doesn't flatten it; silence alone isn't blown up.
        val quiet = ByteArray(1_200) { if (it == 7) -1 else (60 + it % 30).toByte() }; assertTrue(Loud.of(quiet).top in 85..90); assertTrue(Loud.of(quiet)[80] > .75f)
        assertEquals(40, Loud.of(ByteArray(500) { 3 }).top); assertEquals(0f, Loud.of(ByteArray(500) { 3 })[3], .0f); Loud.of(null)[9]; Loud.of(ByteArray(0))[9]; assertEquals(255, Loud.of(ByteArray(30) { -1 }).top)
    }

    /** Every peak is in exactly one bar, whichever there are more of. */
    @Test fun peaks() {
        val w = ByteArray(1_003) { if (it == 500) 99 else 1 }
        for (n in listOf(1L, 45L, 1_003L)) assertEquals(1, (0 until n).count { Loud.peak(w, it, n) == 99 })
        val few = byteArrayOf(5, 9); assertEquals(listOf(5, 5, 9, 9), (0L until 4).map { Loud.peak(few, it, 4) })
        assertEquals(0, Loud.peak(few, -1, 4)); assertEquals(0, Loud.peak(few, 4, 4)); assertEquals(0, Loud.peak(ByteArray(0), 0, 4))
        // Three hours.
        val long = ByteArray(216_000) { (it % 251).toByte() }; assertEquals((215_998 % 251).coerceAtLeast(215_999 % 251), Loud.peak(long, 107_999, 108_000))
    }

    /** Small, it still has a shape: talk with pauses isn't a wall, an even sound is even, silence is nothing. */
    @Test fun outline() {
        val r = java.util.Random(4); val talk = ByteArray(1_200) { (if (r.nextInt(3) == 0) 12 else 90 + r.nextInt(120)).toByte() }
        val o = Outline(talk).of(50); assertEquals(1f, o.max(), .01f); assertTrue(o.min() < .5f); assertTrue(o.toSet().size > 30)
        val even = Outline(ByteArray(1_200) { (150 + it % 3).toByte() }).of(50); assertTrue(even.min() > .95f)
        val late = Outline(ByteArray(1_000) { (if (it < 500) 30 else 180).toByte() }).of(10); assertTrue(late.take(5).all { it < .2f }); assertTrue(late.drop(5).all { it > .95f })
        assertEquals(0f, Outline(ByteArray(90)).of(50).max(), 0f); assertEquals(0f, Outline(null).of(50).max(), 0f); assertEquals(50, Outline(byteArrayOf(9, 90)).of(50).size)
    }

    @Test fun trail() {
        val t = Trail(); assertEquals(-1, t[0]); for (i in 0 until 2_000) t.add(i % 256)
        assertEquals(1_999 % 256, t[1_999]); assertEquals(-1, t[2_000]); assertEquals(-1, t[-1]); assertEquals(-1, t[1_300]); assertEquals(1_500 % 256, t[1_500]); t.clear(); assertEquals(-1, t[0])
    }

    @Test fun fine() { assertArrayEquals(byteArrayOf(4, -1), Tape.fine(byteArrayOf(1, 4, -1, 2), 2)); assertArrayEquals(byteArrayOf(1, 2), Tape.fine(byteArrayOf(1, 2), 1)) }

    /** The sound is told in steps of 20 ms, the screen runs at 120: no step is seen, and it never falls behind. */
    @Test fun runsEvenly() {
        for (pace in listOf(1.0, 3.0, .5)) {
            val g = Glide(); var was = Double.NaN; var least = 9.0; var most = 0.0
            for (f in 0 until 1_200) { val now = f / 120.0; val told = (now * 50).toInt() / 50.0 * pace; val at = g.move(1 / 120f, told, pace); if (f > 120) { least = minOf(least, at - was); most = maxOf(most, at - was); assertTrue(abs(at - now * pace) < .03 * pace) }; was = at }
            assertTrue("$pace: $least $most", least > pace / 120 * .8 && most < pace / 120 * 1.2)
        }
        val g = Glide(); g.move(.01f, 5.0, 1.0); assertEquals(90.0, g.move(.01f, 90.0, 1.0), 0.0)
    }

    @Test fun whoseFile() {
        for (p in Profile.entries) assertTrue(Names.isOurs(Names.automatic(p, 1_700_000_000_000) + ".m4a"))
        assertTrue(Names.isOurs("Audio 2026-12-30 18.20 (1).flac")); assertTrue(Names.isOurs("Voice 2026-12-30 18.20 cut.mp3"))
        for (n in listOf("Recording 2026-12-30 18.20.m4a", "Audio.m4a", "Audio 2026-12-30.m4a", "My Audio 2026-12-30 18.20.m4a")) assertFalse(n, Names.isOurs(n))
    }
}
