package dev.nullsect0r.logbook.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.nullsect0r.logbook.LocalGraph
import dev.nullsect0r.logbook.BuildConfig
import dev.nullsect0r.logbook.Updates
import dev.nullsect0r.logbook.health.Health
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Tokens
import dev.nullsect0r.logbook.ui.theme.Type
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onSignedOut: () -> Unit, onPlaces: () -> Unit = {}, onPresets: () -> Unit = {}) {
    val ctx = LocalContext.current
    val g = LocalGraph.current
    val p = LocalPalette.current
    val prefs by g.settings.flow.collectAsState()
    val bindings by g.db.refs().bindings().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var server by remember(prefs.serverUrl) { mutableStateOf(prefs.serverUrl) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val checks = remember(bindings, refresh, prefs.placesMissing) { Health.checks(ctx, bindings, prefs.placesMissing) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    var disclose by remember { mutableStateOf(false) }
    if (disclose) BackgroundLocationDisclosure(
        onContinue = { disclose = false; permission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
        onNotNow = { disclose = false },
    )

    fun fix(c: Health.Check) {
        when (c.fix) {
            Health.Fix.REQUEST_FINE -> permission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            // Play's rule: background location is asked for separately, after fine, behind a full-screen disclosure.
            Health.Fix.REQUEST_BACKGROUND -> disclose = true
            Health.Fix.REQUEST_NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            Health.Fix.REQUEST_BLUETOOTH -> if (Build.VERSION.SDK_INT >= 31) permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            Health.Fix.OPEN_INTENT -> c.intent?.let { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            Health.Fix.BIND_CAR, Health.Fix.NONE -> Unit
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column {
            Label("Settings")
            val ready = Health.ready(checks)
            Text(if (ready) "Auto trips: ready" else "Auto trips: needs attention", style = MaterialTheme.typography.headlineMedium, color = if (ready) p.ink else p.signal)
        }

        Section("Health check") {
            Column {
                checks.forEach { c ->
                    Rule()
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(if (c.ok) "OK" else if (c.info) "INFO" else "FIX", style = MaterialTheme.typography.labelSmall, color = if (c.ok) p.personal else if (c.info) p.muted else p.signal, modifier = Modifier.width(40.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.label, style = MaterialTheme.typography.titleMedium, color = p.ink)
                            Text(c.detail, style = MaterialTheme.typography.bodyMedium, color = p.muted)
                        }
                        if (!c.ok && c.fix != Health.Fix.NONE && c.fix != Health.Fix.BIND_CAR) SecondaryButton("Fix", onClick = { fix(c) })
                    }
                }
                Rule()
            }
        }

        Section("Account") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(prefs.email ?: "Not signed in", style = MaterialTheme.typography.bodyLarge, color = p.ink)
                Field("Server", server, { server = it }, keyboard = KeyboardType.Uri, supporting = "Default ${BuildConfig.DEFAULT_SERVER.removePrefix("https://")}")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Save server", onClick = { scope.launch { g.settings.setServer(server) } })
                    SecondaryButton("Sign out", onClick = { scope.launch { g.repo.signOut(revoke = true); onSignedOut() } })
                }
            }
        }

        Section("Places") {
            val count by g.db.places().live().collectAsState(emptyList())
            Row(
                Modifier.fillMaxWidth().heightIn(min = Tokens.MinTouch).clickable(role = Role.Button, onClick = onPlaces),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Saved places", style = MaterialTheme.typography.bodyLarge, color = p.ink)
                    Text(
                        if (count.isEmpty()) "Name Home, School or work, and trips fill themselves in." else count.joinToString(", ") { it.name },
                        style = MaterialTheme.typography.bodyMedium, color = p.muted, maxLines = 1,
                    )
                }
                Text("${count.size}", style = Type.readingSmall(), color = p.ink)
            }
        }

        Section("Android Auto") {
            Row(
                Modifier.fillMaxWidth().heightIn(min = Tokens.MinTouch).clickable(role = Role.Button, onClick = onPresets),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Car presets", style = MaterialTheme.typography.bodyLarge, color = p.ink)
                    Text("The Expense and Note buttons on the car, with default amounts", style = MaterialTheme.typography.bodyMedium, color = p.muted)
                }
                Text("Edit", style = MaterialTheme.typography.labelLarge, color = p.signal)
            }
        }

        Section("Display") {
            Row(Modifier.fillMaxWidth().heightIn(min = Tokens.MinTouch), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Large text", style = MaterialTheme.typography.bodyLarge, color = p.ink)
                    Text("Follows Text size on your web account page, checked on every sync.", style = MaterialTheme.typography.bodyMedium, color = p.muted)
                }
                Text(if (prefs.largeText) "ON" else "OFF", style = MaterialTheme.typography.labelSmall, color = if (prefs.largeText) p.signal else p.muted)
            }
        }

        Section("Updates") { Updates.Row() }

        Text("Logbook ${BuildConfig.VERSION_NAME} · ${BuildConfig.STORE} · installer ${Health.installer(ctx) ?: "none"}", style = Type.readingSmall(), color = p.muted)
    }
}
