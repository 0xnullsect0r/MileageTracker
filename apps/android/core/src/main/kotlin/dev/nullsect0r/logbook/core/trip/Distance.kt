package dev.nullsect0r.logbook.core.trip

import dev.nullsect0r.logbook.core.units.DistanceUnit
import dev.nullsect0r.logbook.core.units.Units
import kotlin.math.roundToLong

/** Where a trip's distance came from, shown on every trip (PLAN §2). Matches the server's `distanceSource`. */
enum class DistanceSource { CAR, GPS, MANUAL }

data class ResolvedDistance(
    val source: DistanceSource,
    val startTicks: Long?,
    val endTicks: Long?,
    val distanceTicks: Long,
    /** True for GPS: the web app shows the reading with a leading `~`. */
    val estimated: Boolean,
)

/**
 * Distance resolution order (PLAN §2):
 *  1. CAR: odometer readings from CarInfo during the trip (first and last), or the last true
 *     reading plus the value at the end.
 *  2. GPS: the last known odometer + GPS distance × calibration factor, estimated.
 *  3. MANUAL: a correction entered later; see [Calibration.applyManual].
 */
object DistanceResolver {
    fun resolve(
        gpsMeters: Double,
        unit: DistanceUnit,
        calibration: Double,
        lastKnownTicks: Long?,
        carStartKm: Double? = null,
        carEndKm: Double? = null,
        lastTrueTicks: Long? = null,
    ): ResolvedDistance {
        if (carEndKm != null) {
            val end = kmToTicks(carEndKm, unit)
            val start = carStartKm?.let { kmToTicks(it, unit) } ?: lastTrueTicks
            if (start != null && end >= start) return ResolvedDistance(DistanceSource.CAR, start, end, end - start, estimated = false)
        }
        val d = (Units.metersToTicks(gpsMeters, unit) * calibration).roundToLong()
        val start = lastKnownTicks
        return ResolvedDistance(DistanceSource.GPS, start, start?.plus(d), d, estimated = true)
    }

    fun kmToTicks(km: Double, unit: DistanceUnit): Long = Units.metersToTicks(km * 1000.0, unit)
}

/** A calibrated span: the true odometer change against the raw GPS change over the same trips. */
data class Span(val trueTicks: Long, val gpsTicks: Long)

/** An estimated trip since the last true reading, in time order. */
data class EstimatedTrip(
    val clientId: String,
    val startTicks: Long,
    val endTicks: Long,
    /** Raw GPS distance in ticks, before the calibration factor. */
    val gpsTicks: Long,
    /** Locked by the server or edited by hand: keeps its distance. */
    val locked: Boolean = false,
    val source: DistanceSource = DistanceSource.GPS,
    val estimated: Boolean = true,
) { val distance get() = endTicks - startTicks }

object Calibration {
    const val MIN = 0.95
    const val MAX = 1.10
    const val SPANS = 10

    /** Σ true Δ / Σ GPS Δ over the last ≤10 spans, clamped to 0.95–1.10; 1.0 with no data. */
    fun factor(spans: List<Span>): Double {
        val use = spans.takeLast(SPANS).filter { it.gpsTicks > 0 && it.trueTicks > 0 }
        if (use.isEmpty()) return 1.0
        return (use.sumOf { it.trueTicks }.toDouble() / use.sumOf { it.gpsTicks }).coerceIn(MIN, MAX)
    }

    data class Correction(val trips: List<EstimatedTrip>, val span: Span?)

    /**
     * A manual odometer entry [trueTicks] after [trips] (estimated, since the true reading
     * [lastTrueTicks]): snap the last trip's end to it, spread the difference proportionally over
     * the unlocked trips, and return the span for the calibration factor.
     */
    fun applyManual(trueTicks: Long, lastTrueTicks: Long, trips: List<EstimatedTrip>): Correction {
        if (trips.isEmpty() || trueTicks < lastTrueTicks) return Correction(trips, null)
        val lockedSum = trips.filter { it.locked }.sumOf { it.distance }
        val open = trips.filter { !it.locked }
        val openSum = open.sumOf { it.distance }
        val target = trueTicks - lastTrueTicks - lockedSum
        if (open.isEmpty() || target < 0) return Correction(trips, null)
        val scale = if (openSum > 0) target.toDouble() / openSum else 0.0
        var cursor = lastTrueTicks
        var assigned = 0L
        val lastOpen = open.last().clientId
        val out = trips.map { t ->
            val d = when {
                t.locked -> t.distance
                t.clientId == lastOpen -> target - assigned
                openSum > 0 -> (t.distance * scale).roundToLong().also { assigned += it }
                else -> (target / open.size).also { assigned += it }
            }
            val start = cursor
            cursor += d
            if (t.locked) t.copy(startTicks = start, endTicks = cursor)
            else t.copy(startTicks = start, endTicks = cursor, source = if (t.clientId == lastOpen) DistanceSource.MANUAL else t.source, estimated = t.clientId != lastOpen)
        }
        val gps = trips.sumOf { it.gpsTicks }
        return Correction(out, if (gps > 0) Span(trueTicks - lastTrueTicks, gps) else null)
    }
}
