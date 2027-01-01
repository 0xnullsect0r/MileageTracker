package dev.nullsect0r.logbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.core.units.ReadingParseError
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.trip.Notifications
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Edit an entry (the "Trip saved." notification opens here). Purpose, odometer, date and notes.
 * A new odometer on an estimated trip is a true reading: it recalibrates GPS (PLAN §2 MANUAL).
 */
@Composable
fun EditScreen(clientId: String, onDone: () -> Unit, onSavePlace: (PlaceTarget) -> Unit = {}) {
    val ctx = LocalContext.current
    val g = (ctx.applicationContext as App).graph
    val p = LocalPalette.current
    val entry by remember(clientId) { g.db.entries().watch(clientId) }.collectAsState(null)
    val vehicles by g.db.refs().vehicles().collectAsState(emptyList())
    val categories by g.db.refs().categories().collectAsState(emptyList())
    val places by g.db.places().live().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    val e = entry
    if (e == null) {
        Text("Loading…", color = p.muted, modifier = Modifier.padding(Tokens.Gutter))
        return
    }
    val vehicle = vehicles.firstOrNull { it.id == e.vehicleId }
    val units = vehicle?.units
    var categoryId by remember(e.clientId) { mutableStateOf(e.categoryId) }
    var date by remember(e.clientId) { mutableStateOf(e.occurredOn) }
    var notes by remember(e.clientId, e.notes) { mutableStateOf(e.notes.orEmpty()) }
    var description by remember(e.clientId, e.description) { mutableStateOf(e.description.orEmpty()) }
    var reading by remember(e.clientId, units) { mutableStateOf(if (units != null && e.readingTicks != null) Units.formatReading(e.readingTicks, units, grouped = false) else "") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(e.clientId) { Notifications.cancelTrip(ctx, e.clientId) }
    val isTrip = e.startedAt != null || e.distanceSource != null
    val mine = categories.filter { it.vehicleId == null || it.vehicleId == e.vehicleId }.let { all ->
        if (isTrip) all.filter { it.kind == "TRIP" } else all
    }
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 20.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column {
            Label(if (isTrip) "Trip · ${vehicle?.name.orEmpty()}" else "Entry · ${vehicle?.name.orEmpty()}")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val d = e.distanceTicks
                Text(
                    if (units != null && d != null) (if (e.readingEstimated) "~" else "") + Units.formatDistance(d, units) else "Edit entry",
                    style = MaterialTheme.typography.displayLarge.copy(fontSize = MaterialTheme.typography.headlineMedium.fontSize * 1.6f), color = p.ink,
                )
                SourceTag(e.distanceSource, e.readingEstimated)
            }
            if (e.startedAt != null && e.endedAt != null) {
                val z = ZoneId.systemDefault()
                val s = runCatching { Instant.parse(e.startedAt).atZone(z).format(time) }.getOrNull()
                val en = runCatching { Instant.parse(e.endedAt).atZone(z).format(time) }.getOrNull()
                Text("$s – $en", style = Type.readingSmall(), color = p.muted)
            }
            if (e.editedOnWeb) Text("Edited on the web. This is the web copy.", style = MaterialTheme.typography.bodyMedium, color = p.muted)
            e.syncError?.let { Text("Not synced: $it", style = MaterialTheme.typography.bodyMedium, color = p.error) }
        }

        Section("Purpose") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                mine.forEach { c -> ChoiceRow(c.name, c.id == categoryId, { categoryId = c.id }, categoryColor(c.kind, c.isBusiness)) }
                if (mine.isEmpty()) Text("Categories arrive with the next sync.", color = p.muted)
            }
        }

        Section("Odometer") {
            Field(
                if (units != null) "Reading (${Units.unitLabel(units)})" else "Reading", reading, { reading = it },
                keyboard = KeyboardType.Decimal, mono = true,
                supporting = if (e.readingEstimated) "Estimated from GPS. Enter the odometer to correct it and calibrate." else null,
            )
        }

        if (isTrip && (e.startLat != null || e.endLat != null)) Section("Places") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (end in listOf(false, true)) {
                    val lat = if (end) e.endLat else e.startLat
                    val lng = if (end) e.endLng else e.startLng
                    if (lat == null || lng == null) continue
                    val placeId = if (end) e.endPlaceId else e.startPlaceId
                    val address = if (end) e.endAddress else e.startAddress
                    val named = places.firstOrNull { it.id == placeId }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Label(if (end) "End" else "Start")
                            Text(named?.name ?: address ?: String.format(java.util.Locale.US, "%.5f, %.5f", lat, lng),
                                style = if (named != null) MaterialTheme.typography.bodyLarge else Type.readingSmall(), color = p.ink)
                        }
                        if (named == null) SecondaryButton(if (end) "Save end as place" else "Save start as place",
                            onClick = { onSavePlace(PlaceTarget(null, lat, lng, address, e.clientId, end)) })
                    }
                }
            }
        }

        Field("Date (yyyy-mm-dd)", date, { date = it }, mono = true)
        Field("Description", description, { description = it })
        Field("Notes", notes, { notes = it })
        error?.let { Text(it, color = p.error) }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton("Save", modifier = Modifier.weight(1f), onClick = {
                if (!Regex("""^\d{4}-\d{2}-\d{2}$""").matches(date)) { error = "Pick a date as yyyy-mm-dd."; return@PrimaryButton }
                val ticks = if (reading.isBlank() || units == null) null else try { Units.parseReading(reading, units) } catch (x: ReadingParseError) { error = x.message; return@PrimaryButton }
                scope.launch {
                    val base = e.copy(categoryId = categoryId, occurredOn = date, notes = notes.ifBlank { null }, description = description.ifBlank { null })
                    if (ticks != null && ticks != e.readingTicks) g.repo.saveReadingCorrection(base, ticks)
                    else g.repo.save(base.copy(readingTicks = ticks), handEdited = true)
                    onDone()
                }
            })
            SecondaryButton("Delete", modifier = Modifier.weight(1f), onClick = { scope.launch { g.repo.delete(e.clientId); onDone() } })
        }
    }
}
