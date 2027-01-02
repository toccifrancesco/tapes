package dev.claudio.sound

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.IOException

/** Sound in, whole frames out: Android's own AAC, FLAC and Opus, LAME for MP3. */
interface Encoder {
    fun feed(s: ShortArray, n: Int)
    /** Lets out what is still inside. */
    fun finish()
    fun release()

    companion object {
        /** [config] gets the encoder's configuration, once, before the first frame; [frames] whole frames. */
        fun of(codec: Codec, rate: Int, channels: Int, bitrate: Int, config: (ByteArray) -> Unit, kbps: Int = Mp3.kbps(channels, false), frames: (ByteArray) -> Unit): Encoder =
            if (codec != Codec.MP3) PhoneEncoder(codec, rate, channels, bitrate, config, frames) else object : Encoder {
                private val mp3 = Mp3(rate, channels, kbps)
                override fun feed(s: ShortArray, n: Int) = mp3.feed(s, n, frames)
                override fun finish() = mp3.finish(frames)
                override fun release() = mp3.close()
            }
    }
}

private class PhoneEncoder(codec: Codec, private val rate: Int, private val channels: Int, bitrate: Int, private val config: (ByteArray) -> Unit, private val frames: (ByteArray) -> Unit) : Encoder {
    private val mc = MediaCodec.createEncoderByType(codec.mime)
    private val info = MediaCodec.BufferInfo()
    private var configured = false
    private var ended = false
    private var fed = 0L

    init {
        val f = MediaFormat.createAudioFormat(codec.mime, rate, channels)
        f.setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
        if (codec != Codec.FLAC) {
            if (codec == Codec.AAC) f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        } else {
            f.setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
        }
        try { mc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); mc.start() } catch (e: Exception) { mc.release(); throw e }
    }

    override fun feed(s: ShortArray, n: Int) {
        var at = 0
        while (at < n) at += give(s, at, n, 0)
        drain(false)
    }

    override fun finish() {
        give(ShortArray(0), 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(true)
    }

    override fun release() { runCatching { mc.stop() }; mc.release() }

    private fun give(s: ShortArray, from: Int, to: Int, flags: Int): Int {
        repeat(500) {
            val i = mc.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val b = mc.getInputBuffer(i)!!.asShortBuffer()
                val n = minOf(to - from, b.remaining() / channels * channels)
                b.put(s, from, n)
                mc.queueInputBuffer(i, 0, n * 2, fed * 1_000_000 / rate, flags)
                fed += n / channels
                return n
            }
            drain(false)
        }
        throw IOException("the encoder is stuck")
    }

    private fun drain(toTheEnd: Boolean) {
        var waits = 0
        while (!ended) {
            val i = mc.dequeueOutputBuffer(info, if (toTheEnd) 10_000 else 0)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!toTheEnd) return; if (++waits > 500) throw IOException("the encoder is stuck"); continue }
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { mc.outputFormat.getByteBuffer("csd-0")?.let { b -> configure(ByteArray(b.remaining()).also(b::get)) }; continue }
            if (i < 0) continue
            val b = mc.getOutputBuffer(i)!!
            b.position(info.offset).limit(info.offset + info.size)
            val bytes = ByteArray(info.size).also(b::get)
            val flags = info.flags
            mc.releaseOutputBuffer(i, false)
            if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) configure(bytes) else if (bytes.isNotEmpty()) frames(bytes)
            if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
        }
    }

    private fun configure(b: ByteArray) { if (!configured && b.isNotEmpty()) { configured = true; config(b) } }
}
