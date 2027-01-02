package dev.claudio.sound

import kotlin.math.log10

/**
 * How loud things look, from 0 to 1, from the peaks as they are kept (one byte, the square root of the level). In decibels, as ears hear.
 */
class Loud private constructor(val top: Int, private val table: FloatArray) {
    operator fun get(v: Int): Float = table[v.coerceIn(0, 255)]

    companion object {
        private fun db(v: Int, top: Int, span: Float) = if (v <= 0) 0f else (1 + 40 * log10(v / top.toFloat()) / span).coerceIn(0f, 1f)

        /** While recording nobody knows how loud it will get: full scale, and only what is close to too much is at the top. */
        val Live = Loud(255, FloatArray(256) { val l = db(it, 255, 54f); l * l })

        /**
         * A recording against itself: half how loud a moment is, down to 40 dB under its loud ones, and half how many of its moments are
         * quieter. Otherwise one that is mostly loud would have a single colour. A bang alone doesn't flatten the rest, and silence doesn't count.
         */
        fun of(wave: ByteArray?): Loud {
            val many = IntArray(256); if (wave != null) for (b in wave) many[b.toInt() and 255]++
            var left = (wave?.size ?: 0) / 50; var v = 255
            while (v > 0 && left >= many[v]) { left -= many[v]; v-- }
            val top = if (wave == null || wave.isEmpty()) 255 else v.coerceAtLeast(40)
            val sounds = (0..255).sumOf { if (db(it, top, 40f) > 0f) many[it] else 0 }; var under = 0
            return Loud(top, FloatArray(256) { val l = db(it, top, 40f); if (l > 0f) under += many[it]; if (l <= 0f) 0f else if (sounds == 0) l else (l + under / sounds.toFloat()) / 2 })
        }

        /** The loudest in step [i] of [n], the whole being [wave]. */
        fun peak(wave: ByteArray, i: Long, n: Long): Int {
            if (i < 0 || i >= n || wave.isEmpty()) return 0
            val a = (i * wave.size / n).toInt(); val b = ((i + 1) * wave.size / n).toInt().coerceIn(a + 1, wave.size)
            var m = 0; for (k in a until b) m = maxOf(m, wave[k].toInt() and 255)
            return m
        }
    }
}

/**
 * A whole recording in a few bars, from 0 to 1. Each stands for many seconds, and in many seconds there is always something loud: the
 * loudest alone would make a wall. So it is half what that stretch is like and half one moment of it, and the quietest bar is always short.
 */
class Outline(private val wave: ByteArray?) {
    private var bars = FloatArray(0)

    fun of(n: Int): FloatArray {
        if (bars.size == n) return bars
        val w = wave; if (w == null || w.isEmpty()) return FloatArray(n).also { bars = it }
        val loud = Loud.of(w)
        fun mean(a: Int, b: Int): Float { var m = 0f; for (k in a until b) m += loud[w[k].toInt() and 255]; return m / (b - a) }
        val v = FloatArray(n) { i ->
            val a = (i.toLong() * w.size / n).toInt().coerceAtMost(w.size - 1); val b = ((i + 1L) * w.size / n).toInt().coerceIn(a + 1, w.size)
            val moment = ((b - a) / 10).coerceAtLeast(1); val at = a + (b - a - moment) / 2
            (mean(a, b) + mean(at, at + moment)) / 2
        }
        // Silence stays silence, and an even sound stays even: small differences aren't made big.
        val top = v.max(); val range = maxOf(top - v.min(), .35f)
        return FloatArray(n) { if (top <= 0f) 0f else (1 - (top - v[it]) / range * .88f).coerceIn(0f, 1f) * minOf(1f, top * 2) }.also { bars = it }
    }
}
