package dev.claudio.tapes.take

import dev.claudio.tapes.domain.Codec
import dev.claudio.tapes.domain.Place
import dev.claudio.tapes.domain.Profile
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.CRC32

/*
 * A take is a recording being made: one file that only grows, made of records that each carry their own sum. Cut anywhere (a crash,
 * a dead battery, a full disk), everything up to the last whole record is good. The real file, m4a or FLAC, is made from it at the
 * end, by the same code whether the recording was stopped or found again after a crash.
 *
 * A record: type (1 byte), length (4), content, CRC-32 of all that (4).
 */

private const val MAGIC = "TAPE1\n"
/** Far more than any encoder gives at once; a bigger length means the file is damaged there. */
private const val MAX_RECORD = 8 shl 20

private object Kind {
    const val HEADER = 'H'.code
    const val CODEC = 'C'.code
    const val AUDIO = 'A'.code
    const val PEAKS = 'P'.code
    const val FLAG = 'F'.code
    const val PLACE = 'L'.code
    const val END = 'E'.code
}

data class TakeHeader(val profile: Profile, val rate: Int, val channels: Int, val startedAt: Long, val codec: Codec = profile.codec)

class TakeWriter(val file: File, val header: TakeHeader) : Closeable {
    private val stream = FileOutputStream(file)
    private val out = DataOutputStream(BufferedOutputStream(stream, 1 shl 16))
    private val crc = CRC32()

    init {
        out.write(MAGIC.encodeToByteArray())
        record(Kind.HEADER) {
            writeUTF(header.profile.name); writeInt(header.rate); writeInt(header.channels); writeLong(header.startedAt); writeUTF(header.codec.name)
        }
        sync()
    }

    fun codec(bytes: ByteArray) = record(Kind.CODEC, bytes)
    /** One buffer as the encoder gave it: whole frames. */
    fun audio(bytes: ByteArray) = record(Kind.AUDIO, bytes)
    fun peaks(bytes: ByteArray) = record(Kind.PEAKS, bytes)
    fun flag(sample: Long) = record(Kind.FLAG) { writeLong(sample) }
    fun place(place: Place) = record(Kind.PLACE) { writeDouble(place.latitude); writeDouble(place.longitude) }
    fun end() = record(Kind.END, ByteArray(0))

    /** What was written so far survives even the battery coming out. */
    fun sync() { out.flush(); stream.fd.sync() }

    private fun record(kind: Int, body: DataOutputStream.() -> Unit) =
        record(kind, ByteArrayOutputStream().also { DataOutputStream(it).body() }.toByteArray())

    private fun record(kind: Int, content: ByteArray) {
        out.writeByte(kind); out.writeInt(content.size); out.write(content)
        out.writeInt(sumOf(crc, kind, content))
    }

    override fun close() { try { sync() } finally { stream.close() } }
}

private fun sumOf(crc: CRC32, kind: Int, content: ByteArray): Int {
    val n = content.size
    crc.reset(); crc.update(kind)
    crc.update(n ushr 24); crc.update(n ushr 16 and 255); crc.update(n ushr 8 and 255); crc.update(n and 255)
    crc.update(content)
    return crc.value.toInt()
}

/** All of a take but its sound. [clean]: it was stopped, not cut. */
class TakeSummary(val header: TakeHeader, val codec: ByteArray?, val buffers: Int, val peaks: ByteArray, val flags: List<Long>, val place: Place?, val clean: Boolean)

object TakeReader {
    /** Reads up to the end, or to the first thing that isn't whole. [audio] gets every buffer of sound, in order. Null if it isn't a take. */
    fun read(file: File, audio: (ByteArray) -> Unit = {}): TakeSummary? = DataInputStream(BufferedInputStream(file.inputStream(), 1 shl 16)).use { d ->
        var header: TakeHeader? = null
        var codec: ByteArray? = null
        var buffers = 0
        val peaks = ByteArrayOutputStream()
        val flags = ArrayList<Long>()
        var place: Place? = null
        var clean = false
        try {
            val magic = ByteArray(MAGIC.length).also(d::readFully)
            if (!magic.contentEquals(MAGIC.encodeToByteArray())) return null
            val crc = CRC32()
            while (true) {
                val kind = d.readUnsignedByte()
                val size = d.readInt()
                if (size !in 0..MAX_RECORD) break
                val content = ByteArray(size).also(d::readFully)
                if (d.readInt() != sumOf(crc, kind, content)) break
                val c = DataInputStream(content.inputStream())
                when (kind) {
                    Kind.HEADER -> header = TakeHeader(Profile.valueOf(c.readUTF()), c.readInt(), c.readInt(), c.readLong(), Codec.valueOf(c.readUTF()))
                    Kind.CODEC -> codec = content
                    Kind.AUDIO -> { audio(content); buffers++ }
                    Kind.PEAKS -> peaks.write(content)
                    Kind.FLAG -> flags += c.readLong()
                    Kind.PLACE -> place = Place(c.readDouble(), c.readDouble())
                    Kind.END -> { clean = true; break }
                }
            }
        } catch (_: EOFException) {
            // Cut here: what came before is good.
        }
        header?.let { TakeSummary(it, codec, buffers, peaks.toByteArray(), flags, place, clean) }
    }
}

class DamagedTake(message: String) : IOException(message)
