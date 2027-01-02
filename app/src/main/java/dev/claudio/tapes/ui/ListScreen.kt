package dev.claudio.tapes.ui

import dev.claudio.sound.Mp3
import dev.claudio.sound.Loaded
import dev.claudio.sound.ui.KeyGrey
import dev.claudio.sound.ui.LyingTape
import dev.claudio.sound.ui.glyph
import dev.claudio.sound.ui.Glyph
import dev.claudio.sound.ui.Key
import dev.claudio.sound.ui.Digits
import dev.claudio.sound.ui.frames
import dev.claudio.sound.ui.clock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.claudio.design.FadersGlyph
import dev.claudio.design.TeButton
import dev.claudio.design.TeColors
import dev.claudio.design.TeLabel
import dev.claudio.design.TeType
import dev.claudio.design.quietClickable
import dev.claudio.tapes.Outside
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.store.Tape

@Composable
fun ListScreen(app: TapesApp, tapes: List<Tape>?, act: Actions) {
    val r by app.recorder.state.collectAsStateWithLifecycle()
    val p by app.settings.prefs.collectAsStateWithLifecycle()
    val s by app.saving.collectAsStateWithLifecycle()
    val loaded by app.player.state.collectAsStateWithLifecycle()
    val work by app.library.work.collectAsStateWithLifecycle()
    val player = app.player
    val frame = frames({ loaded != null && (loaded?.playing == true || player.velocity != 0.0) }) {}
    val second by remember { derivedStateOf { frame.longValue; loaded; player.ms / 1000 } }
    val outside by app.outside.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 15.dp, end = 4.dp).height(56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Digits("TAPES", 38.dp)
            Box(Modifier.size(48.dp).quietClickable { act.go(Screen.Settings) }.semantics { contentDescription = "Settings" }, Alignment.Center) { FadersGlyph(size = 20.dp) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(TeColors.Line))
        work?.let { w -> Column { TeLabel("${w.what}  ${(w.done * 100).toInt()}%", Modifier.padding(16.dp, 10.dp), TeColors.White); Canvas(Modifier.fillMaxWidth().height(2.dp)) { drawRect(TeColors.White, size = size.copy(width = size.width * w.done)) } } }
        if (s.waiting > 0 && !s.busy) TeLabel(if (p.folder == null) "${s.waiting} waiting for a folder" else "The folder isn't there: ${s.waiting} waiting in the app", Modifier.padding(16.dp, 12.dp), TeColors.Signal)
        if (!r.on) outside?.let { Move(it, p.folder?.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/').orEmpty().ifEmpty { "the folder" }, act) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (p.folder == null) Column(Modifier.align(Alignment.CenterStart).padding(16.dp), Arrangement.spacedBy(16.dp)) {
                Text("Recordings are normal files in a folder you choose. In the next page Recordings is already open: use that one, and Tapes makes its own folder in it.", style = TeType.body, color = TeColors.White)
                TeButton("Choose the folder", act::folder, color = TeColors.White, filled = true)
            } else if (tapes?.isEmpty() == true) TeLabel("Nothing recorded yet", Modifier.align(Alignment.Center))
            else LazyColumn(Modifier.fillMaxSize()) { items(tapes.orEmpty(), key = { it.address }) { t -> val on = loaded?.takeIf { it.address == t.address }; TapeRow(t, on, { frame.longValue; if (on == null || on.ms <= 0) -1f else player.ms.toFloat() / on.ms }, { second }, act) } }
        }
        Row(Modifier.fillMaxWidth().height(98.dp)) {
            if (r.on) Column(Modifier.padding(2.dp).fillMaxSize().background(TeColors.Signal).clickable { act.go(Screen.Recorder) }, Arrangement.Center, Alignment.CenterHorizontally) {
                Digits(clock(r.ms), 34.dp, color = Color.Black); TeLabel(if (r.paused) "Paused" else "● Recording", color = Color.Black)
            } else {
                Key("Recorder", Glyph.Tape, Modifier.weight(1f).fillMaxHeight()) { act.go(Screen.Recorder) }
                RecAndPause(app, loaded?.playing, act)
            }
        }
    }
}

/** The name opens it, and the tape too; its time is a key to hear it from here. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TapeRow(t: Tape, loaded: Loaded?, at: () -> Float, seconds: () -> Long, act: Actions) {
    val hold = { act.tick(); act.menu(t) }; val on = loaded != null
    LaunchedEffect(t.address, t.wave == null) { if (t.wave == null) act.shape(t) }
    Column(Modifier.fillMaxWidth().height(90.dp).combinedClickable(null, null, onLongClickLabel = "Menu", onLongClick = hold) { act.open(t) }) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 11.dp, 16.dp, 0.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(t.title, Modifier.weight(1f), style = TeType.title.copy(fontSize = 14.sp), color = TeColors.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TeLabel("${whenWas(t.startedAt)} · ${t.sort}${if (t.recovered) " · recovered" else ""}")
        }
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LyingTape(t.wave, t.marks, t.ms, Color(t.shade), at, Modifier.weight(1f).padding(start = 16.dp).height(44.dp))
            Row(Modifier.fillMaxHeight().combinedClickable(null, null, onLongClickLabel = "Menu", onLongClick = hold) { act.hear(t) }.semantics(mergeDescendants = true) { contentDescription = "${if (loaded?.playing == true) "Pause" else "Play"} ${t.title}" }.padding(start = 14.dp, end = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                Canvas(Modifier.size(13.dp)) { glyph(if (loaded?.playing == true) Glyph.Pause else Glyph.Play, if (on) Color(t.shade) else TeColors.Dim) }
                val text = clock(if (on) seconds() * 1000 else t.ms)
                Digits(text, if (text.length > 5) 24.dp else 30.dp)
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(TeColors.Line))
}

/** What was recorded before Tapes had a folder of its own: moved only if the answer is yes. */
@Composable
private fun Move(o: Outside, folder: String, act: Actions) = Column(Modifier.fillMaxWidth().background(KeyGrey).padding(16.dp), Arrangement.spacedBy(12.dp)) {
    val them = if (o.ours == 1) "the one there" else "the ${o.ours} there"
    Text(
        (if (o.loose) "Tapes now keeps recordings in a folder of its own, $folder/Tapes. " else "") +
            (if (o.ours == 0) "Yours are all sounds of other apps: they stay where they are, and leave this list." else if (o.loose) "Move $them into it?" else "${if (o.ours == 1) "1 recording of Tapes is" else "${o.ours} recordings of Tapes are"} in $folder, outside its folder. Move ${if (o.ours == 1) "it" else "them"} in?") +
            (if (o.ours > 0 && o.others > 0) " The sounds of other apps (${o.others}) stay where they are${if (o.loose) ", and leave this list" else ""}." else ""),
        style = TeType.body, color = TeColors.White,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TeButton(if (o.ours == 0) "Use the new folder" else "Move", { act.decide(false) }, color = TeColors.White, filled = true)
        TeButton("Leave as it is", { act.decide(true) }, color = TeColors.White)
    }
}

private enum class Ask { Menu, Mp3, Name }

/** Held in the list: what can be done with a recording. */
@Composable
fun Sheet(t: Tape, act: Actions, close: () -> Unit) {
    var ask by remember(t.address) { mutableStateOf(Ask.Menu) }
    val color = Color(t.shade)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .72f)).quietClickable(close)) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding().background(Color.Black).quietClickable {}) {
            Box(Modifier.fillMaxWidth().height(3.dp).background(color))
            if (ask != Ask.Name) Column(Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp), Arrangement.spacedBy(6.dp)) {
                Text(t.title, style = TeType.title.copy(fontSize = 16.sp), color = TeColors.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TeLabel("${clock(t.ms)} · ${whenWas(t.startedAt)} · ${t.sort} · ${t.size / 1_000_000}.${t.size / 100_000 % 10} MB")
            }
            when (ask) {
                Ask.Menu -> {
                    LyingTape(t.wave, t.marks, t.ms, color, { -1f }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(60.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp).height(60.dp)) {
                        Colors.forEachIndexed { i, c ->
                            Box(Modifier.weight(1f).fillMaxHeight().padding(2.dp).background(Color(c)).quietClickable { act.color(t, c) }.semantics { contentDescription = "Colour ${i + 1}" }, Alignment.Center) {
                                if (t.shade == c) Box(Modifier.size(14.dp).background(Color.Black, CircleShape))
                            }
                        }
                    }
                    val mp3 = t.extension != "MP3"
                    Row(Modifier.fillMaxWidth().height(108.dp)) {
                        Key("Rename", Glyph.Pen, Modifier.weight(1f).fillMaxHeight()) { ask = Ask.Name }
                        Key("Share", Glyph.Share, Modifier.weight(1f).fillMaxHeight()) { close(); act.share(t) }
                    }
                    Row(Modifier.fillMaxWidth().height(108.dp)) {
                        if (mp3) Key("Convert to MP3", Glyph.Mp3, Modifier.weight(1f).fillMaxHeight()) { ask = Ask.Mp3 }
                        Key("Trash", Glyph.Bin, Modifier.weight(1f).fillMaxHeight()) { close(); act.trash(t) }
                    }
                }
                Ask.Mp3 -> {
                    Text("Keep the original too?", Modifier.padding(16.dp, 8.dp), style = TeType.input, color = TeColors.White)
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp).height(108.dp)) {
                        Key("Keep both", Glyph.Two, Modifier.weight(1f).fillMaxHeight(), color) { close(); act.mp3(t, true) }
                        Key("Only the MP3", Glyph.One, Modifier.weight(1f).fillMaxHeight()) { close(); act.mp3(t, false) }
                    }
                }
                Ask.Name -> {
                    var v by remember { mutableStateOf(TextFieldValue(t.title, TextRange(0, t.title.length))) }
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    val save = { close(); act.rename(t, v.text) }
                    TeLabel("Rename", Modifier.padding(16.dp, 16.dp, 16.dp, 6.dp))
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        BasicTextField(v, { v = it }, Modifier.fillMaxWidth().padding(vertical = 12.dp).focusRequester(focus), textStyle = TeType.title.copy(fontSize = 17.sp, color = TeColors.White), singleLine = true, cursorBrush = SolidColor(color),
                            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { save() })
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(color))
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(84.dp)) {
                        Key("Cancel", null, Modifier.weight(1f).fillMaxHeight()) { close() }
                        Key("Save", null, Modifier.weight(1f).fillMaxHeight(), color) { save() }
                    }
                }
            }
        }
    }
}
