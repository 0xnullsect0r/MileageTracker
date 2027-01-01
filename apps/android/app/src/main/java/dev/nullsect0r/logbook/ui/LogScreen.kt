package dev.nullsect0r.logbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import dev.nullsect0r.logbook.ui.theme.Square
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.LocalGraph
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.data.Category
import dev.nullsect0r.logbook.data.Entry
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type
import kotlinx.coroutines.flow.emptyFlow

/** The log for one vehicle: readings in mono, the distance source on every trip, sync state per row. */
@Composable
fun LogScreen(onOpen: (String) -> Unit, onAdd: (EntryKind) -> Unit = {}) {
    val g = LocalGraph.current
    val p = LocalPalette.current
    val prefs by g.settings.flow.collectAsState()
    val vehicles by g.db.refs().vehicles().collectAsState(emptyList())
    val categories by g.db.refs().categories().collectAsState(emptyList())
    val vehicle = vehicles.firstOrNull { it.id == prefs.activeVehicleId } ?: vehicles.firstOrNull()
    val flow = remember(vehicle?.id) { vehicle?.let { g.db.entries().log(it.id) } ?: emptyFlow() }
    val entries by flow.collectAsState(emptyList())
    val queued by g.db.entries().outboxCount().collectAsState(0)
    val active by g.trips.active.collectAsState()
    val cats = remember(categories) { categories.associateBy { it.id } }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = Tokens.Gutter).padding(top = 20.dp, bottom = 12.dp)) {
            Label(if (queued > 0) "Odometer · $queued to sync" else "Odometer")
            if (vehicle == null) Text("No vehicles yet", style = MaterialTheme.typography.headlineMedium, color = p.ink)
            else Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val last = entries.firstOrNull { it.readingTicks != null }
                val ticks = listOfNotNull(vehicle.latestReadingTicks, entries.mapNotNull { it.readingTicks }.maxOrNull()).maxOrNull()
                Text(
                    ticks?.let { (if (last?.readingEstimated == true && last.readingTicks == it) "~" else "") + Units.formatReading(it, vehicle.units) } ?: "No reading yet",
                    style = if (ticks != null) MaterialTheme.typography.displayLarge.copy(fontSize = MaterialTheme.typography.displayLarge.fontSize * 0.75f)
                    else MaterialTheme.typography.headlineMedium,
                    color = p.ink, maxLines = 1,
                )
                if (ticks != null) Text(Units.unitLabel(vehicle.units), style = Type.reading(), color = p.muted, modifier = Modifier.padding(bottom = 6.dp))
            }
            if (vehicle != null) Label("Add", Modifier.padding(top = 14.dp, bottom = 6.dp))
            if (vehicle != null) Row(Modifier.fillMaxWidth().border(1.dp, p.rule, Square)) {
                EntryKind.entries.forEachIndexed { i, k ->
                    if (i > 0) Box(Modifier.width(1.dp).heightIn(min = Tokens.MinTouch).background(p.rule))
                    Text(
                        k.label, style = MaterialTheme.typography.labelLarge, color = p.ink, textAlign = TextAlign.Center, maxLines = 1,
                        modifier = Modifier.weight(1f).heightIn(min = Tokens.MinTouch).clickable(role = Role.Button) { onAdd(k) }.wrapContentHeight(),
                    )
                }
            }
            active?.let { t ->
                Text(
                    if (t.disconnectedAt != null) "Car off · trip saves in 4 minutes unless it reconnects" else "Recording a trip",
                    style = MaterialTheme.typography.bodyMedium, color = p.signal, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        Rule()
        if (entries.isEmpty()) {
            Text(
                if (vehicle == null) "Sign in on the web and add a vehicle; it appears here after the next sync." else "No entries yet. Bind the car under Cars and the next drive is logged by itself.",
                style = MaterialTheme.typography.bodyLarge, color = p.muted, modifier = Modifier.padding(Tokens.Gutter),
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(entries, key = { it.clientId }) { e ->
                EntryRow(e, cats[e.categoryId], vehicle) { onOpen(e.clientId) }
                Rule(Modifier.padding(start = Tokens.Gutter))
            }
        }
    }
}

@Composable
private fun EntryRow(e: Entry, cat: Category?, vehicle: Vehicle?, onClick: () -> Unit) {
    val p = LocalPalette.current
    val units = vehicle?.units
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(horizontal = Tokens.Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Swatch(categoryColor(cat?.kind, cat?.isBusiness == true))
                Text(e.description ?: cat?.name ?: "Uncategorised", style = MaterialTheme.typography.titleMedium, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (e.distanceSource != null) SourceTag(e.distanceSource, e.readingEstimated)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(e.occurredOn, style = Type.readingSmall(), color = p.muted)
                if (e.description != null && cat != null) Text(cat.name, style = MaterialTheme.typography.bodyMedium, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                e.cost?.let { Text("$$it", style = Type.readingSmall(), color = p.muted) }
            }
            syncState(e)?.let { (text, bad) -> Text(text, style = MaterialTheme.typography.bodyMedium, color = if (bad) p.error else p.signal, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Column(horizontalAlignment = Alignment.End) {
            if (units != null && e.distanceTicks != null && e.distanceTicks > 0) {
                Text((if (e.readingEstimated) "~" else "") + Units.formatDistance(e.distanceTicks, units), style = Type.reading(), color = p.ink)
            }
            if (units != null && e.readingTicks != null) {
                Text((if (e.readingEstimated) "~" else "") + Units.formatReading(e.readingTicks, units), style = Type.readingSmall(), color = p.muted)
            }
        }
    }
}

private fun syncState(e: Entry): Pair<String, Boolean>? = when {
    e.syncError != null -> "Not synced: ${e.syncError.take(60)}" to true
    e.editedOnWeb -> "Edited on the web" to false
    e.dirty -> "Waiting to sync" to false
    else -> null
}
