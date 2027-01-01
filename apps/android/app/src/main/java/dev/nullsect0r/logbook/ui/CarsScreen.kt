package dev.nullsect0r.logbook.ui

import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.cars.Cdm
import dev.nullsect0r.logbook.core.units.MeterType
import dev.nullsect0r.logbook.data.CarBinding
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type
import kotlinx.coroutines.launch

/** Bind a vehicle to the car's Bluetooth (CompanionDeviceManager), auto trips, default purpose, calibration. */
@Composable
fun CarsScreen() {
    val ctx = LocalContext.current
    val g = (ctx.applicationContext as App).graph
    val p = LocalPalette.current
    val vehicles by g.db.refs().vehicles().collectAsState(emptyList())
    val bindings by g.db.refs().bindings().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun saveBinding(vehicleId: String, picked: Cdm.Picked) = scope.launch {
        val old = g.db.refs().binding(vehicleId)
        val personal = g.repo.tripCategory(vehicleId, business = false)?.id
        val b = (old ?: CarBinding(vehicleId, picked.address, picked.name, picked.associationId, personal))
            .copy(btAddress = picked.address, btName = picked.name ?: old?.btName, cdmAssociationId = picked.associationId)
        g.db.refs().upsertBinding(b)
        Cdm.observe(ctx, b)
        pending = null
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val v = pending ?: return@rememberLauncherForActivityResult
        if (r.resultCode != Activity.RESULT_OK) { pending = null; return@rememberLauncherForActivityResult }
        Cdm.parseResult(r.data)?.let { saveBinding(v, it) } // Android 13+ reports through onCreated instead
    }
    val btPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun bind(v: Vehicle) {
        error = null
        pending = v.id
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) btPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        Cdm.associate(ctx,
            launch = { sender -> picker.launch(IntentSenderRequest.Builder(sender).build()) },
            onCreated = { saveBinding(v.id, it) },
            onError = { error = it; pending = null },
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column {
            Label("Cars")
            Text("Trips start when the car connects.", style = MaterialTheme.typography.headlineMedium, color = p.ink)
            Text("Pick the car's Bluetooth entry once. Logbook starts recording when it connects and saves the trip 4 minutes after it disconnects.",
                style = MaterialTheme.typography.bodyMedium, color = p.muted)
        }
        error?.let { Text(it, color = p.error) }
        val distance = vehicles.filter { it.units.meterType == MeterType.DISTANCE }
        if (distance.isEmpty()) Text("No vehicles with an odometer yet. Add one on the web.", color = p.muted)
        for (v in distance) {
            val b = bindings.firstOrNull { it.vehicleId == v.id }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Rule()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(v.name, style = MaterialTheme.typography.titleLarge, color = p.ink)
                        Text(b?.let { "Bound to ${it.btName ?: it.btAddress}" } ?: "Not bound", style = MaterialTheme.typography.bodyMedium, color = p.muted)
                    }
                    if (b == null) PrimaryButton("Bind this car", onClick = { bind(v) })
                    else SecondaryButton("Unbind", onClick = { scope.launch { Cdm.unbind(ctx, b); g.db.refs().deleteBinding(v.id) } })
                }
                if (b != null) BindingDetails(b)
            }
        }
    }
}

@Composable
private fun BindingDetails(b: CarBinding) {
    val ctx = LocalContext.current
    val g = (ctx.applicationContext as App).graph
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val categories by g.db.refs().categories().collectAsState(emptyList())
    Row(Modifier.fillMaxWidth().heightIn(min = Tokens.MinTouch), verticalAlignment = Alignment.CenterVertically) {
        Text("Automatic trips", style = MaterialTheme.typography.bodyLarge, color = p.ink, modifier = Modifier.weight(1f))
        Switch(
            checked = b.autoTrips,
            onCheckedChange = { on -> scope.launch { g.db.refs().upsertBinding(b.copy(autoTrips = on)); if (on) Cdm.observe(ctx, b) } },
            colors = SwitchDefaults.colors(checkedTrackColor = p.signal, checkedThumbColor = p.onSignal),
        )
    }
    Label("Default purpose")
    categories.filter { it.kind == "TRIP" && (it.vehicleId == null || it.vehicleId == b.vehicleId) }.forEach { c ->
        ChoiceRow(c.name, c.id == b.defaultCategoryId, { scope.launch { g.db.refs().upsertBinding(b.copy(defaultCategoryId = c.id)) } }, categoryColor(c.kind, c.isBusiness))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(top = 4.dp)) {
        Column {
            Label("GPS calibration")
            Text("×%.3f".format(b.calibrationFactor), style = Type.reading(), color = p.ink)
        }
        Column {
            Label("Car odometer")
            Text(when (b.lastCarInfoStatus) {
                null -> "Not tried yet"
                "SUCCESS" -> "Shared by the car"
                else -> "Car does not share odometer"
            }, style = MaterialTheme.typography.bodyMedium, color = p.muted)
        }
    }
}
