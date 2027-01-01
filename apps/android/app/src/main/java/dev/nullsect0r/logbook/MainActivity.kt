package dev.nullsect0r.logbook

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import dev.nullsect0r.logbook.sync.SyncWorker
import dev.nullsect0r.logbook.trip.TripService
import dev.nullsect0r.logbook.ui.CarsScreen
import dev.nullsect0r.logbook.ui.EditScreen
import dev.nullsect0r.logbook.ui.LogScreen
import dev.nullsect0r.logbook.ui.LoginScreen
import dev.nullsect0r.logbook.ui.Rule
import dev.nullsect0r.logbook.ui.SettingsScreen
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.LogbookTheme
import dev.nullsect0r.logbook.ui.theme.Tokens

class MainActivity : ComponentActivity() {
    private var nav: NavHostController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val g = (application as App).graph
        handleAction(intent)
        setContent {
            val prefs by g.settings.flow.collectAsState()
            LogbookTheme(largeText = prefs.largeText) {
                val controller = rememberNavController().also { nav = it }
                val start = if (g.repo.signedIn()) "log" else "login"
                Box(Modifier.fillMaxSize().background(LocalPalette.current.paper)) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                        NavHost(controller, startDestination = start, modifier = Modifier.weight(1f)) {
                            composable("login") { LoginScreen(onDone = { controller.navigate("log") { popUpTo("login") { inclusive = true } } }) }
                            composable("log") { LogScreen(onOpen = { controller.navigate("entry/$it") }) }
                            composable(
                                "entry/{clientId}",
                                arguments = listOf(navArgument("clientId") { type = NavType.StringType }),
                                deepLinks = listOf(navDeepLink { uriPattern = "logbook://entry/{clientId}" }),
                            ) { back -> EditScreen(back.arguments?.getString("clientId").orEmpty(), onDone = { if (!controller.popBackStack()) controller.navigate("log") }) }
                            composable("cars") { CarsScreen() }
                            composable("settings") {
                                SettingsScreen(onSignedOut = { controller.navigate("login") { popUpTo(0) } })
                            }
                        }
                        val entry by controller.currentBackStackEntryAsState()
                        val route = entry?.destination?.route
                        if (route != null && route != "login" && !route.startsWith("entry")) Tabs(route) { controller.navigate(it) { launchSingleTop = true; popUpTo("log") } }
                    }
                }
            }
        }
        SyncWorker.kick(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAction(intent)
        if (intent.data != null) nav?.handleDeepLink(intent)
    }

    private fun handleAction(i: Intent?) {
        when (i?.action) {
            // "Tap to record trip": the app is in front now, so the location service is allowed.
            ACTION_RECORD_TRIP -> {
                val vehicle = i.getStringExtra(TripService.EXTRA_VEHICLE)
                if (vehicle != null) TripService.connected(this, vehicle, null) else TripService.resume(this)
            }
        }
    }

    companion object {
        const val ACTION_RECORD_TRIP = "dev.nullsect0r.logbook.RECORD_TRIP"
    }
}

@Composable
private fun Tabs(route: String, go: (String) -> Unit) {
    val p = LocalPalette.current
    Column {
        Rule()
        Row(Modifier.fillMaxWidth().background(p.paper), horizontalArrangement = Arrangement.SpaceEvenly) {
            for ((r, label) in listOf("log" to "Log", "cars" to "Cars", "settings" to "Settings")) {
                val on = route == r
                Column(
                    Modifier.weight(1f).heightIn(min = Tokens.MinTouch + 8.dp).clickable(role = Role.Tab) { go(r) }.padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) p.ink else p.muted)
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth(0.3f).heightIn(min = 2.dp).background(if (on) p.signal else p.paper))
                }
            }
        }
    }
}
