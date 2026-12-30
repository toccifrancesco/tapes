package dev.claudio.tapes

import dev.claudio.cloud.Backup
import dev.claudio.cloud.Item
import dev.claudio.cloud.Kind
import dev.claudio.cloud.Outcome
import dev.claudio.cloud.Remote
import dev.claudio.cloud.RemoteFile
import dev.claudio.tapes.store.Found
import dev.claudio.tapes.store.Keepsake
import dev.claudio.tapes.store.Scan
import dev.claudio.tapes.store.Tape
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepsakeTest {
    private val full = Tape("content://a/1", "però \"x\".flac", 100, 5, "PRO", 1_000, 60_000, 0xFF112233.toInt(), "5,900", 45.4642, 9.19, byteArrayOf(1), 7_000, true)
    private val plain = Tape("content://a/2", "b.m4a", 200, 5, "AUDIO", 2_000, 9_000, trashed = true)

    @Test fun allButTheSoundComesBack() {
        val back = Keepsake.decode(Keepsake.encode(listOf(plain, full)))
        assertEquals(listOf(full.name, plain.name), back.map { it.name })
        val f = back[0]
        assertEquals(full.copy(address = f.address, modified = 0, wave = null, here = false), f)
        assertEquals(listOf("PRO", 45.4642, 9.19, true), listOf(f.profile, f.latitude, f.longitude, f.recovered))
        assertNull(back[1].place); assertTrue(back[1].trashed); assertTrue(back.all { it.address.startsWith(Keepsake.WAITING) && !it.here })
        assertEquals(Keepsake.textName(full), Keepsake.textName(f))
        // The same things, the same bytes: nothing goes up for nothing.
        assertEquals(Keepsake.encode(listOf(plain, full)), Keepsake.encode(back))
    }

    @Test fun waitsForItsSound() {
        val back = Keepsake.decode(Keepsake.encode(listOf(full)))
        assertTrue(Scan.of(back, emptyList(), false).run { put.isEmpty() && moved.isEmpty() })
        val s = Scan.of(back, listOf(Found("content://new/9", full.name, 100, 77), Found("content://new/8", full.name + "2", 100, 77)), false)
        val (from, t) = s.moved.single()
        assertEquals(back[0].address, from); assertEquals("content://new/9", t.address); assertEquals(77, t.modified); assertTrue(t.here); assertEquals(full.color, t.color); assertEquals(full.flags, t.flags)
        assertEquals("content://new/8", s.new.single().address)
    }

    @Test fun bothSidesStay() {
        val back = Keepsake.decode(Keepsake.encode(listOf(full, plain)))
        // Renamed here since, with another colour, one more flag, and no place.
        val here = full.copy(name = "new name.flac", color = 3, flags = "900,1200", latitude = null, longitude = null, position = 0)
        val (a, b) = Keepsake.joined(listOf(here), back)
        assertEquals("new name.flac", a.first.name); assertEquals(3, a.first.color); assertEquals("5,900,1200", a.first.flags); assertEquals(45.4642, a.first.latitude!!, 0.0); assertEquals(7_000, a.first.position); assertEquals(here.address, a.first.address)
        assertEquals(b.second, b.first)
        // A file already seen in the folder, that says nothing of itself.
        val met = Tape("content://n/1", full.name, 100, 99, "", 99, 60_000)
        val m = Keepsake.joined(listOf(met), back)[0].first
        assertEquals("PRO", m.profile); assertEquals(1_000, m.startedAt); assertEquals(99, m.modified); assertTrue(m.here)
        // Twice changes nothing more.
        assertEquals(m, Keepsake.joined(listOf(m), back)[0].first)
    }

    /** Through the suite's own backup, encrypted, to another phone. */
    @Test fun throughTheBackup() {
        val cloud = Memory(); val key = ByteArray(32) { it.toByte() }; val dir = File.createTempFile("tapes", "").apply { delete(); mkdirs() }
        val items = listOf(Item(Keepsake.LIST, Kind.Data, Keepsake.encode(listOf(full)).encodeToByteArray()), Item(Keepsake.textName(full), Kind.Data, "it\n0\t9\tciao".encodeToByteArray()))
        val one = Backup("tapes", key, cloud, File(dir, "one"))
        assertTrue(one.run(items) is Outcome.Done)
        assertTrue(cloud.files.values.none { "45.4" in it.first.toString(Charsets.ISO_8859_1) || "ciao" in it.first.toString(Charsets.ISO_8859_1) })
        val before = cloud.files.toMap(); one.run(items); assertEquals(before.keys, cloud.files.keys)
        var got: Map<String, String> = emptyMap()
        val two = Backup("tapes", key, cloud, File(dir, "two"))
        assertTrue(two.run(emptyList()) is Outcome.Another)
        two.restore(File(dir, "back")) { m -> got = m.mapValues { it.value.readText() } }
        assertEquals(full.flags, Keepsake.decode(got[Keepsake.LIST]!!).single().flags); assertEquals("it\n0\t9\tciao", got[Keepsake.textName(full)])
        dir.deleteRecursively(); assertFalse(dir.exists())
    }

    private class Memory : Remote {
        val files = LinkedHashMap<String, Pair<ByteArray, String>>(); private var n = 0
        private fun info(p: String) = files[p]!!.let { RemoteFile(p, it.first.size.toLong(), it.second, 1) }
        override fun get(path: String): Pair<RemoteFile, InputStream>? = files[path]?.let { info(path) to it.first.inputStream() }
        override fun put(path: String, size: Long, rev: String?, write: (OutputStream) -> Unit): RemoteFile { files[path] = ByteArrayOutputStream().also(write).toByteArray() to "r${++n}"; return info(path) }
        override fun list(folder: String) = files.keys.filter { it.startsWith("$folder/") }.map(::info)
        override fun delete(path: String) { files.remove(path) }
    }
}
