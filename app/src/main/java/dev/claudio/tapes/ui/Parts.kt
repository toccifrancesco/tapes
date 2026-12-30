package dev.claudio.tapes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.claudio.design.Doto
import dev.claudio.design.TeColors
import dev.claudio.design.TeLabel
import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.store.Tape
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

/** The eight a recording can have. None is REC's orange. */
val Colors = listOf(0xFFFFC21A, 0xFFFF2BD6, 0xFF2E6BFF, 0xFF00B4FF, 0xFF2BD94A, 0xFF8A5CFF, 0xFFFF2E2E, 0xFFE6E4DC).map { it.toInt() }
val Profile.color: Int get() = when (this) { Profile.VOICE -> 0xFF00B4FF; Profile.AUDIO -> 0xFFFFC21A; Profile.PRO -> 0xFFE6E4DC }.toInt()
val Tape.shade: Int get() = if (color != 0) color else kind?.color ?: 0xFFE6E4DC.toInt()
val Tape.sort: String get() = kind?.name?.let { if (extension == "MP3") "$it · MP3" else it } ?: extension

val KeyGrey = Color(0xFF1F1F1F)

/** The drawings on the keys, on a 24 by 24 grid. */
enum class Glyph(d: String, val filled: Boolean = false) {
    Rec("M5,12a7,7 0 1,0 14,0a7,7 0 1,0 -14,0z", true), Stop("M5,5h14v14H5z", true), Pause("M6,4h4v16H6zM14,4h4v16h-4z", true), Play("M6,3l15,9l-15,9z", true),
    Flag("M6,21V4h12l-3.5,4.5L18,13H6"), List("M9,6h12M9,12h12M9,18h12M3,6h2M3,12h2M3,18h2"), Back("M11,6l-6,6l6,6M19,6l-6,6l6,6"), On("M13,6l6,6l-6,6M5,6l6,6l-6,6"),
    Disc("M3,12a9,9 0 1,0 18,0a9,9 0 1,0 -18,0zM10.5,12a1.5,1.5 0 1,0 3,0a1.5,1.5 0 1,0 -3,0z"), Pen("M4,20l1,-5L16,4l4,4L9,19z"), Share("M12,15V3M7,8l5,-5l5,5M4,13v8h16v-8"),
    Mp3("M3,12h11M10,7l5,5l-5,5M20,4v16"), Bin("M4,6h16M9,6V3h6v3M6,6v15h12V6M10,10v7M14,10v7"), Two("M4,8h11v13H4zM9,8V3h11v13h-5"), One("M6,3h12v18H6z"),
    In("M8,4v16M12,12h9M17,8l4,4l-4,4"), Out("M16,4v16M12,12H3M7,8l-4,4l4,4"), No("M5,5l14,14M19,5L5,19"), Yes("M4,13l5,5L20,6");

    val path = PathParser().parsePathString(d).toPath().apply { if (!filled) fillType = PathFillType.NonZero }
}

fun DrawScope.glyph(g: Glyph, color: Color) = scale(size.width / 24, size.height / 24, Offset.Zero) { if (g.filled) drawPath(g.path, color) else drawPath(g.path, color, style = Stroke(2f)) }

/** One of the big flat keys, edge to edge, black between them. [onHold] says what holding does. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Key(label: String, glyph: Glyph?, modifier: Modifier = Modifier, back: Color = KeyGrey, ink: Color = if (back == KeyGrey) TeColors.White else TeColors.Black, holdLabel: String? = null, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Column(
        modifier.padding(2.dp).background(if (pressed) lerp(back, Color.White, .18f) else back)
            .combinedClickable(source, null, onLongClickLabel = holdLabel, onLongClick = onHold, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label },
        Arrangement.spacedBy(7.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        if (glyph != null) Canvas(Modifier.size(24.dp)) { glyph(glyph, ink) }
        TeLabel(label, color = ink)
    }
}

/** Big dotted digits: as big as the drawing says, whatever the phone's text size. */
@Composable
fun Digits(text: String, size: Dp, modifier: Modifier = Modifier, color: Color = TeColors.White) {
    val sp = with(LocalDensity.current) { size.toSp() }
    Text(text, modifier, color, style = TextStyle(fontFamily = Doto, fontWeight = FontWeight.Bold, fontSize = sp, lineHeight = sp, letterSpacing = (-.05).em), maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
}

/** Changes at every frame while [active], and then rests. Read it only where things are drawn. */
@Composable
fun frames(active: () -> Boolean, each: (Float) -> Unit): LongState {
    val at = remember { mutableLongStateOf(0L) }
    val owner = LocalLifecycleOwner.current
    val on by rememberUpdatedState(active); val then by rememberUpdatedState(each)
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var last = 0L
            while (true) if (on()) withFrameNanos { then(if (last == 0L) .016f else ((it - last) / 1e9f).coerceAtMost(.05f)); last = it; at.longValue = it } else { last = 0; delay(40) }
        }
    }
    return at
}

/** What turns, on a grid of 200: a ring, black inside, and one line from it to the edge that shows how far round it is. */
private fun DrawScope.hand(color: Color, ring: Float, width: Float) {
    val u = size.width / 200; val m = Offset(100 * u, 100 * u)
    drawLine(color, Offset(100 * u, (100 - ring) * u), Offset(100 * u, u), width * u)
    drawCircle(Color.Black, ring * u, m); drawCircle(color, ring * u, m, style = Stroke(width * u))
}

/** The big one, flat: a record, or a roll of tape. Its rim gets thicker with the sound. [turns] and [level] are read while drawing. */
@Composable
fun BigDisc(color: Color, turns: () -> Float, level: () -> Float, modifier: Modifier = Modifier) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { drawCircle(KeyGrey) }
        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = (turns() % 1f) * 360 }) { hand(color, 31f, 6f) }
        Canvas(Modifier.fillMaxSize()) { val w = (2.6f + level() * 7) * size.width / 200; drawCircle(color, size.width / 2 - w / 2, style = Stroke(w)) }
    }
}

/** In the list: the same, without the coloured rim. */
@Composable
fun SmallDisc(color: Color, turns: () -> Float, modifier: Modifier = Modifier) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { drawCircle(Color(0xFF242424)) }
        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = (turns() % 1f) * 360 }) { hand(color, 33f, 11f) }
    }
}

fun clock(ms: Long): String { val s = maxOf(0, ms) / 1000; return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(Locale.ROOT, s / 60, s % 60) }

/** "Today 18:20", "Sun 21:14", "22 Dec". */
fun whenWas(at: Long, today: LocalDate = LocalDate.now()): String {
    val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()); val d = t.toLocalDate()
    val hour = DateTimeFormatter.ofPattern("HH:mm").format(t)
    return when {
        d == today -> "Today $hour"
        d == today.minusDays(1) -> "Yesterday $hour"
        d > today.minusDays(7) && d < today -> DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH).format(t) + " $hour"
        d.year == today.year -> DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(t)
        else -> DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).format(t)
    }
}
