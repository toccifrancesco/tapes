package dev.claudio.sound

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One channel or two at a rate the format can hold, when its own can't be. */
internal class Rate(from: Int, to: Int, private val channels: Int, private val out: (ShortArray, Int) -> Unit) {
    private val got = Array(channels) { FloatArray(0) }; private val n = IntArray(channels)
    private val each = Array(channels) { c -> Resampler(from, to, 1) { f, k -> if (got[c].size < n[c] + k) got[c] = got[c].copyOf((n[c] + k) * 2); f.copyInto(got[c], n[c], 0, k); n[c] += k } }

    fun feed(s: ShortArray, frames: Int) { for (c in 0 until channels) each[c].feed(if (channels == 1) s else ShortArray(frames) { s[it * channels + c] }, frames); give() }
    fun finish() { each.forEach { it.finish() }; give() }
    private fun give() {
        val k = n.min(); if (k == 0) return
        out(ShortArray(k * channels) { (got[it % channels][it / channels] * 32768f).toInt().coerceIn(-32768, 32767).toShort() }, k)
        for (c in 0 until channels) { got[c].copyInto(got[c], 0, k, n[c]); n[c] -= k }
    }
}

/** Writes sound in another format, with its words and its cover. */
object Maker {
    enum class Form(val codec: Codec?) { MP3(Codec.MP3), M4A(Codec.AAC), OPUS(Codec.OPUS), FLAC(Codec.FLAC), WAV(null) }

    /** Bits a second for one channel: small, good, best. */
    private val BITS = mapOf(Form.MP3 to listOf(48, 96, 160), Form.M4A to listOf(48, 80, 128), Form.OPUS to listOf(32, 64, 96))

    /** A rate [f] can hold, and that loses nothing one can hear. */
    fun rate(f: Form, r: Int): Int = when (f) {
        Form.WAV -> r
        Form.FLAC -> r.coerceAtMost(192_000)
        Form.OPUS -> 48_000
        // An encoder is late by the same number of samples whatever the rate: under 22 kHz one would hear it.
        else -> if (r > 48_000) (if (r % 44_100 == 0) 44_100 else 48_000) else listOf(22_050, 24_000, 32_000, 44_100, 48_000).first { it >= r }
    }

    /**
     * [out] is written from nothing; [quality] from 0 to 2. [tell] from 0 to 1, and it may throw to stop. How long it came out, in ms.
     * The sound is made 16 bits deep, what nearly all files are.
     */
    fun make(open: () -> Decoder, out: File, form: Form, quality: Int, tags: Tags, tell: (Float) -> Unit): Long {
        val d = open()
        try {
            val rate = rate(form, d.rate); val ch = d.channels; val bits = (BITS[form]?.get(quality) ?: 0) * ch * 1000; var n = 0L
            val to = Writer(form, out, rate, ch, tags)
            try {
                // What a rate like 8 kHz can't take from LAME, it is given less.
                val kbps = if (rate < 32_000) minOf(bits / 1000, 160) else bits / 1000
                val enc = form.codec?.let { c -> Encoder.of(c, rate, ch, bits, to::config, listOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320).last { it <= maxOf(8, kbps) }, to::frames) }
                try {
                    val feed: (ShortArray, Int) -> Unit = { s, k -> if (enc != null) enc.feed(s, k * ch) else to.raw(s, k * ch); n += k }
                    val re = if (rate == d.rate) null else Rate(d.rate, rate, ch, feed)
                    var read = 0L; val all = maxOf(1, d.frames)
                    while (d.next { _, s, k -> if (re != null) re.feed(s, k) else feed(s, k); read += k }) tell((read.toFloat() / all).coerceAtMost(1f))
                    re?.finish(); if (n == 0L) throw IOException("there is no sound in it")
                    enc?.finish()
                } finally { enc?.release() }
                to.finish(n)
            } finally { to.release() }
            return n * 1000 / rate
        } finally { d.close() }
    }

    private class Writer(private val form: Form, private val file: File, private val rate: Int, private val ch: Int, private val tags: Tags) {
        private val mux = if (form == Form.M4A) MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) else null
        private val disk = if (mux == null) RandomAccessFile(file, "rw").apply { setLength(0) } else null
        private val o = disk?.let { java.io.BufferedOutputStream(java.io.FileOutputStream(it.fd), 1 shl 18) }
        private var track = -1; private var count = 0L; private var info: ByteArray? = null; private var counter: Flac.Counter? = null; private var ogg: Ogg? = null; private var started = false

        init { when (form) { Form.MP3 -> o!!.write(tags.id3()); Form.WAV -> o!!.write(ByteArray(44)); else -> {} } }

        fun config(b: ByteArray) {
            when (form) {
                Form.M4A -> { track = mux!!.addTrack(MediaFormat.createAudioFormat(Codec.AAC.mime, rate, ch).apply { setByteBuffer("csd-0", ByteBuffer.wrap(b)) }); mux.start(); started = true }
                Form.FLAC -> { info = Flac.streamInfo(b); counter = Flac.Counter(Flac.blockSize(info!!)); o!!.write(head(0)) }
                Form.OPUS -> ogg = Ogg(o!!, Ogg.head(b), tags.opusComments())
                else -> {}
            }
        }
        private fun head(samples: Long) = Flac.head(info!!, samples, tags.comments(), tags.flacCover())

        fun frames(b: ByteArray) {
            when (form) {
                Form.M4A -> { val i = MediaCodec.BufferInfo(); i.set(0, b.size, count++ * 1024 * 1_000_000 / rate, MediaCodec.BUFFER_FLAG_KEY_FRAME); mux!!.writeSampleData(track, ByteBuffer.wrap(b), i) }
                Form.FLAC -> { counter!!.add(b); o!!.write(b) }
                Form.OPUS -> ogg!!.packet(b)
                else -> o!!.write(b)
            }
        }

        fun raw(s: ShortArray, n: Int) { val b = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN); b.asShortBuffer().put(s, 0, n); o!!.write(b.array()); count += n * 2L; if (count > 0xffffff00L) throw IOException("too long for a WAV") }

        fun finish(samples: Long) {
            if (mux != null) { mux.stop(); started = false; mux.release(); tags.intoM4a(file); return }
            ogg?.finish(samples); o!!.flush()
            if (form == Form.FLAC) { disk!!.seek(0); disk.write(head(counter!!.samples)) }
            if (form == Form.WAV) { disk!!.seek(0); disk.write(wav()) }
            disk!!.fd.sync()
        }
        private fun wav(): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".encodeToByteArray()); putInt((36 + count).toInt()); put("WAVEfmt ".encodeToByteArray()); putInt(16); putShort(1); putShort(ch.toShort()); putInt(rate); putInt(rate * ch * 2); putShort((ch * 2).toShort()); putShort(16); put("data".encodeToByteArray()); putInt(count.toInt())
        }.array()

        fun release() { runCatching { if (started) mux?.stop() }; runCatching { mux?.release() }; runCatching { disk?.close() } }
    }
}
