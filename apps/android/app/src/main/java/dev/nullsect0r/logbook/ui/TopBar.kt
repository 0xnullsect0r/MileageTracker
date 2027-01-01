package dev.nullsect0r.logbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.LocalGraph
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Square
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type
import kotlinx.coroutines.launch

/** The web's top bar: "Logbook" and the vehicle switcher, a bordered dropdown on the right. */
@Composable
fun TopBar() {
    val g = LocalGraph.current
    val prefs by g.settings.flow.collectAsState()
    val vehicles by g.db.refs().vehicles().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    val active = vehicles.firstOrNull { it.id == prefs.activeVehicleId } ?: vehicles.firstOrNull()
    TopBarContent(vehicles, active) { v -> scope.launch { g.settings.setActiveVehicle(v.id) } }
}

@Composable
fun TopBarContent(vehicles: List<Vehicle>, active: Vehicle?, onPick: (Vehicle) -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Column(Modifier.background(p.paper)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Tokens.Gutter - 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Logbook", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = p.ink, modifier = Modifier.padding(start = 4.dp).weight(1f))
            Box {
                Row(
                    Modifier.heightIn(min = Tokens.MinTouch).widthIn(max = 240.dp).border(1.dp, if (open) p.ink else p.rule, Square)
                        .clickable(enabled = vehicles.size > 1, role = Role.DropdownList) { open = true }
                        .semantics { contentDescription = "Switch vehicle, ${active?.name ?: "none"}" }
                        .padding(start = 12.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(active?.name ?: "No vehicles", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = if (active != null) p.ink else p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (vehicles.size > 1) Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = p.muted, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(open, { open = false }, modifier = Modifier.background(p.raised).border(1.dp, p.ink, Square).widthIn(min = 240.dp)) {
                    Label("Switch vehicle", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                    vehicles.forEach { v ->
                        val on = v.id == active?.id
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(v.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal), color = p.ink, modifier = Modifier.weight(1f))
                                    v.latestReadingTicks?.let { Text(Units.formatReading(it, v.units, withUnit = true), style = Type.readingSmall(), color = p.muted) }
                                }
                            },
                            onClick = { open = false; onPick(v) },
                            modifier = Modifier.heightIn(min = Tokens.MinTouch),
                        )
                    }
                }
            }
        }
        Rule()
    }
}
