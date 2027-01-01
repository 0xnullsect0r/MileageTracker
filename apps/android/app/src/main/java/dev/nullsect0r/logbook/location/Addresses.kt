package dev.nullsect0r.logbook.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import dev.nullsect0r.logbook.Locations
import dev.nullsect0r.logbook.core.gps.Endpoints
import dev.nullsect0r.logbook.core.gps.Fix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * A raw reverse-geocoded address for a trip end (PLAN §8b), from the platform [Geocoder] where
 * the phone has one. Blank (null) otherwise: many de-Googled phones have no geocoder backend.
 */
object Addresses {
    suspend fun reverse(ctx: Context, lat: Double, lng: Double, timeoutMs: Long = 8_000): String? {
        if (!Geocoder.isPresent()) return null
        val g = Geocoder(ctx, Locale.getDefault())
        val a: Address? = withTimeoutOrNull(timeoutMs) {
            if (Build.VERSION.SDK_INT >= 33) suspendCancellableCoroutine { c ->
                runCatching {
                    g.getFromLocation(lat, lng, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) { if (c.isActive) c.resume(addresses.firstOrNull()) }
                        override fun onError(errorMessage: String?) { if (c.isActive) c.resume(null) }
                    })
                }.onFailure { if (c.isActive) c.resume(null) }
            } else withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION") runCatching { g.getFromLocation(lat, lng, 1)?.firstOrNull() }.getOrNull()
            }
        }
        return a?.let { it.getAddressLine(0) ?: listOfNotNull(it.thoroughfare, it.locality).joinToString(", ") }?.trim()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * "Save current location": one high-accuracy fix. Takes the first fix within 50 m, else the best
 * one seen before [timeoutMs]. The caller checks fine location first.
 */
object OneShotFix {
    suspend fun get(ctx: Context, timeoutMs: Long = 30_000): Fix? = withContext(Dispatchers.Main) {
        val src = Locations.create(ctx)
        var best: Fix? = null
        try {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { c ->
                    src.start { f ->
                        if (f.isMock) return@start
                        if (best == null || f.accuracyM < best!!.accuracyM) best = f
                        if (f.accuracyM <= Endpoints.MAX_ACCURACY_M && c.isActive) c.resume(f)
                    }
                    c.invokeOnCancellation { src.stop() }
                }
            } ?: best
        } finally {
            src.stop()
        }
    }
}
