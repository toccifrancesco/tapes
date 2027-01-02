package dev.claudio.sound

import android.media.MediaMetadataRetriever
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** What a music file says about itself: title, who, album, the picture on its cover. It follows the sound into every format, each with its own way of writing it. */
class Tags(private val said: Map<String, String> = emptyMap(), val cover: ByteArray? = null) {
    val empty get() = said.isEmpty() && cover == null
    operator fun get(k: String) = said[k]

    private val png get() = cover != null && cover.size > 4 && cover[1] == 'P'.code.toByte() && cover[2] == 'N'.code.toByte()
    private val mime get() = if (png) "image/png" else "image/jpeg"

    /** FLAC and Opus. */
    fun comments(): List<Pair<String, String>> = said.toList()

    /** A picture as FLAC keeps it, and Opus in letters. */
    fun flacCover(): ByteArray? = cover?.takeIf { it.size < 16_000_000 }?.let { c ->
        val o = ByteArrayOutputStream(); fun n(v: Int) { for (k in 3 downTo 0) o.write(v ushr (8 * k)) }
        n(3); n(mime.length); o.write(mime.encodeToByteArray()); n(0); repeat(4) { n(0) }; n(c.size); o.write(c); o.toByteArray()
    }

    /** ID3v2.4, in UTF-8: at the head of an MP3. */
    fun id3(): ByteArray {
        val body = ByteArrayOutputStream()
        fun size(n: Int) = byteArrayOf((n shr 21 and 127).toByte(), (n shr 14 and 127).toByte(), (n shr 7 and 127).toByte(), (n and 127).toByte())
        fun frame(id: String, b: ByteArray) { body.write(id.encodeToByteArray()); body.write(size(b.size)); body.write(ByteArray(2)); body.write(b) }
        for ((k, id) in ID3) said[k]?.let { frame(id, byteArrayOf(3) + it.encodeToByteArray()) }
        cover?.let { frame("APIC", byteArrayOf(3) + mime.encodeToByteArray() + byteArrayOf(0, 3, 0) + it) }
        return if (body.size() == 0) ByteArray(0) else "ID3".encodeToByteArray() + byteArrayOf(4, 0, 0) + size(body.size()) + body.toByteArray()
    }

    /** Into a finished m4a: the index is written again at the end with the words in it, and the old one becomes empty space. The sound doesn't move. */
    fun intoM4a(f: File) {
        if (empty) return
        RandomAccessFile(f, "rw").use { r ->
            var at = 0L; var moov: ByteArray? = null; var where = 0L
            while (at + 8 <= r.length()) {
                r.seek(at); var size = r.readInt().toLong() and 0xffffffffL; val type = ByteArray(4).also(r::readFully).decodeToString()
                if (size == 1L) size = r.readLong() else if (size == 0L) size = r.length() - at
                if (size < 8) throw IOException("a damaged m4a")
                if (type == "moov") { where = at; moov = ByteArray(size.toInt()); r.seek(at); r.readFully(moov) }
                at += size
            }
            val old = moov ?: throw IOException("no index in the m4a")
            val new = old + udta(); num(new, 0, new.size)
            // First the new one, whole and on the disk; only then the old one goes.
            r.seek(r.length()); r.write(new); r.fd.sync(); r.seek(where + 4); r.write("free".encodeToByteArray())
        }
    }

    private fun udta(): ByteArray {
        val items = ByteArrayOutputStream()
        for ((k, id) in M4A) said[k]?.let { items.write(box(id, box("data", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0) + it.encodeToByteArray()))) }
        said["TRACKNUMBER"]?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }?.let { items.write(box("trkn", box("data", ByteArray(8) + byteArrayOf(0, 0, (it shr 8).toByte(), it.toByte(), 0, 0, 0, 0)))) }
        cover?.let { items.write(box("covr", box("data", byteArrayOf(0, 0, 0, if (png) 14 else 13, 0, 0, 0, 0) + it))) }
        val handler = box("hdlr", ByteArray(8) + "mdirappl".encodeToByteArray() + ByteArray(9))
        return box("udta", box("meta", ByteArray(4) + handler + box("ilst", items.toByteArray())))
    }

    private fun box(type: String, body: ByteArray): ByteArray { val b = ByteArray(8) + body; num(b, 0, b.size); type.map { it.code.toByte() }.forEachIndexed { i, c -> b[4 + i] = c }; return b }
    private fun num(b: ByteArray, at: Int, v: Int) { for (k in 0..3) b[at + k] = (v ushr (24 - 8 * k)).toByte() }

    /** The same, as a comment in letters. */
    fun opusComments() = comments() + listOfNotNull(flacCover()?.let { "METADATA_BLOCK_PICTURE" to Base64.encodeToString(it, Base64.NO_WRAP) })

    companion object {
        private val ID3 = listOf("TITLE" to "TIT2", "ARTIST" to "TPE1", "ALBUM" to "TALB", "ALBUMARTIST" to "TPE2", "COMPOSER" to "TCOM", "GENRE" to "TCON", "DATE" to "TDRC", "TRACKNUMBER" to "TRCK")
        private val M4A = listOf("TITLE" to "\u00a9nam", "ARTIST" to "\u00a9ART", "ALBUM" to "\u00a9alb", "ALBUMARTIST" to "aART", "COMPOSER" to "\u00a9wrt", "GENRE" to "\u00a9gen", "DATE" to "\u00a9day")

        fun read(path: String): Tags = runCatching {
            MediaMetadataRetriever().use { m ->
                m.setDataSource(path); val out = LinkedHashMap<String, String>()
                fun put(k: String, key: Int) { m.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { out[k] = it } }
                put("TITLE", MediaMetadataRetriever.METADATA_KEY_TITLE); put("ARTIST", MediaMetadataRetriever.METADATA_KEY_ARTIST); put("ALBUM", MediaMetadataRetriever.METADATA_KEY_ALBUM)
                put("ALBUMARTIST", MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST); put("COMPOSER", MediaMetadataRetriever.METADATA_KEY_COMPOSER); put("GENRE", MediaMetadataRetriever.METADATA_KEY_GENRE)
                put("DATE", MediaMetadataRetriever.METADATA_KEY_YEAR); put("TRACKNUMBER", MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                // A film's first frame is not a cover.
                Tags(out, if (m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") null else m.embeddedPicture)
            }
        }.getOrDefault(Tags())
    }
}
