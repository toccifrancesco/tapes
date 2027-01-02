package dev.claudio.tapes.store

import dev.claudio.sound.Mp3
import dev.claudio.sound.Flac
import dev.claudio.sound.Codec
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import dev.claudio.tapes.domain.Names
import dev.claudio.tapes.take.DamagedTake
import dev.claudio.tapes.take.TakeReader
import dev.claudio.tapes.take.TakeSummary
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.time.Instant

/** What is known about a finished recording besides its sound. */
class Finished(val address: String, val name: String, val size: Long, val samples: Long, val take: TakeSummary)

/**
 * Turns a take into a file on the shelf: builds it, copies it, reads it back, notes it ([keep]), and only then lets the take go.
 * Stopped anywhere it can be done again: a note next to the take says which file on the shelf was its own, so there is never a second one.
 */
class Finisher(private val work: File, private val keep: (Finished) -> Unit) {
    /** Null if there was no sound in it. [IOException] if it can't be saved now: the take stays. */
    @Synchronized fun finish(take: File, shelf: Shelf): Finished? {
        val note = File(take.path + ".to")
        work.mkdirs()
        val built = File(work, take.name + ".tmp")
        try {
            val summary = TakeReader.read(take)
            if (summary == null || summary.buffers == 0 || summary.codec == null && summary.header.codec != Codec.MP3) { gone(take, note); return null }
            val codec = summary.header.codec
            val base = Names.automatic(summary.header.profile, summary.header.startedAt)
            val samples = when (codec) { Codec.AAC -> m4a(take, summary, built); Codec.FLAC -> flac(take, summary, built); Codec.MP3 -> mp3(take, summary, built, base); Codec.OPUS -> throw IOException("Tapes doesn't record in Opus") }

            val ours = runCatching { note.readText() }.getOrNull()?.takeIf { it.isNotEmpty() && shelf.exists(it) }
            val address = shelf.add(built, base, codec.extension, codec.fileMime, ours) { note.writeText(it) }

            val f = Finished(address, shelf.name(address), built.length(), samples, summary)
            keep(f)
            gone(take, note)
            return f
        } finally { built.delete() }
    }

    /** The take first: a note alone means nothing. */
    private fun gone(take: File, note: File) { if (take.delete()) note.delete() }

    private fun m4a(take: File, s: TakeSummary, to: File): Long {
        val h = s.header
        val muxer = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var frames = 0L
        try {
            s.place?.let { muxer.setLocation(it.latitude.toFloat(), it.longitude.toFloat()) }
            val format = MediaFormat.createAudioFormat(Codec.AAC.mime, h.rate, h.channels)
            format.setInteger(MediaFormat.KEY_BIT_RATE, h.profile.bitrate)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(s.codec!!))
            val track = muxer.addTrack(format)
            muxer.start()
            val info = MediaCodec.BufferInfo()
            TakeReader.read(take) { b ->
                info.set(0, b.size, frames * AAC_FRAME * 1_000_000 / h.rate, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(track, ByteBuffer.wrap(b), info)
                frames++
            }
            muxer.stop()
        } catch (e: IllegalStateException) { throw IOException("muxer", e) } finally { runCatching { muxer.release() } }
        return frames * AAC_FRAME
    }

    private fun flac(take: File, s: TakeSummary, to: File): Long {
        val info = Flac.streamInfo(s.codec!!)
        val counter = Flac.Counter(Flac.blockSize(info))
        TakeReader.read(take, counter::add)
        if (counter.samples == 0L) throw DamagedTake("no FLAC frames")
        val comments = buildList {
            add("DATE" to Instant.ofEpochMilli(s.header.startedAt).toString())
            s.place?.let { add("LOCATION" to Flac.placeText(it.latitude, it.longitude)) }
        }
        to.outputStream().buffered(1 shl 16).use { out ->
            out.write(Flac.head(info, counter.samples, comments))
            TakeReader.read(take, out::write)
        }
        return counter.samples
    }

    /** The place isn't written here: there is no agreed way. The app remembers it. */
    private fun mp3(take: File, s: TakeSummary, to: File, title: String): Long {
        var size = 0L
        to.outputStream().buffered(1 shl 16).use { out -> out.write(Mp3.tag(title, s.header.startedAt)); TakeReader.read(take) { size += it.size; out.write(it) } }
        return size * 8 * s.header.rate / (Mp3.kbps(s.header.channels, false) * 1000L)
    }

    private companion object { const val AAC_FRAME = 1024 }
}
