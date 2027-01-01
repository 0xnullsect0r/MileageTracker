package dev.nullsect0r.logbook.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.nullsect0r.logbook.core.places.PlacePoint
import dev.nullsect0r.logbook.core.sync.CategoryDto
import dev.nullsect0r.logbook.core.sync.EntryDto
import dev.nullsect0r.logbook.core.sync.PlaceDto
import dev.nullsect0r.logbook.core.sync.VehicleDto
import dev.nullsect0r.logbook.core.units.DistanceUnit
import dev.nullsect0r.logbook.core.units.MeterType
import dev.nullsect0r.logbook.core.units.ReadingPrecision
import dev.nullsect0r.logbook.core.units.VehicleUnits

/** Room model (PLAN §5). Vehicle and Category mirror the server. */
@Entity(tableName = "vehicles")
data class Vehicle(
    @PrimaryKey val id: String,
    val name: String,
    val meterType: String,
    val distanceUnit: String,
    val readingPrecision: String,
    val latestReadingTicks: Long?,
    val sortOrder: Int,
) {
    val units get() = VehicleUnits(
        runCatching { MeterType.valueOf(meterType) }.getOrDefault(MeterType.DISTANCE),
        runCatching { DistanceUnit.valueOf(distanceUnit) }.getOrDefault(DistanceUnit.MI),
        runCatching { ReadingPrecision.valueOf(readingPrecision) }.getOrDefault(ReadingPrecision.WHOLE),
    )

    companion object {
        fun of(d: VehicleDto) = Vehicle(d.id, d.name, d.meterType, d.distanceUnit, d.readingPrecision, d.latestReadingTicks, d.sortOrder)
    }
}

@Entity(tableName = "categories")
data class Category(
    @PrimaryKey val id: String,
    val vehicleId: String?,
    val code: String,
    val name: String,
    val kind: String,
    val isBusiness: Boolean,
    val color: String?,
    val sortOrder: Int,
) {
    companion object {
        fun of(d: CategoryDto) = Category(d.id, d.vehicleId, d.code, d.name, d.kind, d.isBusiness, d.color, d.sortOrder)
    }
}

/** A vehicle bound to the car's Bluetooth device through CompanionDeviceManager. */
@Entity(tableName = "car_bindings")
data class CarBinding(
    @PrimaryKey val vehicleId: String,
    val btAddress: String,
    val btName: String?,
    val cdmAssociationId: Int?,
    val defaultCategoryId: String?,
    val autoTrips: Boolean = true,
    /** CarInfo mileage status from Android Auto (M2): UNKNOWN, SUCCESS, UNIMPLEMENTED, UNAVAILABLE. */
    val lastCarInfoStatus: String? = null,
    val calibrationFactor: Double = 1.0,
    val lastTrueReadingTicks: Long? = null,
    val lastTrueReadingAt: Long? = null,
)

enum class TripRunState { RECORDING, ENDING, DONE }

/** Local working state of an automatic trip. */
@Entity(tableName = "trips")
data class Trip(
    @PrimaryKey val clientId: String,
    val vehicleId: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    /** When the car went away; the trip ends here unless it reconnects within 4 minutes. */
    val disconnectedAt: Long? = null,
    val startTicks: Long? = null,
    val endTicks: Long? = null,
    val gpsMeters: Double = 0.0,
    val distanceSource: String? = null,
    val estimated: Boolean = true,
    val gapFilled: Boolean = false,
    val categoryId: String? = null,
    val note: String? = null,
    val state: TripRunState = TripRunState.RECORDING,
    // Endpoints for saved places (PLAN §8b, M2). Not uploaded yet.
    val startLat: Double? = null,
    val startLng: Double? = null,
    val endLat: Double? = null,
    val endLng: Double? = null,
    val startPlaceId: String? = null,
    val endPlaceId: String? = null,
    val startAddress: String? = null,
    val endAddress: String? = null,
)

/** Kept 30 days for re-computation, never uploaded. */
@Entity(tableName = "track_points", indices = [Index("tripId")])
data class TrackPoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tripId: String,
    val time: Long,
    val lat: Double,
    val lng: Double,
    val accuracy: Double,
    val speed: Double?,
)

/** Local mirror of a server entry, plus sync state. */
@Entity(tableName = "entries", indices = [Index("vehicleId"), Index("occurredOn")])
data class Entry(
    @PrimaryKey val clientId: String,
    val serverId: String? = null,
    val vehicleId: String,
    val categoryId: String?,
    val occurredOn: String,
    val readingTicks: Long? = null,
    val description: String? = null,
    val notes: String? = null,
    val vendor: String? = null,
    val fuelQty: String? = null,
    val pricePerUnit: String? = null,
    val cost: String? = null,
    val isPartialFill: Boolean = false,
    val odometerReset: Boolean = false,
    val startedAt: String? = null,
    val endedAt: String? = null,
    val startReadingTicks: Long? = null,
    val distanceSource: String? = null,
    val gpsMeters: Int? = null,
    val readingEstimated: Boolean = false,
    val source: String? = null,
    val updatedAt: String? = null,
    val deletedAt: String? = null,
    val distanceTicks: Long? = null,
    // Sync state
    val dirty: Boolean = false,
    val baseUpdatedAt: String? = null,
    val syncError: String? = null,
    /** The server kept its own copy after a 409: "edited on the web". */
    val editedOnWeb: Boolean = false,
    /** Hand-edited on the phone; calibration never moves it. */
    val handEdited: Boolean = false,
    // Endpoints and saved places (PLAN §8b). Coordinates and place ids sync; addresses stay local.
    val startLat: Double? = null,
    val startLng: Double? = null,
    val endLat: Double? = null,
    val endLng: Double? = null,
    val startPlaceId: String? = null,
    val endPlaceId: String? = null,
    val startAddress: String? = null,
    val endAddress: String? = null,
) {
    fun toDto() = EntryDto(
        clientId = clientId, vehicleId = vehicleId, categoryId = categoryId, occurredOn = occurredOn,
        readingTicks = readingTicks, description = description, notes = notes, vendor = vendor,
        fuelQty = fuelQty, pricePerUnit = pricePerUnit, cost = cost, isPartialFill = isPartialFill,
        odometerReset = odometerReset, startedAt = startedAt, endedAt = endedAt, startReadingTicks = startReadingTicks,
        distanceSource = distanceSource, gpsMeters = gpsMeters, readingEstimated = readingEstimated,
        source = source ?: "android", baseUpdatedAt = baseUpdatedAt,
        startLat = startLat, startLng = startLng, endLat = endLat, endLng = endLng,
        startPlaceId = startPlaceId, endPlaceId = endPlaceId,
    )

    /** Take the server's copy, keeping local-only columns. */
    fun fromServer(d: EntryDto) = copy(
        serverId = d.id ?: serverId, vehicleId = d.vehicleId, categoryId = d.categoryId, occurredOn = d.occurredOn,
        readingTicks = d.readingTicks, description = d.description, notes = d.notes, vendor = d.vendor,
        fuelQty = d.fuelQty, pricePerUnit = d.pricePerUnit, cost = d.cost, isPartialFill = d.isPartialFill,
        odometerReset = d.odometerReset, startedAt = d.startedAt, endedAt = d.endedAt, startReadingTicks = d.startReadingTicks,
        distanceSource = d.distanceSource, gpsMeters = d.gpsMeters, readingEstimated = d.readingEstimated,
        source = d.source, updatedAt = d.updatedAt, deletedAt = d.deletedAt, distanceTicks = d.distanceTicks,
        baseUpdatedAt = d.updatedAt ?: baseUpdatedAt, dirty = false, syncError = null,
        startLat = d.startLat ?: startLat, startLng = d.startLng ?: startLng, endLat = d.endLat ?: endLat, endLng = d.endLng ?: endLng,
        startPlaceId = d.startPlaceId, endPlaceId = d.endPlaceId,
    )

    companion object {
        fun blank(clientId: String, vehicleId: String, occurredOn: String) = Entry(clientId = clientId, vehicleId = vehicleId, categoryId = null, occurredOn = occurredOn)
    }
}

@Entity(tableName = "outbox")
data class Outbox(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val clientId: String,
    val attempts: Int = 0,
    val nextTryAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

/** One calibrated span (true Δ vs GPS Δ) per manual or car odometer reading. */
@Entity(tableName = "calibration_spans", indices = [Index("vehicleId")])
data class CalibrationSpan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vehicleId: String,
    val trueTicks: Long,
    val gpsTicks: Long,
    val at: Long,
)

/** A saved place (PLAN §8b), synced. [radiusM] null = the global default radius. */
@Entity(tableName = "places")
data class Place(
    @PrimaryKey val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Int? = null,
    val updatedAt: String? = null,
    /** A tombstone: hidden and never matched. */
    val deletedAt: String? = null,
    val dirty: Boolean = false,
) {
    fun toPoint() = PlacePoint(id, name, lat, lng, radiusM)
    fun toDto() = PlaceDto(id, name, lat, lng, radiusM, updatedAt, deletedAt)

    companion object {
        fun of(d: PlaceDto) = Place(d.id, d.name, d.lat, d.lng, d.radiusM, d.updatedAt, d.deletedAt)
    }
}
