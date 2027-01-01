package dev.nullsect0r.logbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Tokens

/**
 * Google Play's prominent disclosure for ACCESS_BACKGROUND_LOCATION: a full screen, shown
 * before the system prompt, saying what is collected, why, and that it runs while the app is
 * closed. "Continue" is the only path to the permission request (SettingsScreen).
 */
@Composable
fun BackgroundLocationDisclosure(onContinue: () -> Unit, onNotNow: () -> Unit) {
    Dialog(onDismissRequest = onNotNow, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackgroundLocationScreen(onContinue, onNotNow)
    }
}

@Composable
fun BackgroundLocationScreen(onContinue: () -> Unit, onNotNow: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.paper).safeDrawingPadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 28.dp).widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("Background location")
                Text("Logbook uses your location in the background", style = MaterialTheme.typography.headlineMedium, color = p.ink)
            }
            Text(
                "When your car's Bluetooth connects, Logbook records the trip with GPS, even when the app is closed or not in use " +
                    "and the screen is off. It stops when the car disconnects.",
                style = MaterialTheme.typography.bodyLarge, color = p.ink,
            )
            Rule()
            Point("What is collected", "Your phone's location (latitude, longitude, accuracy, speed) every few seconds while a trip is recording. Nothing is recorded when no bound car is connected.")
            Point("What it is used for", "Working out the trip's distance, start and end time, and whether it began or ended at one of your saved places.")
            Point("What leaves the phone", "Only the finished trip: distance, times, and the start and end points, sent to the Logbook server you sign in to. The full GPS track never leaves the phone and is deleted after 30 days.")
            Point("What is not done", "No ads, no analytics, no selling or sharing with anyone else.")
            Rule()
            Text(
                "On the next screen, choose “Allow all the time”. You can turn it off in Android settings whenever you like; trips then need to be added by hand.",
                style = MaterialTheme.typography.bodyMedium, color = p.muted,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SecondaryButton("Not now", onClick = onNotNow, modifier = Modifier.weight(1f))
            PrimaryButton("Continue", onClick = onContinue, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun Point(title: String, body: String) = Column {
    Text(title, style = MaterialTheme.typography.titleMedium, color = LocalPalette.current.ink)
    Spacer(Modifier.height(4.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
}
