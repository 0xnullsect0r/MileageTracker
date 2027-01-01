package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.trip.Calibration
import dev.nullsect0r.logbook.core.trip.DistanceResolver
import dev.nullsect0r.logbook.core.trip.DistanceSource
import dev.nullsect0r.logbook.core.trip.EstimatedTrip
import dev.nullsect0r.logbook.core.trip.Span
import dev.nullsect0r.logbook.core.units.DistanceUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DistanceTest {
    private val mile = 1609.344

    @Test fun carWinsOverGps() {
        val r = DistanceResolver.resolve(10 * mile, DistanceUnit.MI, 1.02, 5_000_000, carStartKm = 100.0, carEndKm = 120.0)
        assertEquals(DistanceSource.CAR, r.source)
        assertFalse(r.estimated)
        assertEquals(1242, r.distanceTicks) // 7456 − 6214: each reading rounds to hundredths first
    }

    @Test fun carEndWithLastTrueReading() {
        val r = DistanceResolver.resolve(0.0, DistanceUnit.KM, 1.0, null, carEndKm = 1234.5, lastTrueTicks = 123_000)
        assertEquals(DistanceSource.CAR, r.source)
        assertEquals(123_000L, r.startTicks)
        assertEquals(123_450L, r.endTicks)
    }

    @Test fun gpsEstimateUsesCalibration() {
        val r = DistanceResolver.resolve(10 * mile, DistanceUnit.MI, 1.02, 5_000_000)
        assertEquals(DistanceSource.GPS, r.source)
        assertTrue(r.estimated)
        assertEquals(1020, r.distanceTicks)
        assertEquals(5_001_020L, r.endTicks)
        assertNull(DistanceResolver.resolve(mile, DistanceUnit.MI, 1.0, null).startTicks)
    }

    @Test fun factorIsClampedAndUsesLastTen() {
        assertEquals(1.0, Calibration.factor(emptyList()))
        assertEquals(1.02, Calibration.factor(listOf(Span(1020, 1000))), 1e-9)
        assertEquals(1.10, Calibration.factor(listOf(Span(2000, 1000))))
        assertEquals(0.95, Calibration.factor(listOf(Span(500, 1000))))
        val spans = List(5) { Span(5000, 1000) } + List(10) { Span(1010, 1000) }
        assertEquals(1.01, Calibration.factor(spans), 1e-9)
    }

    @Test fun manualCorrectionSnapsAndSpreads() {
        val trips = listOf(
            EstimatedTrip("a", 100_000, 101_000, 1000),
            EstimatedTrip("b", 101_000, 101_500, 500, locked = true),
            EstimatedTrip("c", 101_500, 103_500, 2000),
        )
        val c = Calibration.applyManual(103_800, 100_000, trips)
        val (a, b, cc) = c.trips
        assertEquals(103_800, cc.endTicks)
        assertEquals(DistanceSource.MANUAL, cc.source)
        assertFalse(cc.estimated)
        assertEquals(500, b.distance) // locked keeps its distance
        assertEquals(1100, a.distance) // (3800 - 500) / 3000 × 1000
        assertEquals(a.endTicks, b.startTicks)
        assertEquals(b.endTicks, cc.startTicks)
        assertEquals(Span(3800, 3500), c.span)
    }

    @Test fun manualBelowLastTrueIsIgnored() {
        val trips = listOf(EstimatedTrip("a", 100, 200, 100))
        assertEquals(trips, Calibration.applyManual(50, 100, trips).trips)
    }
}
