package dev.claudio.tapes.system

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dev.claudio.tapes.R
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.audio.Recording
import dev.claudio.tapes.ui.color
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Keeps a recording going with the app out of sight, and shows it. Goes away once the file is in the folder. */
class RecordService : Service() {
    private val scope = MainScope()
    private var watching = false
    private val notice by lazy { Notice(this, "recording", "Recording", MAIN) }
    private val app get() = application as TapesApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val r = app.recorder
        when (intent?.action) {
            START -> { app.stopListening(); val p = app.settings.prefs.value; r.start(p.profile, p.mp3); if (p.place) app.locator.ask(r::place) }
            PAUSE -> if (r.state.value.paused) r.resume() else r.pause()
            FLAG -> r.flag()
            STOP -> r.stop()
        }
        show(r.state.value)
        if (!watching) { watching = true; scope.launch { watch() } }
        return START_NOT_STICKY
    }

    private suspend fun watch() {
        // The time runs by itself on the notification: only what changes it is told, not every level.
        combine(app.recorder.state, app.saving) { r, s -> r to s }
            .distinctUntilChanged { a, b -> a.first.on == b.first.on && a.first.paused == b.first.paused && a.first.silenced == b.first.silenced && a.first.marks == b.first.marks && a.second.busy == b.second.busy }
            .first { (r, s) -> if (r.on) show(r); !r.on && !s.busy }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Swiped away from Recents: what was recorded is saved. */
    override fun onTaskRemoved(rootIntent: Intent?) { app.recorder.stop() }

    override fun onDestroy() { scope.cancel(); app.recorder.stop(); super.onDestroy() }

    private fun show(r: Recording) {
        val state = when { !r.on -> "SAVING"; r.silenced -> "ON HOLD"; r.paused -> "PAUSED"; else -> "● REC" }
        val live = r.on && !r.paused && !r.silenced
        val n = notice.make(
            R.layout.notif_recording, state, live, r.profile.name + when (r.marks.size) { 0 -> ""; 1 -> " · 1 FLAG"; else -> " · ${r.marks.size} FLAGS" }, 0xFFFF4F00.toInt(), r.profile.color, r.ms, live,
            if (r.on) listOf((if (r.paused) "resume" else "pause") to PAUSE, "flag" to FLAG, "stop" to STOP) else emptyList(), ongoing = true,
        )
        if (Build.VERSION.SDK_INT >= 30) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(ID, n)
    }

    companion object {
        const val START = "dev.claudio.tapes.action.START"
        const val PAUSE = "dev.claudio.tapes.action.PAUSE"
        const val FLAG = "dev.claudio.tapes.action.FLAG"
        const val STOP = "dev.claudio.tapes.action.STOP"
        const val MAIN = "dev.claudio.tapes.action.SHOW_RECORDER"
        private const val ID = 1

        /** With the app on screen: Android doesn't let the microphone be opened from behind. */
        fun start(c: Context) { c.startForegroundService(Intent(c, RecordService::class.java).setAction(START)) }
    }
}
