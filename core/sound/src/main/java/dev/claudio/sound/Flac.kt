package dev.claudio.sound

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale

/**
 * What it takes to turn the frames of Android's FLAC encoder into a file: the head has to say how many samples there are, which
 * is known only at the end, and after a crash only by looking at the frames.
 */
object Flac {
    private const val INFO = 34

    /** The STREAMINFO block out of what the encoder calls its configuration ("fLaC", a block header, 34 bytes). */
    fun streamInfo(codec: ByteArray): ByteArray {
        val at = if (codec.size >= 4 && codec.decodeToString(0, 4) == "fLaC") 4 else 0
        if (codec.size < at + 4 + INFO || codec[at].toInt() and 0x7f != 0) throw IOException("no STREAMINFO")
        return codec.copyOfRange(at + 4, at + 4 + INFO)
    }

    fun blockSize(info: ByteArray): Int = u16(info, 2)

    /** The file's head: STREAMINFO with the [samples], then the comments. */
    fun head(info: ByteArray, samples: Long, comments: List<Pair<String, String>>, cover: ByteArray? = null): ByteArray {
        val i = info.copyOf()
        // 36 bits of samples, from the low half of byte 13. The MD5 after them is of the whole sound: zeros mean "not known".
        i[13] = ((i[13].toInt() and 0xf0) or (samples ushr 32).toInt().and(0x0f)).toByte()
        for (k in 0..3) i[14 + k] = (samples ushr (24 - 8 * k)).toByte()
        i.fill(0, 18, INFO)
        val out = ByteArrayOutputStream()
        out.write("fLaC".encodeToByteArray())
        out.write(byteArrayOf(0, 0, 0, INFO.toByte())); out.write(i)
        val c = ByteArrayOutputStream()
        fun text(s: String) { val b = s.encodeToByteArray(); for (k in 0..3) c.write(b.size ushr (8 * k)); c.write(b) }
        text("claudio")
        for (k in 0..3) c.write(comments.size ushr (8 * k))
        for ((name, value) in comments) text("$name=$value")
        // The last block has the top bit. 4 is a comment, 6 a picture.
        out.write(if (cover == null) 0x84 else 4); for (k in 2 downTo 0) out.write(c.size() ushr (8 * k))
        out.write(c.toByteArray())
        if (cover != null) { out.write(0x86); for (k in 2 downTo 0) out.write(cover.size ushr (8 * k)); out.write(cover) }
        return out.toByteArray()
    }

    /** Wipes every comment of a FLAC file but the date, in place: the length stays, so nothing else moves. */
    fun forget(file: File) = RandomAccessFile(file, "rw").use { f ->
        val b4 = ByteArray(4); f.readFully(b4)
        if (b4.decodeToString() != "fLaC") return@use
        while (true) {
            f.readFully(b4)
            val size = (b4[1].toInt() and 255 shl 16) or u16(b4, 2); val at = f.filePointer
            if (b4[0].toInt() and 0x7f == 4) {
                val c = ByteArray(size); f.readFully(c)
                var i = 0
                fun num(): Int { val n = (0..3).sumOf { (c[i + it].toInt() and 255) shl (8 * it) }; i += 4; return n }
                i = 4 + num(); var left = num()
                while (left-- > 0) { val n = num(); if (!c.decodeToString(i, i + n).startsWith("DATE=", true)) c.fill('-'.code.toByte(), i + c.decodeToString(i, i + n).substringBefore('=').length + 1, i + n); i += n }
                f.seek(at); f.write(c)
            }
            if (b4[0] < 0) return@use
            f.seek(at + size)
        }
    }

    fun placeText(latitude: Double, longitude: Double): String = String.format(Locale.ROOT, "%+.5f%+.5f/", latitude, longitude)

    /** Counts the samples by walking the frames. Give it the encoder's buffers in order. */
    class Counter(private val block: Int) {
        var samples = 0L
            private set
        private var next = 0L

        fun add(b: ByteArray) {
            var i = 0
            while (i < b.size - 5) {
                val n = frameAt(b, i)
                if (n > 0) { samples += n; next++; i += 6 } else i++
            }
        }

        /** The samples in the frame that starts at [i], or 0 if the frame expected now doesn't start there. */
        private fun frameAt(b: ByteArray, i: Int): Int {
            if (b[i] != 0xff.toByte() || b[i + 1] != 0xf8.toByte()) return 0
            var k = i + 4
            // The frame's number, written as UTF-8 writes a character.
            val first = b[k++].toInt() and 255
            var number: Long
            if (first < 0x80) number = first.toLong() else {
                val more = Integer.numberOfLeadingZeros(first.inv() shl 24) - 1
                if (more !in 1..6 || k + more >= b.size) return 0
                number = (first and (0x3f shr more)).toLong()
                repeat(more) { number = number shl 6 or (b[k++].toLong() and 0x3f) }
            }
            if (number != next) return 0
            val size = b[i + 2].toInt() ushr 4 and 15
            val rate = b[i + 2].toInt() and 15
            val n = when (size) {
                1 -> 192
                in 2..5 -> 576 shl (size - 2)
                6 -> { if (k >= b.size) return 0; (b[k++].toInt() and 255) + 1 }
                7 -> { if (k + 1 >= b.size) return 0; (u16(b, k) + 1).also { k += 2 } }
                in 8..15 -> 256 shl (size - 8)
                else -> return 0
            }
            k += when (rate) { 12 -> 1; 13, 14 -> 2; else -> 0 }
            if (k >= b.size || crc8(b, i, k) != b[k].toInt() and 255 || n > block) return 0
            return n
        }
    }

    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 255 shl 8) or (b[i + 1].toInt() and 255)

    fun crc8(b: ByteArray, from: Int, to: Int): Int {
        var c = 0
        for (i in from until to) { c = c xor (b[i].toInt() and 255); repeat(8) { c = if (c and 0x80 != 0) (c shl 1 xor 0x07) and 255 else c shl 1 and 255 } }
        return c
    }
}
