package dev.claudio.sound

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MakerTest {
    @Test fun rates() {
        for (f in listOf(Maker.Form.MP3, Maker.Form.M4A)) for ((r, to) in listOf(8_000 to 22_050, 16_000 to 22_050, 44_100 to 44_100, 48_000 to 48_000, 88_200 to 44_100, 96_000 to 48_000, 192_000 to 48_000, 37_800 to 44_100)) assertEquals("$f $r", to, Maker.rate(f, r))
        assertEquals(48_000, Maker.rate(Maker.Form.OPUS, 44_100)); assertEquals(96_000, Maker.rate(Maker.Form.WAV, 96_000))
    }

    @Test fun theVoicesInTheMiddleAreHeardOnBothSides() {
        fun only(c: Int, of: Int = 6) = Decoder.mixed(ShortArray(of) { if (it == c) 10_000 else 0 }, of, 2).map { it.toInt() }
        assertTrue(only(2).let { it[0] == it[1] && it[0] > 2_500 }); assertTrue(only(0)[0] > 0 && only(0)[1] == 0); assertTrue(only(1)[0] == 0 && only(1)[1] > 0)
        assertTrue(only(4)[0] > 0 && only(4)[1] == 0); assertTrue(only(5)[0] == 0 && only(5)[1] > 0); assertEquals(listOf(0, 0), only(3))
        assertTrue(only(2, 4)[0] > 0 && only(2, 4)[1] == 0); assertTrue(only(3, 4)[1] > 0)
        // As loud as it gets, it never goes over.
        for (n in 3..8) { val all = Decoder.mixed(ShortArray(n) { 32_767 }, n, 2); assertTrue("$n: ${all.toList()}", all.all { it in 20_000..32_767 }) }
    }

    @Test fun pagesOfOpus() {
        // The sum of Ogg is the plain one of 32 bits, from the top: this is its known answer.
        assertEquals(0x89a1897f.toInt(), Ogg.crc("123456789".encodeToByteArray()))
        val head = "OpusHead".encodeToByteArray() + byteArrayOf(1, 2, 0x38, 1, 0, 0, 0, 0, 0, 0, 0); assertArrayEquals(head, Ogg.head("AOPUSHDR".encodeToByteArray() + ByteArray(8) + head + ByteArray(20)))
        val o = ByteArrayOutputStream(); val g = Ogg(o, head, listOf("TITLE" to "è".repeat(40_000)))
        repeat(120) { g.packet(ByteArray(255 + it)) }; g.finish(120 * 960L - 500)
        val b = o.toByteArray(); var at = 0; var n = 0; var packets = 0; var last = 0L; var flag = 0
        while (at < b.size) {
            assertEquals("OggS", b.decodeToString(at, at + 4)); val laces = b[at + 26].toInt() and 255; val size = (0 until laces).sumOf { b[at + 27 + it].toInt() and 255 }; val page = b.copyOfRange(at, at + 27 + laces + size)
            val sum = (0..3).sumOf { (page[22 + it].toInt() and 255) shl (8 * it) }; for (k in 22..25) page[k] = 0; assertEquals("page $n", sum, Ogg.crc(page)); assertEquals(n, page[18].toInt())
            packets += (0 until laces).count { page[27 + it] != 255.toByte() }; flag = page[5].toInt(); last = (0..7).sumOf { (page[6 + it].toLong() and 255) shl (8 * it) }; at += page.size; n++
        }
        assertEquals(122, packets); assertEquals(4, flag); assertEquals(120 * 960L - 500 + 0x138, last)
    }
}
