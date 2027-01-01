package dev.nullsect0r.logbook.car

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** The first and last odometer value the car sent during one trip, with when it arrived. */
data class CarReading(val firstKm: Double, val firstAt: Long, val lastKm: Double, val lastAt: Long)

/** An Expense or Note preset on the car screen. [amount] is a default cost ("4.50"), or null. */
data class Preset(val label: String, val amount: String? = null)

/**
 * Small local state for the car app that doesn't belong in Room (so no schema change):
 * CarInfo odometer readings per trip, the last CarInfo status when no car is bound, and the
 * Expense/Note presets (editable on the phone in M3).
 */
class CarStore(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("car", Context.MODE_PRIVATE)

    /** Keeps the first value and moves the last one. Readings that go backwards are ignored. */
    fun record(tripId: String, km: Double, at: Long): CarReading {
        val old = reading(tripId)
        val next = when {
            old == null -> CarReading(km, at, km, at)
            km < old.lastKm -> old
            else -> old.copy(lastKm = km, lastAt = at)
        }
        p.edit { putString(KEY_READING + tripId, "${next.firstKm},${next.firstAt},${next.lastKm},${next.lastAt}") }
        return next
    }

    fun reading(tripId: String): CarReading? = p.getString(KEY_READING + tripId, null)?.split(',')?.takeIf { it.size == 4 }?.let {
        runCatching { CarReading(it[0].toDouble(), it[1].toLong(), it[2].toDouble(), it[3].toLong()) }.getOrNull()
    }

    fun forget(tripId: String) = p.edit { remove(KEY_READING + tripId) }

    /** The CarInfo status when no car is bound yet (bound cars keep it on [dev.nullsect0r.logbook.data.CarBinding]). */
    var lastStatus: String?
        get() = p.getString(KEY_STATUS, null)
        set(v) = p.edit { putString(KEY_STATUS, v) }

    /** "Trip started" is posted once per trip. */
    var startedNotified: String?
        get() = p.getString(KEY_STARTED, null)
        set(v) = p.edit { putString(KEY_STARTED, v) }

    var permissionsAsked: Boolean
        get() = p.getBoolean(KEY_ASKED, false)
        set(v) = p.edit { putBoolean(KEY_ASKED, v) }

    fun presets(kind: PresetKind): List<Preset> {
        val raw = p.getString(KEY_PRESETS + kind.name, null) ?: return kind.defaults
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.getJSONObject(it) }.map { Preset(it.getString("label"), it.optString("amount").ifEmpty { null }) }
        }.getOrDefault(kind.defaults)
    }

    fun setPresets(kind: PresetKind, list: List<Preset>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("label", it.label).put("amount", it.amount ?: "")) }
        p.edit { putString(KEY_PRESETS + kind.name, a.toString()) }
    }

    private companion object {
        const val KEY_READING = "reading:"
        const val KEY_STATUS = "carinfo_status"
        const val KEY_STARTED = "started_notified"
        const val KEY_ASKED = "permissions_asked"
        const val KEY_PRESETS = "presets:"
    }
}

enum class PresetKind(val title: String, val defaults: List<Preset>) {
    EXPENSE("Expense", listOf(Preset("Parking"), Preset("Toll"), Preset("Car wash"), Preset("Tip"))),
    NOTE("Note", listOf(Preset("Client visit"), Preset("Errand"), Preset("Delivery"))),
}
