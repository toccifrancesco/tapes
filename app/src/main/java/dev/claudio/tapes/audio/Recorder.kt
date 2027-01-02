package dev.claudio.tapes.audio

import dev.claudio.sound.Encoder
import dev.claudio.sound.HighPass
import dev.claudio.sound.Peaks
import dev.claudio.sound.Ring
import dev.claudio.sound.Trail
import android.os.Process
import android.util.Log
import dev.claudio.tapes.domain.Place
import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.take.TakeHeader
import dev.claudio.tapes.take.TakeWriter
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** [ms] is what is recorded so far. [left] and [right] go from 0 to 1. [marks]: the flags, in ms. [silenced]: a call has the microphone, nothing is written. */
data class Recording(
    val on: Boolean = false, val paused: Boolean = false, val silenced: Boolean = false, val profile: Profile = Profile.AUDIO,
    val ms: Long = 0, val left: Float = 0f, val right: Float = 0f, val marks: List<Long> = emptyList(), val problem: Problem? = null,
)

enum class Problem { Microphone, Space, Unknown }

/**
 * Records into takes in [dir], one at a time, on a thread of its own. [done] gets each take when it is over, whichever way that
 * happened; from there on it is the finisher's.
 *
 * Armed (the app on screen, with "5 seconds before" on) it listens and keeps only the last seconds in memory.
 */
class Recorder(private val dir: File, private val done: (File) -> Unit) {
    private val _state = MutableStateFlow(Recording())
    val state: StateFlow<Recording> = _state.asStateFlow()
    @Volatile private var mp3 = false
    @Volatile private var session: Session? = null
    /** The sound just recorded, for who draws it. */
    val trail = Trail()
    /** The take being written: nobody else may touch it. */
    val current: File? get() = session?.take

    @Synchronized fun arm(profile: Profile) {
        val s = session
        if (s != null && (s.recording || s.profile == profile)) return
        s?.over()
        session = Session(profile, false).also { it.start() }
    }

    @Synchronized fun disarm() { session?.let { if (!it.recording) { it.over(); session = null } } }

    @Synchronized fun start(profile: Profile, mp3: Boolean = false) {
        this.mp3 = mp3
        val s = session
        if (s != null && s.recording) return
        _state.value = Recording(on = true, profile = profile)
        if (s != null && s.profile == profile && s.isAlive) { s.recording = true; s.tell(Say.Record) } else {
            s?.over()
            session = Session(profile, true).also { it.start() }
        }
    }

    fun pause() = tell(Say.Pause)
    fun resume() = tell(Say.Resume)
    fun flag() = tell(Say.Flag)
    fun place(p: Place) { session?.let { it.place = p; it.tell(Say.Here) } }
    fun stop() = tell(Say.Stop)

    private fun tell(s: Say) { session?.takeIf { it.recording }?.tell(s) }

    private enum class Say { Record, Pause, Resume, Flag, Here, Stop }

    private inner class Session(val profile: Profile, @Volatile var recording: Boolean) : Thread("recorder") {
        private val said = LinkedBlockingQueue<Say>()
        @Volatile var place: Place? = null
        @Volatile var take: File? = null
        private var writer: TakeWriter? = null
        private var encoder: Encoder? = null
        private var written = 0L
        private var stopped = false

        fun tell(s: Say) { said.put(s) }
        fun over() { tell(Say.Stop); if (currentThread() != this) join(3_000) }

        override fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var problem: Problem? = null
            try { listen() } catch (e: Throwable) {
                Log.e(TAG, "recording ended", e)
                problem = when {
                    e is IOException && dir.usableSpace < LITTLE -> Problem.Space
                    e is NoSpace -> Problem.Space
                    e is IOException -> Problem.Microphone
                    else -> Problem.Unknown
                }
            }
            // Whatever happened, what was recorded is closed and handed over.
            val was = recording
            encoder?.let { e -> runCatching { e.finish() }.onFailure { Log.e(TAG, "encoder", it) }; e.release() }
            writer?.let { w -> runCatching { if (problem == null) w.end() }; runCatching { w.close() }.onFailure { Log.e(TAG, "take", it) } }
            val t = take
            synchronized(this@Recorder) { if (session === this) session = null }
            // Handed over before saying it is over: whoever waits for both never finds a gap between them.
            if (t != null) done(t)
            if (was) _state.value = Recording(profile = profile, problem = problem)
        }

        private fun listen() {
            val mic = Mic(profile)
            try {
                val buffer = ShortArray(profile.rate / 25 * profile.channels)
                val filter = if (profile.low > 0) HighPass(profile.rate, profile.low, profile.channels) else null
                val ring = Ring(profile.rate * BEFORE_S * profile.channels)
                val second = ArrayList<ByteArray>()
                val peaks = Peaks(profile.rate, profile.channels) { p ->
                    second += p; trail.add(maxOf(p[0].toInt() and 255, p[p.size - 1].toInt() and 255))
                    _state.update { it.copy(ms = written * 1000 / profile.rate, left = level(p[0]), right = level(p[p.size - 1])) }
                }
                var paused = false
                var synced = 0L
                var looked = 0L
                mic.start()
                if (recording) open()
                while (!stopped) {
                    val say = if (paused) said.poll(1, TimeUnit.HOURS) else said.poll()
                    when (say) {
                        Say.Record -> { open(); ring.take().let { if (it.isNotEmpty()) { peaks.add(it, it.size); write(it, it.size) } } }
                        Say.Pause -> if (!paused) { paused = true; mic.stop(); writer?.sync(); _state.update { it.copy(paused = true, left = 0f, right = 0f) } }
                        Say.Resume -> if (paused) { mic.start(); paused = false; _state.update { it.copy(paused = false) } }
                        Say.Flag -> { writer?.flag(written); _state.update { it.copy(marks = it.marks + written * 1000 / profile.rate) } }
                        Say.Here -> place?.let { writer?.place(it) }
                        Say.Stop -> stopped = true
                        null -> {}
                    }
                    if (stopped || paused) continue
                    val n = mic.read(buffer)
                    if (mic.silenced != _state.value.silenced && recording) _state.update { it.copy(silenced = mic.silenced, left = 0f, right = 0f) }
                    if (n == 0 || mic.silenced) continue
                    filter?.process(buffer, n)
                    if (writer == null) { ring.add(buffer, n); continue }
                    peaks.add(buffer, n)
                    write(buffer, n)
                    if (written - synced >= profile.rate) {
                        synced = written
                        flush(second)
                        writer?.sync()
                    }
                    if (written - looked >= profile.rate * 10L) {
                        looked = written
                        // Making the real file takes as much again.
                        if (dir.usableSpace < (take?.length() ?: 0) + LITTLE) throw NoSpace()
                    }
                }
                flush(second)
            } finally { mic.release() }
        }

        private fun flush(second: ArrayList<ByteArray>) {
            val w = writer ?: return second.clear()
            if (second.isEmpty()) return
            w.peaks(ByteArray(second.sumOf { it.size }).also { all -> var at = 0; for (p in second) { p.copyInto(all, at); at += p.size } })
            second.clear()
        }

        private fun open() {
            trail.clear()
            dir.mkdirs()
            if (dir.usableSpace < LITTLE) throw NoSpace()
            val now = System.currentTimeMillis()
            var f = File(dir, "$now.take"); var n = 1
            while (f.exists()) f = File(dir, "$now-${n++}.take")
            take = f
            val w = TakeWriter(f, TakeHeader(profile, profile.rate, profile.channels, now, profile.codec(mp3)))
            writer = w
            encoder = Encoder.of(w.header.codec, profile.rate, profile.channels, profile.bitrate, w::codec, frames = w::audio)
            place?.let(w::place)
        }

        private fun write(s: ShortArray, n: Int) { encoder!!.feed(s, n); written += n / profile.channels }
    }

    private class NoSpace : IOException("no space left")

    private fun level(b: Byte) = (b.toInt() and 255) / 255f

    companion object {
        private const val TAG = "Tapes"
        const val BEFORE_S = 5
        private const val LITTLE = 60L shl 20
    }
}
