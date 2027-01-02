package dev.claudio.tapes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.claudio.design.ClaudioTheme
import dev.claudio.tapes.store.AskFolder
import dev.claudio.tapes.system.RecordService
import dev.claudio.tapes.system.PlayService
import dev.claudio.tapes.system.WorkService
import dev.claudio.tapes.text.Piece
import dev.claudio.tapes.ui.Host
import dev.claudio.tapes.ui.Root
import dev.claudio.tapes.ui.Screen

class MainActivity : ComponentActivity(), Host {
    private val app get() = application as TapesApp

    private val folder = registerForActivityResult(AskFolder()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            app.chose(uri)
        }
    }
    /** What to download once there is a folder for it. */
    private var wanted: Piece? = null
    private val models = registerForActivityResult(AskFolder()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            app.settings.models(uri); app.reader.gather()
            wanted?.let { app.reader.get(it); WorkService.start(app) }
        }
        wanted = null
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (allowed()) begin() }
    private val where = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { app.settings.place(app.locator.allowed) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.BLACK), SystemBarStyle.dark(Color.BLACK))
        super.onCreate(savedInstanceState)
        setContent { ClaudioTheme { Root(app, this) } }
        if (savedInstanceState == null) obey(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); obey(intent) }

    private fun obey(i: Intent) {
        when (i.action) {
            RecordService.MAIN -> app.wanted.value = Screen.Recorder
            PlayService.MAIN -> if (app.player.state.value != null) app.wanted.value = Screen.Player
            RECORD -> { app.wanted.value = Screen.Recorder; if (!app.recorder.state.value.on) record() }
        }
    }

    override fun onStart() { super.onStart(); app.player.watched = true; app.save(); rearm(); app.backup.opened() }
    override fun onStop() { super.onStop(); app.player.watched = false; app.recorder.disarm(); app.backup.left() }

    private fun allowed() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** "5 seconds before": listens only while the app is on screen. */
    override fun rearm() {
        val p = app.settings.prefs.value
        if (p.before && allowed()) app.recorder.arm(p.profile) else app.recorder.disarm()
    }

    override fun record() {
        if (allowed()) begin() else permissions.launch(buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray())
    }

    private fun begin() = RecordService.start(this)

    override fun askPlace() { if (app.locator.allowed) app.settings.place(true) else where.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }

    override fun folder() = folder.launch(at("Recordings"))
    override fun models(then: Piece?) { wanted = then; models.launch(at("Documents")) }
    private fun at(name: String): Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:${intent.getStringExtra("at").takeIf { BuildConfig.BUILD_TYPE != "release" } ?: name}")

    companion object { const val RECORD = "dev.claudio.tapes.action.RECORD" }
}
