package dev.claudio.tapes.system

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import dev.claudio.tapes.domain.Place

/** Asks once where the phone is. The recording doesn't wait: the answer comes when it comes, or never. */
class Locator(private val context: Context) {
    private val lm = context.getSystemService(LocationManager::class.java)
    val allowed get() = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    fun ask(answer: (Place) -> Unit) {
        if (!allowed || lm == null) return
        fun tell(l: Location) = answer(Place(l.latitude, l.longitude))
        runCatching {
            // Known a moment ago: good, and maybe the only answer indoors. A better one replaces it.
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.filter { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 600_000_000_000 }.minByOrNull { it.accuracy }?.let(::tell)
            if (Build.VERSION.SDK_INT < 30) return
            val provider = if (Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
            lm.getCurrentLocation(provider, CancellationSignal(), context.mainExecutor) { if (it != null) tell(it) }
        }
    }
}
