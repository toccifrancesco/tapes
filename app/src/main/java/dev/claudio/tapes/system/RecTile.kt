package dev.claudio.tapes.system

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.claudio.tapes.MainActivity
import dev.claudio.tapes.TapesApp

/** In Android's quick settings: starts a recording, and stops it. Starting opens the app, as Android wants for the microphone. */
class RecTile : TileService() {
    private val recorder get() = (application as TapesApp).recorder

    override fun onStartListening() = show(recorder.state.value.on)

    private fun show(on: Boolean) { qsTile?.apply { state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; label = if (on) "Stop recording" else "Record"; updateTile() } }

    override fun onClick() {
        if (recorder.state.value.on) { recorder.stop(); show(false) } else if (isLocked) unlockAndRun(::open) else open()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        val i = Intent(this, MainActivity::class.java).setAction(MainActivity.RECORD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 9, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}
