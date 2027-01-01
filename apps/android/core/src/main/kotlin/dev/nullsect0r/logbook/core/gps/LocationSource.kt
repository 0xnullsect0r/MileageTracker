package dev.nullsect0r.logbook.core.gps

/**
 * Where fixes come from. The Play flavour uses fused location; the GitHub flavour the platform
 * LocationManager (no Google libraries). Sampling: high accuracy, 2 s, 5 m (PLAN §2).
 */
interface LocationSource {
    fun start(onFix: (Fix) -> Unit)
    fun stop()

    companion object {
        const val INTERVAL_MS = 2_000L
        const val MIN_DISTANCE_M = 5f
    }
}
