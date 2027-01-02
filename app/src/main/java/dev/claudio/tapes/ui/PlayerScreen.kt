package dev.claudio.tapes.ui

import dev.claudio.sound.ui.WholeTape
import dev.claudio.sound.ui.RunningTape
import dev.claudio.sound.ui.Key
import dev.claudio.sound.ui.Glyph
import dev.claudio.sound.ui.KeyGrey
import dev.claudio.sound.Player
import dev.claudio.sound.Loud
import dev.claudio.sound.ui.Digits
import dev.claudio.sound.ui.frames
import dev.claudio.sound.ui.clock
import dev.claudio.sound.ui.Glide
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.claudio.design.BackGlyph
import dev.claudio.design.TeColors
import dev.claudio.design.TeLabel
import dev.claudio.design.TeType
import dev.claudio.design.quietClickable
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.store.Tape
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(app: TapesApp, t: Tape, act: Actions) {
    val player = app.player
    val loaded by player.state.collectAsStateWithLifecycle()
    val on = loaded?.takeIf { it.address == t.address }
    val ms = on?.ms?.takeIf { it > 0 } ?: t.ms
    val playing = on?.playing == true
    val color = Color(t.shade)
    var hand by remember { mutableStateOf(false) }
    val still = remember { mutableLongStateOf(0L) }
    var cut by remember(t.address) { mutableStateOf<LongRange?>(null) }
    BackHandler(cut != null) { cut = null }
    // The shape in fine steps comes a moment later, the first time much later: until then the tape is drawn with what the list has.
    val fine by produceState<ByteArray?>(null, t.address, t.size) { value = runCatching { app.library.fine(t) }.onFailure { if (it is CancellationException) throw it }.getOrNull() }
    val loud = remember(t.wave, fine) { Loud.of(t.wave ?: fine) }
    val glide = remember(t.address) { Glide() }
    fun place() = (if (on != null) player.ms else t.position) / 1000.0
    fun opening() = ((System.nanoTime() - act.opened) / 9e8f).coerceIn(0f, 1f)
    val frame = frames({ playing || hand || player.velocity != 0.0 || opening() < 1f }) { dt -> glide.move(dt, place(), if (on != null) player.pace else 0.0, hand) }
    // Jumped to while it is still: nothing runs, but it has to be seen there, a moment later, when the sound has got there.
    LaunchedEffect(on?.turn, on == null, t.position) { repeat(6) { still.longValue++; delay(50) } }
    val at = { frame.longValue; still.longValue; if (playing || hand || player.velocity != 0.0) glide.at.takeUnless { it.isNaN() } ?: place() else place() }
    val shown by remember(on, t.position) { derivedStateOf { frame.longValue; still.longValue; (place()).toLong() } }
    // Touched while it isn't on the player: it goes on it, still.
    val ready = { if (player.state.value?.address != t.address) player.load(t.address, t.position, play = false) }
    val now = { if (on != null) player.ms else t.position }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(44.dp).padding(end = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().quietClickable { act.go(Screen.List) }.semantics { contentDescription = "Back to the list" }.padding(start = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                BackGlyph(); Text(t.title, style = TeType.title.copy(fontSize = 15.sp), color = TeColors.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TeLabel(if (on?.failed == true) "Can't be played" else "−" + clock(ms - shown * 1000), color = if (on?.failed == true) TeColors.Signal else TeColors.Dim)
        }
        val text = clock(shown * 1000)
        Digits(text, if (text.length > 5) 76.dp else 98.dp, Modifier.padding(start = 12.dp).height(92.dp))
        Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp, 16.dp, 12.dp), Arrangement.SpaceBetween) {
            TeLabel("${whenWas(t.startedAt)} · ${t.sort}")
            if (t.place != null) TeLabel("Map ›", Modifier.quietClickable { act.map(t) }, TeColors.White)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(TeColors.Line))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            RunningTape(
                fine ?: t.wave, loud, ms, color, at, { frame.longValue; opening() }, t.marks, cut,
                { if (it) ready(); hand = it; player.hold(it) }, player::turn, { off -> val y = now() + off; t.marks.filter { m -> y - m in -60L..520L }.minByOrNull { m -> abs(y - m) }?.let { act.tick(); player.jump(it) } }, act::tick,
                Modifier.fillMaxSize(),
            )
            // Not at the very edge: that is where Android listens for "back".
            WholeTape(t.wave, t.marks, ms, color, at, cut, { cut = it }, { ready(); player.jump(it) }, Modifier.align(Alignment.CenterStart).padding(start = 14.dp).width(56.dp).fillMaxHeight())
        }
        val c = cut
        Row(Modifier.fillMaxWidth().height(50.dp)) {
            val speed = on?.speed ?: 1f
            if (c == null) {
                Key(speedText(speed), null, Modifier.weight(1f).fillMaxHeight(), if (speed != 1f) color else KeyGrey, holdLabel = "Normal speed", onHold = { act.tick(); player.speed(1f) }) { ready(); player.speed(Player.SPEEDS[(Player.SPEEDS.indexOf(speed) + 1) % Player.SPEEDS.size]) }
                Key("Trim", null, Modifier.weight(1f).fillMaxHeight()) { cut = 0L..ms }
                Key("Text", null, Modifier.weight(1f).fillMaxHeight()) { act.go(Screen.Text) }
            } else {
                Key("Start here", null, Modifier.weight(1f).fillMaxHeight()) { act.tick(); val a = now(); cut = if (a < c.last - SHORT) a..c.last else c }
                Key("End here", null, Modifier.weight(1f).fillMaxHeight()) { act.tick(); val a = now(); cut = if (a > c.first + SHORT) c.first..a else c }
            }
        }
        Row(Modifier.fillMaxWidth().height(98.dp)) {
            val key = Modifier.weight(1f).fillMaxHeight()
            if (c == null) Key("10", Glyph.Back, key, holdLabel = "Flag before", onHold = { act.tick(); ready(); player.jump(t.marks.lastOrNull { it < now() - 1_000 } ?: 0) }) { ready(); player.by(-10_000) }
            else Key("Cancel", Glyph.No, key) { cut = null }
            Key(if (playing) "Pause" else "Play", if (playing) Glyph.Pause else Glyph.Play, key, color, holdLabel = "Stop", onHold = { act.stopPlaying() }) { if (on != null) player.toggle() else act.play(t) }
            if (c == null) {
                Key("10", Glyph.On, key, holdLabel = "Next flag", onHold = { act.tick(); ready(); t.marks.firstOrNull { it > now() + 200 }?.let(player::jump) }) { ready(); player.by(10_000) }
                Key("Flag", Glyph.Flag, key, holdLabel = "Remove this flag", onHold = { act.unflag(t, now()) }) { act.flag(t, now()) }
            } else {
                Key("Hear it", Glyph.In, key) { ready(); player.jump(c.first); player.play() }
                Key("Save copy", Glyph.Yes, key, if (c.first == 0L && c.last >= ms) KeyGrey else TeColors.White, if (c.first == 0L && c.last >= ms) TeColors.Dim else TeColors.Black) { if (c.first != 0L || c.last < ms) { cut = null; act.trim(t, c.first, c.last) } }
            }
        }
    }
}

private const val SHORT = 300L

private fun speedText(v: Float) = (if (v * 2 % 1 == 0f) "%.1f" else "%.2f").format(java.util.Locale.ROOT, v) + "×"
