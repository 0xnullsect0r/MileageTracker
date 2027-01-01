package dev.nullsect0r.logbook.core.units

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Reading ticks, the Kotlin twin of the web app's src/lib/units.ts. Readings are exact integer
 * ticks: DISTANCE is 100 ticks per mile/km, HOURS is 60 ticks per hour. Precision is display only.
 * Nothing else in the app may divide by 100 or 60.
 */
enum class MeterType { DISTANCE, HOURS }
enum class DistanceUnit { MI, KM }
enum class ReadingPrecision { WHOLE, TENTHS, HOURS_MINUTES }

data class VehicleUnits(
    val meterType: MeterType = MeterType.DISTANCE,
    val distanceUnit: DistanceUnit = DistanceUnit.MI,
    val readingPrecision: ReadingPrecision = ReadingPrecision.WHOLE,
)

class ReadingParseError(message: String) : IllegalArgumentException(message)

object Units {
    const val TICKS_PER_DISTANCE_UNIT = 100
    const val TICKS_PER_HOUR = 60
    const val METERS_PER_MILE = 1609.344
    const val METERS_PER_KM = 1000.0

    fun ticksPerUnit(meterType: MeterType): Int = if (meterType == MeterType.HOURS) TICKS_PER_HOUR else TICKS_PER_DISTANCE_UNIT

    fun unitLabel(v: VehicleUnits): String = when {
        v.meterType == MeterType.HOURS -> "h"
        v.distanceUnit == DistanceUnit.KM -> "km"
        else -> "mi"
    }

    fun metersPerUnit(unit: DistanceUnit): Double = if (unit == DistanceUnit.KM) METERS_PER_KM else METERS_PER_MILE

    /** GPS metres as distance ticks in the vehicle's unit (hundredths of a mile/km). */
    fun metersToTicks(meters: Double, unit: DistanceUnit): Long =
        (meters / metersPerUnit(unit) * TICKS_PER_DISTANCE_UNIT).roundToLong()

    fun ticksToMeters(ticks: Long, unit: DistanceUnit): Double =
        ticks.toDouble() / TICKS_PER_DISTANCE_UNIT * metersPerUnit(unit)

    fun ticksToUnits(ticks: Long, meterType: MeterType = MeterType.DISTANCE): Double = ticks.toDouble() / ticksPerUnit(meterType)

    fun unitsToTicks(value: Double, meterType: MeterType = MeterType.DISTANCE): Long = Math.round(value * ticksPerUnit(meterType))

    /** Same rules as parseReading in units.ts (rounds to the vehicle's precision). */
    fun parseReading(input: String, v: VehicleUnits): Long {
        val raw = input.trim().replace(",", "")
        if (raw.isEmpty()) throw ReadingParseError("Enter a reading.")
        if (v.meterType == MeterType.HOURS && v.readingPrecision == ReadingPrecision.HOURS_MINUTES) return parseHoursMinutes(raw)
        if (!Regex("""^\d+(\.\d+)?$""").matches(raw)) throw ReadingParseError("\"${input.trim()}\" is not a number.")
        val value = raw.toDouble()
        if (!value.isFinite()) throw ReadingParseError("Reading is out of range.")
        val per = ticksPerUnit(v.meterType)
        val step = if (v.readingPrecision == ReadingPrecision.TENTHS) per / 10.0 else per.toDouble()
        // JS Math.round: halves round up.
        return (Math.floor(value * per / step + 0.5) * step).roundToLong()
    }

    private fun parseHoursMinutes(raw: String): Long {
        Regex("""^(\d+):([0-5]?\d)$""").find(raw)?.let { m ->
            return m.groupValues[1].toLong() * TICKS_PER_HOUR + m.groupValues[2].toLong()
        }
        if (Regex("""^\d+$""").matches(raw)) return raw.toLong() * TICKS_PER_HOUR
        if (Regex("""^\d+:\d+$""").matches(raw)) throw ReadingParseError("Minutes must be between 00 and 59.")
        throw ReadingParseError("Enter hours and minutes as \"210:25\".")
    }

    /** Same output as formatReading in units.ts. */
    fun formatReading(ticks: Long, v: VehicleUnits, grouped: Boolean = true, withUnit: Boolean = false): String {
        val a = abs(ticks)
        val body = if (v.meterType == MeterType.HOURS && v.readingPrecision == ReadingPrecision.HOURS_MINUTES) {
            "${group(a / TICKS_PER_HOUR, grouped)}:${(a % TICKS_PER_HOUR).toString().padStart(2, '0')}"
        } else {
            val per = ticksPerUnit(v.meterType)
            if (v.readingPrecision == ReadingPrecision.TENTHS) {
                val tenths = Math.floor(a / (per / 10.0) + 0.5).toLong()
                "${group(tenths / 10, grouped)}.${tenths % 10}"
            } else group(Math.floor(a.toDouble() / per + 0.5).toLong(), grouped)
        }
        val signed = if (ticks < 0) "-$body" else body
        return if (withUnit) "$signed ${unitLabel(v)}" else signed
    }

    fun formatDelta(ticks: Long, v: VehicleUnits): String = (if (ticks > 0) "+" else "") + formatReading(ticks, v, withUnit = true)

    /** A trip distance for notifications and the log: always one decimal ("12.4 mi"). */
    fun formatDistance(ticks: Long, v: VehicleUnits): String =
        formatReading(ticks, v.copy(readingPrecision = ReadingPrecision.TENTHS), withUnit = true)

    private fun group(n: Long, grouped: Boolean): String = if (grouped) "%,d".format(java.util.Locale.US, n) else n.toString()
}
