package dev.claudio.tapes

import dev.claudio.tapes.audio.HighPass
import dev.claudio.tapes.audio.Peaks
import dev.claudio.tapes.audio.Ring
import dev.claudio.tapes.domain.Names
import dev.claudio.tapes.domain.Place
import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.take.Flac
import dev.claudio.tapes.take.TakeHeader
import dev.claudio.tapes.take.TakeReader
import dev.claudio.tapes.take.TakeWriter
import java.io.File
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TakeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val header = TakeHeader(Profile.AUDIO, 48_000, 2, 1_767_115_200_000)
    private val sound = List(12) { Random(it).nextBytes(20 + it * 7) }

    private fun take(): File = tmp.newFile().also { f ->
        TakeWriter(f, header).use { w ->
            w.codec(byteArrayOf(1, 2)); w.place(Place(45.5, 9.25))
            sound.forEachIndexed { i, b -> w.audio(b); if (i == 5) { w.flag(5000); w.peaks(byteArrayOf(9, 8)) } }
            w.end()
        }
    }

    @Test fun whole() {
        val got = ArrayList<ByteArray>()
        val s = TakeReader.read(take(), got::add)!!
        assertEquals(header, s.header); assertTrue(s.clean); assertEquals(Place(45.5, 9.25), s.place)
        assertEquals(listOf(5000L), s.flags); assertArrayEquals(byteArrayOf(9, 8), s.peaks); assertArrayEquals(byteArrayOf(1, 2), s.codec)
        assertEquals(sound.map { it.toList() }, got.map { it.toList() })
    }

    /** Cut at every single byte: never an error, and always a clean beginning of what was recorded. */
    @Test fun cutAnywhere() {
        val all = take().readBytes()
        val f = tmp.newFile()
        var most = 0
        for (n in 0 until all.size) {
            f.writeBytes(all.copyOf(n))
            val got = ArrayList<ByteArray>()
            val s = TakeReader.read(f, got::add)
            if (s == null) { assertTrue("a take was there at $n", got.isEmpty()); continue }
            assertFalse(s.clean)
            assertEquals(sound.take(got.size).map { it.toList() }, got.map { it.toList() })
            assertTrue(got.size >= most); most = got.size
        }
        assertEquals(sound.size, most)
    }

    /** A disk that wrote something else there: what follows isn't trusted. */
    @Test fun damaged() {
        val all = take().readBytes()
        val f = tmp.newFile()
        for (n in 6 until all.size) {
            f.writeBytes(all.copyOf().also { it[n] = (it[n].toInt() xor 0x55).toByte() })
            val got = ArrayList<ByteArray>()
            runCatching { TakeReader.read(f, got::add) }.onFailure { throw AssertionError("at $n", it) }
            assertEquals(sound.take(got.size).map { it.toList() }, got.map { it.toList() })
        }
        f.writeText("not a take"); assertNull(TakeReader.read(f))
    }

    @Test fun highPass() {
        fun left(hz: Int): Double {
            val s = ShortArray(24_000) { (10_000 * sin(2 * PI * hz * it / 24_000)).toInt().toShort() }
            HighPass(24_000, 80, 1).process(s, s.size)
            return s.drop(12_000).maxOf { abs(it.toInt()) } / 10_000.0
        }
        assertTrue(left(20) < .08); assertEquals(.707, left(80), .02); assertTrue(left(300) > .98)
    }

    @Test fun peaksAndRing() {
        val got = ArrayList<ByteArray>()
        val p = Peaks(48_000, 2, got::add)
        val s = ShortArray(9_600) { if (it == 101) Short.MIN_VALUE else if (it == 4_800) 8192 else 0 }
        p.add(s, 5_000); p.add(s.copyOfRange(5_000, 9_600), 4_600)
        assertEquals(listOf(listOf(0, 255), listOf(128, 0)), got.map { b -> b.map { it.toInt() and 255 } })
        val r = Ring(5)
        r.add(shortArrayOf(1, 2, 3), 3); assertArrayEquals(shortArrayOf(1, 2, 3), r.take())
        r.add(shortArrayOf(1, 2, 3, 4), 4); r.add(shortArrayOf(5, 6, 7), 3); assertArrayEquals(shortArrayOf(3, 4, 5, 6, 7), r.take())
        r.add(ShortArray(12) { it.toShort() }, 12); assertArrayEquals(shortArrayOf(7, 8, 9, 10, 11), r.take())
        assertEquals(0, r.take().size)
    }

    @Test fun names() {
        assertEquals("Audio 2026-12-30 18.20", Names.automatic(Profile.AUDIO, 1_798_651_200_000, ZoneId.of("Europe/Rome")))
        val there = setOf("a.m4a", "a (1).m4a")
        assertEquals("a (2).m4a", Names.free("a", "m4a", there::contains)); assertEquals("b.m4a", Names.free("b", "m4a", there::contains))
    }

    /** Frames made here by hand: only their heads matter for counting. */
    @Test fun flacCount() {
        fun frame(number: Int, size: Int): ByteArray {
            val num = if (number < 0x80) byteArrayOf(number.toByte()) else byteArrayOf((0xc0 or (number shr 6)).toByte(), (0x80 or (number and 63)).toByte())
            val h = byteArrayOf(-1, 0xf8.toByte(), 0x7a, 0x18) + num + byteArrayOf(((size - 1) shr 8).toByte(), (size - 1).toByte())
            // Sound that looks like the start of a frame must not count.
            return h + Flac.crc8(h, 0, h.size).toByte() + byteArrayOf(-1, 0xf8.toByte(), 0x7a, 0x18, 3, 1, 1, 77) + Random(number).nextBytes(40)
        }
        val c = Flac.Counter(4608)
        for (i in 0 until 300) c.add(if (i % 3 == 0) frame(i, 4608) else if (i % 3 == 1) frame(i, 4608) + ByteArray(0) else frame(i, 4608))
        c.add(frame(300, 4608) + frame(301, 1000))
        assertEquals(301L * 4608 + 1000, c.samples)
        val info = ByteArray(34).also { it[2] = 0x12; it[13] = 0xf3.toByte() }
        assertEquals(0x1200, Flac.blockSize(info))
        val head = Flac.head(info, 0x3_1234_5678L, listOf("DATE" to "2026"))
        assertEquals(listOf(0xf3, 0x12, 0x34, 0x56, 0x78), head.slice(21..25).map { it.toInt() and 255 })
        assertEquals("+45.50000-9.25000/", Flac.placeText(Place(45.5, -9.25)))
    }
}
