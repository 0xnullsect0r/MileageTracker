package dev.nullsect0r.logbook

import android.app.Application
import androidx.compose.runtime.staticCompositionLocalOf
import dev.nullsect0r.logbook.core.sync.LogbookApi
import dev.nullsect0r.logbook.data.LogbookDb
import dev.nullsect0r.logbook.data.Repository
import dev.nullsect0r.logbook.data.Settings
import dev.nullsect0r.logbook.data.TokenStore
import dev.nullsect0r.logbook.sync.SyncWorker
import dev.nullsect0r.logbook.trip.Notifications
import dev.nullsect0r.logbook.trip.TripRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers

/** The graph for composables: MainActivity provides the app's, screenshot tests an in-memory one. */
val LocalGraph = staticCompositionLocalOf<Graph> { error("No graph") }

class App : Application() {
    lateinit var graph: Graph; private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        Notifications.ensureChannels(this)
        SyncWorker.schedulePeriodic(this)
    }
}

/** Hand-made dependency graph: one of each, created with the process. */
class Graph(app: Application, val db: LogbookDb = LogbookDb.open(app)) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(app, scope)
    val tokens = TokenStore(app)
    val api = LogbookApi(baseUrl = { settings.now().serverUrl }, token = { tokens.get() }, userAgent = "Logbook-Android/${BuildConfig.VERSION_NAME}")
    val repo = Repository(db, settings, tokens, api) { SyncWorker.kick(app) }
    val trips = TripRecorder(app, db, repo)
}
