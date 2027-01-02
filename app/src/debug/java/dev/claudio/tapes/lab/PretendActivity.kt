package dev.claudio.tapes.lab

import android.app.Activity
import android.os.Bundle
import android.util.Log
import dev.claudio.tapes.TapesApp
import dev.claudio.tapes.audio.Mic
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.runBlocking

/** Gives the made-up recordings names, colours and flags, for the screenshots. */
class PretendActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TapesApp
        // "--ez mic true": from now on the microphone hears somebody made up, louder and softer, with pauses.
        if (intent.getBooleanExtra("mic", false)) {
            var at = 0L; val r = java.util.Random(3); var loud = 0.0; var until = 0.0; var from = 0.0
            Mic.instead = { s, n, p ->
                for (i in 0 until n step p.channels) {
                    val t = at++ / p.rate.toDouble()
                    if (t >= until) { from = t; until = t + .12 + r.nextDouble() * .25; loud = if (r.nextInt(5) == 0) 0.0 else .04 + r.nextDouble() * (.3 + .6 * sin(t / 4).coerceAtLeast(0.0)) }
                    val v = loud * sin(PI * (t - from) / (until - from)) * sin(2 * PI * 180 * t) * 32_000 + r.nextInt(40)
                    for (c in 0 until p.channels) s[i + c] = v.toInt().toShort()
                }
            }
            return finish()
        }
        thread { runBlocking {
            val names = listOf("Kitchen meeting", "Song idea 3", "Band rehearsal", "Rain on the roof", "Train station", "Dad on the phone", "Workshop notes")
            val colors = listOf(0xFF00B4FF, 0xFFFF2BD6, 0xFF8A5CFF, 0xFFFFC21A, 0xFF2BD94A, 0xFFFF2E2E, 0xFFE6E4DC).map { it.toInt() }
            app.db.tapes().all().filter { it.here && !it.trashed }.sortedByDescending { it.name }.forEachIndexed { i, t ->
                app.library.color(t, colors[i % 7]); app.db.tapes().flags(t.address, listOf(.17, .46, .78).take(3 - i % 3).joinToString(",") { "${(t.ms * it).toLong()}" })
                runCatching { app.library.rename(t, names[i % 7]) }.onFailure { Log.e("TapesLab", "name", it) }
            }
            Log.i("TapesLab", "pretended")
        } }
        finish()
    }
}
