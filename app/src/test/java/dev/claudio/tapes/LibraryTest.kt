package dev.claudio.tapes

import dev.claudio.tapes.domain.Names
import dev.claudio.tapes.store.Found
import dev.claudio.tapes.store.Scan
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.take.Flac
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private fun tape(n: String, size: Long, mod: Long = 5, here: Boolean = true, trashed: Boolean = false) = Tape("u/$n", n, size, mod, "AUDIO", 1, 1000, color = 7, here = here, trashed = trashed)
    private fun file(n: String, size: Long, mod: Long = 5) = Found("u/$n", n, size, mod)

    @Test fun scan() {
        val rows = listOf(tape("same", 1), tape("first", 2, 0), tape("old name", 3), tape("gone", 4), tape("changed", 5), tape("was out", 6, here = false), tape("bin", 7, trashed = true))
        val s = Scan.of(rows, listOf(file("same", 1), file("first", 2, 9), file("new name", 3), file("changed", 55), file("was out", 6), file("stranger", 8)), false)
        assertEquals(setOf("first", "was out", "gone"), s.put.map { it.name }.toSet())
        assertEquals(9, s.put.first { it.name == "first" }.modified); assertFalse(s.put.first { it.name == "gone" }.here); assertTrue(s.put.first { it.name == "was out" }.here)
        assertEquals("u/old name", s.moved.single().first); assertEquals(7, s.moved.single().second.color); assertEquals("new name", s.moved.single().second.name)
        assertEquals(listOf("changed", "stranger"), s.new.map { it.name })
        // The card out: everything hidden, nothing forgotten; the trash isn't touched.
        val out = Scan.of(rows, emptyList(), false); assertTrue(out.put.none { it.here }); assertEquals(5, out.put.size); assertTrue(out.put.none { it.name == "bin" })
    }

    @Test fun daysInTheTrash() {
        val d = Tape.DAY; val t = tape("x", 1).copy(trashed = true, trashedAt = 100 * d)
        assertEquals(listOf(30, 30, 29, 1, 0, 0), listOf(100 * d, 100 * d + 1, 101 * d, 130 * d - 1, 130 * d, 999 * d).map(t::daysLeft))
        assertEquals(30, t.copy(trashedAt = 0).daysLeft(999 * d))
    }

    @Test fun typedNames() {
        assertEquals("a b c", Names.clean(" a/b:c. ")); assertEquals("però 3.5", Names.clean("però 3.5")); assertEquals("", Names.clean("../")); assertEquals("x (1)", Names.free("x", "") { it == "x" })
    }

    @Test fun wave() {
        val p = ByteArray(10_000) { if (it == 5_001) -1 else 10 }
        val w = Tape.wave(p, 2); assertEquals(Tape.WAVE, w.size); assertEquals(1, w.count { it.toInt() == -1 }); assertEquals(599.0, w.indexOfFirst { it.toInt() == -1 }.toDouble(), 1.0)
        assertArrayEquals(byteArrayOf(4, 6), Tape.wave(byteArrayOf(1, 4, 6, 2), 2))
    }

    @Test fun sharedFlacForgetsThePlace() {
        val f = File.createTempFile("tape", ".flac"); val info = ByteArray(34); val sound = ByteArray(50) { it.toByte() }
        f.writeBytes(Flac.head(info, 9, listOf("DATE" to "2026", "LOCATION" to "+45.46420+9.19000/")) + sound)
        val before = f.length(); Flac.forget(f); val s = f.readBytes()
        assertEquals(before, f.length()); val t = s.toString(Charsets.ISO_8859_1)
        assertFalse(t.contains("45.4")); assertFalse(t.contains("9.19")); assertTrue(t.contains("DATE=2026")); assertArrayEquals(sound, s.copyOfRange(s.size - 50, s.size))
        f.delete()
    }
}
