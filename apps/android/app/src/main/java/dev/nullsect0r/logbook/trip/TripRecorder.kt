package dev.nullsect0r.logbook.trip

import android.content.Context
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.car.CarStore
import dev.nullsect0r.logbook.core.trip.Calibration
import dev.nullsect0r.logbook.core.trip.Span
import dev.nullsect0r.logbook.data.CalibrationSpan
import dev.nullsect0r.logbook.core.gps.Endpoints
import dev.nullsect0r.logbook.core.gps.Fix
import dev.nullsect0r.logbook.core.gps.TrackDistance
import dev.nullsect0r.logbook.core.places.PlaceAutoFill
import dev.nullsect0r.logbook.core.trip.DistanceResolver
import dev.nullsect0r.logbook.core.trip.DistanceSource
import dev.nullsect0r.logbook.core.trip.TripEffect
import dev.nullsect0r.logbook.core.trip.TripEvent
import dev.nullsect0r.logbook.core.trip.TripMachine
import dev.nullsect0r.logbook.core.trip.TripNoise
import dev.nullsect0r.logbook.core.trip.TripState
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.data.Entry
import dev.nullsect0r.logbook.data.LogbookDb
import dev.nullsect0r.logbook.data.Repository
import dev.nullsect0r.logbook.data.TrackPoint
import dev.nullsect0r.logbook.data.Trip
import dev.nullsect0r.logbook.data.TripRunState
import dev.nullsect0r.logbook.location.Addresses
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Drives the pure [TripMachine] with persisted state (the active Trip row), so a process death
 * during RECORDING or ENDING loses nothing. At DONE: resolve the distance, write the entry to
 * the outbox, and post "Trip saved." (PLAN §6).
 */
class TripRecorder(private val ctx: Context, private val db: LogbookDb, private val repo: Repository) {
    private val carStore = CarStore(ctx)
    private val machine = TripMachine()
    private val lock = Mutex()
    private val _active = MutableStateFlow<Trip?>(null)
    val active: StateFlow<Trip?> = _active
    private var live: TrackDistance? = null
    @Volatile var liveMeters = 0.0; private set

    suspend fun load(): Trip? = db.trips().active().also { _active.value = it }

    private fun stateOf(t: Trip?): TripState = when {
        t == null -> TripState.Idle
        t.state == TripRunState.ENDING && t.disconnectedAt != null -> TripState.Ending(t.clientId, t.vehicleId, t.startedAt, t.disconnectedAt)
        else -> TripState.Recording(t.clientId, t.vehicleId, t.startedAt)
    }

    suspend fun handle(e: TripEvent): TripState = lock.withLock {
        val current = db.trips().active()
        val step = machine.reduce(stateOf(current), e)
        for (fx in step.effects) when (fx) {
            is TripEffect.Start -> {
                val binding = db.refs().binding(fx.vehicleId)
                db.trips().upsert(Trip(clientId = fx.tripId, vehicleId = fx.vehicleId, startedAt = fx.at, categoryId = binding?.defaultCategoryId))
                live = TrackDistance(); liveMeters = 0.0
            }
            is TripEffect.Resume -> db.trips().trip(fx.tripId)?.let { db.trips().upsert(it.copy(state = TripRunState.RECORDING, disconnectedAt = null)) }
            is TripEffect.ScheduleCheck -> TripCheckWorker.schedule(ctx, fx.at - System.currentTimeMillis())
            is TripEffect.Finish -> finish(fx.tripId, fx.endedAt)
        }
        val s = step.state
        if (s is TripState.Ending) db.trips().trip(s.tripId)?.let { db.trips().upsert(it.copy(state = TripRunState.ENDING, disconnectedAt = s.disconnectedAt)) }
        _active.value = db.trips().active()
        s
    }

    suspend fun onFix(f: Fix) {
        val t = _active.value ?: return
        if (t.state != TripRunState.RECORDING) return
        db.trips().addPoint(TrackPoint(tripId = t.clientId, time = f.timeMs, lat = f.lat, lng = f.lng, accuracy = f.accuracyM, speed = f.speedMps))
        val d = live ?: TrackDistance().also { td -> db.trips().points(t.clientId).forEach { td.add(it.toFix()) }; live = td }
        d.add(f)
        liveMeters = d.meters
    }

    private suspend fun finish(tripId: String, endedAt: Long) {
        val trip = db.trips().trip(tripId) ?: return
        val fixes = db.trips().points(tripId, until = endedAt).map { it.toFix() }
        val track = TrackDistance.of(fixes)
        val ends = Endpoints(trip.startedAt).apply { fixes.forEach(::add) }
        live = null; liveMeters = 0.0
        val car = carStore.reading(tripId)
        carStore.forget(tripId)
        if (TripNoise.isNoise(track.meters, endedAt - trip.startedAt)) {
            db.withTransaction { db.trips().deletePoints(tripId); db.trips().delete(tripId) }
            return
        }
        val vehicle = db.refs().vehicle(trip.vehicleId)
        val binding = db.refs().binding(trip.vehicleId)
        val unit = vehicle?.units?.distanceUnit ?: dev.nullsect0r.logbook.core.units.DistanceUnit.MI
        val lastKnown = repo.lastKnownReading(trip.vehicleId)
        // CarInfo (PLAN §2): the first value counts as the start only if it came near the start, the last
        // as the end only if it came near the end; otherwise the start falls back to the last true reading.
        val carStart = car?.takeIf { it.firstAt - trip.startedAt <= CAR_EDGE_MS }?.firstKm
        val carEnd = car?.takeIf { endedAt - it.lastAt <= CAR_EDGE_MS }?.lastKm
        val lastTrue = lastKnown?.takeIf { db.entries().lastTrueBelow(trip.vehicleId, it + 1)?.readingTicks == it }
        val resolved = DistanceResolver.resolve(
            gpsMeters = track.meters, unit = unit, calibration = binding?.calibrationFactor ?: 1.0,
            lastKnownTicks = lastKnown, carStartKm = carStart, carEndKm = carEnd, lastTrueTicks = lastTrue,
        )
        // The car's value at the start is the true end of the trip before: earlier estimates follow it.
        val carStartTicks = resolved.startTicks
        if (resolved.source == DistanceSource.CAR && carStart != null && carStartTicks != null) repo.carReadingAtStart(trip.vehicleId, carStartTicks)
        if (resolved.source == DistanceSource.CAR) recalibrate(trip.vehicleId, resolved.distanceTicks, resolved.endTicks, track.meters, unit)
        val category = trip.categoryId ?: binding?.defaultCategoryId ?: repo.tripCategory(trip.vehicleId, business = false)?.id
        val done = trip.copy(
            endedAt = endedAt, state = TripRunState.DONE, gpsMeters = track.meters, gapFilled = track.gapFilled,
            startTicks = resolved.startTicks, endTicks = resolved.endTicks, distanceSource = resolved.source.name,
            estimated = resolved.estimated, categoryId = category,
            startLat = ends.start?.lat, startLng = ends.start?.lng, endLat = ends.end?.lat, endLng = ends.end?.lng,
        )
        // PLAN §8b: raw addresses where the phone has a geocoder, then match saved places.
        val startAddress = done.startLat?.let { Addresses.reverse(ctx, it, done.startLng!!, GEOCODE_MS) }
        val endAddress = done.endLat?.let { Addresses.reverse(ctx, it, done.endLng!!, GEOCODE_MS) }
        val raw = Entry(
            clientId = trip.clientId, vehicleId = trip.vehicleId, categoryId = category,
            occurredOn = Instant.ofEpochMilli(endedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString(),
            readingTicks = resolved.endTicks, startReadingTicks = resolved.startTicks,
            startedAt = Instant.ofEpochMilli(trip.startedAt).toString(), endedAt = Instant.ofEpochMilli(endedAt).toString(),
            distanceSource = resolved.source.name, gpsMeters = track.meters.toInt(), readingEstimated = resolved.estimated,
            distanceTicks = resolved.distanceTicks, source = "android", notes = trip.note,
            startLat = done.startLat, startLng = done.startLng, endLat = done.endLat, endLng = done.endLng,
            startAddress = startAddress, endAddress = endAddress,
        )
        val entry = if (trip.note != null) raw else repo.matched(raw)
        val points = repo.placePoints().associateBy { it.id }
        val route = PlaceAutoFill.route(entry.startPlaceId?.let(points::get), entry.endPlaceId?.let(points::get))
        db.trips().upsert(done.copy(startPlaceId = entry.startPlaceId, endPlaceId = entry.endPlaceId, startAddress = startAddress, endAddress = endAddress))
        repo.save(entry)
        val cat = db.refs().categoryList().firstOrNull { it.id == category }
        val units = vehicle?.units ?: dev.nullsect0r.logbook.core.units.VehicleUnits()
        Notifications.tripSaved(
            ctx, trip.clientId,
            Notifications.savedText(Units.formatDistance(resolved.distanceTicks, units), resolved.estimated, resolved.source == DistanceSource.CAR, cat?.name, vehicle?.name ?: "", route),
            cat?.isBusiness,
        )
    }

    /** A CAR trip is a calibrated span: true Δ from the odometer against the raw GPS Δ. */
    private suspend fun recalibrate(vehicleId: String, trueTicks: Long, endTicks: Long?, gpsMeters: Double, unit: dev.nullsect0r.logbook.core.units.DistanceUnit) {
        val gps = Units.metersToTicks(gpsMeters, unit)
        val now = System.currentTimeMillis()
        if (gps > 0 && trueTicks > 0) db.refs().addSpan(CalibrationSpan(vehicleId = vehicleId, trueTicks = trueTicks, gpsTicks = gps, at = now))
        val factor = Calibration.factor(db.refs().spans(vehicleId).reversed().map { Span(it.trueTicks, it.gpsTicks) })
        db.refs().binding(vehicleId)?.let { b ->
            db.refs().upsertBinding(b.copy(calibrationFactor = factor, lastTrueReadingTicks = endTicks ?: b.lastTrueReadingTicks, lastTrueReadingAt = now))
        }
    }

    private companion object { const val GEOCODE_MS = 5_000L }

    /** Prune track points older than 30 days (kept for re-computation, never uploaded). */
    suspend fun prune() = db.trips().prunePoints(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30))
}

/** How close to the trip's start/end a car odometer value must be to count as that end. */
private const val CAR_EDGE_MS = 5 * 60_000L

fun TrackPoint.toFix() = Fix(time, lat, lng, accuracy, speed)

/** Backup for the debounce timer: fires the trip check even if the service was killed. */
class TripCheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val g = (applicationContext as App).graph
        val s = g.trips.handle(TripEvent.Tick(System.currentTimeMillis()))
        if (s is TripState.Idle) TripService.stop(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context, delayMs: Long) {
            val req = OneTimeWorkRequestBuilder<TripCheckWorker>().setInitialDelay(delayMs.coerceAtLeast(0) + 5_000, TimeUnit.MILLISECONDS).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("trip-check", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
