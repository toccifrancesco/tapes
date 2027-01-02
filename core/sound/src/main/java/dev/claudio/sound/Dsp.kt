package dev.claudio.sound

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Cuts the rumble under [hz]: handling, wind, traffic. Second order Butterworth, in place. */
class HighPass(rate: Int, hz: Int, private val channels: Int) {
    private val w = 2 * PI * hz / rate
    private val alpha = sin(w) / sqrt(2.0)
    private val a0 = 1 + alpha
    private val b0 = (1 + cos(w)) / 2 / a0
    private val a1 = -2 * cos(w) / a0
    private val a2 = (1 - alpha) / a0
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)

    fun process(s: ShortArray, n: Int) {
        for (i in 0 until n) {
            val c = i % channels
            val x = s[i].toDouble()
            val y = b0 * x + z1[c]
            z1[c] = -2 * b0 * x - a1 * y + z2[c]
            z2[c] = b0 * x - a2 * y
            s[i] = y.roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }
}

/**
 * The loudest moment of each channel, [PER_SECOND] times a second: for the meters now, for the waveform later. One byte each, the
 * square root of the level, so quiet things still show.
 */
class Peaks(rate: Int, private val channels: Int, private val out: (ByteArray) -> Unit) {
    private val step = rate / PER_SECOND * channels
    private val max = IntArray(channels)
    private var seen = 0

    fun add(s: ShortArray, n: Int) {
        for (i in 0 until n) {
            val c = i % channels
            max[c] = maxOf(max[c], abs(s[i].toInt()))
            if (++seen == step) flush()
        }
    }

    private fun flush() {
        out(ByteArray(channels) { (sqrt(max[it] / 32768.0) * 255).roundToInt().coerceAtMost(255).toByte() })
        max.fill(0); seen = 0
    }

    companion object { const val PER_SECOND = 20 }
}

/** Keeps the last [size] samples that went in. */
class Ring(size: Int) {
    private val data = ShortArray(size)
    private var at = 0
    private var full = false

    fun add(s: ShortArray, n: Int) {
        for (i in maxOf(0, n - data.size) until n) { data[at++] = s[i]; if (at == data.size) { at = 0; full = true } }
    }

    /** Oldest first, and forgets them. */
    fun take(): ShortArray {
        val r = if (full) data.copyOfRange(at, data.size) + data.copyOfRange(0, at) else data.copyOfRange(0, at)
        clear()
        return r
    }

    fun clear() { at = 0; full = false }
}

/** The last seconds of [Peaks], the louder channel, by how many came before them. One writes, one reads. */
class Trail {
    private val data = ByteArray(SIZE)
    @Volatile var count = 0
        private set

    fun add(v: Int) { data[count % SIZE] = v.toByte(); count++ }
    fun clear() { count = 0 }
    /** From 0 to 255, or -1 if it is too old or still to come. */
    operator fun get(i: Int): Int = if (i < 0 || i >= count || i < count - SIZE + 4) -1 else data[i % SIZE].toInt() and 255

    private companion object { const val SIZE = Peaks.PER_SECOND * 30 }
}
