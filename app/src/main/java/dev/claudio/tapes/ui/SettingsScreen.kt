package dev.claudio.tapes.ui

import dev.claudio.sound.ui.clock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.claudio.cloud.Choices
import dev.claudio.cloud.CloudState
import dev.claudio.design.BackGlyph
import dev.claudio.design.BackupLine
import dev.claudio.design.BackupPanel
import dev.claudio.design.SettingsRow
import dev.claudio.design.TeButton
import dev.claudio.design.TeColors
import dev.claudio.design.TeLabel
import dev.claudio.design.TeType
import dev.claudio.design.quietClickable
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.store.TreeShelf
import java.text.DateFormat
import java.util.Date

private enum class Page(val title: String) { All("Settings"), Record("Recording"), Play("Playing"), Files("Files"), Trash("Trash"), Words("Transcription"), Backup("Backup"), About("About") }

@Composable
fun SettingsScreen(app: TapesApp, act: Actions) {
    var page by rememberSaveable { mutableStateOf(if (act.wantLanguages) Page.Words else Page.All) }
    LaunchedEffect(Unit) { act.wantLanguages = false }
    val p by app.settings.prefs.collectAsStateWithLifecycle()
    val trash by remember { app.db.tapes().trash() }.collectAsStateWithLifecycle(emptyList())
    val cloud by app.backup.state.collectAsStateWithLifecycle()
    val panel by app.backup.panel.collectAsStateWithLifecycle()
    val here by app.reader.here.collectAsStateWithLifecycle()
    var sure by remember(page) { mutableStateOf(false) }
    fun up() { if (page == Page.All) act.go(Screen.List) else page = if (page == Page.Trash) Page.Files else Page.All }
    BackHandler { up() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp).quietClickable(::up).semantics { contentDescription = "Back" }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { BackGlyph(); TeLabel(page.title, color = TeColors.White) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            @Composable fun switch(title: String, text: String, on: Boolean, set: (Boolean) -> Unit) = SettingsRow(title, text, value = if (on) "on" else "off", color = if (on) TeColors.Clear else TeColors.Dim) { set(!on) }
            when (page) {
                Page.All -> {
                    SettingsRow("Recording", "MP3, the 5 seconds before, the place", into = true) { page = Page.Record }
                    SettingsRow("Playing", "Pitch and speed", into = true) { page = Page.Play }
                    SettingsRow("Files", "The folder, the trash", into = true) { page = Page.Files }
                    SettingsRow("Transcription", "Languages to turn speech into text", into = true) { page = Page.Words }
                    val look = cloud is CloudState.Trouble || cloud is CloudState.Another
                    SettingsRow("Backup", "In your Dropbox, all but the sound", into = true, value = if (look) "look" else if (panel?.choices?.whole == true) "on" else null, color = if (look) TeColors.Signal else TeColors.Clear) { page = Page.Backup }
                    SettingsRow("About", "Version, what it is made with", into = true) { page = Page.About }
                }
                Page.Record -> {
                    switch("Always MP3", "Voice and audio are recorded straight in MP3. Pro stays FLAC.", p.mp3, app.settings::mp3)
                    switch("5 seconds before", "With the app open, the microphone listens and keeps the last 5 seconds in memory. Rec puts them at the start.", p.before) { app.settings.before(it); act.rearm() }
                    switch("Remember the place", "Where it was recorded, in the file and here. Copies you share leave it out.", p.place) { if (it) act.askPlace() else app.settings.place(false) }
                }
                Page.Words -> {
                    Text("Speech becomes text on this phone. The languages are downloaded once and kept in Claudio models, a folder in Documents shared with the other claudio apps.", Modifier.padding(bottom = 10.dp), style = TeType.body, color = TeColors.Dim)
                    SettingsRow("Folder", p.models?.lastPathSegment?.let(::folderName)?.let { if (it.endsWith("/${TreeShelf.MODELS}")) it else "$it/${TreeShelf.MODELS}" } ?: if (here.isNullOrEmpty()) "Asked with the first language" else "Still next to your recordings", value = if (p.models == null && !here.isNullOrEmpty()) "move them" else "change") { act.models() }
                    this@Column.Packs(app, act)
                }
                Page.Backup -> Cloud(app, cloud)
                Page.Play -> switch("Pitch follows the speed", "Faster is higher and slower is lower, as on a real tape. Off, voices keep their pitch.", p.tape) { app.settings.tape(it) }
                Page.Files -> {
                    SettingsRow("Folder", (p.home ?: p.folder?.lastPathSegment)?.let(::folderName) ?: "None yet", value = "change") { act.folder() }
                    SettingsRow("Trash", if (trash.isEmpty()) "Empty" else "${if (trash.size == 1) "1 recording" else "${trash.size} recordings"}, ${(trash.sumOf { it.size } / 1_000_000).let { if (it == 0L) "less than 1" else "$it" }} MB. Deleted after ${Tape.KEPT_DAYS} days", into = true) { page = Page.Trash }
                }
                Page.Trash -> {
                    Text((if (trash.isEmpty()) "Nothing here. " else "") + "What you throw away stays here for ${Tape.KEPT_DAYS} days, then it is deleted for good.", Modifier.padding(bottom = 10.dp), style = TeType.body, color = if (trash.isEmpty()) TeColors.Dim else TeColors.White)
                    val now = remember(trash) { System.currentTimeMillis() }
                    for (t in trash) SettingsRow(t.title, "${left(t.daysLeft(now))}\n${clock(t.ms)} · ${whenWas(t.startedAt)} · ${t.sort}", value = "put back") { act.restore(t) }
                    if (trash.isNotEmpty()) Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                        TeButton(if (sure) "Delete ${trash.size} for good" else "Empty the trash", { if (sure) act.delete(trash); sure = !sure }, color = TeColors.Signal, filled = sure)
                        if (sure) TeButton("Keep them", { sure = false })
                    }
                }
                Page.About -> {
                    val context = LocalContext.current
                    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                    Text("Tapes $version, part of claudio.\n\nRecordings are normal files in your folder, and stay on this phone. Tapes goes online only to download the languages you ask for, and for the backup if you turn it on in the launcher.\n\nMP3 is made with LAME 3.100, under the GNU LGPL: lame.sourceforge.io\n\nTranscription is TinyASR, under the Apache License 2.0: github.com/dkaraush/tinyasr. It hears speech with Silero VAD (MIT)", style = TeType.body, color = TeColors.White)
                }
            }
        }
    }
}

/** The suite's cloud backup, turned on and off in the launcher. */
@Composable
private fun Cloud(app: TapesApp, s: CloudState) {
    val waiting by remember { app.db.tapes().waiting() }.collectAsStateWithLifecycle(0)
    fun day(at: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val panel by app.backup.panel.collectAsStateWithLifecycle()
        val p = panel
        if (p == null) Text("Off. It is turned on in the Claudio launcher's settings, for the whole suite.", style = TeType.body, color = TeColors.White)
        else {
            if (s is CloudState.Another) {
                Text("There is a backup from before, last changed ${day(s.at)}. Bring its things in next to the ones here, or go on with only these? Then the old ones stay in the backup thirty days more.", style = TeType.body, color = TeColors.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TeButton("Bring them in", { app.backup.bringBack() }); TeButton("Only these", { app.backup.keepMine() }) }
            }
        }
        if (p != null) {
            BackupPanel("Tapes", p.at, p.trouble.takeIf { s !is CloudState.Another }, p.choices.whole, app.backup.parts.map { BackupLine(it.id, it.title, it.text, p.choices.wants(it.id, it.first)) }) { id, on -> app.backup.choose(id ?: Choices.WHOLE, on) }
            if (p.choices.whole && s !is CloudState.Another) TeButton(if (s == CloudState.Working) "Saving" else "Save now", { app.backup.run(sure = true) })
        }
        if (waiting > 0) Text("$waiting recordings are known from the backup, without their sound. Copy their files into the folder, with the same names, and they find their colours, flags and texts again.", style = TeType.body, color = TeColors.White)
        Text("Encrypted before it leaves the phone: names, colours, flags, texts, where you stopped listening, places if you record them, and these settings. The sound itself isn't in it.", style = TeType.body, color = TeColors.Dim)
    }
}

private fun left(days: Int) = when (days) { 0 -> "Deleted the next time Tapes opens"; 1 -> "1 day left"; else -> "$days days left" }

/** "primary:Recordings/Tapes" as people say it. */
private fun folderName(id: String): String { val (where, path) = id.substringAfterLast("tree/").split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }; return (if (where == "primary") "Phone" else "SD card") + if (path.isEmpty()) "" else "/$path" }
