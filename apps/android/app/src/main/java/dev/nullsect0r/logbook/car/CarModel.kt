package dev.nullsect0r.logbook.car

import android.content.Context
import androidx.car.app.hardware.common.CarValue
import dev.nullsect0r.logbook.core.trip.DistanceResolver
import dev.nullsect0r.logbook.core.units.DistanceUnit
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.core.units.VehicleUnits
import dev.nullsect0r.logbook.data.Entry
import dev.nullsect0r.logbook.data.LogbookDb
import dev.nullsect0r.logbook.data.Repository
import dev.nullsect0r.logbook.data.Settings
import dev.nullsect0r.logbook.data.Trip
import dev.nullsect0r.logbook.data.TripRunState
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.trip.TripRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID
import kotlin.math.roundToLong

/** What the car screens show: the car in use, its trip and its units. */
data class CarSnapshot(
    val vehicle: Vehicle?,
    val trip: Trip?,
    /** Distance so far on the recording trip, in ticks (GPS × calibration). */
    val tripTicks: Long,
    /** The current odometer estimate, or null with no reading at all. */
    val odometerTicks: Long?,
    val business: Boolean?,
) {
    val units: VehicleUnits get() = vehicle?.units ?: VehicleUnits()
    val recording get() = trip != null && trip.state == TripRunState.RECORDING

    /** Home title (≤ 20 chars): "Recording · 8.2 mi" or "No trip". */
    fun status(): String = when {
        trip == null -> "No trip"
        trip.state == TripRunState.ENDING -> "Trip ending"
        else -> "Recording · ${Units.formatDistance(tripTicks, units)}"
    }.take(CarLimits.TITLE_MAX)
}

/** The CarInfo status names stored on the car binding (PLAN §2). */
object CarInfoStatus {
    const val SUCCESS = "SUCCESS"
    const val UNKNOWN = "UNKNOWN"
    const val UNIMPLEMENTED = "UNIMPLEMENTED"
    const val UNAVAILABLE = "UNAVAILABLE"

    fun name(status: Int): String = when (status) {
        CarValue.STATUS_SUCCESS -> SUCCESS
        CarValue.STATUS_UNIMPLEMENTED -> UNIMPLEMENTED
        CarValue.STATUS_UNAVAILABLE -> UNAVAILABLE
        else -> UNKNOWN
    }

    /** The health check line. */
    fun describe(stored: String?): String = when (stored) {
        SUCCESS -> "Car shares odometer"
        UNIMPLEMENTED, UNAVAILABLE -> "Car does not share odometer"
        else -> "Not checked yet"
    }
}

/**
 * The car app's data side: reads for the screens and every write they make. Writes go through
 * [Repository.save] (Room + outbox), so entries made on the car sync like any other.
 */
class CarModel(
    val ctx: Context,
    val db: LogbookDb,
    val repo: Repository,
    val settings: Settings,
    val trips: TripRecorder,
    val store: CarStore = CarStore(ctx),
    /** Writes from the car outlive the screen that made them. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The host's parked state. Null until the car sends speed: the host still locks keyboards while driving. */
    @Volatile var speedMps: Float? = null

    /** Parked-only screens open unless the car says it is moving. */
    val parked: Boolean get() = (speedMps ?: 0f) < PARKED_MPS

    /** The car this screen acts on: the trip's car, else the bound car, else the phone's active vehicle. */
    suspend fun vehicleId(): String? {
        db.trips().active()?.let { return it.vehicleId }
        db.refs().bindingList().firstOrNull { it.autoTrips }?.let { return it.vehicleId }
        val vs = db.refs().vehicleList()
        return settings.now().activeVehicleId?.takeIf { id -> vs.any { it.id == id } } ?: vs.firstOrNull()?.id
    }

    suspend fun snapshot(): CarSnapshot {
        val trip = db.trips().active()
        val vid = trip?.vehicleId ?: vehicleId()
        val vehicle = vid?.let { db.refs().vehicle(it) }
        val unit = vehicle?.units?.distanceUnit ?: DistanceUnit.MI
        val factor = vid?.let { db.refs().binding(it)?.calibrationFactor } ?: 1.0
        val tripTicks = if (trip != null) (Units.metersToTicks(trips.liveMeters, unit) * factor).roundToLong() else 0L
        val last = vid?.let { repo.lastKnownReading(it) }
        val business = trip?.categoryId?.let { id -> db.refs().categoryList().firstOrNull { it.id == id }?.isBusiness }
        return CarSnapshot(vehicle, trip, tripTicks, last?.plus(tripTicks), business)
    }

    // ---- CarInfo (PLAN §2 "Trying CarInfo as hard as possible") ----

    /**
     * One mileage callback. Stores the status on the car binding (or [CarStore.lastStatus] with no
     * binding). On SUCCESS the value is a true reading: the first and last per trip feed the trip's
     * CAR distance when it ends. Returns the status name.
     */
    suspend fun onMileage(status: Int, km: Double?): String {
        val name = CarInfoStatus.name(status)
        val ok = name == CarInfoStatus.SUCCESS && km != null && km > 0
        val vid = vehicleId()
        val binding = vid?.let { db.refs().binding(it) }
        // A late UNKNOWN (the car hasn't answered yet) never hides an earlier answer.
        val keep = name == CarInfoStatus.UNKNOWN && binding?.lastCarInfoStatus != null
        val stored = if (ok) CarInfoStatus.SUCCESS else if (name == CarInfoStatus.SUCCESS) CarInfoStatus.UNAVAILABLE else name
        if (binding != null) {
            var b = if (keep) binding else binding.copy(lastCarInfoStatus = stored)
            if (ok) {
                val vehicle = db.refs().vehicle(binding.vehicleId)
                b = b.copy(lastTrueReadingTicks = DistanceResolver.kmToTicks(km!!, vehicle?.units?.distanceUnit ?: DistanceUnit.MI), lastTrueReadingAt = now())
            }
            if (b != binding) db.refs().upsertBinding(b)
        } else if (!keep || store.lastStatus == null) {
            store.lastStatus = stored
        }
        if (ok) db.trips().active()?.takeIf { it.state == TripRunState.RECORDING }?.let { store.record(it.clientId, km!!, now()) }
        return stored
    }

    /** The status for the health check: the bound car's, else the last one seen. */
    suspend fun carInfoStatus(): String? = db.refs().bindingList().firstNotNullOfOrNull { it.lastCarInfoStatus } ?: store.lastStatus

    // ---- entries ----

    private fun today() = LocalDate.now().toString()
    private fun id() = UUID.randomUUID().toString()

    private suspend fun category(vehicleId: String, kind: String) = db.refs().categoryList()
        .filter { it.kind == kind && (it.vehicleId == null || it.vehicleId == vehicleId) }
        .minWithOrNull(compareBy({ it.vehicleId == null }, { it.sortOrder }))

    private suspend fun lastPoint(): Pair<Double, Double>? = db.trips().active()?.let { t -> db.trips().points(t.clientId).lastOrNull()?.let { it.lat to it.lng } }

    /** While driving: one tap saves a fuel stop with the time, estimated odometer and place; gallons and price come later. */
    suspend fun saveFuelStop(): Entry? {
        val s = snapshot()
        val vid = s.vehicle?.id ?: return null
        val at = lastPoint()
        val e = Entry(
            clientId = id(), vehicleId = vid, categoryId = category(vid, "FUEL")?.id, occurredOn = today(),
            readingTicks = s.odometerTicks, readingEstimated = s.odometerTicks != null,
            notes = FUEL_STOP_NOTE, source = "android-auto", endLat = at?.first, endLng = at?.second,
        )
        repo.save(e)
        CarNotifications.fuelStopSaved(ctx, e.clientId)
        return e
    }

    /** Parked: the full fill-up. [odometerTicks] null keeps the estimate; a typed value is a true reading. */
    suspend fun saveFuel(qty: BigDecimal, price: BigDecimal, odometerTicks: Long?): Entry? {
        val s = snapshot()
        val vid = s.vehicle?.id ?: return null
        val typed = odometerTicks != null && odometerTicks != s.odometerTicks
        if (typed) calibrate(odometerTicks!!)
        val at = lastPoint()
        val e = Entry(
            clientId = id(), vehicleId = vid, categoryId = category(vid, "FUEL")?.id, occurredOn = today(),
            readingTicks = odometerTicks ?: s.odometerTicks, readingEstimated = !typed && s.odometerTicks != null,
            fuelQty = qty.stripTrailingZeros().toPlainString(), pricePerUnit = price.stripTrailingZeros().toPlainString(),
            cost = cost(qty, price), source = "android-auto", endLat = at?.first, endLng = at?.second,
        )
        repo.save(e)
        return e
    }

    /** An Expense or Note preset, saved at once. The amount (parked only) can follow through [setAmount]. */
    suspend fun savePreset(kind: PresetKind, preset: Preset): Entry? {
        val vid = vehicleId() ?: return null
        val s = snapshot()
        val e = Entry(
            clientId = id(), vehicleId = vid, categoryId = category(vid, "NOTE")?.id, occurredOn = today(),
            description = preset.label, cost = preset.amount?.let { money(BigDecimal(it)) }, source = "android-auto",
            readingTicks = s.odometerTicks, readingEstimated = s.odometerTicks != null,
        )
        repo.save(e)
        return e
    }

    suspend fun setAmount(clientId: String, amount: BigDecimal) {
        val e = db.entries().entry(clientId) ?: return
        repo.save(e.copy(cost = money(amount)))
    }

    /** Business/Personal for the recording trip (or the last saved trip when none is recording). Returns the new purpose. */
    suspend fun togglePurpose(): Boolean? {
        val t = db.trips().active()
        val vid = t?.vehicleId ?: return null
        val cats = db.refs().categoryList()
        val current = cats.firstOrNull { it.id == t.categoryId }?.isBusiness ?: false
        val next = repo.tripCategory(vid, business = !current) ?: return current
        db.trips().upsert(t.copy(categoryId = next.id))
        trips.load()
        return next.isBusiness
    }

    /**
     * A typed odometer value is a true reading (PLAN §2 MANUAL). It belongs to "now": while a trip
     * records, the distance so far is taken off to get the reading at the last saved trip's end, which
     * then runs the existing calibration (snap, spread over estimated trips, learn the factor).
     */
    suspend fun calibrate(ticks: Long): Boolean {
        val s = snapshot()
        val vid = s.vehicle?.id ?: return false
        val atLastEnd = ticks - s.tripTicks
        val latest = db.entries().maxReading(vid)?.let { max -> latestWithReading(vid, max) } ?: return false
        if (!latest.readingEstimated || atLastEnd < (latest.startReadingTicks ?: 0)) return false
        repo.saveReadingCorrection(latest, atLastEnd)
        return true
    }

    /** Odometer screen: calibrate, or keep the reading as its own entry when no estimated trip took it. */
    suspend fun saveOdometer(ticks: Long) {
        if (calibrate(ticks)) return
        val s = snapshot()
        val vid = s.vehicle?.id ?: return
        // While a trip records, the trip itself will add the distance so far on top of this reading.
        repo.save(Entry(
            clientId = id(), vehicleId = vid, categoryId = category(vid, "NOTE")?.id, occurredOn = today(),
            readingTicks = ticks - s.tripTicks, readingEstimated = false, description = "Odometer", source = "android-auto",
        ))
    }

    private suspend fun latestWithReading(vehicleId: String, ticks: Long): Entry? =
        db.entries().estimatedAbove(vehicleId, ticks - 1).firstOrNull { it.readingTicks == ticks }
            ?: db.entries().lastTrueBelow(vehicleId, ticks + 1)?.takeIf { it.readingTicks == ticks }

    /** Switch the car this binding belongs to (and the recording trip's car). */
    suspend fun switchVehicle(vehicleId: String) {
        settings.setActiveVehicle(vehicleId)
        db.trips().active()?.let { if (it.vehicleId != vehicleId) db.trips().upsert(it.copy(vehicleId = vehicleId)) }
        val bindings = db.refs().bindingList()
        val bound = bindings.firstOrNull { it.autoTrips } ?: run { trips.load(); return }
        if (bound.vehicleId != vehicleId) {
            val existing = bindings.firstOrNull { it.vehicleId == vehicleId }
            db.refs().deleteBinding(bound.vehicleId)
            db.refs().upsertBinding(bound.copy(
                vehicleId = vehicleId,
                calibrationFactor = existing?.calibrationFactor ?: 1.0,
                lastTrueReadingTicks = existing?.lastTrueReadingTicks, lastTrueReadingAt = existing?.lastTrueReadingAt,
                defaultCategoryId = existing?.defaultCategoryId,
            ))
        }
        trips.load()
    }

    suspend fun vehicles(): List<Vehicle> = db.refs().vehicleList()

    companion object {
        const val PARKED_MPS = 0.5f
        const val FUEL_STOP_NOTE = "Fuel stop: add gallons and price"

        /** price × qty, as the web app does it (`toFixed(2)` on the double). */
        fun cost(qty: BigDecimal, price: BigDecimal): String =
            BigDecimal(qty.toDouble() * price.toDouble()).setScale(2, RoundingMode.HALF_UP).toPlainString()

        fun money(v: BigDecimal): String = v.setScale(2, RoundingMode.HALF_UP).toPlainString()
    }
}
