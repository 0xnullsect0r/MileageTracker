package dev.nullsect0r.logbook.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.core.sync.ApiException
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.Tokens
import kotlinx.coroutines.launch

/** Sign in once with the web account; the phone keeps a per-device token (PLAN §3). */
@Composable
fun LoginScreen(onDone: () -> Unit) {
    val g = (LocalContext.current.applicationContext as App).graph
    val p = LocalPalette.current
    val prefs by g.settings.flow.collectAsState()
    var server by remember(prefs.serverUrl) { mutableStateOf(prefs.serverUrl) }
    var email by remember { mutableStateOf(prefs.email.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showServer by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Gutter, vertical = 40.dp).widthIn(max = 480.dp),
        verticalArrangement = Arrangement.spacedBy(Tokens.RowGap),
    ) {
        Label("Logbook")
        Text("Sign in with your web account.", style = MaterialTheme.typography.headlineMedium, color = p.ink)
        Text("Trips you drive are saved on this phone first and sync to ${server.removePrefix("https://")} when there's signal.",
            style = MaterialTheme.typography.bodyMedium, color = p.muted)
        Spacer(Modifier.height(8.dp))
        Field("Email", email, { email = it }, keyboard = KeyboardType.Email)
        Field("Password", password, { password = it }, keyboard = KeyboardType.Password, password = true)
        if (showServer) Field("Server", server, { server = it }, keyboard = KeyboardType.Uri, supporting = "Your Logbook web address")
        error?.let { Text(it, color = p.error, style = MaterialTheme.typography.bodyMedium) }
        PrimaryButton(if (busy) "Signing in…" else "Sign in", enabled = !busy && email.isNotBlank() && password.isNotEmpty(), modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true; error = null
            scope.launch {
                try {
                    g.repo.login(server, email, password, "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                    onDone()
                } catch (e: ApiException) {
                    error = when (e.code) {
                        401 -> "That email and password don't match."
                        403 -> "Set a new password on the web first, then sign in here."
                        429 -> "Too many tries. Wait a minute and try again."
                        else -> g.api.errorMessage(e)
                    }
                } catch (e: Exception) {
                    error = "Couldn't reach ${server.removePrefix("https://")}: ${e.message ?: e.javaClass.simpleName}"
                } finally { busy = false }
            }
        })
        if (!showServer) SecondaryButton("Use another server", onClick = { showServer = true }, modifier = Modifier.fillMaxWidth())
    }
}
