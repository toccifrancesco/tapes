package dev.claudio.tapes.ui

import dev.claudio.sound.ui.LiveTape
import dev.claudio.sound.ui.Key
import dev.claudio.sound.ui.Glyph
import dev.claudio.sound.ui.KeyGrey
import dev.claudio.sound.ui.Digits
import dev.claudio.sound.ui.frames
import dev.claudio.sound.ui.clock
import dev.claudio.sound.ui.Glide
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.claudio.design.TeColors
import dev.claudio.design.TeLabel
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.audio.Problem
import dev.claudio.tapes.domain.Profile
import kotlinx.coroutines.delay

@Composable
fun RecorderScreen(app: TapesApp, act: Actions) {
    val r by app.recorder.state.collectAsStateWithLifecycle()
    val s by app.saving.collectAsStateWithLifecycle()
    val p by app.settings.prefs.collectAsStateWithLifecycle()
    val loaded by app.player.state.collectAsStateWithLifecycle()
    val profile = if (r.on) r.profile else p.profile
    val live = r.on && !r.paused && !r.silenced
    val glide = remember(r.on) { Glide() }
    // A little behind what is heard, or the last bar would come in jerks.
    val frame = frames({ live }) { dt -> glide.move(dt, r.ms / 1000.0 - .1, 1.0) }
    // Too loud: said for a moment, as the sound that was too much is already gone.
    var hot by remember { mutableLongStateOf(0L) }
    LaunchedEffect(r.on, maxOf(r.left, r.right) > TOO_LOUD) { if (live && maxOf(r.left, r.right) > TOO_LOUD) hot = System.nanoTime() }
    LaunchedEffect(hot) { if (hot != 0L) { delay(1_500); hot = 0 } }
    Column(Modifier.fillMaxSize()) {
        val text = clock(r.ms)
        Box(Modifier.fillMaxWidth().padding(top = 10.dp).height(104.dp), Alignment.Center) { Digits(text, if (text.length > 5) 82.dp else 112.dp) }
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
            TeLabel(
                if (!r.on) (if (s.busy) "Saving" else " ") else if (r.silenced) "On hold" else if (r.paused) "Paused" else if (hot != 0L) "● Too loud" else "● Rec",
                color = if (live) (if (hot != 0L) TeColors.Alert else TeColors.Signal) else TeColors.Dim,
            )
            // Before recording the key below says it already.
            if (r.on) TeLabel(profile.name, color = TeColors.White)
            if (r.marks.isNotEmpty()) TeLabel(if (r.marks.size == 1) "1 flag" else "${r.marks.size} flags")
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(TeColors.Line))
        LiveTape({ if (r.on) app.recorder.trail[it] else -1 }, { frame.longValue; if (!r.on) 0.0 else glide.at.takeUnless { it.isNaN() } ?: (r.ms / 1000.0 - .1) }, r.marks, live, Modifier.weight(1f).fillMaxWidth())
        TeLabel(
            when {
                r.silenced -> "Another app has the microphone"
                r.problem == Problem.Space -> "The phone is full: what was recorded is safe"
                r.problem != null -> "The microphone can't be used now"
                !r.on && p.folder == null -> "Choose where to keep them in the list"
                !r.on && s.waiting > 0 && !s.busy -> "The folder isn't there: ${s.waiting} waiting in the app"
                else -> about(profile, p.mp3)
            },
            Modifier.align(Alignment.CenterHorizontally).padding(16.dp, 12.dp), if (r.problem != null || r.silenced) TeColors.Signal else TeColors.Dim,
        )
        if (!r.on) Row(Modifier.fillMaxWidth().height(50.dp)) { Profile.entries.forEach { Key(it.name, null, Modifier.weight(1f).fillMaxHeight(), if (it == p.profile) Color.White else KeyGrey) { act.profile(it) } } }
        Row(Modifier.fillMaxWidth().height(98.dp)) {
            Key("List", Glyph.List, Modifier.weight(1f).fillMaxHeight()) { act.go(Screen.List) }
            if (r.on) {
                Key("Flag", Glyph.Flag, Modifier.weight(1f).fillMaxHeight()) { act.tick(); app.recorder.flag() }
                Key(if (r.paused) "Resume" else "Pause", if (r.paused) Glyph.Rec else Glyph.Pause, Modifier.weight(1f).fillMaxHeight()) { if (r.paused) app.recorder.resume() else app.recorder.pause() }
                Key("Stop", Glyph.Stop, Modifier.weight(1f).fillMaxHeight(), TeColors.Signal) { app.recorder.stop() }
            } else RecAndPause(app, loaded?.playing, act)
        }
    }
}

/** About 2 dB from the most there can be. */
private const val TOO_LOUD = .9f

/** What is right of the first key, here and in the list: REC, and the key of what is on the player. */
@Composable
fun androidx.compose.foundation.layout.RowScope.RecAndPause(app: TapesApp, playing: Boolean?, act: Actions) {
    val shade = act.shade()
    Key("Rec", Glyph.Rec, Modifier.weight(if (playing == null) 3f else 2f).fillMaxHeight(), TeColors.Signal) { act.record() }
    if (playing != null) Key(if (playing) "Pause" else "Play", if (playing) Glyph.Pause else Glyph.Play, Modifier.weight(1f).fillMaxHeight(), shade, holdLabel = "Stop", onHold = { act.stopPlaying() }) { app.player.toggle() }
}

private fun about(p: Profile, mp3: Boolean) = when (p) {
    Profile.VOICE -> if (mp3) "MP3 mono · 29 MB/h" else "AAC mono · 22 MB/h"
    Profile.AUDIO -> if (mp3) "MP3 stereo · 86 MB/h" else "AAC stereo · 86 MB/h"
    Profile.PRO -> "FLAC 48 kHz · lossless"
}
