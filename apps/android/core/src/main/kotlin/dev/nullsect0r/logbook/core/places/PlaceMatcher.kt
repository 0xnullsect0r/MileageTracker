package dev.nullsect0r.logbook.core.places

import dev.nullsect0r.logbook.core.gps.Geo

/** A saved place as the matcher sees it (PLAN §8b). [radiusM] null = the global default. */
data class PlacePoint(val id: String, val name: String, val lat: Double, val lng: Double, val radiusM: Int? = null)

object PlaceMatcher {
    const val DEFAULT_RADIUS_M = 150
    const val MIN_DEFAULT_RADIUS_M = 50
    const val MAX_DEFAULT_RADIUS_M = 1000
    /** The server's bounds for a per-place override. */
    const val MIN_RADIUS_M = 25
    const val MAX_RADIUS_M = 2000

    fun clampDefault(m: Int) = m.coerceIn(MIN_DEFAULT_RADIUS_M, MAX_DEFAULT_RADIUS_M)

    /**
     * The nearest place whose radius contains the point (haversine). When two places are the
     * same distance away, the smaller radius wins. Null when no radius contains it.
     */
    fun match(lat: Double, lng: Double, places: List<PlacePoint>, defaultRadiusM: Int = DEFAULT_RADIUS_M): PlacePoint? =
        places.asSequence()
            .map { it to Geo.haversine(lat, lng, it.lat, it.lng) }
            .filter { (p, d) -> d <= (p.radiusM ?: defaultRadiusM) }
            .minWithOrNull(compareBy<Pair<PlacePoint, Double>> { it.second }.thenBy { it.first.radiusM ?: defaultRadiusM })
            ?.first

    fun match(lat: Double?, lng: Double?, places: List<PlacePoint>, defaultRadiusM: Int = DEFAULT_RADIUS_M): PlacePoint? =
        if (lat == null || lng == null) null else match(lat, lng, places, defaultRadiusM)
}

/** The text a matched trip gets: description (the web log's destination column) and notes. */
data class TripText(val description: String?, val notes: String?)

/** PLAN §8b auto-fill. */
object PlaceAutoFill {
    /**
     * - both ends: description = end, notes = "From Home to School"
     * - end only: description = end, notes = "To School" (plus "from <start address>" when known)
     * - start only: description = the end address or blank, notes = "From Home"
     * - neither: null (leave the text alone)
     */
    fun fill(start: PlacePoint?, end: PlacePoint?, startAddress: String? = null, endAddress: String? = null): TripText? {
        val sa = startAddress?.trim()?.takeIf { it.isNotEmpty() }
        val ea = endAddress?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            start != null && end != null -> TripText(end.name, "From ${start.name} to ${end.name}")
            end != null -> TripText(end.name, if (sa != null) "To ${end.name} from $sa" else "To ${end.name}")
            start != null -> TripText(ea, "From ${start.name}")
            else -> null
        }
    }

    /**
     * The text to store. Text the person typed ([handEdited]) is never replaced. Otherwise the
     * text is ours: a match fills it, and no match (say, after a place was deleted) blanks it.
     */
    fun apply(current: TripText, handEdited: Boolean, fill: TripText?): TripText = when {
        handEdited -> current
        else -> fill ?: TripText(null, null)
    }

    /** The "Trip saved." route: "Home → School", "From Home", "To School", or null. */
    fun route(start: PlacePoint?, end: PlacePoint?): String? = when {
        start != null && end != null -> "${start.name} → ${end.name}"
        start != null -> "From ${start.name}"
        end != null -> "To ${end.name}"
        else -> null
    }
}
