package dev.nullsect0r.logbook.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.core.places.PlaceMatcher
import dev.nullsect0r.logbook.data.Place
import dev.nullsect0r.logbook.location.Addresses
import dev.nullsect0r.logbook.location.OneShotFix
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.MapStyle
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/** Where the place editor should open: a new place at a point, or an existing one. */
data class PlaceTarget(val id: String?, val lat: Double?, val lng: Double?, val name: String? = null, val entry: String? = null, val end: Boolean = false)

private fun coords(lat: Double, lng: Double) = String.format(Locale.US, "%.5f, %.5f", lat, lng)

/** Settings → Places (PLAN §8b): the list, the default radius, and two ways to add one. */
@Composable
fun PlacesScreen(onOpen: (PlaceTarget) -> Unit) {
    val ctx = LocalContext.current
    val g = (ctx.applicationContext as App).graph
    val p = LocalPalette.current
    val prefs by g.settings.flow.collectAsState()
    val places by g.db.places().live().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var radius by remember(prefs.placeRadiusM) { mutableStateOf(prefs.placeRadiusM.toString()) }
    var status by remember { mutableStateOf<String?>(null) }
    var locating by remember { mutableStateOf(false) }

    fun saveHere() {
        locating = true; status = "Getting a GPS fix…"
        scope.launch {
            val f = OneShotFix.get(ctx)
            locating = false
            if (f == null) { status = "No fix yet. Try again near a window, or pick on the map."; return@launch }
            status = null
            onOpen(PlaceTarget(null, f.lat, f.lng, Addresses.reverse(ctx, f.lat, f.lng, 4_000)))
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) saveHere() else status = "Logbook needs location permission to save where you are."
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 20.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column {
            Label("Settings · Places")
            Text("Places", style = MaterialTheme.typography.headlineMedium, color = p.ink)
            Text(
                "A trip that starts or ends inside a place's circle fills in its description and notes, like \"From Home to School\".",
                style = MaterialTheme.typography.bodyMedium, color = p.muted,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Save current location", enabled = !locating, modifier = Modifier.fillMaxWidth(), onClick = {
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) saveHere()
                else permission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            })
            SecondaryButton("Pick on a map", modifier = Modifier.fillMaxWidth(), onClick = { onOpen(PlaceTarget(null, null, null)) })
            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = p.muted) }
        }

        Section("Saved") {
            Column {
                if (places.isEmpty()) Text("None yet.", style = MaterialTheme.typography.bodyLarge, color = p.muted)
                places.forEach { pl ->
                    Rule()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onOpen(PlaceTarget(pl.id, pl.lat, pl.lng)) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, style = MaterialTheme.typography.titleMedium, color = p.ink)
                            Text(coords(pl.lat, pl.lng), style = Type.readingSmall(), color = p.muted)
                        }
                        Text(pl.radiusM?.let { "$it m" } ?: "${prefs.placeRadiusM} m*", style = Type.readingSmall(), color = p.ink)
                    }
                }
                if (places.isNotEmpty()) Rule()
                if (places.any { it.radiusM == null }) Text("* the default radius", style = MaterialTheme.typography.bodySmall, color = p.muted, modifier = Modifier.padding(top = 6.dp))
            }
        }

        Section("Default radius") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(
                    "Metres", radius, { radius = it.filter(Char::isDigit).take(4) }, keyboard = KeyboardType.Number, mono = true,
                    supporting = "${PlaceMatcher.MIN_DEFAULT_RADIUS_M}–${PlaceMatcher.MAX_DEFAULT_RADIUS_M} m, for places without their own.",
                    modifier = Modifier.weight(1f),
                )
                SecondaryButton("Set", onClick = {
                    val m = radius.toIntOrNull()?.let(PlaceMatcher::clampDefault) ?: PlaceMatcher.DEFAULT_RADIUS_M
                    radius = m.toString()
                    scope.launch { g.repo.setPlaceRadius(m) }
                })
            }
        }
    }
}

/** Edit a place: name, pin and radius. Also the "new place" form for all three ways to save one. */
@Composable
fun PlaceEditScreen(target: PlaceTarget, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val g = (ctx.applicationContext as App).graph
    val p = LocalPalette.current
    val prefs by g.settings.flow.collectAsState()
    val scope = rememberCoroutineScope()
    var existing by remember { mutableStateOf<Place?>(null) }
    var loaded by remember { mutableStateOf(target.id == null) }
    var name by remember { mutableStateOf(target.name.orEmpty().take(60)) }
    var radius by remember { mutableStateOf("") }
    var centre by remember { mutableStateOf(target.lat?.let { la -> target.lng?.let { la to it } }) }
    var zoom by remember { mutableStateOf<Double?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(target) {
        if (target.id != null) {
            g.db.places().place(target.id)?.let { pl -> existing = pl; name = pl.name; radius = pl.radiusM?.toString().orEmpty(); centre = pl.lat to pl.lng }
            loaded = true
        } else if (centre == null) {
            // Pick on a map: start where the phone last was, else the places' middle, else the whole country.
            centre = lastKnown(ctx)
                ?: g.db.places().liveList().takeIf { it.isNotEmpty() }?.let { l -> l.map { it.lat }.average() to l.map { it.lng }.average() }
                ?: (39.5 to -98.35).also { zoom = 3.5 }
        }
    }
    val effectiveRadius = radius.toIntOrNull()?.coerceIn(PlaceMatcher.MIN_RADIUS_M, PlaceMatcher.MAX_RADIUS_M) ?: prefs.placeRadiusM

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 20.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column {
            Label(if (existing != null) "Place" else "New place")
            Text(name.ifBlank { "Unnamed" }, style = MaterialTheme.typography.headlineMedium, color = p.ink)
        }
        val c = centre
        if (c != null && loaded) {
            Column {
                PlaceMap(c.first, c.second, effectiveRadius, zoom, onMove = { la, ln -> centre = la to ln }, modifier = Modifier.fillMaxWidth().height(320.dp))
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(coords(c.first, c.second), style = Type.readingSmall(), color = p.ink)
                    Text("$effectiveRadius m", style = Type.readingSmall(), color = p.muted)
                }
                Text(MapStyle.ATTRIBUTION, style = MaterialTheme.typography.bodySmall, color = p.muted)
            }
        }
        Field("Name", name, { name = it.take(60) }, supporting = "Shown on trips: \"From Home to School\".")
        Field(
            "Radius (m)", radius, { radius = it.filter(Char::isDigit).take(4) }, keyboard = KeyboardType.Number, mono = true,
            supporting = "Blank uses the default, ${prefs.placeRadiusM} m. ${PlaceMatcher.MIN_RADIUS_M}–${PlaceMatcher.MAX_RADIUS_M} m.",
        )
        error?.let { Text(it, color = p.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton("Save", modifier = Modifier.weight(1f), enabled = c != null, onClick = {
                val n = name.trim()
                val r = radius.toIntOrNull()
                when {
                    n.isEmpty() -> { error = "Give it a name."; return@PrimaryButton }
                    radius.isNotEmpty() && (r == null || r !in PlaceMatcher.MIN_RADIUS_M..PlaceMatcher.MAX_RADIUS_M) -> {
                        error = "Radius must be ${PlaceMatcher.MIN_RADIUS_M}–${PlaceMatcher.MAX_RADIUS_M} m, or blank."; return@PrimaryButton
                    }
                }
                val at = c ?: return@PrimaryButton
                val place = (existing ?: Place(id = UUID.randomUUID().toString(), name = n, lat = at.first, lng = at.second))
                    .copy(name = n, lat = at.first, lng = at.second, radiusM = r)
                scope.launch { g.repo.savePlace(place, target.entry, target.end); onDone() }
            })
            if (existing != null) SecondaryButton("Delete", modifier = Modifier.weight(1f), onClick = { scope.launch { g.repo.deletePlace(existing!!.id); onDone() } })
            else SecondaryButton("Cancel", modifier = Modifier.weight(1f), onClick = onDone)
        }
    }
}

@SuppressLint("MissingPermission") // checked on the first line
private fun lastKnown(ctx: android.content.Context): Pair<Double, Double>? {
    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
    val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
    return runCatching {
        lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
    }.getOrNull()?.let { it.latitude to it.longitude }
}
