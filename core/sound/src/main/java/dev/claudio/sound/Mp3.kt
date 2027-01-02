package dev.claudio.sound

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant

/** Android has no MP3 encoder. This is LAME, a small library of its own: see `core/sound/native`. */
class Mp3(rate: Int, private val channels: Int, kbps: Int) : AutoCloseable {
    private var lame = try { open(rate, channels, kbps) } catch (e: UnsatisfiedLinkError) { throw IOException("no MP3 on this kind of phone", e) }.also { if (it == 0L) throw IOException("MP3 can't be made of $rate Hz, $channels channels") }
    private val out = ByteArray(STEP * 5 / 4 + 7_200)

    /** Interleaved sound in, whatever whole frames are ready out. */
    fun feed(s: ShortArray, n: Int, to: (ByteArray) -> Unit) {
        var at = 0
        while (at < n) { val k = minOf(STEP, (n - at) / channels); give(encode(lame, s, at, k, out), to); at += k * channels }
    }

    fun finish(to: (ByteArray) -> Unit) = give(flush(lame, out), to)

    override fun close() { if (lame != 0L) close(lame); lame = 0 }

    private fun give(n: Int, to: (ByteArray) -> Unit) { if (n < 0) throw IOException("MP3 encoder: $n"); if (n > 0) to(out.copyOf(n)) }

    companion object {
        private const val STEP = 1152 * 4
        init { runCatching { System.loadLibrary("claudiomp3") } }
        @JvmStatic private external fun open(rate: Int, channels: Int, kbps: Int): Long
        @JvmStatic private external fun encode(lame: Long, sound: ShortArray, from: Int, frames: Int, out: ByteArray): Int
        @JvmStatic private external fun flush(lame: Long, out: ByteArray): Int
        @JvmStatic private external fun close(lame: Long)

        /** Title and date, for players that show them (ID3v2.4, UTF-8). */
        fun tag(title: String, at: Long): ByteArray {
            val body = ByteArrayOutputStream()
            fun size(n: Int) = byteArrayOf((n shr 21 and 127).toByte(), (n shr 14 and 127).toByte(), (n shr 7 and 127).toByte(), (n and 127).toByte())
            fun frame(id: String, text: String) { val b = byteArrayOf(3) + text.encodeToByteArray(); body.write(id.encodeToByteArray()); body.write(size(b.size)); body.write(ByteArray(2)); body.write(b) }
            frame("TIT2", title); frame("TDRC", Instant.ofEpochMilli(at).toString().take(19))
            return "ID3".encodeToByteArray() + byteArrayOf(4, 0, 0) + size(body.size()) + body.toByteArray()
        }

        fun kbps(channels: Int, lossless: Boolean) = if (channels == 1) 64 else if (lossless) 256 else 192
    }
}
