package dev.claudio.tapes.store

import dev.claudio.sound.Encoder
import dev.claudio.sound.Mp3
import dev.claudio.sound.Decoder
import dev.claudio.sound.Resampler
import dev.claudio.sound.Peaks
import dev.claudio.sound.Flac
import dev.claudio.sound.Codec
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import dev.claudio.tapes.domain.Names
import dev.claudio.tapes.text.Asr
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Something long being done, from 0 to 1. */
data class Work(val what: String, val done: Float)

/** The recordings in the folder, and all that can be done with them. The folder is what counts: the database only remembers more. */
class Library(private val context: Context, private val db: () -> Db, private val shelf: () -> TreeShelf?) {
    private val dao get() = db().tapes()
    private val one = Mutex()
    private val looking = Mutex()
    private val shaping = Mutex()
    private val _work = MutableStateFlow<Work?>(null)
    val work = _work.asStateFlow()
    private val temp = File(context.cacheDir, "work")
    private val shared = File(context.cacheDir, "share")

    /** While something else writes in the folder, nobody looks at it. */
    suspend fun <T> writing(body: suspend () -> T): T = looking.withLock { body() }

    private suspend fun <T> io(body: suspend () -> T): T = withContext(Dispatchers.IO) { body() }
    private fun shelf() = shelf.invoke() ?: throw IOException("no folder chosen")

    /** Looks at the folder again: things may have been added, renamed or taken away by others. What has been in the trash for thirty days goes. */
    suspend fun look(now: Long = System.currentTimeMillis()) = io {
        looking.withLock {
            val shelf = shelf.invoke() ?: return@withLock
            var binned = emptySet<String>()
            for (trash in listOf(false, true)) {
                val files = try { shelf.sounds(trash) } catch (e: IOException) { Log.w("Tapes", "folder", e); if (trash) return@withLock else emptyList() }
                val s = Scan.of(dao.all(), files, trash)
                s.put.forEach(dao::put); s.moved.forEach { (from, to) -> dao.moved(from, to) }
                for (f in s.new) dao.put(meet(f).copy(trashed = trash, trashedAt = 0))
                if (trash) binned = files.mapTo(HashSet()) { it.address }
            }
            dao.dateTrash(now)
            // Only files just seen in the trash.
            for (t in dao.all()) if (t.trashed && t.here && t.trashedAt > 0 && t.daysLeft(now) == 0 && t.address in binned)
                try { delete(t) } catch (e: IOException) { Log.w("Tapes", "old trash", e) }
        }
    }

    /** Of the files of [from], the ones that are Tapes' or that were given something here: not another app's sounds. */
    private fun ours(from: TreeShelf): List<Found> {
        val known = dao.all().filter { it.kind != null || it.color != 0 || it.flags.isNotEmpty() || dao.textNow(it.address) != null }.mapTo(HashSet()) { it.address }
        return from.sounds().filter { it.address in known || Names.isOurs(it.name) }
    }
    /** How many recordings are still in [from], and how many sounds of others. */
    suspend fun outside(from: TreeShelf): Pair<Int, Int> = io { val n = ours(from).size; n to from.sounds().size - n }

    /** The recordings of [from], and its trash, into [to], with all that is known about them. Cut short, it can be done again. How many couldn't. */
    suspend fun gather(from: TreeShelf, to: TreeShelf): Int = io {
        looking.withLock {
            var left = 0
            for (trash in listOf(false, true)) for (f in if (trash) from.sounds(true) else ours(from)) try {
                val at = from.move(f, to, trash)
                dao.get(f.address)?.let { dao.moved(f.address, it.copy(address = at, name = to.name(at), here = true)) }
            } catch (e: IOException) { Log.w("Tapes", "not moved", e); left++ }
            if (left == 0) runCatching { from.dropEmpty(TreeShelf.TRASH) }
            left
        }
    }

    /** A sound made elsewhere, or changed by others. */
    private fun meet(f: Found): Tape {
        val old = dao.get(f.address)
        dao.forgetFine(f.address)
        val r = MediaMetadataRetriever()
        val ms = try {
            context.contentResolver.openFileDescriptor(Uri.parse(f.address), "r")?.use { r.setDataSource(it.fileDescriptor); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } ?: 0
        } catch (_: Exception) { 0L } finally { r.release() }
        return old?.copy(name = f.name, size = f.size, modified = f.modified, ms = ms, wave = null, here = true) ?: Tape(f.address, f.name, f.size, f.modified, "", f.modified, ms)
    }

    /** The shape of a sound, in fine steps. One that has none yet has to be heard whole once. */
    suspend fun fine(t: Tape): ByteArray = io {
        dao.fine(t.address)?.let { return@io it.peaks }
        // One at a time, and not for who has gone away in the meantime.
        shaping.withLock {
            dao.fine(t.address)?.let { return@withLock it.peaks }
            val peaks = ByteArrayOutputStream(); val on = currentCoroutineContext()
            val ch = decode(t.address, 0, Long.MAX_VALUE) { rate, ch -> val p = Peaks(rate, ch, peaks::write); { s, n -> on.ensureActive(); p.add(s, n * ch) } }
            val all = peaks.toByteArray(); val fine = Tape.fine(all, ch)
            // It may have changed name while it was being heard.
            if (dao.get(t.address) != null) { dao.put(Fine(t.address, fine)); if (dao.get(t.address)?.wave == null) dao.wave(t.address, Tape.wave(all, ch)) }
            fine
        }
    }

    /** For the backup, by name. */
    fun keepsake(): Map<String, ByteArray> {
        val all = dao.all(); val texts = dao.texts().associateBy { it.address }
        return mapOf(Keepsake.LIST to Keepsake.encode(all).encodeToByteArray()) + all.mapNotNull { t -> texts[t.address]?.let { Keepsake.textName(t) to "${it.language}\n${it.words}".encodeToByteArray() } }
    }

    /** Nothing here that the user made: the backup can come back without asking. */
    fun isEmpty() = dao.texts().isEmpty() && dao.all().none { it.profile.isNotEmpty() || it.color != 0 || it.flags.isNotEmpty() }

    /** What was backed up, next to what is here. Read whole before anything is written. */
    suspend fun join(back: Map<String, String>) {
        val tapes = Keepsake.decode(back[Keepsake.LIST] ?: return)
        looking.withLock {
            db().runInTransaction {
                for ((t, b) in Keepsake.joined(dao.all(), tapes)) {
                    dao.put(t)
                    val text = back[Keepsake.textName(b)] ?: continue
                    if (dao.textNow(t.address) == null) dao.put(Text(t.address, text.substringBefore('\n'), text.substringAfter('\n', "")))
                }
            }
        }
        look()
    }

    suspend fun color(t: Tape, color: Int) = io { dao.color(t.address, color) }
    suspend fun flag(address: String, ms: Long) = io { dao.get(address)?.let { t -> dao.flags(address, (t.marks + ms).distinct().sorted().joinToString(",")) } }
    suspend fun unflag(address: String, ms: Long) = io { dao.get(address)?.let { t -> dao.flags(address, (t.marks - ms).joinToString(",")) } }
    suspend fun position(address: String, ms: Long) = io { dao.position(address, ms) }

    /** The new address. The file keeps its kind, and never takes the place of another. */
    suspend fun rename(t: Tape, title: String): String = io {
        val clean = Names.clean(title)
        if (clean.isEmpty() || clean == t.title) return@io t.address
        val shelf = shelf(); val taken = shelf.names().mapTo(HashSet()) { it.lowercase() } - t.name.lowercase()
        // Only capitals changed: for Android's storage it is the same name, already taken by itself. It goes through another one.
        val from = if (clean.equals(t.title, ignoreCase = true)) shelf.rename(t.address, "$clean ${System.currentTimeMillis()}.${t.name.substringAfterLast('.', "")}") else t.address
        val to = shelf.rename(from, Names.free(clean, t.name.substringAfterLast('.', "")) { it.lowercase() in taken })
        looking.withLock { dao.moved(t.address, (dao.get(t.address) ?: t).copy(address = to, name = shelf.name(to))) }
        to
    }

    suspend fun trash(t: Tape, back: Boolean = false) = io {
        val shelf = shelf(); val to = shelf.trash(t.address, back)
        looking.withLock { dao.moved(t.address, (dao.get(t.address) ?: t).copy(address = to, name = shelf.name(to), trashed = !back, trashedAt = if (back) 0 else System.currentTimeMillis(), here = true)) }
    }

    /** For good, from the trash. */
    suspend fun delete(t: Tape) = io { check(t.trashed); shelf().delete(t.address); dao.forget(t.address); dao.forgetText(t.address); dao.forgetFine(t.address) }

    /** An MP3 next to it, checked; then the original goes to the trash, if it isn't wanted. */
    suspend fun mp3(t: Tape, keep: Boolean) = job("Making the MP3") { out, tell ->
        var mp3: Mp3? = null; var frames = 0L; var rate = 1
        try { out.outputStream().buffered(1 shl 16).use { o ->
            o.write(Mp3.tag(t.title, t.startedAt))
            decode(t.address, 0, Long.MAX_VALUE) { r, ch ->
                rate = r; val m = Mp3(r, ch, Mp3.kbps(ch, t.extension == "FLAC" || t.extension == "WAV")).also { mp3 = it }
                val all = maxOf(1, t.ms * r / 1000); { s, n -> m.feed(s, n * ch, o::write); frames += n; tell(frames * .95f / all) }
            }
            mp3?.finish(o::write)
        } } finally { mp3?.close() }
        val made = decoded(out)
        if (frames == 0L || made < frames * 1000 / rate - 200) throw IOException("the MP3 came out short: $made ms of ${frames * 1000 / rate}")
        val to = keepAs(out, t.title, Codec.MP3, t.copy(ms = made))
        dao.textNow(t.address)?.let { dao.put(it.copy(address = to)) }
        dao.fine(t.address)?.let { dao.put(Fine(to, it.peaks)) }
        if (!keep) trash(t)
        to
    }

    /** From [a] to [b], in ms, as a new recording. AAC is cut without touching the sound, FLAC is made again and stays exact. */
    suspend fun trim(t: Tape, a: Long, b: Long): String = job("Cutting") { out, tell ->
        val codec = when (t.extension) { "M4A" -> Codec.AAC; "FLAC", "WAV" -> Codec.FLAC; else -> Codec.MP3 }
        val copied = codec == Codec.AAC && copy(t.address, out, a, b)
        val kind = if (codec == Codec.AAC && !copied) Codec.MP3 else codec
        if (!copied) again(t, out, kind, a, b, tell)
        val ms = decoded(out)
        if (ms < b - a - 300) throw IOException("the cut came out short")
        val marks = t.marks.filter { it in a..b }.joinToString(",") { "${it - a}" }
        val w = t.wave?.takeIf { it.isNotEmpty() }?.let { w -> w.copyOfRange((a * w.size / maxOf(1, t.ms)).toInt().coerceIn(0, w.size - 1), (b * w.size / maxOf(1, t.ms)).toInt().coerceIn(1, w.size)) }
        val to = keepAs(out, t.title + " cut", kind, t.copy(ms = ms, flags = marks, wave = w))
        dao.textNow(t.address)?.let { x -> dao.put(Text.of(to, x.language, Text.read(x.words).filter { it.from >= a && it.to <= b }.map { it.copy(from = it.from - a, to = it.to - a) })) }
        to
    }

    /**
     * A copy to hand to other apps, under its own name and **without the place it was recorded in**, whether we wrote it or not.
     */
    suspend fun share(t: Tape): Intent = job("Getting it ready") { _, _ ->
        shared.deleteRecursively(); shared.mkdirs()
        val f = File(shared, t.name)
        if (t.extension == "M4A" || t.extension == "MP4") { if (!copy(t.address, f, 0, Long.MAX_VALUE)) throw IOException("can't make a copy") } else {
            context.contentResolver.openInputStream(Uri.parse(t.address))!!.use { i -> f.outputStream().use { i.copyTo(it, 1 shl 18) } }
            if (t.extension == "FLAC") Flac.forget(f)
        }
        Intent(Intent.ACTION_SEND).setType(Codec.entries.firstOrNull { it.extension.uppercase() == t.extension }?.fileMime ?: "audio/*")
            .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "${context.packageName}.share", f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .also { it.clipData = android.content.ClipData.newRawUri(t.title, it.getParcelableExtra(Intent.EXTRA_STREAM)) }
    }

    private suspend fun <T> job(what: String, body: suspend (File, (Float) -> Unit) -> T): T = one.withLock {
        io {
            temp.mkdirs(); val f = File(temp, "job.tmp"); _work.value = Work(what, 0f); var last = 0f
            try { body(f) { d -> if (d - last >= .01f) { last = d; _work.value = Work(what, d.coerceAtMost(1f)) } } } finally { f.delete(); _work.value = null }
        }
    }

    /** On the shelf, with all that was known about [like]. */
    private suspend fun keepAs(built: File, title: String, codec: Codec, like: Tape): String {
        val shelf = shelf()
        return looking.withLock {
            val to = shelf.add(built, title, codec.extension, codec.fileMime)
            dao.put(like.copy(address = to, name = shelf.name(to), size = built.length(), modified = 0, position = 0, recovered = false, here = true, trashed = false, trashedAt = 0))
            to
        }
    }

    /** The channels. [start] is told what is coming and says who takes it. */
    private fun decode(address: String, from: Long, to: Long, start: (rate: Int, channels: Int) -> (ShortArray, Int) -> Unit): Int = Decoder(context, Uri.parse(address)).use { d ->
        val take = start(d.rate, d.channels)
        val a = from * d.rate / 1000; val b = if (to == Long.MAX_VALUE) to else to * d.rate / 1000
        if (a > 0) d.seek(a)
        var end = false
        while (!end) {
            val more = d.next { at, s, n ->
                val x = maxOf(a, at); val y = minOf(b, at + n)
                if (y > x) if (x == at) take(s, (y - x).toInt()) else take(s.copyOfRange(((x - at) * d.channels).toInt(), ((y - at) * d.channels).toInt()), (y - x).toInt())
                if (at + n >= b) end = true
            }
            if (!more) end = true
        }
        d.channels
    }

    /** All of it, one channel, 16 kHz: what transcription wants. [until]: only the first seconds. */
    fun voice(t: Tape, until: Long = Long.MAX_VALUE, use: (FloatArray, Int) -> Unit) {
        var r: Resampler? = null
        decode(t.address, 0, until) { rate, ch -> val x = Resampler(rate, Asr.RATE, ch, use).also { r = it }; x::feed }
        r?.finish()
    }

    /** How long a file really is, decoding all of it. */
    private fun decoded(f: File): Long { var n = 0L; var r = 1; decode(Uri.fromFile(f).toString(), 0, Long.MAX_VALUE) { rate, _ -> r = rate; { _, k -> n += k } }; return n * 1000 / r }

    private fun again(t: Tape, out: File, codec: Codec, a: Long, b: Long, tell: (Float) -> Unit) {
        var e: Encoder? = null; var info: ByteArray? = null; var counter: Flac.Counter? = null; var n = 0L
        val sound = File(temp, "sound.tmp")
        try {
            sound.outputStream().buffered(1 shl 16).use { o ->
                decode(t.address, a, b) { rate, ch ->
                    val enc = Encoder.of(codec, rate, ch, 0, { info = Flac.streamInfo(it); counter = Flac.Counter(Flac.blockSize(info!!)) }) { counter?.add(it); o.write(it) }.also { e = it }
                    val all = maxOf(1, (b - a) * rate / 1000); { s, k -> enc.feed(s, k * ch); n += k; tell(n * .9f / all) }
                }
                e?.finish()
            }
            out.outputStream().use { o ->
                o.write(if (codec == Codec.FLAC) Flac.head(info ?: throw IOException("no sound"), counter!!.samples, listOfNotNull(t.place?.let { "LOCATION" to Flac.placeText(it.latitude, it.longitude) })) else Mp3.tag(t.title, t.startedAt))
                sound.inputStream().use { it.copyTo(o, 1 shl 18) }
            }
        } finally { e?.release(); sound.delete() }
    }

    /** The same AAC in a new file, from [a] to [b] ms: only sound goes in, so no place. False if it isn't AAC. */
    private fun copy(address: String, out: File, a: Long, b: Long): Boolean {
        val x = MediaExtractor(); var m: MediaMuxer? = null
        try {
            context.contentResolver.openFileDescriptor(Uri.parse(address), "r")!!.use { x.setDataSource(it.fileDescriptor) }
            val i = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == Codec.AAC.mime } ?: return false
            x.selectTrack(i); val f = x.getTrackFormat(i)
            val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { m = it }
            val track = mux.addTrack(f); mux.start()
            x.seekTo(a * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocateDirect(1 shl 20); val info = MediaCodec.BufferInfo(); var first = -1L
            while (true) {
                val n = x.readSampleData(buffer, 0); val t = x.sampleTime
                if (n < 0 || b != Long.MAX_VALUE && t >= b * 1000) break
                if (first < 0) first = t
                info.set(0, n, t - first, MediaCodec.BUFFER_FLAG_KEY_FRAME); mux.writeSampleData(track, buffer, info); x.advance()
            }
            if (first < 0) throw IOException("no sound in it")
            mux.stop()
            return true
        } catch (e: IllegalStateException) { throw IOException("muxer", e) } finally { runCatching { m?.release() }; x.release() }
    }

    /** Left over from a job that was cut short. Shared copies go too: whoever got them has had their time. */
    fun tidy() { temp.deleteRecursively(); shared.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 24 * 3_600_000L) it.delete() } }
}
