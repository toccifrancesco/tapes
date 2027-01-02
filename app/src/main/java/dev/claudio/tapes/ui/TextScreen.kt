package dev.claudio.tapes.ui

import dev.claudio.sound.ui.Key
import dev.claudio.sound.ui.Glyph
import dev.claudio.sound.ui.KeyGrey
import dev.claudio.sound.Player
import dev.claudio.sound.ui.frames
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.claudio.design.SettingsRow
import dev.claudio.design.TeButton
import dev.claudio.design.TeColors
import dev.claudio.design.TeLabel
import dev.claudio.design.TeType
import dev.claudio.design.quietClickable
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.text.Languages
import dev.claudio.tapes.text.Word

/** Some words shown together, with where each one starts in [text]. */
class Piece(val words: List<Word>) {
    val starts = IntArray(words.size)
    val text = buildString { words.forEachIndexed { i, w -> if (i > 0) append(' '); starts[i] = length; append(w.text) } }
    fun at(offset: Int): Int = (starts.indexOfLast { it <= offset }).coerceAtLeast(0)
}

/** Split where the text breaks, and where it goes on too long without. */
fun pieces(all: List<Word>): List<Piece> {
    val out = ArrayList<Piece>(); var now = ArrayList<Word>()
    fun cut() { if (now.isNotEmpty()) out += Piece(now); now = ArrayList() }
    for (w in all) if (w.text.isBlank()) cut() else { now += w; if (now.size > 120 && w.text.last() in ".?!…。？！" || now.size > 250) cut() }
    cut(); return out
}

@Composable
fun TextScreen(app: TapesApp, t: Tape, act: Actions) {
    val player = app.player; val reader = app.reader; val context = LocalContext.current
    val saved by remember(t.address) { app.db.tapes().text(t.address) }.collectAsStateWithLifecycle(null)
    val now by reader.now.collectAsStateWithLifecycle()
    val here by reader.here.collectAsStateWithLifecycle()
    val loaded by player.state.collectAsStateWithLifecycle()
    val on = loaded?.address == t.address
    val color = Color(t.shade)
    var find by rememberSaveable(t.address) { mutableStateOf("") }
    var again by rememberSaveable(t.address) { mutableStateOf(false) }
    LaunchedEffect(Unit) { reader.look() }

    val reading = now?.takeIf { it.address == t.address }
    val all = remember(saved) { saved?.let { dev.claudio.tapes.store.Text.read(it.words) }.orEmpty() }
    val words = if (reading != null && reading.trouble == null) reading.words else all
    val parts = remember(words) { pieces(words) }
    val frame = frames({ on && loaded?.playing == true }) {}
    val at by remember(on) { derivedStateOf { frame.longValue; if (on) player.ms else -1 } }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().height(40.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().quietClickable { act.go(Screen.Player) }.padding(horizontal = 16.dp), Alignment.Center) { TeLabel("‹ Player", color = TeColors.White) }
            if (saved != null && reading == null) TeLabel(if (again) "Close" else "${Languages.name(saved!!.language)} ›", Modifier.quietClickable { again = !again }.padding(16.dp, 12.dp), TeColors.White)
        }
        Text(t.title, Modifier.padding(16.dp, 2.dp, 16.dp, 8.dp), style = TeType.title.copy(fontSize = 16.sp), color = TeColors.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (reading != null && reading.trouble == null) {
            Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp), Arrangement.SpaceBetween) { TeLabel(if (reading.done == 0f) "Getting ready" else "Listening  ${(reading.done * 100).toInt()}%", color = TeColors.White); TeLabel("Stop", Modifier.quietClickable { reader.stop() }.padding(horizontal = 8.dp), TeColors.Signal) }
            Canvas(Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp)) { drawRect(KeyGrey); drawRect(color, size = size.copy(width = size.width * reading.done)) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                again || words.isEmpty() && reading?.done == null || reading?.trouble != null -> Start(app, t, here, reading?.trouble, saved != null && !again && all.isEmpty(), act) { again = false }
                else -> {
                    val list = rememberLazyListState()
                    val hits = remember(parts, find) { if (find.trim().length < 2) emptyList() else parts.indices.filter { parts[it].text.contains(find.trim(), true) } }
                    LaunchedEffect(hits) { hits.firstOrNull()?.let { list.animateScrollToItem(it) } }
                    // While it is being written the end is what is new.
                    LaunchedEffect(parts.size, reading != null) { if (reading != null && parts.isNotEmpty()) list.scrollToItem(parts.size - 1) }
                    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), list) {
                        itemsIndexed(parts) { _, p -> Paragraph(p, { at }, color, find.trim()) { w -> act.hearAt(t, w.from) } }
                    }
                }
            }
        }
        if (all.isNotEmpty() && reading == null && !again) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (find.isEmpty()) TeLabel("Find in the text")
                    BasicTextField(find, { find = it }, Modifier.fillMaxWidth(), textStyle = TeType.input.copy(color = TeColors.White), singleLine = true, cursorBrush = SolidColor(color))
                }
                if (find.isNotEmpty()) TeLabel("Clear", Modifier.quietClickable { find = "" }.padding(8.dp), TeColors.White)
            }
            Row(Modifier.fillMaxWidth().height(98.dp)) {
                val key = Modifier.weight(1f).fillMaxHeight(); val playing = on && loaded?.playing == true
                val plain = { parts.joinToString("\n\n") { it.text } }
                Key("10", Glyph.Back, key) { if (on) player.by(-10_000) }
                Key(if (playing) "Pause" else "Play", if (playing) Glyph.Pause else Glyph.Play, key, color, holdLabel = "Stop", onHold = { act.stopPlaying() }) { if (on) player.toggle() else act.play(t) }
                Key("Copy", Glyph.Two, key) { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(t.title, plain())); act.toast("Text copied") }
                Key("Share", Glyph.Share, key) { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, t.title).putExtra(Intent.EXTRA_TEXT, plain()), null)) }
            }
        }
    }
}

/** Tap a word to hear it. The one being said is in the recording's colour. */
@Composable
private fun Paragraph(p: Piece, at: () -> Long, color: Color, find: String, hear: (Word) -> Unit) {
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    val said by remember(p) { derivedStateOf { val ms = at(); if (ms < p.words.first().from || ms > p.words.last().to + 1_500) -1 else p.words.indexOfLast { it.from <= ms } } }
    val text = remember(p, said, find) {
        buildAnnotatedString {
            append(p.text)
            if (find.length > 1) { var i = p.text.indexOf(find, 0, true); while (i >= 0) { addStyle(SpanStyle(background = TeColors.White, color = TeColors.Black), i, i + find.length); i = p.text.indexOf(find, i + find.length, true) } }
            if (said >= 0) addStyle(SpanStyle(background = color, color = TeColors.Black), p.starts[said], p.starts[said] + p.words[said].text.length)
        }
    }
    Text(text, Modifier.fillMaxWidth().padding(vertical = 9.dp).pointerInput(p) { detectTapGestures { o -> laid?.let { hear(p.words[p.at(it.getOffsetForPosition(o))]) } } }, style = TeType.input.copy(fontSize = 15.sp, lineHeight = 24.sp), color = TeColors.White, onTextLayout = { laid = it })
}

/** No text yet, or another go: which language, among those there. */
@Composable
private fun Start(app: TapesApp, t: Tape, here: Set<String>?, trouble: String?, silent: Boolean, act: Actions, begun: () -> Unit) {
    val packs = Languages.Packs.filter { here?.contains(it.file) == true }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(14.dp)) {
        if (trouble != null) Text(trouble, style = TeType.body, color = TeColors.Signal)
        if (silent) Text("Nobody was heard speaking here.", style = TeType.body, color = TeColors.White)
        if (here == null) return@Column
        if (packs.isEmpty()) {
            Text("Turns speech into text, on this phone: the recording goes nowhere. It needs a language, downloaded once, about 38 MB. It is kept in Claudio models, a folder shared with the other claudio apps: the next page asks where, and Documents is a good place.", style = TeType.body, color = TeColors.White)
            Packs(app, act, few = true)
        } else {
            TeButton("Transcribe", { begun(); act.read(t) }, color = Color(t.shade), filled = true)
            Text("The language is recognised by itself, among the ones here. Or say which:", style = TeType.body, color = TeColors.Dim)
            for (row in packs.flatMap(Languages::codes).distinct().chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (c in row) TeButton(Languages.name(c), { begun(); act.read(t, c) }) }
            TeLabel("More languages ›", Modifier.quietClickable { act.languages() }.padding(vertical = 12.dp), TeColors.White)
        }
    }
}

/** The languages: a tap downloads one, or offers to take it away. */
@Composable
fun ColumnScope.Packs(app: TapesApp, act: Actions, few: Boolean = false) {
    val here by app.reader.here.collectAsStateWithLifecycle()
    val coming by app.reader.coming.collectAsStateWithLifecycle()
    val trouble by app.reader.trouble.collectAsStateWithLifecycle()
    var sure by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf(!few) }
    LaunchedEffect(Unit) { app.reader.look() }
    trouble?.let { Text(it, style = TeType.body, color = TeColors.Signal) }
    // Those here, the likeliest three, then by name.
    val all = if (more) (Languages.Packs.take(3) + Languages.Packs.drop(3).sortedBy(Languages::names)).sortedByDescending { here?.contains(it.file) == true } else Languages.Packs.take(3)
    Column {
        for (p in all) {
            val got = here?.contains(p.file) == true; val done = coming[p.file]
            SettingsRow(
                Languages.names(p), "${p.size / 1_000_000} MB",
                value = if (done != null) "${(done * 100).toInt()}%" else if (got) (if (sure == p.file) "tap to remove" else "here") else "download",
                color = if (sure == p.file) TeColors.Signal else if (got) TeColors.Clear else TeColors.White,
            ) { if (done != null) return@SettingsRow; if (!got) act.getLanguage(p) else if (sure == p.file) { app.reader.remove(p); sure = null } else sure = p.file }
        }
        if (!more) TeLabel("All ${Languages.Packs.size} packs ›", Modifier.quietClickable { more = true }.padding(vertical = 14.dp), TeColors.White)
    }
}
