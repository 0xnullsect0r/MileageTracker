package dev.nullsect0r.logbook.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import dev.nullsect0r.logbook.core.gps.Fix
import dev.nullsect0r.logbook.core.gps.LocationSource

/** Platform GPS + network (the GitHub build: no Google libraries). */
class PlatformLocationSource(ctx: Context) : LocationSource {
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private var listener: LocationListener? = null

    @SuppressLint("MissingPermission") // callers check fine location first (TripService)
    override fun start(onFix: (Fix) -> Unit) {
        stop()
        val l = LocationListener { onFix(it.toFix()) }
        listener = l
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (lm.allProviders.contains(p)) runCatching {
                lm.requestLocationUpdates(p, LocationSource.INTERVAL_MS, LocationSource.MIN_DISTANCE_M, l, Looper.getMainLooper())
            }
        }
    }

    override fun stop() {
        listener?.let { runCatching { lm.removeUpdates(it) } }
        listener = null
    }
}

fun Location.toFix(): Fix {
    // Age from the monotonic clock: wall clocks on phones jump.
    val ageMs = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000
    val now = System.currentTimeMillis()
    return Fix(
        timeMs = now - ageMs,
        lat = latitude, lng = longitude,
        accuracyM = if (hasAccuracy()) accuracy.toDouble() else 999.0,
        speedMps = if (hasSpeed()) speed.toDouble() else null,
        isMock = if (Build.VERSION.SDK_INT >= 31) isMock else @Suppress("DEPRECATION") isFromMockProvider,
        receivedAtMs = now,
    )
}
