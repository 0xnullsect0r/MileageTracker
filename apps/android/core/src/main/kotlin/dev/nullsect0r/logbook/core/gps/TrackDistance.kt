package dev.nullsect0r.logbook.core.gps

import kotlin.math.abs
import kotlin.math.max

/**
 * GPS cleanup and distance (PLAN §2). Feed fixes in time order with [add]; read [meters].
 *
 *  - drop fixes with accuracy > 25 m, older than 10 s on arrival, or mock;
 *  - drop jumps implying > 70 m/s or > 8 m/s² against the last accepted fix;
 *  - stationary gate: below 1 m/s, ignore movement < max(accuracy, 8 m) from the smoothed
 *    position (drift at lights); those fixes still settle the estimate but add no distance;
 *  - 1-D Kalman smoothing on lat/lng weighted by accuracy, then a haversine sum;
 *  - gap fill: more than 60 s without fixes adds the straight line × 1.15 and flags [gapFilled].
 */
class TrackDistance(private val cfg: Config = Config()) {
    data class Config(
        val maxAccuracyM: Double = 25.0,
        val maxAgeMs: Long = 10_000,
        val maxSpeedMps: Double = 70.0,
        val maxAccelMps2: Double = 8.0,
        val stationarySpeedMps: Double = 1.0,
        val stationaryMinM: Double = 8.0,
        val gapMs: Long = 60_000,
        val gapFactor: Double = 1.15,
        /** Kalman process noise, metres per second. */
        val processNoiseMps: Double = 3.0,
    )

    var meters = 0.0; private set
    var gapFilled = false; private set
    var accepted = 0; private set
    var dropped = 0; private set

    private var last: Fix? = null          // last accepted raw fix (jump and stationary tests)
    private var lastSpeed: Double? = null  // implied speed into [last]
    private var lastSeenMs: Long? = null   // any plausible fix, for gap detection
    // Kalman state
    private var kLat = 0.0; private var kLng = 0.0; private var kVar = -1.0; private var kTime = 0L

    fun addAll(fixes: Iterable<Fix>): TrackDistance { fixes.forEach { add(it) }; return this }

    /** Returns true when the fix was used. */
    fun add(f: Fix): Boolean {
        if (f.accuracyM > cfg.maxAccuracyM || f.isMock || f.receivedAtMs - f.timeMs > cfg.maxAgeMs || f.accuracyM <= 0.0) return drop()
        val prev = last
        if (prev == null) {
            accept(f, null); reset(f); return true
        }
        val dtMs = f.timeMs - prev.timeMs
        if (dtMs <= 0) return drop()
        val dt = dtMs / 1000.0
        val d = Geo.distance(prev, f)
        val v = d / dt
        if (v > cfg.maxSpeedMps) return drop()
        val gap = f.timeMs - (lastSeenMs ?: prev.timeMs) > cfg.gapMs
        if (gap) {
            // Tunnel / garage: straight line from the smoothed position, a little long for the bends.
            meters += Geo.haversine(kLat, kLng, f.lat, f.lng) * cfg.gapFactor
            gapFilled = true
            accept(f, null); reset(f); return true
        }
        val ls = lastSpeed
        if (ls != null && abs(v - ls) / dt > cfg.maxAccelMps2) return drop()
        val speed = f.speedMps ?: v
        if (speed < cfg.stationarySpeedMps && Geo.haversine(kLat, kLng, f.lat, f.lng) < max(f.accuracyM, cfg.stationaryMinM)) {
            // Parked or at a light: let the estimate settle on the true spot, but count nothing.
            lastSeenMs = f.timeMs
            smooth(f, count = false)
            dropped++
            return false
        }
        accept(f, v)
        smooth(f)
        return true
    }

    private fun drop(): Boolean { dropped++; return false }

    private fun accept(f: Fix, speed: Double?) {
        last = f; lastSpeed = speed; lastSeenMs = f.timeMs; accepted++
    }

    private fun reset(f: Fix) {
        kLat = f.lat; kLng = f.lng; kVar = f.accuracyM * f.accuracyM; kTime = f.timeMs
    }

    private fun smooth(f: Fix, count: Boolean = true) {
        val dt = (f.timeMs - kTime) / 1000.0
        if (dt > 0) kVar += dt * cfg.processNoiseMps * cfg.processNoiseMps
        kTime = f.timeMs
        val k = kVar / (kVar + f.accuracyM * f.accuracyM)
        val nLat = kLat + k * (f.lat - kLat)
        val nLng = kLng + k * (f.lng - kLng)
        kVar *= (1 - k)
        if (count) meters += Geo.haversine(kLat, kLng, nLat, nLng)
        kLat = nLat; kLng = nLng
    }

    companion object {
        fun of(fixes: Iterable<Fix>, cfg: Config = Config()) = TrackDistance(cfg).addAll(fixes)
    }
}
