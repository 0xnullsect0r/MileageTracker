package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.gps.Endpoints
import dev.nullsect0r.logbook.core.gps.Fix
import dev.nullsect0r.logbook.core.gps.Geo
import dev.nullsect0r.logbook.core.gps.TrackDistance
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GpsFilterTest {
    private fun within2pct(name: String): TrackDistance {
        val t = Gpx.load(name)
        val d = TrackDistance.of(t.fixes)
        val err = abs(d.meters - t.referenceM) / t.referenceM
        println("$name: ${"%.1f".format(d.meters)} m vs ${"%.1f".format(t.referenceM)} m (${"%.2f".format(err * 100)}%), accepted ${d.accepted}, dropped ${d.dropped}")
        assertTrue(err < 0.02, "$name off by ${err * 100}%")
        return d
    }

    @Test fun highway() { assertFalse(within2pct("highway").gapFilled) }

    @Test fun urbanDriftAtStops() {
        within2pct("urban_drift")
        // Raw summing the same fixes counts the drift at every light.
        val t = Gpx.load("urban_drift")
        val raw = t.fixes.zipWithNext().sumOf { (a, b) -> Geo.distance(a, b) }
        assertTrue(raw > t.referenceM * 1.03, "fixture should have real drift")
    }

    @Test fun tunnelGapIsFilledAndFlagged() { assertTrue(within2pct("tunnel_gap").gapFilled) }

    @Test fun jumpOutliersAreDropped() { assertTrue(within2pct("jump_outlier").dropped >= 4) }

    @Test fun dropsInaccurateStaleAndMockFixes() {
        val base = Fix(0, 47.6, -122.3, 5.0, 20.0)
        val d = TrackDistance()
        assertTrue(d.add(base))
        assertFalse(d.add(base.copy(timeMs = 2000, lat = 47.6003, accuracyM = 30.0)))
        assertFalse(d.add(base.copy(timeMs = 2000, lat = 47.6003, receivedAtMs = 13_000)))
        assertFalse(d.add(base.copy(timeMs = 2000, lat = 47.6003, isMock = true)))
        assertEquals(0.0, d.meters)
    }

    @Test fun acceleratingTooHardIsAJump() {
        val d = TrackDistance()
        d.add(Fix(0, 47.6, -122.3, 5.0, 0.0))
        d.add(Fix(2000, 47.60002, -122.3, 5.0, 1.0)) // ~2 m: stationary
        d.add(Fix(4000, 47.60010, -122.3, 5.0, 5.0)) // ~11 m in 2 s
        assertFalse(d.add(Fix(6000, 47.60110, -122.3, 5.0, 55.0))) // 111 m in 2 s: +50 m/s in 2 s
    }

    @Test fun endpointsUseAccurateFixesInTheStartWindow() {
        val e = Endpoints(startedAtMs = 0)
        e.add(Fix(1000, 1.0, 1.0, 80.0))
        e.add(Fix(5000, 2.0, 2.0, 20.0))
        e.add(Fix(200_000, 3.0, 3.0, 10.0))
        e.add(Fix(210_000, 4.0, 4.0, 90.0))
        assertEquals(2.0, assertNotNull(e.start).lat)
        assertEquals(3.0, assertNotNull(e.end).lat)
        val late = Endpoints(0).apply { add(Fix(130_000, 5.0, 5.0, 5.0)) }
        assertEquals(null, late.start)
        assertEquals(5.0, late.end?.lat)
    }
}
