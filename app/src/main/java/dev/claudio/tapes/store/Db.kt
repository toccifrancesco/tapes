package dev.claudio.tapes.store

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import dev.claudio.tapes.domain.Place
import dev.claudio.tapes.domain.Profile
import dev.claudio.tapes.text.Word
import kotlinx.coroutines.flow.Flow

/**
 * What the app knows about a sound in the folder. [address] is where the file is; [size] and [modified] help to find it again when
 * something else renames it. [profile] is empty for sounds made elsewhere. [color]: 0 is the profile's own. [flags] are positions in
 * ms, with commas. [wave] is the whole of it in at most [WAVE] steps. [position]: where listening stopped. [here]: the file is there.
 * [trashedAt]: when it went in the trash, 0 if it isn't there or nobody knows yet.
 */
@Entity(tableName = "tapes")
data class Tape(
    @PrimaryKey val address: String, val name: String, val size: Long, val modified: Long, val profile: String, val startedAt: Long, val ms: Long,
    val color: Int = 0, val flags: String = "", val latitude: Double? = null, val longitude: Double? = null, val wave: ByteArray? = null,
    val position: Long = 0, val recovered: Boolean = false, val here: Boolean = true, val trashed: Boolean = false,
    @ColumnInfo(defaultValue = "0") val trashedAt: Long = 0,
) {
    val title: String get() = name.substringBeforeLast('.')
    val extension: String get() = name.substringAfterLast('.', "").uppercase()
    val place: Place? get() = if (latitude != null && longitude != null) Place(latitude, longitude) else null
    val marks: List<Long> get() = flags.split(',').mapNotNull { it.toLongOrNull() }
    val kind: Profile? get() = Profile.entries.firstOrNull { it.name == profile }

    /** Before it is deleted from the trash, counting today. 0: the next time the trash is looked at. */
    fun daysLeft(now: Long): Int = if (trashedAt == 0L) KEPT_DAYS else ((trashedAt + KEPT_DAYS * DAY - now + DAY - 1) / DAY).toInt().coerceIn(0, KEPT_DAYS)

    override fun equals(other: Any?) = other is Tape && other.trashedAt == trashedAt && other.address == address && other.name == name && other.size == size && other.modified == modified && other.ms == ms &&
        other.color == color && other.flags == flags && other.position == position && other.here == here && other.trashed == trashed && other.startedAt == startedAt && other.wave.contentEquals(wave) &&
        other.profile == profile && other.latitude == latitude && other.longitude == longitude && other.recovered == recovered
    override fun hashCode() = address.hashCode()

    companion object {
        const val WAVE = 1_200
        /** In the trash. */
        const val KEPT_DAYS = 30
        const val DAY = 86_400_000L

        /** The louder of the [channels], step by step. */
        fun fine(peaks: ByteArray, channels: Int): ByteArray = ByteArray(peaks.size / channels) { i -> (0 until channels).maxOf { peaks[i * channels + it].toInt() and 255 }.toByte() }

        /** [peaks] of [channels] channels, squeezed. */
        fun wave(peaks: ByteArray, channels: Int): ByteArray {
            val n = peaks.size / channels
            val out = ByteArray(minOf(n, WAVE))
            for (i in out.indices) {
                var m = 0
                for (k in (i.toLong() * n / out.size).toInt() * channels until ((i + 1L) * n / out.size).toInt() * channels) m = maxOf(m, peaks[k].toInt() and 255)
                out[i] = m.toByte()
            }
            return out
        }
    }
}

/** What is said in a recording. [words]: one a line, its start and its end in ms and the word, with tabs; a line break is ¶. */
@Entity(tableName = "texts")
data class Text(@PrimaryKey val address: String, val language: String, val words: String) {
    companion object {
        fun of(address: String, language: String, words: List<Word>) = Text(address, language, words.joinToString("\n") { "${it.from}\t${it.to}\t${it.text.replace("\n", "¶").replace('\t', ' ')}" })
        fun read(words: String): List<Word> = words.split('\n').mapNotNull { l -> l.split('\t', limit = 3).takeIf { it.size == 3 }?.let { Word(it[2].replace("¶", "\n"), it[0].toLong(), it[1].toLong()) } }
    }
}

/** The sound in fine steps, [dev.claudio.tapes.audio.Peaks.PER_SECOND] a second, one byte each: for the tape in the player. Made once. */
@Entity(tableName = "fine")
class Fine(@PrimaryKey val address: String, val peaks: ByteArray)

@Dao
interface Tapes {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(fine: Fine)
    @Query("SELECT * FROM fine WHERE address = :address") fun fine(address: String): Fine?
    @Query("DELETE FROM fine WHERE address = :address") fun forgetFine(address: String)
    @Query("UPDATE OR REPLACE fine SET address = :to WHERE address = :from") fun moveFine(from: String, to: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(text: Text)
    @Query("SELECT * FROM texts WHERE address = :address") fun text(address: String): Flow<Text?>
    @Query("SELECT * FROM texts WHERE address = :address") fun textNow(address: String): Text?
    @Query("DELETE FROM texts WHERE address = :address") fun forgetText(address: String)
    @Query("UPDATE OR REPLACE texts SET address = :to WHERE address = :from") fun moveText(from: String, to: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(tape: Tape)
    /** The thirty days start when it is first seen in the trash, whoever put it there. A date to come is a clock that was wrong. */
    @Query("UPDATE tapes SET trashedAt = CASE WHEN trashed THEN :now ELSE 0 END WHERE trashed AND here AND (trashedAt = 0 OR trashedAt > :now) OR NOT trashed AND trashedAt != 0") fun dateTrash(now: Long)
    @Query("DELETE FROM tapes WHERE address = :address") fun forget(address: String)
    @Query("SELECT * FROM tapes WHERE here AND NOT trashed ORDER BY startedAt DESC") fun list(): Flow<List<Tape>>
    @Query("SELECT * FROM tapes WHERE here AND trashed ORDER BY startedAt DESC") fun trash(): Flow<List<Tape>>
    @Query("SELECT * FROM tapes") fun all(): List<Tape>
    @Query("SELECT * FROM texts") fun texts(): List<Text>
    /** Known from the backup, without their sound yet. */
    @Query("SELECT COUNT(*) FROM tapes WHERE address LIKE 'back:%'") fun waiting(): Flow<Int>
    @Query("SELECT * FROM tapes WHERE address = :address") fun get(address: String): Tape?
    @Query("UPDATE tapes SET color = :color WHERE address = :address") fun color(address: String, color: Int)
    @Query("UPDATE tapes SET flags = :flags WHERE address = :address") fun flags(address: String, flags: String)
    @Query("UPDATE tapes SET position = :ms WHERE address = :address") fun position(address: String, ms: Long)
    @Query("UPDATE tapes SET wave = :wave WHERE address = :address") fun wave(address: String, wave: ByteArray)

    /** The same recording at another address. */
    @Transaction fun moved(from: String, to: Tape) { if (from != to.address) { forget(from); moveText(from, to.address); moveFine(from, to.address) }; put(to) }
}

@Database(entities = [Tape::class, Text::class, Fine::class], version = 3, autoMigrations = [AutoMigration(1, 2), AutoMigration(2, 3)])
abstract class Db : RoomDatabase() {
    abstract fun tapes(): Tapes

    companion object { fun open(context: Context): Db = Room.databaseBuilder(context, Db::class.java, "tapes.db").build() }
}

fun Finished.toTape(): Tape {
    val h = take.header
    val ms = samples * 1000 / h.rate
    return Tape(address, name, size, 0, h.profile.name, h.startedAt, ms, flags = take.flags.joinToString(",") { "${(it * 1000 / h.rate).coerceAtMost(ms)}" },
        latitude = take.place?.latitude, longitude = take.place?.longitude, wave = Tape.wave(take.peaks, h.channels), recovered = !take.clean)
}

/** What a look at the folder changes. */
class Scan(val put: List<Tape>, val moved: List<Pair<String, Tape>>, val new: List<Found>) {
    companion object {
        /** [trash]: the folder looked at is the trash. A row without its file stays, hidden: the card may only be out. */
        fun of(rows: List<Tape>, files: List<Found>, trash: Boolean): Scan {
            val by = rows.associateBy { it.address }
            val there = files.mapTo(HashSet()) { it.address }
            val put = ArrayList<Tape>(); val moved = ArrayList<Pair<String, Tape>>(); val new = ArrayList<Found>()
            val lost = rows.filter { it.address !in there && (it.trashed == trash || !it.here) }.toMutableList()
            for (f in files) {
                val r = by[f.address]
                if (r != null) {
                    // Written by the app itself: the first look gives its date.
                    val same = r.size == f.size && (r.modified == f.modified || r.modified == 0L)
                    if (!same) new += f else if (!r.here || r.trashed != trash || r.modified != f.modified || r.name != f.name) put += r.copy(here = true, trashed = trash, modified = f.modified, name = f.name)
                    continue
                }
                val was = lost.firstOrNull { it.size == f.size && (it.modified == f.modified || it.name == f.name && it.address.startsWith(Keepsake.WAITING)) }
                if (was == null) new += f else { lost -= was; moved += was.address to was.copy(address = f.address, name = f.name, modified = f.modified, here = true, trashed = trash) }
            }
            for (r in lost) if (r.here && r.trashed == trash) put += r.copy(here = false)
            return Scan(put, moved, new)
        }
    }
}
