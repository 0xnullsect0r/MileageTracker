package dev.nullsect0r.logbook.core.sync

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** The web app's API v1 (PLAN §4). Unknown fields are ignored so the server can grow. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
val ApiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
}

@Serializable
data class TokenRequest(val email: String, val password: String, val deviceName: String)

@Serializable
data class UserDto(
    val id: String,
    val email: String,
    val name: String = "",
    val largeText: Boolean = false,
)

@Serializable
data class TokenResponse(val token: String, val user: UserDto)

@Serializable
data class VehicleDto(
    val id: String,
    val name: String,
    val meterType: String = "DISTANCE",
    val distanceUnit: String = "MI",
    val readingPrecision: String = "WHOLE",
    val fuelUnit: String? = null,
    val latestReadingTicks: Long? = null,
    val sortOrder: Int = 0,
)

@Serializable
data class CategoryDto(
    val id: String,
    val vehicleId: String? = null,
    val code: String = "",
    val name: String,
    val kind: String = "TRIP",
    val isBusiness: Boolean = false,
    val color: String? = null,
    val sortOrder: Int = 0,
)

/**
 * The device's whole copy of an entry, as PUT to /api/v1/entries/{clientId} and returned by the server. Money and fuel
 * quantities are decimal strings, as the server stores them (numeric columns); numbers are
 * accepted too when reading.
 */
@Serializable
data class EntryDto(
    val clientId: String,
    val vehicleId: String,
    val categoryId: String? = null,
    /** yyyy-MM-dd, local date of the entry. */
    val occurredOn: String,
    val readingTicks: Long? = null,
    val description: String? = null,
    val notes: String? = null,
    val vendor: String? = null,
    @Serializable(with = DecimalString::class) val fuelQty: String? = null,
    @Serializable(with = DecimalString::class) val pricePerUnit: String? = null,
    @Serializable(with = DecimalString::class) val cost: String? = null,
    val isPartialFill: Boolean = false,
    val odometerReset: Boolean = false,
    val reminderIds: List<String> = emptyList(),
    // Trip fields (PLAN §4)
    val startedAt: String? = null,
    val endedAt: String? = null,
    val startReadingTicks: Long? = null,
    val distanceSource: String? = null,
    val gpsMeters: Int? = null,
    val readingEstimated: Boolean = false,
    val source: String? = "android",
    // Trip endpoints and saved places (PLAN §8b)
    val startLat: Double? = null,
    val startLng: Double? = null,
    val endLat: Double? = null,
    val endLng: Double? = null,
    val startPlaceId: String? = null,
    val endPlaceId: String? = null,
    /** The server's updatedAt this device last saw; null (omitted) on a first upload. */
    val baseUpdatedAt: String? = null,
    // Server-only on the way back
    val id: String? = null,
    val updatedAt: String? = null,
    val deletedAt: String? = null,
    val distanceTicks: Long? = null,
    val economyTicksPerUnit: Double? = null,
    val needsReview: Boolean = false,
)

@Serializable
data class EntriesPage(val entries: List<EntryDto> = emptyList(), val serverTime: String)

/** Accepts "12.34", 12.34 or null; writes a string. */
object DecimalString : KSerializer<String?> {
    override val descriptor = PrimitiveSerialDescriptor("DecimalString", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: String?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value)
    }
    override fun deserialize(decoder: Decoder): String? {
        val el = (decoder as JsonDecoder).decodeJsonElement()
        return if (el is JsonNull) null else (el as JsonPrimitive).content
    }
}

/** A saved place (PLAN §8b). The id is the device's uuid; [radiusM] null = the global default. */
@Serializable
data class PlaceDto(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Int? = null,
    val updatedAt: String? = null,
    val deletedAt: String? = null,
)

/** The PUT body: {name 1–60, lat, lng, radiusM 25–2000 | null}. */
@Serializable
data class PlaceBody(val name: String, val lat: Double, val lng: Double, val radiusM: Int?)

@Serializable
data class PlacesPage(val places: List<PlaceDto> = emptyList(), val serverTime: String)
