package dev.claudio.tapes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.claudio.design.TeColors
import dev.claudio.design.TeLabel
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.audio.Problem
import dev.claudio.tapes.domain.Profile
import kotlin.math.exp

private class Needle { var turns = 0f; var speed = 0f; var left = 0f; var right = 0f }

@Composable
fun RecorderScreen(app: TapesApp, act: Actions) {
    val r by app.recorder.state.collectAsStateWithLifecycle()
    val s by app.saving.collectAsStateWithLifecycle()
    val p by app.settings.prefs.collectAsStateWithLifecycle()
    val loaded by app.player.state.collectAsStateWithLifecycle()
    val profile = if (r.on) r.profile else p.profile
    val color = Color(profile.color)
    val live = r.on && !r.paused && !r.silenced
    val n = remember { Needle() }
    val frame = frames({ live || n.speed > .002f || n.left > .01f }) { dt ->
        n.speed += ((if (live) 1f else 0f) - n.speed) * (1 - exp(-dt / .25f)); n.turns += n.speed * dt / 4
        fun fall(now: Float, to: Float) = if (to > now) to else now + (to - now) * (1 - exp(-dt / .11f))
        n.left = fall(n.left, if (live) r.left else 0f); n.right = fall(n.right, if (live) r.right else 0f)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 0.dp), Arrangement.SpaceBetween) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TeLabel(if (!r.on) (if (s.busy) "Saving" else "Ready") else if (r.silenced) "On hold" else if (r.paused) "Paused" else "● Rec", color = if (live) TeColors.Signal else TeColors.Dim)
                TeLabel(profile.name, color = TeColors.White)
            }
            TeLabel(if (r.silenced) "Another app has the microphone" else if (r.flags == 0) "" else if (r.flags == 1) "1 flag" else "${r.flags} flags")
        }
        val text = clock(r.ms)
        Digits(text, if (text.length > 5) 78.dp else 104.dp, Modifier.padding(start = 12.dp, top = 2.dp).height(104.dp))
        Canvas(Modifier.padding(top = 20.dp).fillMaxWidth().height(20.dp)) {
            frame.longValue
            // One channel, one bar, as tall as the two.
            val all = if (profile.channels == 1) listOf(n.left) else listOf(n.left, n.right)
            all.forEachIndexed { i, v ->
                val h = size.height / all.size - 2.dp.toPx(); val at = Offset(0f, i * size.height / all.size + 1.dp.toPx())
                drawRect(KeyGrey, at, Size(size.width, h)); drawRect(Color.White, at, Size(size.width * v, h))
                // Close to the top: too loud.
                if (v > .9f) drawRect(TeColors.Signal, at.copy(x = size.width * .9f), Size(size.width * (v - .9f), h))
            }
        }
        Row(Modifier.padding(top = 10.dp).fillMaxWidth().height(44.dp)) {
            if (!r.on) Profile.entries.forEach { Key(it.name, null, Modifier.weight(1f).fillMaxHeight(), if (it == p.profile) Color(it.color) else KeyGrey) { act.profile(it) } }
        }
        TeLabel(
            when {
                r.problem == Problem.Space -> "The phone is full: what was recorded is safe"
                r.problem != null -> "The microphone can't be used now"
                !r.on && p.folder == null -> "Choose where to keep them in the list"
                !r.on && s.waiting > 0 && !s.busy -> "The folder isn't there: ${s.waiting} waiting in the app"
                else -> about(profile, p.mp3)
            },
            Modifier.padding(16.dp, 10.dp), if (r.problem != null) TeColors.Signal else TeColors.Dim,
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            val d = minOf(maxWidth - 36.dp, maxHeight - 20.dp)
            BigDisc(color, { frame.longValue; n.turns }, { frame.longValue; n.left }, Modifier.size(d))
        }
        Spacer(Modifier.height(8.dp))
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
