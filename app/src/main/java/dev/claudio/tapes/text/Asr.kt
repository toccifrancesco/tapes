package dev.claudio.tapes.text

import java.io.File
import java.io.IOException
import org.json.JSONArray

/** A word and when it is said, in ms. [text] can be a line break. */
data class Word(val text: String, val from: Long, val to: Long)

/** TinyASR, in `native/`. Everything from one thread. */
class Asr(model: File, vad: File, paragraphs: File) : AutoCloseable {
    private var models = need { load(model.path, vad.path, paragraphs.path) }

    /** [sound] is 16 kHz, one channel. [each] gets words as they are found. */
    fun read(language: String, sound: ((FloatArray, Int) -> Unit) -> Unit, each: (List<Word>) -> Unit) {
        val f = begin(models, language)
        fun drain() { while (true) each(words(String(next(f) ?: break, Charsets.UTF_8))) }
        try { sound { s, n -> push(f, s, n); drain() }; finish(f); drain() } finally { end(f) }
    }

    override fun close() { if (models != 0L) unload(models); models = 0 }

    companion object {
        const val RATE = 16_000
        init { runCatching { System.loadLibrary("tapesasr") } }

        private fun <T> need(f: () -> T): T = try { f() } catch (e: UnsatisfiedLinkError) { throw IOException("no transcription on this kind of phone", e) }

        /** Which of [among] is spoken in [sound]; null if nobody speaks. */
        fun which(model: ByteArray, vad: ByteArray, sound: FloatArray, n: Int, among: List<String>): String? = need { language(model, vad, sound, n, among.joinToString(",")) }.ifEmpty { null }

        fun words(json: String): List<Word> = JSONArray(json).let { a -> List(a.length()) { a.getJSONObject(it).run { Word(getString("text"), (getDouble("start") * 1000).toLong(), (getDouble("end") * 1000).toLong()) } } }

        @JvmStatic private external fun load(model: String, vad: String, paragraphs: String?): Long
        @JvmStatic private external fun unload(models: Long)
        @JvmStatic private external fun begin(models: Long, language: String): Long
        @JvmStatic private external fun push(file: Long, sound: FloatArray, n: Int)
        @JvmStatic private external fun finish(file: Long)
        @JvmStatic private external fun next(file: Long): ByteArray?
        @JvmStatic private external fun end(file: Long)
        @JvmStatic private external fun language(model: ByteArray, vad: ByteArray, sound: FloatArray, n: Int, among: String): String
    }
}
