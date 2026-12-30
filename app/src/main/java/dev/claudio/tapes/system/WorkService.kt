package dev.claudio.tapes.system

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.view.View
import dev.claudio.tapes.R
import dev.claudio.tapes.TapesApp
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps the long jobs going when the app is left: text, MP3, cuts, downloads. Shows how far they are, and goes away with them. */
class WorkService : Service() {
    private val scope = MainScope()
    private var watching = false
    private val app get() = application as TapesApp
    private val notice by lazy { Notice(this, "working", "Working", MAIN) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) app.reader.stop()
        show(now() ?: ("DONE" to 1f))
        if (!watching) { watching = true; scope.launch { watch() } }
        return START_NOT_STICKY
    }

    private suspend fun watch() {
        var idle = 0; var last = ""
        // The job may start a moment after the service.
        while (idle < 4) { delay(500); val n = now(); if (n == null) idle++ else { idle = 0; val key = n.first + (n.second * 100).toInt(); if (key != last) { last = key; show(n) } } }
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    private fun now(): Pair<String, Float>? = app.reader.now.value?.takeIf { it.trouble == null }?.let { "TEXT" to it.done } ?: app.library.work.value?.let { it.what.uppercase() to it.done } ?: app.reader.coming.value.values.firstOrNull()?.let { "DOWNLOADING" to it }

    /** Android's daily limit for this kind of work. */
    override fun onTimeout(startId: Int, fgsType: Int) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }

    private fun show(n: Pair<String, Float>) {
        val views = notice.make(R.layout.notif_playing, n.first, true, "", 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0, false, if (n.first == "TEXT") listOf("stop" to STOP) else emptyList(), ongoing = true) {
            setViewVisibility(R.id.time, View.GONE); setTextViewText(R.id.total, "${(n.second * 100).toInt()}%"); setProgressBar(R.id.bar, 1000, (n.second * 1000).toInt(), false)
        }
        startForeground(ID, views, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val ID = 3
        private const val MAIN = "dev.claudio.tapes.action.SHOW"
        private const val STOP = "dev.claudio.tapes.action.STOP_TEXT"
        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, WorkService::class.java)) } }
    }
}
