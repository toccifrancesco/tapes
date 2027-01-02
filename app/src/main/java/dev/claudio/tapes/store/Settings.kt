package dev.claudio.tapes.store

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import dev.claudio.tapes.domain.Profile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [folder] is what was picked; [home], the id of Tapes' own folder inside it, null if it is the picked one. [loose]: picked before there was
 * one (0.1.2), and not decided yet. [moving]: the recordings are being moved into it. [fresh]: just picked, nobody has
 * looked yet for recordings left outside of it. [models]: the suite's folder for models, or the one it is in.
 * [before]: the 5 seconds before. [tape]: the pitch follows the speed.
 */
data class Prefs(val folder: Uri?, val home: String?, val loose: Boolean, val moving: Boolean, val fresh: Boolean, val models: Uri?, val profile: Profile, val mp3: Boolean, val before: Boolean, val place: Boolean, val tape: Boolean)

class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(read())
    val prefs = _prefs.asStateFlow()

    private fun read() = Prefs(
        p.getString("folder", null)?.let(Uri::parse), p.getString("home", null), p.contains("folder") && !p.contains("settled"), p.getBoolean("moving", false), p.getBoolean("fresh", false), p.getString("models", null)?.let(Uri::parse), Profile.entries.firstOrNull { it.name == p.getString("profile", null) } ?: Profile.AUDIO,
        p.getBoolean("mp3", false), p.getBoolean("before", false), p.getBoolean("place", false), p.getBoolean("tape", false),
    )

    private fun set(body: SharedPreferences.Editor.() -> Unit) { p.edit(action = body); _prefs.value = read() }
    /** A new folder, with Tapes' own in it. */
    fun folder(uri: Uri, home: String?) = set { putString("folder", uri.toString()); putString("home", home); putBoolean("settled", true); putBoolean("moving", false); putBoolean("fresh", home != null) }
    /** From now on in [home], and what was recorded before has to follow. Null: everything stays where it is. */
    fun settle(home: String?) = set { putString("home", home); putBoolean("settled", true); putBoolean("moving", home != null); putBoolean("fresh", false) }
    fun moved() = set { putBoolean("moving", false); putBoolean("fresh", false) }
    fun models(uri: Uri) = set { putString("models", uri.toString()) }
    fun profile(v: Profile) = set { putString("profile", v.name) }
    fun mp3(v: Boolean) = set { putBoolean("mp3", v) }
    fun before(v: Boolean) = set { putBoolean("before", v) }
    fun place(v: Boolean) = set { putBoolean("place", v) }
    /** For the backup. Not the folder: it is of this phone only. */
    fun encode(): String = prefs.value.run { "profile=${profile.name}\nmp3=$mp3\nbefore=$before\nplace=$place\ntape=$tape\n" }

    /** The backup's choices, where this phone is still as it came out of the box. The place only if Android lets the app know it. */
    fun join(text: String, canPlace: Boolean) {
        val m = text.lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        set {
            Profile.entries.firstOrNull { it.name == m["profile"] }?.let { if (!p.contains("profile")) putString("profile", it.name) }
            for (k in listOf("mp3", "before", "place", "tape")) if (!p.contains(k) && m[k] == "true" && (k != "place" || canPlace)) putBoolean(k, true)
        }
    }

    fun tape(v: Boolean) = set { putBoolean("tape", v) }
}
