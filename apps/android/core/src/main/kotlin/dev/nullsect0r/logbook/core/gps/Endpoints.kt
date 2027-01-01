package dev.nullsect0r.logbook.core.gps

/**
 * A trip's start and end coordinates, kept so saved places (PLAN §8b, M2) can match old trips.
 * Start = the first fix with accuracy ≤ 50 m within the first 2 minutes; end = the last such fix.
 */
class Endpoints(private val startedAtMs: Long) {
    var start: Fix? = null; private set
    var end: Fix? = null; private set

    fun add(f: Fix) {
        if (f.accuracyM > MAX_ACCURACY_M || f.isMock) return
        if (start == null && f.timeMs - startedAtMs <= START_WINDOW_MS) start = f
        end = f
    }

    companion object {
        const val MAX_ACCURACY_M = 50.0
        const val START_WINDOW_MS = 120_000L
    }
}
