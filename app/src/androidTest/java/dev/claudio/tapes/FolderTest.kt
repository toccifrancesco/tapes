package dev.claudio.tapes

import dev.claudio.sound.Encoder
import dev.claudio.sound.Decoder
import dev.claudio.sound.PcmFile
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.claudio.tapes.domain.Place
import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.store.Db
import dev.claudio.tapes.store.Finisher
import dev.claudio.tapes.store.Library
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.store.TreeShelf
import dev.claudio.tapes.store.toTape
import dev.claudio.tapes.take.TakeHeader
import dev.claudio.tapes.take.TakeWriter
import java.io.File
import java.io.InputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On the real folder, through Android's own documents, with made-up sounds. Only where the app was given a folder called TapesTest;
 * it takes away only what it made, by the date it gives to everything: 1 January 2001.
 */
@RunWith(AndroidJUnit4::class)
class FolderTest {
    private val c: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(c.cacheDir, "foldertest")
    private lateinit var shelf: TreeShelf
    private lateinit var db: Db
    private lateinit var lib: Library
    private val at = 978_346_800_000L

    @Before fun open() {
        val f = c.getSharedPreferences("settings", 0).getString("folder", null)
        assumeTrue("no test folder", f?.endsWith("TapesTest") == true)
        dir.mkdirs(); shelf = TreeShelf(c, Uri.parse(f)); db = Room.inMemoryDatabaseBuilder(c, Db::class.java).build(); lib = Library(c, { db }, { shelf }); clear()
    }
    @After fun close() { if (::shelf.isInitialized) { clear(); db.close() }; dir.deleteRecursively() }
    private fun clear() { for (t in listOf(false, true)) shelf.sounds(t).filter { "2001-01-01" in it.name || it.name.startsWith("zz test", true) }.forEach { shelf.delete(it.address) } }

    private fun sound(p: Profile, seconds: Int) = ShortArray(p.rate * seconds * p.channels) { val n = it / p.channels; (6_000 * sin(2 * PI * 440 * n / p.rate) + 3_000 * sin(2 * PI * (300 + n / 4_800 % 50 * 20) * n / p.rate)).toInt().toShort() }

    private fun make(p: Profile, pcm: ShortArray, mp3: Boolean = false): Tape {
        val f = File(dir, "x.take")
        TakeWriter(f, TakeHeader(p, p.rate, p.channels, at, p.codec(mp3))).use { w ->
            w.place(Place(45.4642, 9.19))
            val e = Encoder.of(w.header.codec, p.rate, p.channels, p.bitrate, w::codec, frames = w::audio)
            for (i in pcm.indices step 3_840) { val b = pcm.copyOfRange(i, minOf(pcm.size, i + 3_840)); e.feed(b, b.size) }
            w.flag(p.rate * 3L); e.finish(); w.end(); e.release()
        }
        var t: Tape? = null
        Finisher(File(dir, "w")) { t = it.toTape(); db.tapes().put(t!!) }.finish(f, shelf)
        return t!!
    }
    private fun all(a: String): ShortArray { val out = ArrayList<ShortArray>(); Decoder(c, Uri.parse(a)).use { d -> while (d.next { _, s, _ -> out += s }) Unit }; val r = ShortArray(out.sumOf { it.size }); var k = 0; for (s in out) { s.copyInto(r, k); k += s.size }; return r }
    private fun where(a: Uri): String? = MediaMetadataRetriever().run { c.contentResolver.openFileDescriptor(a, "r")!!.use { setDataSource(it.fileDescriptor) }; extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION).also { release() } }
    private fun find(name: String) = db.tapes().all().first { it.name == name }

    /** Jumping about gives the same samples as playing from the start. */
    @Test fun jumps() {
        val pcm = sound(Profile.PRO, 20); val t = make(Profile.PRO, pcm)
        val aac = make(Profile.AUDIO, sound(Profile.AUDIO, 20)); val whole = all(aac.address)
        for ((a, right) in listOf(t to pcm, aac to whole)) {
            val f = PcmFile(Decoder(c, Uri.parse(a.address))); val b = ShortArray(4_800 * 2)
            for (s in listOf(0.0, 13.37, 2.1, 19.2, 7.9, 7.4, 6.9) + List(25) { kotlin.random.Random(it).nextDouble(0.0, 19.8) }) {
                val from = (s * 48_000).toLong(); f.around(from, 1)
                val until = System.currentTimeMillis() + 3_000; while (!f.read(from, 4_800, b)) { check(System.currentTimeMillis() < until) { "slow at $s" }; Thread.sleep(2) }
                val r = right.copyOfRange((from * 2).toInt(), (from * 2).toInt() + b.size)
                if (a === t) assertArrayEquals("flac at $s", r, b) else assertTrue("aac at $s", r.indices.maxOf { abs(r[it] - b[it]) } < 40)
            }
            f.close()
        }
    }

    @Test fun renameTrashAndBack() = runBlocking {
        val t = make(Profile.AUDIO, sound(Profile.AUDIO, 2)); val u = make(Profile.AUDIO, sound(Profile.AUDIO, 2))
        lib.color(t, 7); lib.rename(db.tapes().get(t.address)!!, "zz test: però/1"); val n = find("zz test però 1.m4a"); assertEquals(7, n.color)
        lib.rename(u, "ZZ test però 1"); find("ZZ test però 1 (1).m4a")
        lib.rename(n, "zz TEST però 1"); assertEquals(7, find("zz TEST però 1.m4a").color)
        val again = find("zz TEST però 1.m4a"); lib.trash(again); assertTrue(find("zz TEST però 1.m4a").trashed); assertTrue(shelf.sounds(true).any { it.name == "zz TEST però 1.m4a" })
        // Same name again: in the trash nothing takes the place of anything.
        val v = make(Profile.AUDIO, sound(Profile.AUDIO, 1)); lib.rename(v, "zz TEST però 1"); lib.trash(find("zz TEST però 1.m4a").let { x -> db.tapes().all().first { it.name == x.name && !it.trashed } })
        assertEquals(2, shelf.sounds(true).count { it.name.startsWith("zz") }); lib.look()
        assertEquals(2, db.tapes().all().count { it.trashed && it.here && it.name.startsWith("zz") })
        lib.trash(db.tapes().all().first { it.trashed && it.color == 7 }, back = true); assertTrue(db.tapes().all().any { !it.trashed && it.color == 7 && it.here })
        // Renamed by another app: colour and flags follow.
        val w = db.tapes().all().first { !it.trashed && it.color == 7 }; lib.look(); shelf.rename(w.address, "zz test outside.m4a"); lib.look(); assertEquals(7, find("zz test outside.m4a").color)
    }

    /** As on a new phone: an empty database, the backup, and the files copied into the folder before or after it. */
    @Test fun comesBackFromTheBackup() = runBlocking {
        val t = make(Profile.AUDIO, sound(Profile.AUDIO, 4)); lib.color(t, 77); db.tapes().put(dev.claudio.tapes.store.Text(t.address, "it", "0\t900\tciao"))
        val kept = lib.keepsake().mapValues { it.value.decodeToString() }
        for (after in listOf(false, true)) {
            val new = Room.inMemoryDatabaseBuilder(c, Db::class.java).build(); var there = !after; val l = Library(c, { new }, { shelf.takeIf { there } })
            assertTrue(l.isEmpty()); if (!after) { l.look(); assertTrue(l.isEmpty()) }
            l.join(kept); if (after) { assertEquals(0, new.tapes().all().count { it.here }); there = true; l.look() }
            val g = new.tapes().all().single { it.name == t.name }
            assertTrue(g.here); assertEquals(t.address, g.address); assertEquals(77, g.color); assertEquals(t.flags, g.flags); assertEquals("AUDIO", g.profile); assertEquals(45.4642, g.latitude!!, 1e-9); assertEquals(at, g.startedAt)
            assertEquals("0\t900\tciao", new.tapes().textNow(g.address)!!.words); assertFalse(l.isEmpty()); new.close()
        }
    }

    /** The recordings of 0.1.2, next to Tapes' new folder, go into it with all that is known about them; other apps' sounds don't. */
    @Test fun intoItsOwnFolder() = runBlocking {
        val tree = Uri.parse(c.getSharedPreferences("settings", 0).getString("folder", null)); val own = TreeShelf(c, tree, shelf.own()); val new = Library(c, { db }, { own })
        fun gone() { for (t in listOf(false, true)) own.sounds(t).filter { "2001-01-01" in it.name || it.name.startsWith("zz test") }.forEach { own.delete(it.address) } }
        gone()
        try {
            val t = make(Profile.PRO, sound(Profile.PRO, 3)); val bytes = shelf.read(t.address).use { it.readBytes() }; lib.color(t, 7); db.tapes().put(dev.claudio.tapes.store.Text(t.address, "it", "0\t900\tciao"))
            val b = make(Profile.AUDIO, sound(Profile.AUDIO, 2)); lib.trash(b); val named = make(Profile.VOICE, sound(Profile.VOICE, 2)); lib.rename(named, "zz test mine")
            // Another app's, and one of ours this phone has forgotten.
            shelf.write(shelf.create("zz test stranger.m4a", "audio/mp4"), File(dir, "s").apply { writeBytes(ByteArray(9)) })
            val lost = make(Profile.VOICE, sound(Profile.VOICE, 1)); db.tapes().forget(lost.address); lib.look()
            // The name is taken in there.
            own.write(own.create(t.name, "audio/flac"), File(dir, "s"))
            val (ours, others) = lib.outside(shelf); assertEquals(3, ours); assertTrue(others >= 1)
            assertEquals(0, new.gather(shelf, own)); new.look()
            val x = db.tapes().all().single { it.color == 7 }; assertTrue(x.here); assertEquals(t.name.replace(".flac", " (1).flac"), x.name); assertEquals(t.marks, x.marks); assertEquals("PRO", x.profile); assertArrayEquals(bytes, own.read(x.address).use { it.readBytes() })
            assertEquals("0\t900\tciao", db.tapes().textNow(x.address)!!.words); assertTrue(new.fine(x).size in 59..61)
            assertTrue(find("zz test mine.m4a").here); assertTrue(db.tapes().all().single { it.trashed && it.size == b.size }.here); assertTrue(own.sounds(true).any { it.name == b.name }); assertTrue(own.sounds().any { it.size == lost.size })
            assertTrue("the stranger stays", shelf.sounds().any { it.name == "zz test stranger.m4a" }); assertEquals(0, new.outside(shelf).first); assertEquals(0, new.gather(shelf, own))
        } finally { gone() }
    }

    /** The shape in fine steps: the same from the take and from the file, and it follows the recording everywhere. */
    @Test fun fineSteps() = runBlocking {
        val t = make(Profile.AUDIO, sound(Profile.AUDIO, 10)); val f = lib.fine(t); assertEquals(200.0, f.size.toDouble(), 2.0); assertTrue(f.drop(3).dropLast(3).all { (it.toInt() and 255) in 90..150 })
        val to = lib.rename(t, "zz test fine"); assertArrayEquals(f, db.tapes().fine(to)!!.peaks); assertNull(db.tapes().fine(t.address))
        lib.trash(db.tapes().get(to)!!); val b = find("zz test fine.m4a"); assertArrayEquals(f, db.tapes().fine(b.address)!!.peaks); lib.delete(b); assertNull(db.tapes().fine(b.address))
    }

    @Test fun trashLastsThirtyDays() = runBlocking {
        // It looks at the trash months later: anything else in there would go too.
        assumeTrue("something in the trash", shelf.sounds(true).isEmpty())
        val day = Tape.DAY; val now = System.currentTimeMillis()
        val a = make(Profile.VOICE, sound(Profile.VOICE, 2)); val b = make(Profile.VOICE, sound(Profile.VOICE, 3)); val kept = make(Profile.VOICE, sound(Profile.VOICE, 4))
        fun of(t: Tape) = db.tapes().all().firstOrNull { it.size == t.size }
        lib.trash(a); lib.look(now + 1_000)
        assertEquals(30, of(a)!!.daysLeft(now + 1_000)); assertEquals(1, of(a)!!.daysLeft(now + 29 * day + day / 2))
        // Put there by another app: the days start when it is seen.
        shelf.trash(b.address); lib.look(now + 10 * day); assertTrue(of(b)!!.trashed); assertEquals(30, of(b)!!.daysLeft(now + 10 * day))
        lib.look(now + 29 * day); assertEquals(2, shelf.sounds(true).count { "2001-01-01" in it.name })
        lib.look(now + 31 * day); assertNull(of(a)); assertTrue(of(b)!!.trashed); assertEquals(1, shelf.sounds(true).count { "2001-01-01" in it.name })
        // Back in the list, however long ago it was thrown away: it stays.
        lib.trash(of(b)!!, back = true); lib.look(now + 500 * day); assertEquals(0L, of(b)!!.trashedAt)
        for (t in listOf(b, kept)) assertTrue(shelf.sounds().any { it.address == of(t)!!.address })
    }

    /** Reading has to be far faster than listening: for conversions, and for the sound while winding. */
    @Test fun readsFast() {
        for (t in listOf(make(Profile.PRO, sound(Profile.PRO, 20)), make(Profile.AUDIO, sound(Profile.AUDIO, 20)), make(Profile.AUDIO, sound(Profile.AUDIO, 20), mp3 = true))) {
            val a = System.nanoTime(); val n = all(t.address).size / 96_000.0; val ms = (System.nanoTime() - a) / 1_000_000
            Log.i("TapesLab", "reading 20 s of ${t.extension}: $ms ms"); assertEquals(20.0, n, .1); assertTrue("${t.extension} $ms", ms < 1_500)
        }
    }

    @Test fun mp3AndSpeed() = runBlocking {
        val t = make(Profile.PRO, sound(Profile.PRO, 60)); val from = System.currentTimeMillis()
        lib.mp3(t, keep = false); val took = System.currentTimeMillis() - from; Log.i("TapesLab", "mp3 of 60 s in $took ms")
        val m = db.tapes().all().first { it.extension == "MP3" }; assertEquals(60_000.0, m.ms.toDouble(), 100.0); assertEquals(listOf(3_000L), m.marks); assertEquals(t.title, m.title)
        assertTrue(find(t.name).trashed); assertTrue("too slow: $took", took < 8_000)
        val v = make(Profile.VOICE, sound(Profile.VOICE, 5), mp3 = true); assertEquals("MP3", v.extension); assertEquals(5_000.0, v.ms.toDouble(), 100.0); assertEquals(5.0, all(v.address).size / 24_000.0, .1)
    }

    @Test fun trims() = runBlocking {
        val pcm = sound(Profile.PRO, 10); val t = make(Profile.PRO, pcm); val f = lib.trim(t, 2_000, 5_500)
        assertArrayEquals(pcm.copyOfRange(2 * 96_000, 11 * 48_000), all(f)); assertEquals(listOf(1_000L), db.tapes().get(f)!!.marks); assertArrayEquals("the original is as it was", pcm, all(t.address))
        val a = make(Profile.AUDIO, sound(Profile.AUDIO, 10)); val g = lib.trim(a, 2_000, 5_500); assertEquals(3_500.0, db.tapes().get(g)!!.ms.toDouble(), 60.0)
    }

    @Test fun sharedWithoutThePlace() = runBlocking {
        for (p in listOf(Profile.AUDIO, Profile.PRO)) {
            val t = make(p, sound(p, 3)); val raw = c.contentResolver.openInputStream(Uri.parse(t.address))!!.use(InputStream::readBytes)
            assertTrue("$p has it", "45.46" in String(raw, Charsets.ISO_8859_1))
            val i = lib.share(t); @Suppress("DEPRECATION") val u = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
            val copy = c.contentResolver.openInputStream(u)!!.use(InputStream::readBytes)
            assertFalse("$p gives it away", "45.46" in String(copy, Charsets.ISO_8859_1)); assertNull(where(u))
            val f = File(dir, "s").apply { writeBytes(copy) }; assertArrayEquals("$p sounds the same", all(t.address), all(Uri.fromFile(f).toString()))
        }
    }
}
