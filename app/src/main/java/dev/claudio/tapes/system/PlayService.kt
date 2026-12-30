package dev.claudio.tapes.system

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import dev.claudio.tapes.R
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.audio.Loaded
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.ui.clock
import dev.claudio.tapes.ui.shade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the sound going out of the app, with its notification and the keys of headsets. Paused, it can be swiped away: that stops it. */
class PlayService : Service() {
    private val scope = MainScope()
    private val app get() = application as TapesApp
    private val player get() = app.player
    private val notice by lazy { Notice(this, "playing", "Playing", MAIN) }
    private lateinit var session: MediaSession
    private var tape: Tape? = null
    private var ticking: Job? = null
    private val noisy = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = player.pause() }
    private val screen = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { player.state.value?.let(::show) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "Tapes").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = player.play()
                override fun onPause() = player.pause()
                override fun onStop() = app.stopListening()
                override fun onSkipToNext() = player.by(STEP)
                override fun onSkipToPrevious() = player.by(-STEP)
                override fun onFastForward() = player.by(STEP)
                override fun onRewind() = player.by(-STEP)
                override fun onSeekTo(pos: Long) = player.jump(pos)
            })
            isActive = true
        }
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON))
        scope.launch {
            player.state.collect { s ->
                if (s == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return@collect }
                if (tape?.address != s.address) { tape = withContext(Dispatchers.IO) { app.db.tapes().get(s.address) }; session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, tape?.title).putLong(MediaMetadata.METADATA_KEY_DURATION, s.ms).build()) }
                show(s)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            BACK -> player.by(-STEP)
            ON -> player.by(STEP)
            TOGGLE -> player.toggle()
            STOP -> app.stopListening()
        }
        // Android wants the notification within seconds of the start, whatever happens next.
        val s = player.state.value
        show(s ?: Loaded("", 0)); if (s == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        return START_NOT_STICKY
    }

    private fun show(s: Loaded) {
        val at = player.ms
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND)
            .setState(if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, at, if (s.playing) s.speed else 0f).build())
        val shade = tape?.shade ?: 0xFFFFFFFF.toInt()
        val n = notice.make(
            R.layout.notif_playing, if (s.playing) "▶ PLAY" else "PAUSED", s.playing, tape?.title?.uppercase().orEmpty(), shade, shade, at, s.playing && s.speed == 1f,
            listOf("−10" to BACK, (if (s.playing) "pause" else "play") to TOGGLE, "+10" to ON), ongoing = s.playing, gone = STOP,
        ) { setTextViewText(R.id.total, "/ " + clock(s.ms)); setProgressBar(R.id.bar, 1000, if (s.ms > 0) (at * 1000 / s.ms).toInt() else 0, false); if (Build.VERSION.SDK_INT >= 31) setColorStateList(R.id.bar, "setProgressTintList", android.content.res.ColorStateList.valueOf(shade)) }
        // In the foreground even when paused, or Android would stop it within a minute. It isn't "ongoing" then, so it can be swiped away.
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
        ticking?.cancel()
        // The bar, and the time when it doesn't run at Android's own pace: only for eyes that can see them.
        if (s.playing && getSystemService(PowerManager::class.java).isInteractive) ticking = scope.launch { delay(if (s.speed == 1f) 2_000 else 1_000); player.state.value?.let(::show) }
    }

    override fun onDestroy() {
        scope.cancel(); unregisterReceiver(noisy); unregisterReceiver(screen); session.release()
        notice.manager.cancel(ID)
        super.onDestroy()
    }

    companion object {
        private const val STEP = 10_000L
        private const val ID = 2
        const val MAIN = "dev.claudio.tapes.action.SHOW_PLAYER"
        private const val BACK = "dev.claudio.tapes.action.BACK"
        private const val ON = "dev.claudio.tapes.action.ON"
        const val TOGGLE = "dev.claudio.tapes.action.TOGGLE"
        const val STOP = "dev.claudio.tapes.action.STOP_PLAYING"
        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, PlayService::class.java)) } }
    }
}
