package dev.claudio.tapes.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Any rate, one or two channels, to one channel at [to] Hz, without what [to] can't hold: that would come back as noise. */
class Resampler(private val from: Int, private val to: Int, private val channels: Int, private val out: (FloatArray, Int) -> Unit) {
    private val step = from.toDouble() / to
    /** Where to cut, against the input's half rate, and how many samples each side that takes. */
    private val cut = minOf(1.0, to.toDouble() / from) * .92
    private val side = ceil(16 / cut).toInt()
    private val table = FloatArray((side + 1) * FINE + 2) { i ->
        val x = i.toDouble() / FINE
        if (x >= side) 0f else { val s = if (x == 0.0) cut else sin(PI * x * cut) / (PI * x); (s * (.5 + .5 * cos(PI * x / side))).toFloat() }
    }
    private var held = FloatArray(side * 2 + 4)
    private var n = side
    /** Where the next sample falls, from the start of [held]. */
    private var at = side.toDouble()
    private val made = FloatArray(4_096)
    private var m = 0

    fun feed(s: ShortArray, frames: Int) {
        if (held.size < n + frames) held = held.copyOf(n + frames + 4_096)
        for (i in 0 until frames) { var v = 0; for (c in 0 until channels) v += s[i * channels + c]; held[n++] = v / (32768f * channels) }
        run()
    }

    fun finish() { feed(ShortArray(side * channels), side); if (m > 0) out(made, m); m = 0 }

    private fun run() {
        while (at + side < n) {
            val c = floor(at).toInt(); var sum = 0f
            for (k in c - side + 1..c + side) { val d = (if (k > at) k - at else at - k) * FINE; val i = d.toInt(); val f = (d - i).toFloat(); sum += held[k] * (table[i] * (1 - f) + table[i + 1] * f) }
            made[m++] = sum; if (m == made.size) { out(made, m); m = 0 }
            at += step
        }
        val gone = floor(at).toInt() - side
        if (gone > 0) { held.copyInto(held, 0, gone, n); n -= gone; at -= gone }
    }

    private companion object { const val FINE = 64 }
}
