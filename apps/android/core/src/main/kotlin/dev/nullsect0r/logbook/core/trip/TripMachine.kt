package dev.nullsect0r.logbook.core.trip

/**
 * The automatic trip state machine (PLAN §6), pure so the debounce is testable:
 *
 *   IDLE → (car connected) → RECORDING → (car disconnected) → ENDING (4 min) → DONE (back to IDLE)
 *
 * Reconnecting within the debounce continues the same trip (gas stops, restarts). A trip ends
 * at the moment the car disconnected, not when the debounce ran out.
 */
sealed interface TripState {
    data object Idle : TripState
    data class Recording(val tripId: String, val vehicleId: String, val startedAt: Long) : TripState
    data class Ending(val tripId: String, val vehicleId: String, val startedAt: Long, val disconnectedAt: Long) : TripState
}

sealed interface TripEvent {
    val at: Long
    data class Connected(val vehicleId: String, override val at: Long) : TripEvent
    data class Disconnected(override val at: Long) : TripEvent
    /** The debounce timer fired, or any periodic check (e.g. after process death). */
    data class Tick(override val at: Long) : TripEvent
    /** A manual stop ends the trip now, without the debounce. */
    data class Stop(override val at: Long) : TripEvent
}

sealed interface TripEffect {
    data class Start(val tripId: String, val vehicleId: String, val at: Long) : TripEffect
    data class Resume(val tripId: String) : TripEffect
    data class ScheduleCheck(val at: Long) : TripEffect
    data class Finish(val tripId: String, val vehicleId: String, val startedAt: Long, val endedAt: Long) : TripEffect
}

class TripMachine(
    val debounceMs: Long = DEBOUNCE_MS,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    data class Step(val state: TripState, val effects: List<TripEffect>)

    fun reduce(state: TripState, e: TripEvent): Step = when (state) {
        TripState.Idle -> when (e) {
            is TripEvent.Connected -> start(e.vehicleId, e.at, emptyList())
            else -> Step(state, emptyList())
        }
        is TripState.Recording -> when (e) {
            is TripEvent.Connected ->
                if (e.vehicleId == state.vehicleId) Step(state, emptyList())
                else start(e.vehicleId, e.at, listOf(finish(state.tripId, state.vehicleId, state.startedAt, e.at)))
            is TripEvent.Disconnected -> Step(
                TripState.Ending(state.tripId, state.vehicleId, state.startedAt, e.at),
                listOf(TripEffect.ScheduleCheck(e.at + debounceMs)),
            )
            is TripEvent.Stop -> Step(TripState.Idle, listOf(finish(state.tripId, state.vehicleId, state.startedAt, e.at)))
            is TripEvent.Tick -> Step(state, emptyList())
        }
        is TripState.Ending -> {
            val expired = e.at - state.disconnectedAt >= debounceMs
            val done = finish(state.tripId, state.vehicleId, state.startedAt, state.disconnectedAt)
            when (e) {
                is TripEvent.Connected -> when {
                    !expired && e.vehicleId == state.vehicleId ->
                        Step(TripState.Recording(state.tripId, state.vehicleId, state.startedAt), listOf(TripEffect.Resume(state.tripId)))
                    else -> start(e.vehicleId, e.at, listOf(done))
                }
                is TripEvent.Tick -> if (expired) Step(TripState.Idle, listOf(done)) else Step(state, emptyList())
                is TripEvent.Stop -> Step(TripState.Idle, listOf(done))
                is TripEvent.Disconnected -> Step(state, emptyList())
            }
        }
    }

    private fun start(vehicleId: String, at: Long, before: List<TripEffect>): Step {
        val id = newId()
        return Step(TripState.Recording(id, vehicleId, at), before + TripEffect.Start(id, vehicleId, at))
    }

    private fun finish(id: String, vehicleId: String, startedAt: Long, endedAt: Long) = TripEffect.Finish(id, vehicleId, startedAt, endedAt)

    companion object {
        const val DEBOUNCE_MS = 4 * 60_000L
    }
}

/** Trips under 0.2 mi and 3 minutes are noise (a setting); both must be short. */
object TripNoise {
    const val MIN_METERS = 0.2 * 1609.344
    const val MIN_DURATION_MS = 3 * 60_000L

    fun isNoise(meters: Double, durationMs: Long, minMeters: Double = MIN_METERS, minDurationMs: Long = MIN_DURATION_MS): Boolean =
        meters < minMeters && durationMs < minDurationMs
}
