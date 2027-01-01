package dev.nullsect0r.logbook.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.nullsect0r.logbook.BuildConfig
import dev.nullsect0r.logbook.core.places.PlaceMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.store by preferencesDataStore("settings")

data class Prefs(
    val serverUrl: String = BuildConfig.DEFAULT_SERVER,
    val email: String? = null,
    val name: String? = null,
    val largeText: Boolean = false,
    val activeVehicleId: String? = null,
    val lastServerTime: String? = null,
    val refsAt: Long? = null,
    val placesServerTime: String? = null,
    /** Global saved-place radius, metres (PLAN §8b: 150, 50–1000). */
    val placeRadiusM: Int = PlaceMatcher.DEFAULT_RADIUS_M,
    /** The server answered /api/v1/places with 404 on the last sync (PLAN §8b). */
    val placesMissing: Boolean = false,
)

class Settings(private val ctx: Context, scope: CoroutineScope) {
    private object K {
        val server = stringPreferencesKey("server_url")
        val email = stringPreferencesKey("email")
        val name = stringPreferencesKey("name")
        val large = booleanPreferencesKey("large_text")
        val vehicle = stringPreferencesKey("active_vehicle")
        val serverTime = stringPreferencesKey("last_server_time")
        val refsAt = longPreferencesKey("refs_at")
        val placesTime = stringPreferencesKey("places_server_time")
        val placeRadius = intPreferencesKey("place_radius_m")
        val placesMissing = booleanPreferencesKey("places_missing")
    }

    private fun Preferences.toPrefs() = Prefs(
        serverUrl = this[K.server] ?: BuildConfig.DEFAULT_SERVER,
        email = this[K.email], name = this[K.name], largeText = this[K.large] ?: false,
        activeVehicleId = this[K.vehicle], lastServerTime = this[K.serverTime], refsAt = this[K.refsAt],
        placesServerTime = this[K.placesTime], placeRadiusM = PlaceMatcher.clampDefault(this[K.placeRadius] ?: PlaceMatcher.DEFAULT_RADIUS_M),
        placesMissing = this[K.placesMissing] ?: false,
    )

    val flow: StateFlow<Prefs> = ctx.store.data.map { it.toPrefs() }.stateIn(scope, SharingStarted.Eagerly, Prefs())

    suspend fun now(): Prefs = ctx.store.data.first().toPrefs()

    suspend fun setServer(url: String) = ctx.store.edit { it[K.server] = normaliseServer(url) }
    suspend fun setUser(email: String, name: String, largeText: Boolean) = ctx.store.edit { it[K.email] = email; it[K.name] = name; it[K.large] = largeText }
    suspend fun setLargeText(on: Boolean) = ctx.store.edit { it[K.large] = on }
    suspend fun setActiveVehicle(id: String) = ctx.store.edit { it[K.vehicle] = id }
    suspend fun setServerTime(t: String) = ctx.store.edit { it[K.serverTime] = t }
    suspend fun setRefsAt(t: Long) = ctx.store.edit { it[K.refsAt] = t }
    suspend fun setPlacesServerTime(t: String) = ctx.store.edit { it[K.placesTime] = t }
    suspend fun setPlacesMissing(on: Boolean) = ctx.store.edit { it[K.placesMissing] = on }
    suspend fun setPlaceRadius(m: Int) = ctx.store.edit { it[K.placeRadius] = PlaceMatcher.clampDefault(m) }

    /** Sign-out keeps the server URL. */
    suspend fun clearAccount() = ctx.store.edit {
        it.remove(K.email); it.remove(K.name); it.remove(K.serverTime); it.remove(K.refsAt); it.remove(K.vehicle); it.remove(K.placesTime); it.remove(K.placesMissing)
    }

    companion object {
        fun normaliseServer(url: String): String {
            val t = url.trim().trimEnd('/')
            return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
        }
    }
}
