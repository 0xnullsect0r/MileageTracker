package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.units.DistanceUnit
import dev.nullsect0r.logbook.core.units.MeterType
import dev.nullsect0r.logbook.core.units.ReadingParseError
import dev.nullsect0r.logbook.core.units.ReadingPrecision
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.core.units.VehicleUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Cases mirror the web app's tests for src/lib/units.ts. */
class UnitsTest {
    private val whole = VehicleUnits(MeterType.DISTANCE, DistanceUnit.MI, ReadingPrecision.WHOLE)
    private val tenths = whole.copy(readingPrecision = ReadingPrecision.TENTHS)
    private val hm = VehicleUnits(MeterType.HOURS, DistanceUnit.MI, ReadingPrecision.HOURS_MINUTES)

    @Test fun parse() {
        assertEquals(1_234_500, Units.parseReading("12,345", whole))
        assertEquals(1_234_600, Units.parseReading("12345.67", whole))
        assertEquals(1_234_560, Units.parseReading(" 12345.6 ", tenths))
        assertEquals(210 * 60 + 25L, Units.parseReading("210:25", hm))
        assertEquals(210 * 60L, Units.parseReading("210", hm))
        assertFailsWith<ReadingParseError> { Units.parseReading("", whole) }
        assertFailsWith<ReadingParseError> { Units.parseReading("-5", whole) }
        assertFailsWith<ReadingParseError> { Units.parseReading("210:75", hm) }
    }

    @Test fun format() {
        assertEquals("12,345", Units.formatReading(1_234_500, whole))
        assertEquals("12345 mi", Units.formatReading(1_234_500, whole, grouped = false, withUnit = true))
        assertEquals("12,345.6", Units.formatReading(1_234_560, tenths))
        assertEquals("210:05", Units.formatReading(210 * 60 + 5L, hm))
        assertEquals("+312 mi", Units.formatDelta(31_200, whole))
        assertEquals("12.4 mi", Units.formatDistance(1_240, whole))
    }

    @Test fun meters() {
        assertEquals(100, Units.metersToTicks(1609.344, DistanceUnit.MI))
        assertEquals(1000, Units.metersToTicks(10_000.0, DistanceUnit.KM))
        assertEquals(1609.344, Units.ticksToMeters(100, DistanceUnit.MI), 1e-9)
    }
}
