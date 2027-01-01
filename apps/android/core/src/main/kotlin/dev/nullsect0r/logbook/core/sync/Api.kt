package dev.nullsect0r.logbook.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String, val body: String? = null) : IOException("HTTP $code: $message")

/** Thin client for /api/v1 (PLAN §4). Bearer token per device. */
class LogbookApi(
    private val baseUrl: suspend () -> String,
    private val token: () -> String?,
    private val http: OkHttpClient = defaultClient(),
    private val userAgent: String = "Logbook-Android",
) {
    private val jsonType = "application/json".toMediaType()

    private suspend fun url(path: String, query: Map<String, String?> = emptyMap()) =
        (baseUrl().trimEnd('/') + path).toHttpUrl().newBuilder().apply {
            query.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) }
        }.build()

    private suspend fun req(path: String, query: Map<String, String?> = emptyMap()) = Request.Builder().url(url(path, query))
        .header("User-Agent", userAgent).header("Accept", "application/json")
        .apply { token()?.let { header("Authorization", "Bearer $it") } }

    private suspend fun call(r: Request): String = withContext(Dispatchers.IO) {
        http.newCall(r).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw ApiException(resp.code, resp.message, body)
            body
        }
    }

    suspend fun login(email: String, password: String, deviceName: String): TokenResponse {
        val body = ApiJson.encodeToString(TokenRequest(email, password, deviceName)).toRequestBody(jsonType)
        return ApiJson.decodeFromString(call(req("/api/v1/auth/token").post(body).build()))
    }

    /** The message in a `{ error }` body, for showing to the person. */
    fun errorMessage(e: ApiException): String = e.body?.let {
        runCatching { (ApiJson.parseToJsonElement(it) as JsonObject)["error"]?.let { v -> (v as kotlinx.serialization.json.JsonPrimitive).content } }.getOrNull()
    } ?: e.message.orEmpty()

    suspend fun logout() { call(req("/api/v1/auth/token").delete().build()) }

    suspend fun me(): UserDto = unwrap(ApiJson.parseToJsonElement(call(req("/api/v1/me").build())), "user")
        .let { ApiJson.decodeFromJsonElement(it) }

    suspend fun vehicles(): List<VehicleDto> = list(call(req("/api/v1/vehicles").build()), "vehicles")
    suspend fun categories(): List<CategoryDto> = list(call(req("/api/v1/categories").build()), "categories")

    suspend fun entriesSince(since: String?, vehicleId: String? = null): EntriesPage =
        ApiJson.decodeFromString(call(req("/api/v1/entries", mapOf("since" to since, "vehicleId" to vehicleId)).build()))

    /** Idempotent upsert by clientId. A 409 throws [ApiException] with the server copy as its body. */
    suspend fun putEntry(e: EntryDto): EntryDto {
        val body = ApiJson.encodeToString(e).toRequestBody(jsonType)
        return parseEntry(call(req("/api/v1/entries/${e.clientId}").put(body).build()))
    }

    suspend fun deleteEntry(clientId: String) { call(req("/api/v1/entries/$clientId").delete().build()) }

    suspend fun placesSince(since: String?): PlacesPage =
        ApiJson.decodeFromString(call(req("/api/v1/places", mapOf("since" to since)).build()))

    /** Idempotent upsert by the device's place id. Returns `{ place }`. */
    suspend fun putPlace(p: PlaceDto): PlaceDto {
        // A null radius must be sent as null (the global default), so it is encoded explicitly.
        val body = ApiJson.encodeToJsonElement(PlaceBody.serializer(), PlaceBody(p.name, p.lat, p.lng, p.radiusM)).jsonObject
            .let { o -> JsonObject(o + ("radiusM" to (o["radiusM"] ?: kotlinx.serialization.json.JsonNull))) }
        val text = call(req("/api/v1/places/${p.id}").put(body.toString().toRequestBody(jsonType)).build())
        return ApiJson.decodeFromJsonElement(unwrap(ApiJson.parseToJsonElement(text), "place"))
    }

    /** 204, or 404 when it is already gone (both fine). */
    suspend fun deletePlace(id: String) {
        try { call(req("/api/v1/places/$id").delete().build()) } catch (e: ApiException) { if (e.code != 404) throw e }
    }

    private inline fun <reified T> list(text: String, key: String): List<T> {
        val el = ApiJson.parseToJsonElement(text)
        val arr = if (el is JsonArray) el else el.jsonObject[key] as? JsonArray ?: JsonArray(emptyList())
        return arr.map { ApiJson.decodeFromJsonElement<T>(it) }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

        /** The stored entry, whether the server sends it bare or as `{ entry: … }`. */
        fun parseEntry(text: String): EntryDto =
            ApiJson.decodeFromJsonElement(unwrap(ApiJson.parseToJsonElement(text), "entry"))

        private fun unwrap(el: JsonElement, key: String): JsonElement =
            (el as? JsonObject)?.get(key)?.takeIf { it is JsonObject } ?: el
    }
}
