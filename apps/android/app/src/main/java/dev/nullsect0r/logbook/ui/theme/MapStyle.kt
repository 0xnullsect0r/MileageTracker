package dev.nullsect0r.logbook.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The place-picker map's style, built from the app's palette the way Blindspot builds its
 * basemap flavours from its tokens (Blindspot's MapStyles). Blindspot reads offline Protomaps
 * packs; Logbook has none, so the vector tiles come from OpenFreeMap (free, no key, OpenStreetMap
 * data, OpenMapTiles schema). Same in both flavours, no Google Maps.
 */
object MapStyle {
    const val TILES = "https://tiles.openfreemap.org/planet"
    const val GLYPHS = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"
    const val ATTRIBUTION = "© OpenFreeMap © OpenMapTiles © OpenStreetMap contributors"
    const val RADIUS_SOURCE = "radius"

    private fun hex(c: Color) = String.format(Locale.US, "#%06X", c.toArgb() and 0xFFFFFF)

    fun json(p: Palette): String {
        val ground = hex(p.paper)
        val water = hex(lerp(p.paper, p.business, 0.22f))
        val park = hex(lerp(p.paper, p.personal, 0.14f))
        val building = hex(lerp(p.paper, p.rule, 0.6f))
        val minor = hex(p.raised)
        val casing = hex(p.rule)
        val major = hex(lerp(p.raised, p.signalBright, 0.25f))
        val label = hex(p.muted)
        val labelMajor = hex(p.ink)
        val halo = hex(p.paper)
        val signal = hex(p.signal)

        val layers = JSONArray()
        fun layer(id: String, type: String, srcLayer: String?, filter: String?, paint: JSONObject, layout: JSONObject? = null, minzoom: Double? = null, source: String = "omt") {
            val o = JSONObject().put("id", id).put("type", type).put("paint", paint)
            if (srcLayer != null) o.put("source", source).put("source-layer", srcLayer)
            if (filter != null) o.put("filter", JSONArray(filter))
            if (layout != null) o.put("layout", layout)
            if (minzoom != null) o.put("minzoom", minzoom)
            layers.put(o)
        }
        layers.put(JSONObject().put("id", "bg").put("type", "background").put("paint", JSONObject().put("background-color", ground)))
        layer("park", "fill", "park", null, JSONObject().put("fill-color", park))
        layer("wood", "fill", "landcover", """["in",["get","class"],["literal",["wood","grass"]]]""", JSONObject().put("fill-color", park))
        layer("water", "fill", "water", null, JSONObject().put("fill-color", water))
        layer("building", "fill", "building", null, JSONObject().put("fill-color", building), minzoom = 14.0)
        val w = { base: Double -> JSONArray("""["interpolate",["exponential",1.6],["zoom"],8,${base * 0.3},12,${base},16,${base * 5},19,${base * 18}]""") }
        val minorRoads = """["in",["get","class"],["literal",["minor","service","tertiary","track"]]]"""
        val majorRoads = """["in",["get","class"],["literal",["motorway","trunk","primary","secondary"]]]"""
        val join = JSONObject().put("line-join", "round").put("line-cap", "round")
        layer("road-minor-casing", "line", "transportation", minorRoads, JSONObject().put("line-color", casing).put("line-width", w(1.6)), join, 12.0)
        layer("road-minor", "line", "transportation", minorRoads, JSONObject().put("line-color", minor).put("line-width", w(1.0)), join, 12.0)
        layer("road-major-casing", "line", "transportation", majorRoads, JSONObject().put("line-color", casing).put("line-width", w(2.4)), join)
        layer("road-major", "line", "transportation", majorRoads, JSONObject().put("line-color", major).put("line-width", w(1.6)), join)
        layer("road-label", "symbol", "transportation_name", null,
            JSONObject().put("text-color", label).put("text-halo-color", halo).put("text-halo-width", 1.5),
            JSONObject().put("symbol-placement", "line").put("text-field", JSONArray("""["get","name"]""")).put("text-font", JSONArray("""["Noto Sans Regular"]"""))
                .put("text-size", JSONArray("""["interpolate",["linear"],["zoom"],13,11,17,14]""")), 13.0)
        layer("place-label", "symbol", "place", null,
            JSONObject().put("text-color", labelMajor).put("text-halo-color", halo).put("text-halo-width", 1.6),
            JSONObject().put("text-field", JSONArray("""["get","name"]""")).put("text-font", JSONArray("""["Noto Sans Regular"]"""))
                .put("text-size", JSONArray("""["interpolate",["linear"],["zoom"],6,11,12,14,16,16]""")))
        // The place's radius: a thin signal outline over a faint fill, drawn on top of everything.
        layer("radius-fill", "fill", RADIUS_SOURCE, null, JSONObject().put("fill-color", signal).put("fill-opacity", 0.10), source = RADIUS_SOURCE)
        layer("radius-line", "line", RADIUS_SOURCE, null, JSONObject().put("line-color", signal).put("line-width", 2), source = RADIUS_SOURCE)
        // Geojson layers carry no source-layer.
        for (i in 0 until layers.length()) layers.getJSONObject(i).let { if (it.optString("source") == RADIUS_SOURCE) it.remove("source-layer") }

        val sources = JSONObject()
            .put("omt", JSONObject().put("type", "vector").put("url", TILES).put("attribution", ATTRIBUTION))
            .put(RADIUS_SOURCE, JSONObject().put("type", "geojson").put("data", JSONObject().put("type", "FeatureCollection").put("features", JSONArray())))
        return JSONObject().put("version", 8).put("name", "Logbook").put("glyphs", GLYPHS).put("sources", sources).put("layers", layers).toString()
    }
}
