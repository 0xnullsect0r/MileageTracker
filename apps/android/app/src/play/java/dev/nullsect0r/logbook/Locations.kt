package dev.nullsect0r.logbook

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import dev.nullsect0r.logbook.core.gps.Fix
import dev.nullsect0r.logbook.core.gps.LocationSource
import dev.nullsect0r.logbook.location.PlatformLocationSource
import dev.nullsect0r.logbook.location.toFix

/** Play flavour: fused location, high accuracy, 2 s, 5 m (PLAN §2). Falls back to the platform. */
object Locations {
    fun create(ctx: Context): LocationSource = runCatching { FusedLocationSource(ctx) }.getOrElse { PlatformLocationSource(ctx) }
}

class FusedLocationSource(ctx: Context) : LocationSource {
    private val client = LocationServices.getFusedLocationProviderClient(ctx)
    private var callback: LocationCallback? = null

    @SuppressLint("MissingPermission") // TripService checks fine location first
    override fun start(onFix: (Fix) -> Unit) {
        stop()
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, LocationSource.INTERVAL_MS)
            .setMinUpdateDistanceMeters(LocationSource.MIN_DISTANCE_M)
            .setMinUpdateIntervalMillis(LocationSource.INTERVAL_MS / 2)
            .build()
        val cb = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) { r.locations.forEach { onFix(it.toFix()) } }
        }
        callback = cb
        client.requestLocationUpdates(req, cb, Looper.getMainLooper())
    }

    override fun stop() {
        callback?.let { client.removeLocationUpdates(it) }
        callback = null
    }
}
