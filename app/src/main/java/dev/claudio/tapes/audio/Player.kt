package dev.claudio.tapes.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What is on the player. Where it is goes by too fast for here: see [Player.ms]. [turn] counts the jumps and the restarts, for who shows the time. */
data class Loaded(val address: String, val ms: Long, val playing: Boolean = false, val speed: Float = 1f, val failed: Boolean = false, val turn: Int = 0)

/** One recording at a time, on a [Reel]. All of it from the main thread. */
class Player(private val context: Context) {
    private val _state = MutableStateFlow<Loaded?>(null)
    val state = _state.asStateFlow()
    private var deck: Deck? = null
    private val main = Handler(Looper.getMainLooper())
    private val am = context.getSystemService(AudioManager::class.java)
    private var resume = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(ATTRIBUTES)
        .setOnAudioFocusChangeListener({ c ->
            when (c) {
                AudioManager.AUDIOFOCUS_LOSS -> { resume = false; pause() }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { val was = _state.value?.playing == true; pause(); resume = was }
                AudioManager.AUDIOFOCUS_GAIN -> if (resume) play()
            }
        }, main).build()

    /** Off in the settings: the pitch follows the speed, as on a tape. */
    var kept = true
        set(v) { field = v; deck?.reel?.kept = v }

    /** Somebody is looking: the sound must answer at once. */
    @Volatile var watched = false

    val ms: Long get() = deck?.let { (it.reel.position * 1000 / it.pcm.rate).toLong() } ?: 0
    /** In turns. */
    val angle: Double get() = deck?.reel?.angle ?: 0.0
    val velocity: Double get() = deck?.reel?.velocity ?: 0.0
    /** From 0 to 1, what is being heard. */
    val level: Float get() = deck?.level ?: 0f

    fun load(address: String, at: Long = 0, play: Boolean = true) {
        if (_state.value?.address == address) { if (play) play(); return }
        close()
        val d = try { Deck(PcmFile(Decoder(context, Uri.parse(address)))) } catch (e: Exception) { Log.e("Tapes", "can't open", e); _state.value = Loaded(address, 0, failed = true); return }
        deck = d
        d.reel.kept = kept
        if (at > 0) d.reel.jumpTo(at * d.pcm.rate / 1000)
        _state.value = Loaded(address, d.pcm.frames * 1000 / d.pcm.rate)
        d.start()
        if (play) play()
    }

    fun play() {
        val d = deck ?: return
        if (am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        resume = false
        d.reel.playing = true; d.wake()
        _state.update { it?.copy(playing = true, turn = it.turn + 1) }
    }

    fun pause() {
        resume = false
        deck?.reel?.playing = false
        _state.update { it?.copy(playing = false, turn = it.turn + 1) }
    }

    fun toggle() { if (_state.value?.playing == true) pause() else play() }

    /** The file has a new name: the sound goes on. */
    fun renamed(from: String, to: String) { if (_state.value?.address == from) _state.update { it?.copy(address = to) } }

    /** Off the player: the key next to REC goes away. */
    fun close() {
        resume = false
        deck?.close(); deck = null
        am.abandonAudioFocusRequest(focus)
        _state.value = null
    }

    fun jump(ms: Long) { deck?.let { d -> d.reel.jumpTo((ms * d.pcm.rate / 1000).coerceIn(0, d.pcm.frames - 1)); d.wake(); _state.update { it?.copy(turn = it.turn + 1) } } }
    fun by(ms: Long) = jump((this.ms + ms).coerceAtLeast(0))
    fun speed(v: Float) { deck?.reel?.speed = v; _state.update { it?.copy(speed = v, turn = it.turn + 1) } }

    fun hold(on: Boolean) { deck?.let { it.reel.held = on; it.wake() }; if (!on) _state.update { it?.copy(turn = it.turn + 1) } }
    fun turn(seconds: Double) { deck?.reel?.turn(seconds) }
    fun wind(v: Float) { deck?.let { it.reel.wind = v; it.wake() }; if (v == 0f) _state.update { it?.copy(turn = it.turn + 1) } }

    private inner class Deck(val pcm: PcmFile) : Thread("player") {
        val reel = Reel(pcm)
        private val lock = Object()
        private var closed = false
        @Volatile var level = 0f

        fun wake() = synchronized(lock) { lock.notifyAll() }
        fun close() { synchronized(lock) { closed = true; lock.notifyAll() } }

        override fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val mask = if (pcm.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val most = pcm.rate * 2 / 5
            var track: AudioTrack? = null
            try {
                val t = AudioTrack.Builder().setAudioAttributes(ATTRIBUTES)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(pcm.rate).setChannelMask(mask).build())
                    .setBufferSizeInBytes(maxOf(most * pcm.channels * 2, AudioTrack.getMinBufferSize(pcm.rate, mask, AudioFormat.ENCODING_PCM_16BIT))).build()
                track = t
                val out = ShortArray(reel.block * pcm.channels)
                var running = false
                var quick = false
                while (true) {
                    synchronized(lock) {
                        while (!closed && reel.still) {
                            if (running) { t.stop(); running = false; level = 0f }
                            lock.wait()
                        }
                        if (closed) return
                    }
                    // With somebody there it has to answer at once; alone, a bigger reserve lets the phone sleep more.
                    val hand = watched || reel.held || reel.wind != 0f
                    if (hand != quick || !running) { quick = hand; t.bufferSizeInFrames = if (hand) reel.block * 4 else most }
                    pcm.around(reel.position.toLong(), if (reel.velocity < 0) -1 else 1)
                    if (!reel.next(out)) { if (pcm.broken) { main.post { if (deck === this) { close(); _state.value = _state.value?.copy(playing = false, failed = true) } }; return }; sleep(5); continue }
                    if (!running) { t.play(); running = true }
                    var max = 0; for (i in out.indices step 7) max = maxOf(max, abs(out[i].toInt()))
                    level += (sqrt(max / 32768f) - level) * if (sqrt(max / 32768f) > level) .7f else .15f
                    var at = 0
                    while (at < out.size) { val n = t.write(out, at, out.size - at); if (n <= 0) throw IllegalStateException("write $n"); at += n }
                    if (reel.ended) { reel.ended = false; sleep(most * 1000L / pcm.rate); main.post { if (deck === this) this@Player.close() } }
                }
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                Log.e("Tapes", "player", e)
                main.post { if (deck === this) { this@Player.close() } }
            } finally { runCatching { track?.pause(); track?.flush() }; track?.release(); pcm.close() }
        }
    }

    companion object {
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 3f, .5f, .75f)
    }
}
