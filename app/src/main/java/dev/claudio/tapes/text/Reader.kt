package dev.claudio.tapes.text

import android.content.Context
import android.net.Uri
import android.util.Log
import dev.claudio.tapes.store.Db
import dev.claudio.tapes.store.Library
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.store.Text
import dev.claudio.tapes.store.TreeShelf
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext

/** A recording being turned into text. [words] so far; [trouble] if it ended badly. */
data class Reading(val address: String, val done: Float = 0f, val words: List<Word> = emptyList(), val trouble: String? = null)

/**
 * Speech to text, all on the phone. Its languages are downloaded once, into the suite's folder for models ([shelf]); until 0.1.2 they were
 * next to the recordings ([old]), and are found there too until they are moved. Other apps can write there, so a file is checked against the fingerprint this app was made with every time it is unpacked for use.
 */
class Reader(private val context: Context, private val scope: CoroutineScope, private val db: () -> Db, private val shelf: () -> TreeShelf?, private val old: () -> TreeShelf?, private val library: Library) {
    /** One thread, kept: TinyASR moves the one it works on to the fast cores. */
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "text") }.asCoroutineDispatcher()
    private val _now = MutableStateFlow<Reading?>(null)
    val now = _now.asStateFlow()
    private val _here = MutableStateFlow<Set<String>?>(null)
    /** The files of the languages there. Null until the folder was looked at. */
    val here = _here.asStateFlow()
    private val _coming = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** What is being downloaded, from 0 to 1. */
    val coming = _coming.asStateFlow()
    private val _trouble = MutableStateFlow<String?>(null)
    val trouble = _trouble.asStateFlow()
    private val one = Mutex()
    private var job: Job? = null
    private val unpacked = File(context.cacheDir, "models")

    fun look() { scope.launch(Dispatchers.IO) { _here.value = there().keys } }
    private val all = Languages.Packs + Languages.Base
    private fun known(l: List<dev.claudio.tapes.store.Found>) = l.filter { f -> all.any { it.file == f.name && it.size == f.size } }.associateBy { it.name }
    private fun before() = runCatching { old()?.models(TreeShelf.OLD_MODELS) }.getOrNull().orEmpty().let(::known)
    private fun there() = before() + runCatching { shelf()?.models(TreeShelf.MODELS) }.getOrNull().orEmpty().let(::known)

    /** What was downloaded next to the recordings goes in the suite's folder: copied, read back, and only then taken away from there. */
    fun gather() { scope.launch(Dispatchers.IO) {
        one.withLock { try {
            val to = shelf() ?: return@withLock; val from = old() ?: return@withLock
            val got = known(to.models(TreeShelf.MODELS))
            for ((name, f) in before()) {
                if (name !in got) {
                    val t = File(context.cacheDir, "moving.tmp"); val p = all.first { it.file == name }
                    try {
                        from.read(f.address).use { i -> t.outputStream().use { i.copyTo(it, 1 shl 17) } }
                        // Spoilt: it isn't worth moving, and it will be downloaded again.
                        if (sum(t.inputStream()) == p.sum) { val a = to.addModel(TreeShelf.MODELS, name, t); if (sum(to.read(a)) != p.sum) throw IOException("the copy doesn't match") }
                    } finally { t.delete() }
                }
                from.delete(f.address)
            }
            from.dropEmpty(TreeShelf.OLD_MODELS)
        } catch (e: Exception) { Log.w("Tapes", "models", e); _trouble.value = "Some languages are still next to the recordings" } }
        _here.value = there().keys
    } }

    private fun sum(s: InputStream): String { val d = MessageDigest.getInstance("SHA-256"); s.use { i -> val b = ByteArray(1 shl 17); while (true) { val k = i.read(b); if (k < 0) break; d.update(b, 0, k) } }; return hex(d) }

    /** The pack, and what every pack needs. */
    fun get(pack: Piece) {
        if (pack.file in _coming.value) return
        _trouble.value = null
        _coming.update { it + (pack.file to 0f) }
        scope.launch(Dispatchers.IO) {
            try {
                one.withLock {
                    val shelf = shelf() ?: throw IOException("Choose the folder for the languages first")
                    val missing = (Languages.Base + pack).filter { it.file !in there() }
                    val all = missing.sumOf { it.size }.coerceAtLeast(1); var before = 0L
                    for (p in missing) {
                        val f = download(p) { n -> _coming.update { it + (pack.file to (before + n).toFloat() / all) } }
                        shelf.addModel(TreeShelf.MODELS, p.file, f); f.delete(); before += p.size
                    }
                }
            } catch (e: Exception) { Log.w("Tapes", "download", e); _trouble.value = "The download stopped: ${e.message}" } finally { _coming.update { it - pack.file }; _here.value = there().keys }
        }
    }

    /** Goes on from where it stopped, if it did. */
    private fun download(p: Piece, tell: (Long) -> Unit): File {
        val f = File(File(context.cacheDir, "download").apply { mkdirs() }, p.sum)
        if (f.length() > p.size) f.delete()
        if (f.length() < p.size) {
            val c = URL(Languages.url(p)).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            // Android would write the phone's model here.
            c.setRequestProperty("User-Agent", "Tapes")
            if (f.length() > 0) c.setRequestProperty("Range", "bytes=${f.length()}-")
            try {
                val more = when (c.responseCode) { 200 -> false; 206 -> true; else -> throw IOException("the server said ${c.responseCode}") }
                var n = if (more) f.length() else 0L; var told = 0L
                c.inputStream.use { i -> java.io.FileOutputStream(f, more).use { o ->
                    val b = ByteArray(1 shl 16)
                    while (true) { val k = i.read(b); if (k < 0) break; n += k; if (n > p.size) break; o.write(b, 0, k); if (n - told > 200_000) { told = n; tell(n) } }
                } }
            } finally { c.disconnect() }
        }
        if (f.length() < p.size) throw IOException("it came only in part, try again to go on")
        if (sum(f.inputStream()) != p.sum) { f.delete(); throw IOException("the file isn't the right one") }
        return f
    }

    fun remove(pack: Piece) { scope.launch(Dispatchers.IO) { one.withLock { runCatching { before()[pack.file]?.let { old()?.delete(it.address) }; there()[pack.file]?.let { shelf()?.delete(it.address) } }; File(unpacked, pack.sum).delete() }; _here.value = there().keys } }

    /** Ready to be read, in the app's own cache. */
    private fun unpack(p: Piece): File {
        val f = File(unpacked.apply { mkdirs() }, p.sum)
        if (f.exists()) return f.also { it.setLastModified(System.currentTimeMillis()) }
        val from = there()[p.file] ?: throw IOException("${Languages.names(p)} isn't in the folder any more")
        // 40 MB each: only the last two stay.
        unpacked.listFiles()?.filter { it.length() > 20_000_000 }?.sortedByDescending { it.lastModified() }?.drop(1)?.forEach { it.delete() }
        val t = File(unpacked, "${p.sum}.tmp"); val d = MessageDigest.getInstance("SHA-256")
        val raw = context.contentResolver.openInputStream(Uri.parse(from.address)) ?: throw IOException("can't read ${p.file}")
        Summed(raw, d).use { s -> t.outputStream().use { o -> GZIPInputStream(s, 1 shl 16).copyTo(o, 1 shl 17) }; val b = ByteArray(1 shl 16); while (s.read(b) >= 0) Unit }
        if (hex(d) != p.sum) { t.delete(); throw IOException("${p.file} was changed: download it again") }
        if (!t.renameTo(f)) throw IOException("no space")
        return f
    }

    private class Summed(i: InputStream, private val d: MessageDigest) : FilterInputStream(i) {
        override fun read(): Int = super.read().also { if (it >= 0) d.update(it.toByte()) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) d.update(b, off, it) }
    }

    /** [language] null: whichever is spoken, among those there. The text is kept when all of it is ready. */
    fun read(t: Tape, language: String? = null) {
        if (job?.isActive == true) return
        _now.value = Reading(t.address)
        job = scope.launch(Dispatchers.IO) {
            try {
                val (code, words) = one.withLock { withContext(thread) { hear(t, language) } }
                db().tapes().put(Text.of(db().tapes().get(t.address)?.address ?: t.address, code, words))
                _now.value = null
            } catch (e: kotlinx.coroutines.CancellationException) { _now.value = null; throw e } catch (e: Exception) { Log.w("Tapes", "text", e); _now.value = Reading(t.address, trouble = e.message ?: "It didn't work") }
        }
    }

    fun stop() { job?.cancel(); if (job?.isActive != true) _now.value = null }

    private suspend fun hear(t: Tape, language: String?): Pair<String, List<Word>> {
        val on = coroutineContext
        val packs = Languages.Packs.filter { it.file in there() }.ifEmpty { throw IOException("No language downloaded yet") }
        val codes = packs.flatMap(Languages::codes).distinct()
        val vad = unpack(Languages.Speech)
        val code = language ?: if (codes.size == 1) codes[0] else {
            // A minute is enough to tell.
            val minute = FloatArray(Asr.RATE * 60); var n = 0
            library.voice(t, 60_000) { s, k -> val m = minOf(k, minute.size - n); s.copyInto(minute, n, 0, m); n += m }
            Asr.which(unpack(Languages.Which).readBytes(), vad.readBytes(), minute, n, codes)
        } ?: codes[0]
        val pack = packs.first { code.substringBefore('-') in Languages.codes(it) }
        val words = ArrayList<Word>(); val whole = t.ms * Asr.RATE / 1000f; var heard = 0L; var told = 0L
        Asr(unpack(pack), vad, unpack(Languages.Paragraphs)).use { a ->
            a.read(code, { push -> library.voice(t) { s, n -> on.ensureActive(); push(s, n); heard += n; if (System.nanoTime() - told > 200_000_000) { told = System.nanoTime(); _now.value = Reading(t.address, (heard / whole).coerceAtMost(1f), words.toList()) } } }) { on.ensureActive(); words += it }
        }
        return code to words
    }

    private fun hex(d: MessageDigest) = d.digest().joinToString("") { "%02x".format(it) }
}
