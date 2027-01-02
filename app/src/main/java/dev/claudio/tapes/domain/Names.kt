package dev.claudio.tapes.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object Names {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm")

    /** "Audio 2026-12-30 18.20": sorts by date in any file manager, and has no character a file name can't hold. */
    fun automatic(profile: Profile, startedAt: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "${profile.label} ${stamp.format(Instant.ofEpochMilli(startedAt).atZone(zone))}"

    private val ours = Regex("(${Profile.entries.joinToString("|") { it.label }}) \\d{4}-\\d\\d-\\d\\d \\d\\d\\.\\d\\d( cut)*( \\(\\d+\\))?\\.\\w+")
    /** A file with a name of [automatic]'s: most likely made here, even if this phone has forgotten it. */
    fun isOurs(file: String) = ours.matches(file)

    /** [base].[extension], or "base (1).extension" and so on if it's [taken]. */
    fun free(base: String, extension: String, taken: (String) -> Boolean): String {
        val end = if (extension.isEmpty()) "" else ".$extension"
        if (!taken(base + end)) return base + end
        var n = 1
        while (taken("$base ($n)$end")) n++
        return "$base ($n)$end"
    }

    /** What someone typed, as a file name every system takes. */
    fun clean(typed: String): String =
        typed.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) ' ' else it }.joinToString("").replace(Regex(" +"), " ").trim().trimStart('.').trimEnd('.', ' ').take(100).trim()
}
