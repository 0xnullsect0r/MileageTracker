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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.car.CarLimits
import dev.nullsect0r.logbook.car.CarStore
import dev.nullsect0r.logbook.car.Preset
import dev.nullsect0r.logbook.car.PresetKind
import dev.nullsect0r.logbook.core.entry.Fuel
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Tokens

/** The most presets a car list shows without scrolling (CarLimits.LIST_FALLBACK); more never appear. */
const val MAX_PRESETS = CarLimits.LIST_FALLBACK

/** A row being edited: the label and an optional default amount. */
private class Draft(label: String, amount: String) {
    var label by mutableStateOf(label)
    var amount by mutableStateOf(amount)
}

/**
 * The Expense and Note buttons Android Auto shows (PLAN §7): one tap on the car saves the
 * label; an Expense with a default amount saves that amount too.
 */
@Composable
fun PresetsScreen(onDone: () -> Unit, store: CarStore = CarStore(LocalContext.current)) {
    val p = LocalPalette.current
    val drafts = remember { PresetKind.entries.associateWith { k -> mutableStateListOf(*store.presets(k).map { Draft(it.label, it.amount.orEmpty()) }.toTypedArray()) } }
    var error by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 20.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column {
            Label("Android Auto")
            Text("Car presets", style = MaterialTheme.typography.headlineMedium, color = p.ink)
            Text("One tap on the car saves these with the odometer and date. Up to $MAX_PRESETS of each, ${CarLimits.TITLE_MAX} letters a label.",
                style = MaterialTheme.typography.bodyMedium, color = p.muted)
        }
        for ((kind, list) in drafts) Section(if (kind == PresetKind.EXPENSE) "Expense" else "Note") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEachIndexed { i, d ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Field("Label", d.label, { d.label = it.take(CarLimits.TITLE_MAX) }, Modifier.weight(1f))
                        if (kind == PresetKind.EXPENSE) Field("Amount", d.amount, { d.amount = it }, Modifier.weight(0.55f), keyboard = KeyboardType.Decimal, mono = true)
                        SecondaryButton("Remove", onClick = { list.removeAt(i) })
                    }
                }
                if (list.isEmpty()) Text("None. The car shows “Add presets on the phone”.", style = MaterialTheme.typography.bodyMedium, color = p.muted)
                if (list.size < MAX_PRESETS) SecondaryButton("Add ${kind.title.lowercase()}", onClick = { list.add(Draft("", "")) })
            }
        }
        error?.let { Text(it, color = p.error, style = MaterialTheme.typography.bodyMedium) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Save", modifier = Modifier.weight(1f), onClick = {
                val bad = drafts.values.flatten().firstOrNull { it.amount.isNotBlank() && (Fuel.numeric(it.amount) ?: -1.0) < 0 }
                if (bad != null) { error = "“${bad.amount}” is not an amount."; return@PrimaryButton }
                for ((kind, list) in drafts) store.setPresets(kind, presetsOf(list.map { it.label to it.amount }))
                onDone()
            })
            SecondaryButton("Cancel", modifier = Modifier.weight(1f), onClick = onDone)
        }
    }
}

/** Blank labels are dropped; an amount is kept to the cent, as the car saves it. */
fun presetsOf(rows: List<Pair<String, String>>): List<Preset> = rows.mapNotNull { (label, amount) ->
    val l = label.trim().take(CarLimits.TITLE_MAX)
    if (l.isEmpty()) null else Preset(l, Fuel.numeric(amount)?.let { Fuel.toFixed(it, 2) })
}.take(MAX_PRESETS)
