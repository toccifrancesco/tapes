package dev.claudio.tapes.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sign
import kotlin.math.sqrt

/** Decoded sound, by frame. Interleaved; silence outside of it and where it isn't ready. */
interface Pcm {
    val rate: Int
    val channels: Int
    val frames: Long
    /** False if some of it wasn't ready. */
    fun read(from: Long, count: Int, into: ShortArray): Boolean
}

/**
 * The tape: where it is, how fast it moves, and the sound that makes. Everything is pushed towards a speed with some inertia: that is
 * what makes the sound sag when it stops and climb when it starts. One thread only, but for the plain controls.
 *
 * At a steady speed other than 1 the pitch stays ([kept]), by cutting the sound in blocks and joining them where they fit best.
 */
class Reel(private val pcm: Pcm) {
    val block = pcm.rate / 50
    @Volatile var playing = false
    @Volatile var speed = 1f
    /** Off: like a real tape, faster is higher. */
    @Volatile var kept = true
    /** From -1 to 1: the rocker. */
    @Volatile var wind = 0f
    /** A finger is on the disc. */
    @Volatile var held = false
    private var turned = 0.0
    private var jump = -1L

    /** In frames. */
    @Volatile var position = 0.0
        private set
    /** 1 is the normal speed, negative is backwards. */
    @Volatile var velocity = 0.0
        private set
    /** In turns, for the eye: it doesn't follow the fastest winding. */
    @Volatile var angle = 0.0
        private set
    /** It came to the end by itself. Whoever reads it puts it back. */
    @Volatile var ended = false

    private var soft = STOP
    private val ch = pcm.channels
    private var gain = 0.0
    private val lap = block / 2
    private val seek = pcm.rate / 125
    private val old = ShortArray((lap + 1) * ch)
    private val near = ShortArray((block + 2 * seek + 1) * ch)
    private var wide = ShortArray(0)

    /** The finger moved the disc by [seconds] of sound. */
    @Synchronized fun turn(seconds: Double) { turned += seconds }
    @Synchronized fun jumpTo(frame: Long) { jump = frame }
    @Synchronized private fun takeTurn() = turned.also { turned = 0.0 }
    @Synchronized private fun takeJump() = jump.also { jump = -1 }

    val still get() = !playing && !held && wind == 0f && velocity == 0.0 && synchronized(this) { jump < 0 }

    /** The next [block] of sound. False if it had to be silent because the sound wasn't ready: then nothing moved. */
    fun next(out: ShortArray): Boolean {
        takeJump().let { if (it >= 0) { position = it.coerceIn(0, pcm.frames).toDouble(); gain = 0.0 } }
        val dt = block.toDouble() / pcm.rate
        val steady = playing && !held && wind == 0f
        val aim: Double; val tau: Double
        when {
            held -> { aim = takeTurn() / dt; tau = .05; soft = if (abs(velocity) > 2.5) FLICK else LET_GO }
            wind != 0f -> { aim = sign(wind) * (1.0 + wind * wind * 34); tau = .1; soft = LET_GO }
            playing -> { aim = if (kept) 1.0 else speed.toDouble(); tau = soft }
            else -> { aim = 0.0; tau = if (soft == FLICK) FLICK else STOP }
        }
        val v0 = velocity
        var v1 = v0 + (aim - v0) * (1 - exp(-dt / tau))
        if (steady && abs(v1 - aim) < .01) { v1 = aim; soft = LET_GO }
        // Friction: or it would crawl for seconds before it stops.
        if (aim == 0.0 && !held && wind == 0f) v1 = sign(v1) * maxOf(0.0, abs(v1) - .5 * dt)
        if (aim == 0.0 && abs(v1) < .01 && !held) { v1 = 0.0; soft = LET_GO }

        val ready = if (steady && v0 == aim && kept && speed != 1f) stretched(out) else if (maxOf(abs(v0), abs(v1)) > 4) skimmed(out, v0, v1) else played(out, v0, v1)
        if (!ready && steady) { out.fill(0); return false }
        velocity = v1
        angle += (if (steady && kept && v0 == aim) speed.toDouble() else (v0 + v1) / 2).coerceIn(-7.0, 7.0) * dt / TURN_S
        if (position <= 0 && v1 < 0) { position = 0.0; velocity = 0.0 }
        if (position >= pcm.frames) { position = pcm.frames.toDouble(); velocity = 0.0; if (playing) { playing = false; if (!held) ended = true } }
        return true
    }

    /** At any speed, forwards or back, the pitch following. */
    private fun played(out: ShortArray, v0: Double, v1: Double): Boolean {
        if (v0 == 1.0 && v1 == 1.0 && gain == 1.0) {
            // Untouched: the very samples that were recorded.
            position = position.roundToLong().toDouble()
            if (!pcm.read(position.toLong(), block, out)) return false
            position += block
            return true
        }
        val span = block * (v0 + v1) / 2
        val from = floor(minOf(position, position + span, position + turnBack(v0, v1))).toLong() - 2
        val count = (abs(span) + block * abs(v1 - v0) + 8).toInt()
        if (wide.size < count * ch) wide = ShortArray(count * ch)
        val ok = pcm.read(from, count, wide)
        if (!ok && playing && !held && wind == 0f) return false
        var p = position
        for (i in 0 until block) {
            val v = v0 + (v1 - v0) * i / block
            gain += (minOf(1.0, abs(v) / .06) - gain) * .01
            if (gain > .9999) gain = 1.0
            val k = floor(p); val f = p - k; val at = ((k.toLong() - from).toInt()).coerceIn(1, count - 3) * ch
            for (c in 0 until ch) {
                val a = wide[at - ch + c].toDouble(); val b = wide[at + c].toDouble(); val d = wide[at + ch + c].toDouble(); val e = wide[at + 2 * ch + c].toDouble()
                val y = b + .5 * f * (d - a + f * (2 * a - 5 * b + 4 * d - e + f * (3 * (b - d) + e - a)))
                out[i * ch + c] = (y * gain).roundToInt().coerceIn(-32768, 32767).toShort()
            }
            p += v
        }
        position = p.coerceIn(0.0, pcm.frames.toDouble())
        return true
    }

    /** Where it turns round inside the block, if it does. */
    private fun turnBack(v0: Double, v1: Double): Double = if (v0 * v1 >= 0) 0.0 else block * v0 * v0 / (2 * (v0 - v1))

    /** Winding: short tastes of what goes by, quieter. */
    private fun skimmed(out: ShortArray, v0: Double, v1: Double): Boolean {
        val back = v1 < 0
        val count = block * 3
        if (wide.size < count * ch) wide = ShortArray(count * ch)
        val from = position.toLong() - if (back) count else 0
        val ok = pcm.read(from, count, wide)
        val edge = block / 5
        for (i in 0 until block) {
            val g = if (!ok) 0.0 else .3 * minOf(1.0, i.toDouble() / edge, (block - 1 - i).toDouble() / edge)
            val at = (if (back) count - 1 - i * 3 else i * 3) * ch
            for (c in 0 until ch) out[i * ch + c] = (wide[at + c] * g).toInt().toShort()
        }
        gain = 0.0
        position = (position + block * (v0 + v1) / 2).coerceIn(0.0, pcm.frames.toDouble())
        return true
    }

    /** Where the last block would go on by itself; and where time says we should be. */
    private var next = -1L
    private var ideal = 0.0

    private fun stretched(out: ShortArray): Boolean {
        if (abs(ideal - position) > 1) { ideal = position; next = position.roundToLong() }
        val first = ideal.roundToLong() - seek
        if (!pcm.read(next, lap, old) or !pcm.read(first, block + 2 * seek, near)) return false
        // The place near the right one that looks most like what would have come next.
        var best = 0; var most = -2.0
        fun like(d: Int, step: Int): Double {
            var ab = 0.0; var bb = 1.0; var i = 0
            while (i < lap) { val a = old[i * ch].toInt() + old[i * ch + ch - 1]; val b = near[(d + i) * ch].toInt() + near[(d + i) * ch + ch - 1]; ab += a.toDouble() * b; bb += b.toDouble() * b; i += step }
            return ab / sqrt(bb)
        }
        var d = 0
        while (d <= 2 * seek) { val l = like(d, 4); if (l > most) { most = l; best = d }; d += 4 }
        val rough = best; most = -1e300
        for (x in maxOf(0, rough - 3)..minOf(2 * seek, rough + 3)) { val l = like(x, 1); if (l > most) { most = l; best = x } }
        for (i in 0 until block) for (c in 0 until ch) {
            val b = near[(best + i) * ch + c].toInt()
            out[i * ch + c] = if (i < lap) { val f = (i + .5) / lap; (old[i * ch + c] * (1 - f) + b * f).roundToInt().toShort() } else b.toShort()
        }
        next = first + best + block
        ideal += block * speed.toDouble()
        position = ideal.coerceAtMost(pcm.frames.toDouble())
        return true
    }

    companion object {
        /** One turn of the disc. */
        const val TURN_S = 4.0
        private const val STOP = .16
        private const val LET_GO = .22
        private const val FLICK = .8
    }
}
