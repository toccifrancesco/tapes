package dev.claudio.sound

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** Opus packets of 20 ms in the pages every player reads. */
class Ogg(private val out: OutputStream, head: ByteArray, comments: List<Pair<String, String>>) {
    private var page = 0; private val packets = ArrayList<ByteArray>(); private var laces = 0; private var done = 0L
    /** How many samples to throw away at the start, as the encoder says. */
    private val skip = (head[10].toInt() and 255) or (head[11].toInt() and 255 shl 8)

    init {
        write(listOf(head), 0, 2)
        val c = ByteArrayOutputStream(); fun n(v: Int) { for (k in 0..3) c.write(v ushr (8 * k)) }; fun text(s: String) { val b = s.encodeToByteArray(); n(b.size); c.write(b) }
        c.write("OpusTags".encodeToByteArray()); text("claudio"); n(comments.size); for ((k, v) in comments) text("$k=$v")
        write(listOf(c.toByteArray()), 0, 0)
    }

    fun packet(b: ByteArray) {
        val l = b.size / 255 + 1
        if (packets.size >= 50 || laces + l > 255) flush(false)
        packets += b; laces += l
    }

    /** [samples]: how long the sound really was, so that the silence that fills the last packet isn't played. */
    fun finish(samples: Long) = flush(true, samples + skip)

    private fun flush(last: Boolean, end: Long = 0) {
        done += packets.size * 960L
        write(packets, if (last) minOf(done, end) else done, if (last) 4 else 0); packets.clear(); laces = 0
    }

    /** Almost always one page; only a large cover takes more. [flag]: 2 the first of all, 4 the last. */
    private fun write(p: List<ByteArray>, granule: Long, flag: Int) {
        val lace = ByteArrayOutputStream(); val body = ByteArrayOutputStream()
        for (b in p) { repeat(b.size / 255) { lace.write(255) }; lace.write(b.size % 255); body.write(b) }
        val l = lace.toByteArray(); val all = body.toByteArray(); var i = 0; var at = 0
        do {
            val n = minOf(255, l.size - i); val size = (i until i + n).sumOf { l[it].toInt() and 255 }; val more = i + n < l.size
            val h = ByteArrayOutputStream(); fun num(v: Long, bytes: Int) { for (k in 0 until bytes) h.write((v ushr (8 * k)).toInt()) }
            h.write("OggS".encodeToByteArray()); h.write(0); h.write((if (i > 0) 1 else 0) or (if (more) flag and 4.inv() else flag))
            num(if (more) -1 else granule, 8); num(SERIAL, 4); num(page++.toLong(), 4); num(0, 4); h.write(n); h.write(l, i, n); h.write(all, at, size)
            val b = h.toByteArray(); val sum = crc(b); for (k in 0..3) b[22 + k] = (sum ushr (8 * k)).toByte()
            out.write(b); i += n; at += size
        } while (i < l.size)
    }

    companion object {
        private const val SERIAL = 0x636c6175L
        private val TABLE = IntArray(256) { var r = it shl 24; repeat(8) { r = if (r < 0) r shl 1 xor 0x04c11db7 else r shl 1 }; r }
        internal fun crc(b: ByteArray): Int { var c = 0; for (x in b) c = c shl 8 xor TABLE[(c ushr 24) xor (x.toInt() and 255)]; return c }

        /** The head out of what Android's encoder calls its configuration, which may have more around it. */
        fun head(config: ByteArray): ByteArray {
            val m = "OpusHead".encodeToByteArray(); val i = (0..config.size - 19).firstOrNull { i -> m.indices.all { config[i + it] == m[it] } } ?: throw java.io.IOException("no OpusHead")
            return config.copyOfRange(i, i + 19)
        }
    }
}
