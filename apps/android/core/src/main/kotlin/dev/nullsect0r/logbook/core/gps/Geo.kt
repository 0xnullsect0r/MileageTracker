package dev.nullsect0r.logbook.core.gps

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One location fix as the location source reports it. */
data class Fix(
    val timeMs: Long,
    val lat: Double,
    val lng: Double,
    /** Horizontal accuracy, metres (68%). */
    val accuracyM: Double,
    val speedMps: Double? = null,
    val isMock: Boolean = false,
    /** When the app received it; a fix older than 10 s at arrival is stale. Defaults to [timeMs]. */
    val receivedAtMs: Long = timeMs,
)

object Geo {
    private const val R = 6_371_008.8

    fun haversine(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val dp = p2 - p1; val dl = Math.toRadians(lng2 - lng1)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * R * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun distance(a: Fix, b: Fix) = haversine(a.lat, a.lng, b.lat, b.lng)
}
