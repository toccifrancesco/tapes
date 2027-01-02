package dev.claudio.tapes

import dev.claudio.sound.Encoder
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.claudio.tapes.domain.Place
import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.store.Finished
import dev.claudio.tapes.store.Finisher
import dev.claudio.tapes.store.Shelf
import dev.claudio.tapes.take.TakeHeader
import dev.claudio.tapes.take.TakeWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Made-up sound through the phone's own encoders, all the way to a file that plays. No microphone, nothing outside the app's cache. */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "test")
    private val kept = ArrayList<Finished>()
    private val finisher = Finisher(File(dir, "work"), kept::add)

    /** A folder like any other, that can be made to fail. */
    private inner class FileShelf(var failWrites: Int = 0, var spoil: Boolean = false) : Shelf {
        val root = File(dir, "shelf").also { it.mkdirs() }
        override fun create(name: String, mime: String) = File(root, name).also { check(it.createNewFile()) }.path
        override fun exists(address: String) = File(address).exists()
        override fun write(address: String, from: File) {
            if (failWrites > 0) { failWrites--; File(address).writeBytes(from.readBytes().copyOf(from.length().toInt() / 2)); throw IOException("card out") }
            from.copyTo(File(address), overwrite = true)
            if (spoil) File(address).appendBytes(byteArrayOf(1))
        }
        override fun read(address: String): InputStream = File(address).inputStream()
        override fun name(address: String) = File(address).name
        override fun names() = root.list().orEmpty().toSet()
    }

    @Before fun clean() { dir.deleteRecursively(); dir.mkdirs() }
    @After fun over() { dir.deleteRecursively() }

    /** 440 Hz on the left, 1000 on the right. */
    private fun tone(p: Profile, seconds: Double) = ShortArray((p.rate * seconds).toInt() * p.channels) {
        (9_000 * sin(2 * PI * (if (it % p.channels == 0) 440 else 1000) * (it / p.channels) / p.rate)).toInt().toShort()
    }

    private fun take(p: Profile, pcm: ShortArray, end: Boolean = true, place: Place? = null): File {
        val f = File(dir, "1798658400000.take")
        TakeWriter(f, TakeHeader(p, p.rate, p.channels, 1_798_658_400_000)).use { w ->
            place?.let(w::place)
            val e = Encoder.of(p.codec, p.rate, p.channels, p.bitrate, w::codec, frames = w::audio)
            val step = p.rate / 25 * p.channels
            for (i in pcm.indices step step) { val b = pcm.copyOfRange(i, minOf(pcm.size, i + step)); e.feed(b, b.size) }
            w.flag(p.rate * 2L)
            if (end) { e.finish(); w.end() }
            e.release()
        }
        return f
    }

    private fun decode(path: String): Pair<MediaFormat, ShortArray> {
        val x = MediaExtractor().apply { setDataSource(path); selectTrack(0) }
        val f = x.getTrackFormat(0)
        val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!).apply { configure(f, null, null, 0); start() }
        val out = ByteArrayOutputStream(); val info = MediaCodec.BufferInfo(); var fed = false
        while (true) {
            if (!fed) { val i = c.dequeueInputBuffer(5_000); if (i >= 0) { val n = x.readSampleData(c.getInputBuffer(i)!!, 0); if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { c.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() } } }
            val o = c.dequeueOutputBuffer(info, 5_000)
            if (o >= 0) { val b = c.getOutputBuffer(o)!!; out.write(ByteArray(info.size).also { b.position(info.offset); b.get(it) }); c.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break }
        }
        c.release(); x.release()
        val b = java.nio.ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return f to ShortArray(b.remaining()).also(b::get)
    }

    /** How much of [hz] is in one channel, against its whole energy. */
    private fun share(s: ShortArray, ch: Int, channels: Int, rate: Int, hz: Int): Double {
        var a = 0.0; var b = 0.0; var e = 0.0; var n = 0
        for (i in rate / 2 * channels + ch until minOf(s.size, rate * 3 / 2 * channels) step channels) { val t = 2 * PI * hz * n++ / rate; a += s[i] * sin(t); b += s[i] * kotlin.math.cos(t); e += s[i].toDouble() * s[i] }
        return 2 * (a * a + b * b) / n / e
    }

    @Test fun aacBothProfiles() {
        for (p in listOf(Profile.VOICE, Profile.AUDIO)) {
            val shelf = FileShelf()
            val f = finisher.finish(take(p, tone(p, 5.0), place = Place(45.4642, -9.19)), shelf)!!
            val (format, pcm) = decode(f.address)
            assertEquals(p.rate, format.getInteger(MediaFormat.KEY_SAMPLE_RATE)); assertEquals(p.channels, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            // AAC pads the beginning and the end: up to three frames.
            assertEquals(5.0, pcm.size / p.channels / p.rate.toDouble(), 3 * 1024.0 / p.rate + .001)
            assertTrue(share(pcm, 0, p.channels, p.rate, 440) > .98)
            if (p.channels == 2) assertTrue(share(pcm, 1, 2, p.rate, 1000) > .98)
            assertTrue(f.name.startsWith(p.label) && f.name.endsWith(".m4a"))
            assertEquals(listOf(p.rate * 2L), f.take.flags)
            val r = MediaMetadataRetriever().apply { setDataSource(f.address) }
            assertTrue(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)!!.startsWith("+45.46"))
            assertEquals("the takes are gone", 0, dir.listFiles { x -> x.name.contains(".take") }!!.size)
            r.release()
        }
    }

    /** Lossless means every single sample. */
    @Test fun flacIsExact() {
        val pcm = tone(Profile.PRO, 5.0)
        val f = finisher.finish(take(Profile.PRO, pcm, place = Place(1.0, 2.0)), FileShelf())!!
        assertEquals(pcm.size / 2L, f.samples)
        assertArrayEquals(pcm, decode(f.address).second)
        val r = MediaMetadataRetriever().apply { setDataSource(f.address) }
        assertEquals("5000", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)); r.release()
    }

    /** Cut in many places, as a crash would: always a file that plays, with what there was. */
    @Test fun cutTakes() {
        for (p in listOf(Profile.AUDIO, Profile.PRO)) {
            val pcm = tone(p, 4.0)
            val whole = take(p, pcm, end = false).readBytes()
            for (part in listOf(.03, .2, .37, .5, .81, .999)) {
                val shelf = FileShelf()
                val t = File(dir, "2.take").apply { writeBytes(whole.copyOf((whole.size * part).toInt())) }
                val f = finisher.finish(t, shelf)!!
                assertFalse(f.take.clean)
                val got = decode(f.address).second
                assertTrue("$p $part", got.size > pcm.size * part * .6 && got.size <= pcm.size + 8192)
                if (p == Profile.PRO) assertArrayEquals(pcm.copyOf(got.size), got)
            }
        }
    }

    /** The card comes out while saving, then comes back; the copy is bad once. One file in the end, and the take never lost before it. */
    @Test fun savingStopsHalfway() {
        val t = take(Profile.AUDIO, tone(Profile.AUDIO, 3.0)); val shelf = FileShelf(failWrites = 2)
        repeat(2) { assertTrue(runCatching { finisher.finish(t, shelf) }.exceptionOrNull() is IOException); assertTrue(t.exists()); assertTrue(kept.isEmpty()) }
        shelf.spoil = true
        assertTrue(runCatching { finisher.finish(t, shelf) }.isFailure); assertTrue(t.exists())
        shelf.spoil = false
        finisher.finish(t, shelf)
        assertFalse(t.exists()); assertEquals(1, shelf.names().size); assertEquals(1, kept.size)
        assertEquals(3.0, decode(kept[0].address).second.size / 96_000.0, .1)
        // Same minute, same name: the second one steps aside.
        assertTrue(finisher.finish(take(Profile.AUDIO, tone(Profile.AUDIO, 1.0)), shelf)!!.name.endsWith(" (1).m4a"))
    }

    @Test fun nothingInside() {
        val t = File(dir, "3.take"); TakeWriter(t, TakeHeader(Profile.PRO, 48_000, 2, 0)).close()
        assertNull(finisher.finish(t, FileShelf())); assertFalse(t.exists())
    }
}
