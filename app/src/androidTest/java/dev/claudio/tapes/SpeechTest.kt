package dev.claudio.tapes

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.claudio.tapes.store.Db
import dev.claudio.tapes.store.Library
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.store.Text
import dev.claudio.tapes.store.TreeShelf
import dev.claudio.tapes.text.Languages
import dev.claudio.tapes.text.Reader
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The phone's own synthetic voice reads a made-up text, and the text has to come back. Downloads a language into the test folder. */
@RunWith(AndroidJUnit4::class)
class SpeechTest {
    private val c: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(c.cacheDir, "speechtest").apply { mkdirs() }
    private fun say(s: String) = Log.i("TapesLab", s)

    private fun speak(text: String, l: Locale, name: String): File {
        val up = CountDownLatch(1); var ok = false; lateinit var tts: TextToSpeech
        InstrumentationRegistry.getInstrumentation().runOnMainSync { tts = TextToSpeech(c) { ok = it == TextToSpeech.SUCCESS; up.countDown() } }
        up.await(10, TimeUnit.SECONDS); assumeTrue("no voice", ok && tts.setLanguage(l) >= 0)
        val f = File(dir, "$name.wav"); val done = CountDownLatch(1)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() { override fun onStart(i: String?) {}; override fun onDone(i: String?) = done.countDown(); @Deprecated("") override fun onError(i: String?) = done.countDown() })
        tts.synthesizeToFile(text, Bundle(), f, "x"); assertTrue(done.await(40, TimeUnit.SECONDS)); tts.shutdown(); return f
    }
    private fun plain(s: String) = s.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }
    /** Words wrong, missing or added, out of the right ones. */
    private fun wrong(a: List<String>, b: List<String>): Double { var p = IntArray(b.size + 1) { it }; for (i in a.indices) { val q = IntArray(b.size + 1); q[0] = i + 1; for (j in b.indices) q[j + 1] = minOf(p[j] + if (a[i] == b[j]) 0 else 1, p[j + 1] + 1, q[j] + 1); p = q }; return p[b.size].toDouble() / a.size }

    @Test fun whatIsSaidIsWritten() {
        val folder = c.getSharedPreferences("settings", 0).getString("folder", null); assumeTrue(folder?.endsWith("TapesTest") == true)
        val db = Room.inMemoryDatabaseBuilder(c, Db::class.java).build(); val shelf = TreeShelf(c, Uri.parse(folder)); val lib = Library(c, { db }, { shelf })
        // The languages go in the suite's folder, here one inside the test folder; they start from where 0.1.2 kept them.
        val suite = TreeShelf(c, Uri.parse(folder), shelf.own())
        val r = Reader(c, CoroutineScope(Dispatchers.Default), { db }, { suite }, { shelf }, lib)
        val pack = Languages.Packs.first(); var a = System.currentTimeMillis()
        if (suite.models(TreeShelf.MODELS).none { it.name == pack.file }) { r.get(pack); do Thread.sleep(200) while (pack.file in r.coming.value); assertEquals(null, r.trouble.value); say("download: ${System.currentTimeMillis() - a} ms") }
        val texts = mapOf(
            Locale.ITALIAN to "Ieri mattina sono andato al mercato con mia sorella. Abbiamo comprato tre chili di arance, del pane fresco e un mazzo di fiori gialli per la cucina. Poi ha cominciato a piovere, e siamo rimasti sotto la tettoia a parlare con il signore che vende il formaggio. Ci ha raccontato che da giovane suonava la fisarmonica nelle feste di paese.",
            Locale.ENGLISH to "The meeting starts at nine, so please bring the drawings and the small blue box. We still have to decide where the new window goes, and who is going to paint the kitchen before winter.",
        )
        for ((l, text) in texts) {
            val f = speak(text, l, l.language); if (InstrumentationRegistry.getArguments().getString("keep") != null) f.copyTo(File(c.getExternalFilesDir(null), f.name), true)
            val t = Tape(Uri.fromFile(f).toString(), f.name, f.length(), 1, "", 1, lib.run { var n = 0L; voice(Tape(Uri.fromFile(f).toString(), "", 0, 0, "", 0, 0)) { _, k -> n += k }; n * 1000 / 16_000 })
            db.tapes().put(t); a = System.currentTimeMillis(); r.read(t); do Thread.sleep(50) while (r.now.value.let { it != null && it.trouble == null })
            assertEquals(null, r.now.value?.trouble); val got = db.tapes().textNow(t.address)!!; val words = Text.read(got.words); val said = words.joinToString(" ") { it.text }
            say("${l.language}: ${t.ms} ms of speech in ${System.currentTimeMillis() - a} ms, heard as ${got.language}, wrong ${wrong(plain(text), plain(said))}"); say(said)
            assertEquals(l.language, got.language); assertTrue(said, wrong(plain(text), plain(said)) < .15)
            assertTrue(words.zipWithNext().all { (x, y) -> y.from >= x.from }); assertTrue(words.last().to in t.ms * 7 / 10..t.ms + 500)
        }
        // Back to where 0.1.2 had it, and moved again: one good copy, nothing left behind, nothing downloaded.
        val all = suite.models(TreeShelf.MODELS); for (m in all.filter { it.name != ".nomedia" }) { val f = File(dir, "m"); suite.read(m.address).use { i -> f.outputStream().use { i.copyTo(it) } }; shelf.addModel(TreeShelf.OLD_MODELS, m.name, f); suite.delete(m.address); f.delete() }
        r.gather(); val end = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < end && shelf.models(TreeShelf.OLD_MODELS).isNotEmpty()) Thread.sleep(200)
        assertEquals(null, r.trouble.value); assertEquals(all.map { it.name to it.size }.toSet(), suite.models(TreeShelf.MODELS).map { it.name to it.size }.toSet()); assertTrue(pack.file in r.here.value.orEmpty())
        db.close(); dir.deleteRecursively()
    }
}
