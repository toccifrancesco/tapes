package dev.claudio.tapes.store

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the backup holds of the recordings: all that is known about them, but not their sound, nor the waveform, which is made again.
 * On another phone the sounds may come later, copied by hand: until then what is known waits, hidden, under an address of its own, and
 * [Scan] gives it to the file with the same name and size.
 */
object Keepsake {
    const val LIST = "tapes.json"
    const val WAITING = "back:"

    /** Each text by itself: long ones aren't sent again for a new flag. A new name for the recording doesn't change it. */
    fun textName(t: Tape) = "text/${t.startedAt}-${t.size}"

    fun encode(all: List<Tape>): String = JSONObject().put("version", 1).put("tapes", JSONArray().apply {
        for (t in all.sortedWith(compareBy({ it.startedAt }, { it.name }, { it.size }))) put(JSONObject().apply {
            put("name", t.name); put("size", t.size); put("profile", t.profile); put("startedAt", t.startedAt); put("ms", t.ms); put("color", t.color); put("flags", t.flags)
            t.place?.let { put("latitude", it.latitude); put("longitude", it.longitude) }
            put("position", t.position); put("recovered", t.recovered); put("trashed", t.trashed)
        })
    }).toString()

    fun decode(s: String): List<Tape> = JSONObject(s).getJSONArray("tapes").let { a ->
        List(a.length()) { i -> a.getJSONObject(i).run {
            val name = getString("name"); val size = getLong("size"); val at = getLong("startedAt")
            Tape("$WAITING$at-$size/$name", name, size, 0, getString("profile"), at, getLong("ms"), getInt("color"), getString("flags"),
                if (has("latitude")) getDouble("latitude") else null, if (has("longitude")) getDouble("longitude") else null, null, getLong("position"), getBoolean("recovered"), here = false, trashed = getBoolean("trashed"))
        } }
    }

    /** What to write so that both are here, each with the one it comes from. What was chosen on this phone stays; the backup fills in the rest. */
    fun joined(here: List<Tape>, back: List<Tape>): List<Pair<Tape, Tape>> {
        val left = here.associateByTo(LinkedHashMap()) { it.address }
        return back.map { b ->
            val h = left.values.filter { it.size == b.size && (it.name == b.name || it.startedAt == b.startedAt) }.maxByOrNull { (if (it.name == b.name) 2 else 0) + (if (it.trashed == b.trashed) 1 else 0) } ?: return@map b to b
            left -= h.address
            val stranger = h.profile.isEmpty() && b.profile.isNotEmpty()
            h.copy(
                profile = if (stranger) b.profile else h.profile, startedAt = if (stranger) b.startedAt else h.startedAt, recovered = h.recovered || b.recovered,
                color = if (h.color == 0) b.color else h.color, flags = (h.marks + b.marks).distinct().sorted().joinToString(","),
                latitude = if (h.place == null) b.latitude else h.latitude, longitude = if (h.place == null) b.longitude else h.longitude,
                position = if (h.position == 0L) b.position else h.position,
            ) to b
        }
    }
}
