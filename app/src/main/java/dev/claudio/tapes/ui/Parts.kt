package dev.claudio.tapes.ui

import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.store.Tape
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The eight a recording can have. None is REC's orange. */
val Colors = listOf(0xFFFFC21A, 0xFFFF2BD6, 0xFF2E6BFF, 0xFF00B4FF, 0xFF2BD94A, 0xFF8A5CFF, 0xFFFF2E2E, 0xFFE6E4DC).map { it.toInt() }
val Profile.color: Int get() = when (this) { Profile.VOICE -> 0xFF00B4FF; Profile.AUDIO -> 0xFFFFC21A; Profile.PRO -> 0xFFE6E4DC }.toInt()
val Tape.shade: Int get() = if (color != 0) color else kind?.color ?: 0xFFE6E4DC.toInt()
val Tape.sort: String get() = kind?.name?.let { if (extension == "MP3") "$it · MP3" else it } ?: extension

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
