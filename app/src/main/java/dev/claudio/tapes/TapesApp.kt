package dev.claudio.tapes

import android.app.Application
import android.util.Log
import dev.claudio.cloud.AppBackup
import dev.claudio.cloud.Item
import dev.claudio.cloud.Kind
import dev.claudio.cloud.Part
import dev.claudio.tapes.audio.Loaded
import dev.claudio.tapes.audio.Player
import dev.claudio.tapes.audio.Recorder
import dev.claudio.tapes.store.Db
import dev.claudio.tapes.store.Finisher
import dev.claudio.tapes.store.Library
import dev.claudio.tapes.store.Settings
import dev.claudio.tapes.store.Tape
import dev.claudio.tapes.store.TreeShelf
import dev.claudio.tapes.store.toTape
import dev.claudio.tapes.system.Locator
import dev.claudio.tapes.system.PlayService
import dev.claudio.tapes.text.Reader
import dev.claudio.tapes.ui.Screen
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TapesApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var settings: Settings private set
    lateinit var recorder: Recorder private set
    lateinit var player: Player private set
    val locator by lazy { Locator(this) }
    /** Where the app is asked to open, from a notification or the tile. */
    val wanted = MutableStateFlow<Screen?>(null)
    val library by lazy { Library(this, { db }, { settings.prefs.value.folder?.let { TreeShelf(this, it) } }) }
    val reader by lazy { Reader(this, scope, { db }, { settings.prefs.value.folder?.let { TreeShelf(this, it) } }, library) }
    /** The suite's cloud backup, if it is on in the launcher. The recordings themselves stay in their folder. */
    val backup by lazy {
        AppBackup(
            this, "tapes",
            parts = listOf(
                Part("recordings", "About the recordings", "Names, colours, flags, texts, places. Not the sound") { library.keepsake().map { (name, bytes) -> Item(name, Kind.Data, bytes) } },
                Part("settings", "Settings", "Profile, MP3, pitch and speed") { listOf(Item("settings", Kind.Look, settings.encode().encodeToByteArray())) },
            ),
            apply = { files ->
                val back = files.mapValues { it.value.readText() }
                runBlocking { library.join(back) }
                back["settings"]?.let { settings.join(it, locator.allowed) }
            },
            isEmpty = { library.isEmpty() },
        )
    }
    val db by lazy { Db.open(this) }
    private val takes by lazy { File(filesDir, "takes") }
    private val finisher by lazy { Finisher(File(cacheDir, "finish")) { db.tapes().put(it.toTape()) } }
    private val one = Mutex()
    private val _saving = MutableStateFlow(Saving())
    val saving = _saving.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        recorder = Recorder(takes) { save() }
        player = Player(this)
        MainScope().launch { settings.prefs.collect { player.kept = !it.tape } }
        MainScope().launch { merge(db.invalidationTracker.createFlow("tapes", "texts", emitInitialState = false).map { }, settings.prefs.drop(1).map { }).collect { backup.changed() } }
        scope.launch(Dispatchers.IO) { library.tidy() }
        save()
        // Where listening stopped is remembered, whoever stops it.
        MainScope().launch { var was: Loaded? = null; player.state.collect { s -> if (s != null && was?.playing == true && !s.playing) keepPosition(s.address, player.ms); was = s } }
    }

    private fun keepPosition(address: String, ms: Long) { scope.launch { library.position(address, ms) } }

    /** From where it was left, unless that was almost the end. */
    fun listen(t: Tape) {
        player.state.value?.let { if (it.address != t.address && it.playing) keepPosition(it.address, player.ms) }
        player.load(t.address, if (t.position < t.ms - 3_000) t.position else 0)
        if (player.state.value?.playing == true) PlayService.start(this)
    }

    /** Back to the start, and off the player. */
    fun stopListening() { val a = player.state.value?.address ?: return; player.close(); keepPosition(a, 0) }

    /** Puts every finished take on the shelf: the one just stopped, and any left by a crash, a missing card or a folder not chosen yet. */
    fun save() {
        _saving.value = _saving.value.copy(busy = true)
        scope.launch(Dispatchers.IO) {
            one.withLock {
                val shelf = settings.prefs.value.folder?.let { TreeShelf(this@TapesApp, it) }
                val waiting = takes.listFiles { f -> f.extension == "take" }.orEmpty().filter { it != recorder.current }.sortedBy { it.name }
                var left = 0
                var last: String? = null
                var n = 0
                for (t in waiting) {
                    if (shelf == null) { left++; continue }
                    try { library.writing { finisher.finish(t, shelf) }?.let { last = it.name; n++ } } catch (e: Exception) { left++; Log.e("Tapes", "not saved yet: ${t.name}", e) }
                }
                _saving.value = Saving(false, left, last ?: _saving.value.last, _saving.value.count + n)
                runCatching { library.look() }.onFailure { Log.w("Tapes", "look", it) }
            }
        }
    }
}

/** [waiting] takes are safe in the app but not in the folder. [last]: the name of the last one saved, [count]: how many since the app started. */
data class Saving(val busy: Boolean = false, val waiting: Int = 0, val last: String? = null, val count: Int = 0)
