package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.trip.TripEffect
import dev.nullsect0r.logbook.core.trip.TripEvent
import dev.nullsect0r.logbook.core.trip.TripMachine
import dev.nullsect0r.logbook.core.trip.TripNoise
import dev.nullsect0r.logbook.core.trip.TripState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TripMachineTest {
    private val min = 60_000L
    private var n = 0
    private val m = TripMachine(newId = { "t${++n}" })

    private fun run(vararg events: TripEvent): Pair<TripState, List<TripEffect>> {
        var s: TripState = TripState.Idle
        val out = mutableListOf<TripEffect>()
        for (e in events) { val step = m.reduce(s, e); s = step.state; out += step.effects }
        return s to out
    }

    @Test fun threeMinuteStopMerges() {
        val (s, fx) = run(
            TripEvent.Connected("gti", 0), TripEvent.Disconnected(30 * min),
            TripEvent.Connected("gti", 33 * min), TripEvent.Disconnected(60 * min), TripEvent.Tick(64 * min),
        )
        assertEquals(TripState.Idle, s)
        assertEquals(1, fx.count { it is TripEffect.Start })
        assertTrue(fx.contains(TripEffect.Resume("t1")))
        assertEquals(listOf(TripEffect.Finish("t1", "gti", 0, 60 * min)), fx.filterIsInstance<TripEffect.Finish>())
    }

    @Test fun fiveMinuteStopSplits() {
        val (s, fx) = run(
            TripEvent.Connected("gti", 0), TripEvent.Disconnected(30 * min),
            TripEvent.Tick(34 * min), TripEvent.Connected("gti", 35 * min),
        )
        assertEquals(TripState.Recording("t2", "gti", 35 * min), s)
        assertEquals(listOf(TripEffect.Finish("t1", "gti", 0, 30 * min)), fx.filterIsInstance<TripEffect.Finish>())
    }

    @Test fun missedTimerStillSplitsOnReconnect() {
        // The process died during ENDING and no Tick ran: a reconnect 5 minutes later splits.
        val (s, fx) = run(TripEvent.Connected("gti", 0), TripEvent.Disconnected(10 * min), TripEvent.Connected("gti", 15 * min))
        assertIs<TripState.Recording>(s)
        assertEquals("t2", s.tripId)
        assertEquals(10 * min, fx.filterIsInstance<TripEffect.Finish>().single().endedAt)
    }

    @Test fun tickBeforeDebounceKeepsWaiting() {
        val (s, fx) = run(TripEvent.Connected("gti", 0), TripEvent.Disconnected(10 * min), TripEvent.Tick(13 * min))
        assertIs<TripState.Ending>(s)
        assertEquals(TripEffect.ScheduleCheck(14 * min), fx.last())
    }

    @Test fun otherCarEndsTheTrip() {
        val (s, fx) = run(TripEvent.Connected("gti", 0), TripEvent.Disconnected(10 * min), TripEvent.Connected("truck", 11 * min))
        assertEquals(TripState.Recording("t2", "truck", 11 * min), s)
        assertEquals(10 * min, fx.filterIsInstance<TripEffect.Finish>().single().endedAt)
    }

    @Test fun manualStopEndsNow() {
        val (s, fx) = run(TripEvent.Connected("gti", 0), TripEvent.Stop(7 * min))
        assertEquals(TripState.Idle, s)
        assertEquals(7 * min, fx.filterIsInstance<TripEffect.Finish>().single().endedAt)
    }

    @Test fun noiseNeedsBothShortDistanceAndShortTime() {
        assertTrue(TripNoise.isNoise(100.0, 2 * min))
        assertFalse(TripNoise.isNoise(100.0, 5 * min)) // sat in the car
        assertFalse(TripNoise.isNoise(1000.0, 2 * min))
    }
}
