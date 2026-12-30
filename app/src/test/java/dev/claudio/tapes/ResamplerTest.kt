package dev.claudio.tapes

import dev.claudio.tapes.audio.Resampler
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResamplerTest {
    private fun run(rate: Int, hz: Int, ch: Int = 2): FloatArray {
        val got = ArrayList<Float>(); val r = Resampler(rate, 16_000, ch) { s, n -> for (i in 0 until n) got += s[i] }
        val s = ShortArray(rate * ch) { (16_384 * sin(2 * PI * hz * (it / ch) / rate)).toInt().toShort() }
        for (i in s.indices step 1_001 * ch) { val b = s.copyOfRange(i, minOf(s.size, i + 1_001 * ch)); r.feed(b, b.size / ch) }
        r.finish(); return got.toFloatArray()
    }

    @Test fun keepsVoicesAndCutsTheRest() {
        for (rate in listOf(48_000, 44_100, 24_000, 16_000, 8_000)) {
            val s = run(rate, 1_000, if (rate == 24_000) 1 else 2)
            assertEquals("$rate", 16_000.0, s.size.toDouble(), 2.0)
            // Still the same wave, at the same place.
            for (i in 1_000 until 15_000) assertEquals("$rate at $i", .5 * sin(2 * PI * 1_000 * i / 16_000), s[i].toDouble(), .004)
        }
        for (hz in listOf(9_500, 12_000, 15_000)) assertTrue("$hz", run(48_000, hz).drop(1_000).dropLast(1_000).maxOf { abs(it) } < .003)
    }
}
