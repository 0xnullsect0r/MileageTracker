package dev.nullsect0r.logbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.LocalGraph
import dev.nullsect0r.logbook.core.entry.Fuel
import dev.nullsect0r.logbook.core.trip.DistanceSource
import dev.nullsect0r.logbook.core.units.DistanceUnit
import dev.nullsect0r.logbook.core.units.MeterType
import dev.nullsect0r.logbook.core.units.ReadingParseError
import dev.nullsect0r.logbook.core.units.ReadingPrecision
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.core.units.VehicleUnits
import dev.nullsect0r.logbook.data.Category
import dev.nullsect0r.logbook.data.Entry
import dev.nullsect0r.logbook.data.Place
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.trip.Notifications
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Square
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID

/** The web app's four kinds of entry (categories.kind). Older data says GAS for fuel. */
enum class EntryKind(val label: String) {
    TRIP("Trip"), FUEL("Fuel"), SERVICE("Service"), NOTE("Note");

    fun matches(c: Category) = c.kind == name || (this == FUEL && c.kind == "GAS")

    companion object {
        fun of(c: Category?, e: Entry?): EntryKind = when {
            e != null && (e.startedAt != null || e.distanceSource != null) -> TRIP
            c == null -> NOTE
            else -> entries.firstOrNull { it.matches(c) } ?: NOTE
        }
    }
}

/**
 * Add or edit an entry: trip, fuel, service or note, as on the web's quick entry form. A recorded
 * trip opens with its detail (times, distance and where it came from, places and addresses). The
 * "Trip saved." notification opens here. [clientId] null adds a new [newKind] for the active car.
 */
@Composable
fun EntryScreen(
    clientId: String?, newKind: EntryKind = EntryKind.TRIP, onDone: () -> Unit, onSavePlace: (PlaceTarget) -> Unit = {}, today: LocalDate = LocalDate.now(),
) {
    val ctx = LocalContext.current
    val g = LocalGraph.current
    val p = LocalPalette.current
    val prefs by g.settings.flow.collectAsState()
    val entry by remember(clientId) { clientId?.let { g.db.entries().watch(it) } ?: flowOf(null) }.collectAsState(null)
    val vehicles by g.db.refs().vehicles().collectAsState(emptyList())
    val categories by g.db.refs().categories().collectAsState(emptyList())
    val places by g.db.places().live().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    val e = entry
    if (clientId != null) LaunchedEffect(clientId) { Notifications.cancelTrip(ctx, clientId) }
    if ((clientId != null && e == null) || vehicles.isEmpty()) {
        Text(if (vehicles.isEmpty() && clientId == null) "Add a vehicle on the web first." else "Loading…", color = p.muted, modifier = Modifier.padding(Tokens.Gutter))
        return
    }
    val vehicle = vehicles.firstOrNull { it.id == (e?.vehicleId ?: prefs.activeVehicleId) } ?: vehicles.first()
    EntryForm(
        entry = e, vehicle = vehicle, categories = categories, places = places, newKind = newKind,
        onSave = { saved, correction ->
            scope.launch {
                if (correction != null) g.repo.saveReadingCorrection(saved, correction) else g.repo.save(saved, handEdited = true)
                onDone()
            }
        },
        onDelete = { id -> scope.launch { g.repo.delete(id); onDone() } },
        onSavePlace = onSavePlace, today = today,
    )
}

/**
 * The form itself, given its data. [onSave] gets the entry and, when an estimated reading was
 * changed, the true reading to spread back over the estimated trips (PLAN §2 MANUAL).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryForm(
    entry: Entry?, vehicle: Vehicle, categories: List<Category>, places: List<Place>, newKind: EntryKind,
    onSave: (Entry, Long?) -> Unit, onDelete: (String) -> Unit, onSavePlace: (PlaceTarget) -> Unit,
    today: LocalDate = LocalDate.now(),
) {
    val p = LocalPalette.current
    val units = vehicle.units
    val key = entry?.clientId ?: "new-${newKind.name}"
    val mine = categories.filter { it.vehicleId == null || it.vehicleId == vehicle.id }
    var kind by remember(key) { mutableStateOf(if (entry != null) EntryKind.of(mine.firstOrNull { it.id == entry.categoryId }, entry) else newKind) }
    val ofKind = mine.filter { kind.matches(it) }
    var picked by remember(key) { mutableStateOf(entry?.categoryId) }
    val categoryId = picked?.takeIf { id -> ofKind.any { it.id == id } } ?: ofKind.firstOrNull()?.id
    var date by remember(key) { mutableStateOf(entry?.occurredOn ?: today.toString()) }
    val initialReading = remember(key) { entry?.readingTicks?.let { Units.formatReading(it, units, grouped = false) }.orEmpty() }
    var reading by remember(key) { mutableStateOf(initialReading) }
    var description by remember(key, entry?.description) { mutableStateOf(entry?.description.orEmpty()) }
    var notes by remember(key, entry?.notes) { mutableStateOf(entry?.notes.orEmpty()) }
    var vendor by remember(key) { mutableStateOf(entry?.vendor.orEmpty()) }
    var fuel by remember(key) { mutableStateOf(Fuel.Form.of(entry?.fuelQty, entry?.pricePerUnit, entry?.cost)) }
    var cost by remember(key) { mutableStateOf(entry?.cost.orEmpty()) }
    var partial by remember(key) { mutableStateOf(entry?.isPartialFill ?: false) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    val recorded = entry != null && (entry.startedAt != null || entry.distanceSource != null)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 20.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (recorded) TripDetail(entry!!, vehicle, places, onSavePlace)
        else Column {
            Label("${if (entry == null) "New" else "Edit"} ${kind.label.lowercase()} · ${vehicle.name}")
            Text(if (entry == null) "Add ${kind.label.lowercase()}" else kind.label, style = MaterialTheme.typography.headlineMedium, color = p.ink)
        }
        entry?.let { e ->
            if (e.editedOnWeb) Text("Edited on the web. This is the web copy.", style = MaterialTheme.typography.bodyMedium, color = p.muted)
            e.syncError?.let { Text("Not synced: $it", style = MaterialTheme.typography.bodyMedium, color = p.error) }
        }

        if (entry == null) KindPicker(kind) { kind = it }

        Section(if (kind == EntryKind.TRIP) "Purpose" else "Category") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ofKind.forEach { c -> ChoiceRow(c.name, c.id == categoryId, { picked = c.id }, categoryColor(c.kind, c.isBusiness)) }
                if (ofKind.isEmpty()) Text("No ${kind.label.lowercase()} categories for this car yet. They arrive with the next sync.", color = p.muted)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Field("Date", date, { date = it }, Modifier.weight(1f), mono = true)
            SecondaryButton("Pick", onClick = { picking = true })
        }

        Field(
            "${if (units.meterType == MeterType.HOURS) "Hours" else "Odometer"} (${Units.unitLabel(units)})", reading, { reading = it },
            keyboard = if (units.readingPrecision == ReadingPrecision.HOURS_MINUTES) KeyboardType.Text else KeyboardType.Decimal, mono = true,
            supporting = if (entry?.readingEstimated == true) "Estimated from GPS. Type the odometer to correct it; earlier estimated trips follow."
            else precisionHint(units),
        )

        when (kind) {
            EntryKind.FUEL -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field("Price / ${if (units.distanceUnit == DistanceUnit.KM) "L" else "gal"}", fuel.price, { fuel = fuel.edit(Fuel.Field.PRICE, it) }, Modifier.weight(1f),
                        keyboard = KeyboardType.Decimal, mono = true, supporting = if (fuel.filled == Fuel.Field.PRICE) "Cost ÷ quantity" else null)
                    Field("Quantity", fuel.qty, { fuel = fuel.edit(Fuel.Field.QTY, it) }, Modifier.weight(1f),
                        keyboard = KeyboardType.Decimal, mono = true, supporting = if (fuel.filled == Fuel.Field.QTY) "Cost ÷ price" else null)
                }
                val differs = fuel.costDiffers()
                Field("Cost", fuel.cost, { fuel = fuel.edit(Fuel.Field.COST, it) }, keyboard = KeyboardType.Decimal, mono = true,
                    supporting = when {
                        fuel.filled == Fuel.Field.COST -> "Price × quantity. Type over it to use the receipt total."
                        differs != null -> "Price × quantity is $$differs."
                        fuel.filled == null -> "Any two of price, quantity and cost fill the third."
                        else -> null
                    })
                Row(Modifier.fillMaxWidth().heightIn(min = Tokens.MinTouch), verticalAlignment = Alignment.CenterVertically) {
                    Text("Partial fill", style = MaterialTheme.typography.bodyLarge, color = p.ink, modifier = Modifier.weight(1f))
                    Switch(partial, { partial = it }, colors = SwitchDefaults.colors(checkedTrackColor = p.signal, checkedThumbColor = p.onSignal))
                }
                Field("Station", vendor, { vendor = it })
            }
            EntryKind.SERVICE -> {
                Field("Work done", description, { description = it })
                Field("Shop", vendor, { vendor = it })
                Field("Cost", cost, { cost = it }, keyboard = KeyboardType.Decimal, mono = true)
            }
            EntryKind.NOTE -> {
                Field("Note", description, { description = it })
                Field("Amount", cost, { cost = it }, keyboard = KeyboardType.Decimal, mono = true, supporting = "Optional: parking, a toll")
            }
            EntryKind.TRIP -> Field("Destination", description, { description = it })
        }
        Field(if (kind == EntryKind.NOTE) "Details" else "Notes", notes, { notes = it })
        error?.let { Text(it, color = p.error, style = MaterialTheme.typography.bodyMedium) }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton("Save", modifier = Modifier.weight(1f), onClick = {
                error = null
                if (runCatching { LocalDate.parse(date) }.isFailure) { error = "Pick a date as yyyy-mm-dd."; return@PrimaryButton }
                if (categoryId == null) { error = "Choose a category."; return@PrimaryButton }
                // An untouched box keeps the exact stored reading (the box shows it rounded to the vehicle's precision).
                val touched = reading.trim() != initialReading
                val ticks = when {
                    !touched -> entry?.readingTicks
                    reading.isBlank() -> null
                    else -> try { Units.parseReading(reading, units) } catch (x: ReadingParseError) { error = x.message; return@PrimaryButton }
                }
                val amounts = if (kind == EntryKind.FUEL) fuel.amounts() else Fuel.Amounts(null, null, Fuel.numeric(cost)?.let(Fuel::plain))
                val base = (entry ?: Entry(clientId = UUID.randomUUID().toString(), vehicleId = vehicle.id, categoryId = null, occurredOn = date, source = "android")).copy(
                    categoryId = categoryId, occurredOn = date, description = description.ifBlank { null }, notes = notes.ifBlank { null },
                    vendor = vendor.ifBlank { null }.takeIf { kind == EntryKind.FUEL || kind == EntryKind.SERVICE },
                    fuelQty = amounts.qty, pricePerUnit = amounts.price, cost = amounts.cost,
                    isPartialFill = kind == EntryKind.FUEL && partial,
                )
                val correction = ticks.takeIf { touched && entry?.readingEstimated == true }
                onSave(if (correction != null) base else base.copy(readingTicks = ticks, readingEstimated = if (touched) false else base.readingEstimated), correction)
            })
            if (entry != null) SecondaryButton("Delete", modifier = Modifier.weight(1f), onClick = { onDelete(entry.clientId) })
        }
    }

    if (picking) {
        val initial = runCatching { LocalDate.parse(date) }.getOrDefault(today).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() }
                    picking = false
                }) { Text("Use date", color = p.ink) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel", color = p.muted) } },
        ) { DatePicker(state) }
    }
}

private fun precisionHint(u: VehicleUnits): String = when (u.readingPrecision) {
    ReadingPrecision.WHOLE -> "Whole ${if (u.meterType == MeterType.HOURS) "hours" else Units.unitLabel(u)}"
    ReadingPrecision.TENTHS -> "To a tenth, as the odometer shows"
    ReadingPrecision.HOURS_MINUTES -> "Hours and minutes, as 210:25"
}

@Composable
private fun KindPicker(kind: EntryKind, onPick: (EntryKind) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().border(1.dp, p.rule, Square)) {
        EntryKind.entries.forEach { k ->
            val on = k == kind
            Column(
                Modifier.weight(1f).heightIn(min = Tokens.MinTouch).clickable(role = Role.Tab) { onPick(k) }
                    .then(if (on) Modifier.background(p.ink) else Modifier).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) { Text(k.label, style = MaterialTheme.typography.labelLarge, color = if (on) p.paper else p.muted) }
        }
    }
}

/** Where a trip's distance came from, in words (PLAN §2). */
fun sourceLabel(source: String?, estimated: Boolean): String = when (source) {
    DistanceSource.CAR.name -> "Car odometer"
    DistanceSource.GPS.name -> if (estimated) "GPS ~" else "GPS, corrected"
    DistanceSource.MANUAL.name -> "Manual"
    else -> "Typed in"
}

/** Trip detail: distance and its source, start and end times, from → to with addresses, readings. */
@Composable
private fun TripDetail(e: Entry, vehicle: Vehicle, places: List<Place>, onSavePlace: (PlaceTarget) -> Unit) {
    val p = LocalPalette.current
    val units = vehicle.units
    val z = ZoneId.systemDefault()
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.US)
    val start = e.startedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val end = e.endedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Label("Trip · ${vehicle.name} · ${e.occurredOn}")
            val d = e.distanceTicks ?: if (e.readingTicks != null && e.startReadingTicks != null) e.readingTicks - e.startReadingTicks else null
            Text(
                d?.let { (if (e.readingEstimated) "~" else "") + Units.formatDistance(it, units) } ?: "No distance",
                style = MaterialTheme.typography.displayLarge.copy(fontSize = MaterialTheme.typography.headlineMedium.fontSize * 1.6f), color = p.ink,
            )
            Text(sourceLabel(e.distanceSource, e.readingEstimated), style = MaterialTheme.typography.titleMedium,
                color = if (e.distanceSource == DistanceSource.GPS.name && e.readingEstimated) p.signal else p.ink)
        }
        if (start != null) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Fact("Started", start.atZone(z).format(time))
            end?.let { Fact("Ended", it.atZone(z).format(time)) }
            end?.let { Fact("Took", Duration.between(start, it).toMinutes().let { m -> if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" }) }
        }
        if (e.startReadingTicks != null || e.readingTicks != null) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            val tilde = if (e.readingEstimated) "~" else ""
            e.startReadingTicks?.let { Fact("Odometer at start", Units.formatReading(it, units)) }
            e.readingTicks?.let { Fact("At end", tilde + Units.formatReading(it, units)) }
        }
        if (e.startLat != null || e.endLat != null || e.startAddress != null || e.endAddress != null) {
            Column {
                Rule()
                for (atEnd in listOf(false, true)) {
                    val lat = if (atEnd) e.endLat else e.startLat
                    val lng = if (atEnd) e.endLng else e.startLng
                    val placeId = if (atEnd) e.endPlaceId else e.startPlaceId
                    val address = if (atEnd) e.endAddress else e.startAddress
                    val named = places.firstOrNull { it.id == placeId }
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Label(if (atEnd) "To" else "From")
                            Text(named?.name ?: address ?: lat?.let { String.format(Locale.US, "%.5f, %.5f", it, lng) } ?: "Not recorded",
                                style = if (named != null || address != null) MaterialTheme.typography.bodyLarge else Type.readingSmall(), color = p.ink)
                            if (named != null && address != null) Text(address, style = MaterialTheme.typography.bodyMedium, color = p.muted)
                        }
                        if (named == null && lat != null && lng != null) SecondaryButton("Save as place",
                            onClick = { onSavePlace(PlaceTarget(null, lat, lng, address, e.clientId, atEnd)) })
                    }
                    Rule()
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) = Column {
    Label(label)
    Text(value, style = Type.reading(), color = LocalPalette.current.ink)
}
