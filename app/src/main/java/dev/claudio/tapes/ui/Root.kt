package dev.claudio.tapes.ui

import dev.claudio.sound.Player
import dev.claudio.sound.ui.clock
import android.content.Intent
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.claudio.design.TeColors
import dev.claudio.design.TeType
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.system.WorkService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Screen { Recorder, List, Player, Text, Settings }

/** What only the activity can do. */
interface Host { fun record(); fun folder(); fun models(then: dev.claudio.tapes.text.Piece?); fun askPlace(); fun rearm() }

/** Everything the screens can ask for, in one place. */
class Actions(private val app: TapesApp, private val host: Host, private val scope: CoroutineScope, private val say: (String) -> Unit, private val haptic: () -> Unit, private val show: (Screen) -> Unit, private val start: (Intent) -> Unit) {
    var tapes: List<Tape> = emptyList()
    var onMenu: (Tape) -> Unit = {}
    var onOpen: (String) -> Unit = {}
    /** When a recording was opened: its tape changes colour from there. */
    var opened = 0L
    /** The settings open on the languages. */
    var wantLanguages = false

    fun go(s: Screen) = show(s)
    fun tick() = haptic()
    fun record() { show(Screen.Recorder); host.record() }
    fun folder() = host.folder()
    fun askPlace() = host.askPlace()
    fun rearm() = host.rearm()
    fun profile(p: Profile) { app.settings.profile(p); host.rearm() }
    fun menu(t: Tape) = onMenu(t)
    fun toast(text: String) = say(text)

    private val busy get() = app.recorder.state.value.on.also { if (it) say("Stop the recording to listen") }
    private fun load(t: Tape) { app.listen(t) }
    /** Its time in the list: heard there. */
    fun hear(t: Tape) { if (busy) return; if (app.player.state.value?.address == t.address) app.player.toggle() else load(t) }
    fun open(t: Tape) { if (busy) return; if (app.player.state.value?.address != t.address) load(t) else app.player.play(); onOpen(t.address); opened = System.nanoTime(); show(Screen.Player) }
    /** For the list, when it has none: of a sound made elsewhere. */
    suspend fun shape(t: Tape) { runCatching { app.library.fine(t) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it } }
    /** Its recordings into Tapes' own folder, or not. */
    fun decide(stay: Boolean) { if (busy) return; if (!stay) app.stopListening(); app.decide(stay) }
    fun models() = host.models(null)
    fun play(t: Tape) { if (!busy) load(t) }
    fun languages() { wantLanguages = true; show(Screen.Settings) }
    /** From a word of the text. */
    fun hearAt(t: Tape, ms: Long) { if (busy) return; if (app.player.state.value?.address != t.address) load(t); app.player.jump(ms); app.player.play() }
    fun stopPlaying() { tick(); app.stopListening() }
    /** The colour of what is on the player. */
    fun shade(): Color { val a = app.player.state.value?.address; return Color(tapes.firstOrNull { it.address == a }?.shade ?: 0xFFFFFFFF.toInt()) }

    private fun work(said: String? = null, body: suspend () -> Unit) { app.scope.launch { try { body(); if (said != null) scope.launch { say(said) } } catch (e: Exception) { android.util.Log.e("Tapes", "failed", e); scope.launch { say("It didn't work: ${e.message}. Nothing was lost") } } } }
    fun color(t: Tape, c: Int) = work { app.library.color(t, if (c == t.kind?.color) 0 else c) }
    fun rename(t: Tape, name: String) = work { val to = app.library.rename(t, name); scope.launch { app.player.renamed(t.address, to); if (to != t.address) onOpen(to) } }
    fun trash(t: Tape) { if (app.player.state.value?.address == t.address) app.stopListening(); work("In the trash for ${Tape.KEPT_DAYS} days: it is in the settings") { app.library.trash(t) } }
    fun restore(t: Tape) = work("Back in the list") { app.library.trash(t, back = true) }
    fun delete(all: List<Tape>) = work { all.forEach { app.library.delete(it) } }
    private fun long() = WorkService.start(app)
    fun read(t: Tape, language: String? = null) { app.reader.read(t, language); long() }
    /** The first time it has to be said where. */
    fun getLanguage(p: dev.claudio.tapes.text.Piece) { if (app.settings.prefs.value.models == null) host.models(p) else { app.reader.get(p); long() } }
    fun mp3(t: Tape, keep: Boolean) { long(); if (!keep && app.player.state.value?.address == t.address) app.stopListening(); work(if (keep) "MP3 made, original kept" else "MP3 made, original in the trash") { app.library.mp3(t, keep) } }
    fun trim(t: Tape, a: Long, b: Long) = long().also { work("Saved as a new recording") { app.library.trim(t, a, b) } }
    fun flag(t: Tape, ms: Long) { tick(); say("Flag at ${clock(ms)}"); work { app.library.flag(t.address, ms) } }
    fun unflag(t: Tape, ms: Long) { tick(); val f = t.marks.minByOrNull { kotlin.math.abs(it - ms) }?.takeIf { kotlin.math.abs(it - ms) < 5_000 }; if (f == null) say("No flag here") else { say("Flag removed"); work { app.library.unflag(t.address, f) } } }
    fun share(t: Tape) = work { val i = app.library.share(t); scope.launch { start(Intent.createChooser(i, null)) } }
    fun map(t: Tape) { val p = t.place ?: return; runCatching { start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${p.latitude},${p.longitude}?q=${p.latitude},${p.longitude}"))) }.onFailure { say("No map app") } }
}

@Composable
fun Root(app: TapesApp, host: Host) {
    var screen by rememberSaveable { mutableStateOf(Screen.Recorder) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by rememberSaveable { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val tapes by remember { app.db.tapes().list() }.collectAsStateWithLifecycle(null)
    val loaded by app.player.state.collectAsStateWithLifecycle()
    val saving by app.saving.collectAsStateWithLifecycle()
    val view = LocalView.current; val context = LocalContext.current; val scope = rememberCoroutineScope()
    val act = remember {
        Actions(app, host, scope, { said = System.nanoTime() to it }, { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }, { screen = it }, context::startActivity)
    }
    act.tapes = tapes.orEmpty(); act.onMenu = { menu = it.address }; act.onOpen = { open = it }

    LaunchedEffect(Unit) { app.wanted.collect { w -> if (w != null) { screen = w; if (w == Screen.Player) open = app.player.state.value?.address; app.wanted.value = null } } }
    // Told once, when a recording has just been saved.
    var seen by rememberSaveable { mutableStateOf(saving.count) }
    LaunchedEffect(saving) { if (!saving.busy && saving.count > seen) { seen = saving.count; said = System.nanoTime() to "Saved: ${saving.last}" } }
    LaunchedEffect(said) { if (said != null) { delay(2_600); said = null } }

    val now = tapes?.firstOrNull { it.address == open }
    // Trashed or taken away while it was open.
    LaunchedEffect(tapes, open) { if ((screen == Screen.Player || screen == Screen.Text) && tapes != null && now == null) { delay(700); screen = Screen.List } }

    BackHandler(screen != Screen.Recorder) { screen = when (screen) { Screen.List -> Screen.Recorder; Screen.Text -> Screen.Player; else -> Screen.List } }
    BackHandler(menu != null) { menu = null }

    Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.systemBars)) {
        when (screen) {
            Screen.Recorder -> RecorderScreen(app, act)
            Screen.List -> ListScreen(app, tapes, act)
            Screen.Player -> if (now != null) PlayerScreen(app, now, act)
            Screen.Text -> if (now != null) TextScreen(app, now, act)
            Screen.Settings -> SettingsScreen(app, act)
        }
        if (screen == Screen.List) tapes?.firstOrNull { it.address == menu }?.let { Sheet(it, act) { menu = null } }
        said?.let { (_, text) -> Text(text, Modifier.align(Alignment.BottomCenter).padding(bottom = if (screen == Screen.Settings) 0.dp else 100.dp).fillMaxWidth().background(TeColors.White).padding(16.dp, 13.dp), style = TeType.body, color = TeColors.Black) }
    }
}
