package dev.nullsect0r.logbook

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.ui.PrimaryButton
import dev.nullsect0r.logbook.ui.SecondaryButton
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import kotlinx.coroutines.launch

/** GitHub flavour: the self-updater, filtered to android-v* releases. */
object Updates {
    /** Check GitHub when Settings opens; screenshot tests turn it off. */
    var checkOnOpen = true

    @Composable
    fun Row() {
        val ctx = LocalContext.current
        val p = LocalPalette.current
        val scope = rememberCoroutineScope()
        val state by Updater.state.collectAsState()
        LaunchedEffect(Unit) { if (checkOnOpen && !Updater.launchChecked) { Updater.launchChecked = true; Updater.check(ctx, quiet = true) } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val line = when (val s = state) {
                Updater.State.Idle -> "GitHub build ${BuildConfig.VERSION_NAME}"
                Updater.State.Checking -> "Checking…"
                Updater.State.UpToDate -> "Up to date"
                is Updater.State.Available -> "Logbook ${s.release.version} is available"
                is Updater.State.Downloading -> "Downloading ${(s.fraction * 100).toInt()}%"
                is Updater.State.Installing -> "Installing…"
                is Updater.State.Failed -> s.message
            }
            Text(line, style = MaterialTheme.typography.bodyLarge, color = p.ink)
            when (val s = state) {
                is Updater.State.Available ->
                    if (Updater.canInstall(ctx)) PrimaryButton("Install ${s.release.version}", onClick = { scope.launch { Updater.install(ctx, s.release) } })
                    else SecondaryButton("Allow installs from Logbook", onClick = { Updater.openInstallPermission(ctx) })
                is Updater.State.Downloading, is Updater.State.Installing, Updater.State.Checking -> Unit
                else -> SecondaryButton("Check for updates", onClick = { scope.launch { Updater.check(ctx) } })
            }
        }
    }
}
