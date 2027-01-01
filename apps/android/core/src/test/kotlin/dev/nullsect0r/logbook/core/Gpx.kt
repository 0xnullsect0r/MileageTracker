package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.gps.Fix
import java.time.Instant

/** Minimal GPX reader for the test fixtures (scripts/gen-gpx-fixtures.py). */
object Gpx {
    data class Track(val fixes: List<Fix>, val referenceM: Double)

    private val pt = Regex("""<trkpt lat="([-\d.]+)" lon="([-\d.]+)"><time>([^<]+)</time><extensions><acc>([\d.]+)</acc><speed>([-\d.]+)</speed></extensions></trkpt>""")

    fun load(name: String): Track {
        val text = Gpx::class.java.getResourceAsStream("/gpx/$name.gpx")!!.bufferedReader().readText()
        val ref = Regex("""reference=([\d.]+)""").find(text)!!.groupValues[1].toDouble()
        val fixes = pt.findAll(text).map { m ->
            val (lat, lng, time, acc, speed) = m.destructured
            Fix(Instant.parse(time).toEpochMilli(), lat.toDouble(), lng.toDouble(), acc.toDouble(), speed.toDouble())
        }.toList()
        return Track(fixes, ref)
    }
}
