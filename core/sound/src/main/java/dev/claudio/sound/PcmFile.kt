package dev.claudio.sound

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import java.io.Closeable
import java.io.IOException
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Turns a sound file back into samples, from any point on. One thread at a time.
 *
 * The packets go to Android's codec service many at once: each trip there and back takes some 5 ms on the CMF Phone 2 Pro, and with
 * one packet per trip an AAC file is read at 4 times its speed instead of 100 (measured, 2026-12-30). Before Android 15 it's one each.
 */
class Decoder(open: (MediaExtractor) -> Unit) : Closeable {
    constructor(context: Context, uri: Uri) : this({ x -> context.contentResolver.openFileDescriptor(uri, "r")?.use { x.setDataSource(it.fileDescriptor) } ?: throw IOException("no file") })

    private val x = MediaExtractor()
    private val mc: MediaCodec
    private val thread = HandlerThread("codec").apply { start() }
    private val handler = Handler(thread.looper)
    private val events = LinkedBlockingQueue<Event>()
    private val many: Boolean
    private var fed = false
    private var float = false
    private var double = false
    /** Where the next piece starts, counting; -1 after a jump. */
    private var counted = -1L
    private var real: Int
    val format: MediaFormat
    val rate: Int
    /** What comes out: one or two. */
    val channels: Int
    val frames: Long
    val mime: String

    private sealed interface Event
    private class Room(val index: Int) : Event
    private class Sound(val index: Int, val offset: Int, val size: Int, val us: Long, val last: Boolean) : Event
    private class Shape(val format: MediaFormat) : Event
    private class Trouble(val e: Exception) : Event

    init {
        try {
            open(x)
            val track = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw IOException("no sound in it")
            x.selectTrack(track)
            format = x.getTrackFormat(track)
            mime = format.getString(MediaFormat.KEY_MIME)!!
            rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            real = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            channels = real.coerceAtMost(2)
            frames = (if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0) * rate / 1_000_000
            mc = MediaCodec.createDecoderByType(mime)
        } catch (e: Exception) { x.release(); thread.quit(); throw if (e is IOException) e else IOException("can't be read", e) }
        try {
            many = Build.VERSION.SDK_INT >= 35 && mc.codecInfo.getCapabilitiesForType(mime).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_MultipleFrames)
            if (many) {
                val quarter = rate / 4 * real * 2
                format.setInteger(MediaFormat.KEY_BUFFER_BATCH_MAX_OUTPUT_SIZE, quarter)
                format.setInteger(MediaFormat.KEY_BUFFER_BATCH_THRESHOLD_OUTPUT_SIZE, quarter * 3 / 4)
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(1 shl 16, if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0))
            }
            mc.setCallback(object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(c: MediaCodec, index: Int) { events.put(Room(index)) }
                override fun onOutputBufferAvailable(c: MediaCodec, index: Int, i: MediaCodec.BufferInfo) { events.put(Sound(index, i.offset, i.size, i.presentationTimeUs, i.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0)) }
                override fun onOutputBuffersAvailable(c: MediaCodec, index: Int, all: ArrayDeque<MediaCodec.BufferInfo>) {
                    events.put(Sound(index, all.first.offset, all.sumOf { it.size }, all.first.presentationTimeUs, all.any { it.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 }))
                }
                override fun onOutputFormatChanged(c: MediaCodec, f: MediaFormat) { events.put(Shape(f)) }
                override fun onError(c: MediaCodec, e: MediaCodec.CodecException) { events.put(Trouble(e)) }
            }, handler)
            mc.configure(format, null, null, 0); mc.start()
        } catch (e: Exception) { close(); throw IOException("can't be decoded", e) }
    }

    fun seek(frame: Long) {
        // A little before: AAC and MP3 need the frame before to get one right.
        x.seekTo(((frame - rate / 10).coerceAtLeast(0)) * 1_000_000 / rate, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        mc.flush()
        // What was already on its way belongs to before.
        CountDownLatch(1).let { handler.post(it::countDown); it.await(2, TimeUnit.SECONDS) }
        events.clear(); fed = false; counted = -1
        mc.start()
    }

    /** The next piece, and the frame it starts at. False at the end. */
    fun next(use: (at: Long, pcm: ShortArray, count: Int) -> Unit): Boolean {
        while (true) when (val e = events.poll(5, TimeUnit.SECONDS) ?: throw IOException("the decoder is stuck")) {
            is Trouble -> throw IOException("decoder", e.e)
            is Shape -> {
                float = e.format.containsKey(MediaFormat.KEY_PCM_ENCODING) && e.format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                real = e.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                // Some old AAC says half the rate it has.
                double = e.format.containsKey(MediaFormat.KEY_SAMPLE_RATE) && e.format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == rate * 2
            }
            is Room -> if (!fed) feed(e.index)
            is Sound -> {
                val b = mc.getOutputBuffer(e.index)!!.order(ByteOrder.nativeOrder())
                b.position(e.offset).limit(e.offset + e.size)
                val raw = if (float) b.asFloatBuffer().let { f -> ShortArray(f.remaining()) { (f.get() * 32767).toInt().coerceIn(-32768, 32767).toShort() } } else b.asShortBuffer().let { s -> ShortArray(s.remaining()).also(s::get) }
                mc.releaseOutputBuffer(e.index, false)
                val all = if (real == channels) raw else mixed(raw, real, channels)
                val n = if (double) all.size / channels / 2 else all.size / channels
                if (double) for (i in 0 until n * channels) { val k = i / channels * 2 * channels + i % channels; all[i] = ((all[k] + all[k + channels]) / 2).toShort() }
                // Android's times are exact only at the start of a packet, and a batch can start in the middle of one.
                val told = (e.us * rate / 1e6).roundToLong()
                val at = if (counted < 0 || abs(told - counted) > rate / 5) told else counted
                counted = at + n
                if (n > 0) use(at, all, n)
                if (e.last) return false
                if (n > 0) return true
            }
        }
    }

    companion object {
        /** The voices of a film are in the middle, and its room behind: they go to both sides, not away. [from] channels in Android's order: left, right, middle, low, and the others by pairs. */
        fun mixed(s: ShortArray, from: Int, to: Int): ShortArray {
            val n = s.size / from
            if (from <= to) return ShortArray(n * to) { s[it / to * from + minOf(it % to, from - 1)] }
            if (to != 2) return ShortArray(n * to) { i -> val k = i / to * from; var v = 0; for (c in 0 until from) v += s[k + c]; (v / from).toShort() }
            val gain = Array(from) { c -> when { c == 0 -> 1f to 0f; c == 1 -> 0f to 1f; c == 2 && from != 4 -> .71f to .71f; c == 3 && from >= 6 -> 0f to 0f; (c - if (from >= 6) 4 else if (from == 4) 2 else 3) % 2 == 0 -> .71f to 0f; else -> 0f to .71f } }
            val k = 1 / maxOf(gain.sumOf { it.first.toDouble() }, gain.sumOf { it.second.toDouble() }).toFloat()
            val out = ShortArray(n * 2)
            for (i in 0 until n) { var l = 0f; var r = 0f; for (c in 0 until from) { val v = s[i * from + c]; l += v * gain[c].first; r += v * gain[c].second }; out[i * 2] = (l * k).toInt().toShort(); out[i * 2 + 1] = (r * k).toInt().toShort() }
            return out
        }
    }

    private fun feed(index: Int) {
        val b = mc.getInputBuffer(index)!!
        val packets = ArrayDeque<MediaCodec.BufferInfo>()
        var at = 0
        while (true) {
            val size = x.sampleSize
            if (size < 0) break
            if (at > 0 && (!many || at + size > b.capacity())) break
            val n = x.readSampleData(b, at)
            if (n < 0) break
            packets += MediaCodec.BufferInfo().apply { set(at, n, x.sampleTime, 0) }
            at += n; x.advance()
        }
        if (packets.isEmpty()) { mc.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
        else if (many && Build.VERSION.SDK_INT >= 35) mc.queueInputBuffers(index, packets) else mc.queueInputBuffer(index, 0, at, packets.first.presentationTimeUs, 0)
    }

    override fun close() { runCatching { mc.release() }; thread.quit(); x.release() }
}

/**
 * A file as [Pcm]: a thread decodes half seconds around where the tape is, ahead of it whichever way it goes, and keeps the last ones.
 */
class PcmFile(private val decoder: Decoder) : Pcm, Closeable {
    override val rate = decoder.rate
    override val channels = decoder.channels
    override val frames = decoder.frames
    private val size = rate / 2
    private val kept = LinkedHashMap<Int, ShortArray>(64, .75f, true)
    private val lock = Object()
    private var want = 0
    private var way = 1
    private var closed = false
    @Volatile var broken = false
        private set
    private val thread = Thread({ load() }, "decoder").apply { start() }

    /** Where the tape is, so what comes next is ready. [way]: 1 or -1. */
    fun around(frame: Long, way: Int) = synchronized(lock) {
        val c = (frame / size).toInt()
        if (c != want || way != this.way) { want = c; this.way = way; lock.notifyAll() }
    }

    override fun read(from: Long, count: Int, into: ShortArray): Boolean {
        var ok = true
        var done = 0
        synchronized(lock) {
            while (done < count) {
                val f = from + done
                if (f < 0 || f >= frames) {
                    val n = if (f < 0) minOf(count - done.toLong(), -f).toInt() else count - done
                    into.fill(0, done * channels, (done + n) * channels); done += n; continue
                }
                val c = (f / size).toInt(); val at = (f % size).toInt(); val n = minOf(count - done, size - at)
                val chunk = kept[c]
                if (chunk == null) { ok = false; into.fill(0, done * channels, (done + n) * channels) } else chunk.copyInto(into, done * channels, at * channels, (at + n) * channels)
                done += n
            }
        }
        return ok
    }

    private fun missing(): Int? {
        val last = ((frames - 1) / size).toInt()
        return (listOf(0) + (1..AHEAD).map { it * way } + listOf(-way)).map { want + it }.firstOrNull { it in 0..last && it !in kept }
    }

    private fun load() {
        // Where the decoder goes on by itself, and what it already gave of the next chunk.
        var at = -1L
        var rest: Pair<Long, ShortArray>? = null
        try {
            while (true) {
                val c = synchronized(lock) { while (!closed && missing() == null) lock.wait(); if (closed) return; missing()!! }
                val start = c.toLong() * size
                val out = ShortArray(size * channels)
                fun put(f: Long, s: ShortArray, n: Int) {
                    val a = maxOf(f, start); val b = minOf(f + n, start + size)
                    if (b > a) s.copyInto(out, ((a - start) * channels).toInt(), ((a - f) * channels).toInt(), ((b - f) * channels).toInt())
                    at = f + n
                    if (f + n > start + size) rest = f to s
                }
                val r = rest; rest = null
                if (at !in start..start + size || r == null && at != start) { decoder.seek(start); at = -1 } else if (r != null) put(r.first, r.second, r.second.size / channels)
                while (at < start + size) if (!decoder.next(::put)) { at = -1; rest = null; break }
                synchronized(lock) {
                    kept[c] = out
                    while (kept.size > KEEP) kept.remove(kept.keys.first())
                }
            }
        } catch (e: Exception) { if (!closed) { android.util.Log.e("Tapes", "decoding", e); broken = true } } finally { decoder.close() }
    }

    override fun close() = synchronized(lock) { closed = true; lock.notifyAll() }

    private companion object { const val AHEAD = 5; const val KEEP = 24 }
}
