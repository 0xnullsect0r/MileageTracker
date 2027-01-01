package dev.nullsect0r.logbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.data.Category
import dev.nullsect0r.logbook.data.Entry
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/** The log for one vehicle: readings in mono, the distance source on every trip, sync state per row. */
@Composable
fun LogScreen(onOpen: (String) -> Unit) {
    val g = (LocalContext.current.applicationContext as App).graph
    val p = LocalPalette.current
    val prefs by g.settings.flow.collectAsState()
    val vehicles by g.db.refs().vehicles().collectAsState(emptyList())
    val categories by g.db.refs().categories().collectAsState(emptyList())
    val vehicle = vehicles.firstOrNull { it.id == prefs.activeVehicleId } ?: vehicles.firstOrNull()
    val flow = remember(vehicle?.id) { vehicle?.let { g.db.entries().log(it.id) } ?: emptyFlow() }
    val entries by flow.collectAsState(emptyList())
    val queued by g.db.entries().outboxCount().collectAsState(0)
    val active by g.trips.active.collectAsState()
    val scope = rememberCoroutineScope()
    val cats = remember(categories) { categories.associateBy { it.id } }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = Tokens.Gutter).padding(top = 20.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Label(if (queued > 0) "Log · $queued to sync" else "Log")
                    Text(vehicle?.name ?: "No vehicles yet", style = MaterialTheme.typography.headlineMedium, color = p.ink)
                }
                vehicle?.latestReadingTicks?.let {
                    Text(Units.formatReading(it, vehicle.units, withUnit = true), style = Type.reading(), color = p.muted)
                }
            }
            if (vehicles.size > 1) Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                vehicles.forEach { v ->
                    val on = v.id == vehicle?.id
                    Text(
                        v.name, style = MaterialTheme.typography.labelLarge, color = if (on) p.ink else p.muted,
                        modifier = Modifier.heightIn(min = Tokens.MinTouch).clickable { scope.launch { g.settings.setActiveVehicle(v.id) } }.padding(horizontal = 4.dp, vertical = 12.dp),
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
                Text(cat?.name ?: "Uncategorised", style = MaterialTheme.typography.titleMedium, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.distanceSource != null) SourceTag(e.distanceSource, e.readingEstimated)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(e.occurredOn, style = Type.readingSmall(), color = p.muted)
                syncState(e)?.let { (text, bad) -> Text(text, style = MaterialTheme.typography.bodyMedium, color = if (bad) p.error else p.muted) }
            }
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
