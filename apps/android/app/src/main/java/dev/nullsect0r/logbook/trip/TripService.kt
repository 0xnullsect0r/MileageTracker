package dev.nullsect0r.logbook.trip

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.Locations
import dev.nullsect0r.logbook.R
import dev.nullsect0r.logbook.core.gps.LocationSource
import dev.nullsect0r.logbook.core.trip.TripEvent
import dev.nullsect0r.logbook.core.trip.TripMachine
import dev.nullsect0r.logbook.core.trip.TripState
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.core.units.VehicleUnits
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Foreground service of type location|connectedDevice that records a trip (PLAN §6).
 *
 * Fallback chain when the car appears while the app is in the background:
 *  1. location|connectedDevice — allowed by the CDM exemption plus "Allow all the time";
 *  2. connectedDevice only — the trip's times are kept, and a high-priority "Tap to record trip"
 *     notification brings the app forward, which then upgrades to location;
 *  3. neither — only the notification; the trip starts when it is tapped.
 */
class TripService : LifecycleService() {
    private val g get() = (application as App).graph
    private var loc: LocationSource? = null
    private var withLocation = false
    private var foreground = false
    private var debounce: Job? = null
    private var ticker: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: ACTION_RESUME
        if (!goForeground()) {
            if (action == ACTION_CONNECTED) Notifications.tapToRecord(this, intent?.getStringExtra(EXTRA_CAR_NAME) ?: getString(R.string.app_name), intent?.getStringExtra(EXTRA_VEHICLE))
            stopSelf(); return START_NOT_STICKY
        }
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val state = when (action) {
                ACTION_CONNECTED -> intent?.getStringExtra(EXTRA_VEHICLE)?.let { g.trips.handle(TripEvent.Connected(it, now)) } ?: current()
                ACTION_DISCONNECTED -> g.trips.handle(TripEvent.Disconnected(now))
                ACTION_STOP -> g.trips.handle(TripEvent.Stop(now))
                else -> g.trips.handle(TripEvent.Tick(now)) // resume after a restart: may finish a stale ENDING
            }
            apply(state)
        }
        return START_STICKY
    }

    private suspend fun current(): TripState = g.trips.handle(TripEvent.Tick(System.currentTimeMillis()))

    private fun apply(state: TripState) {
        when (state) {
            is TripState.Idle -> { stopLocation(); stopAll() }
            is TripState.Recording -> {
                debounce?.cancel()
                if (withLocation) startLocation() else Notifications.tapToRecord(this, carName(), state.vehicleId)
                startTicker()
            }
            is TripState.Ending -> {
                stopLocation()
                update()
                debounce?.cancel()
                debounce = lifecycleScope.launch {
                    delay((state.disconnectedAt + TripMachine.DEBOUNCE_MS - System.currentTimeMillis()).coerceAtLeast(0) + 1000)
                    apply(g.trips.handle(TripEvent.Tick(System.currentTimeMillis())))
                }
            }
        }
    }

    private fun hasFine() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Steps 1 and 2 of the fallback chain. */
    private fun goForeground(): Boolean {
        val n = Notifications.recording(this, getString(R.string.trip_recording), getString(R.string.app_name))
        if (hasFine()) {
            try {
                ServiceCompat.startForeground(this, Notifications.ID_RECORDING, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                withLocation = true; foreground = true
                Notifications.cancelPrompt(this)
                return true
            } catch (e: RuntimeException) { // SecurityException or ForegroundServiceStartNotAllowedException
                Log.w(TAG, "location foreground refused; trying connectedDevice", e)
            }
        }
        return try {
            ServiceCompat.startForeground(this, Notifications.ID_RECORDING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            withLocation = false; foreground = true
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "connectedDevice foreground refused", e)
            false
        }
    }

    private fun startLocation() {
        if (loc != null || !hasFine()) return
        loc = Locations.create(this).also { src -> src.start { f -> lifecycleScope.launch { g.trips.onFix(f) } } }
    }

    private fun stopLocation() { loc?.stop(); loc = null }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = lifecycleScope.launch { while (isActive) { update(); delay(10_000) } }
    }

    private var carNameCache: String? = null
    private fun carName() = carNameCache ?: getString(R.string.app_name)

    private suspend fun unitsAndName(): Pair<VehicleUnits, String?> {
        val t = g.trips.active.value ?: return VehicleUnits() to null
        val v = g.db.refs().vehicle(t.vehicleId)
        carNameCache = v?.name
        return (v?.units ?: VehicleUnits()) to v?.name
    }

    private fun update() {
        lifecycleScope.launch {
            val t = g.trips.active.value ?: return@launch
            val (units, name) = unitsAndName()
            val title: String
            val text: String
            if (t.disconnectedAt != null) {
                title = getString(R.string.trip_recording); text = getString(R.string.trip_ending)
            } else {
                val d = Units.formatDistance(Units.metersToTicks(g.trips.liveMeters, units.distanceUnit), units)
                title = "${getString(R.string.trip_recording)} · $d"
                text = getString(R.string.trip_recording_text, name ?: "", DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t.startedAt)))
            }
            if (Notifications.canPost(this@TripService)) runCatching {
                getSystemService(android.app.NotificationManager::class.java).notify(Notifications.ID_RECORDING, Notifications.recording(this@TripService, title, text))
            }
        }
    }

    private fun stopAll() {
        ticker?.cancel(); debounce?.cancel()
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    override fun onDestroy() {
        stopLocation()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TripService"
        const val ACTION_CONNECTED = "dev.nullsect0r.logbook.CAR_CONNECTED"
        const val ACTION_DISCONNECTED = "dev.nullsect0r.logbook.CAR_DISCONNECTED"
        const val ACTION_STOP = "dev.nullsect0r.logbook.STOP_TRIP"
        const val ACTION_RESUME = "dev.nullsect0r.logbook.RESUME_TRIP"
        const val EXTRA_VEHICLE = "vehicleId"
        const val EXTRA_CAR_NAME = "carName"

        /** The bound car appeared. Returns false when Android refused to start the service at all. */
        fun connected(ctx: Context, vehicleId: String, carName: String?): Boolean = start(ctx,
            Intent(ctx, TripService::class.java).setAction(ACTION_CONNECTED).putExtra(EXTRA_VEHICLE, vehicleId).putExtra(EXTRA_CAR_NAME, carName))

        fun disconnected(ctx: Context) {
            // Usually the service is running (foreground), so this is allowed. If it isn't, record the
            // disconnect directly and let TripCheckWorker finish the trip after the debounce.
            if (!start(ctx, Intent(ctx, TripService::class.java).setAction(ACTION_DISCONNECTED))) {
                val g = (ctx.applicationContext as App).graph
                g.scope.launch { g.trips.handle(TripEvent.Disconnected(System.currentTimeMillis())) }
            }
        }

        /** From the app in front (e.g. "Tap to record trip"): upgrades to location. */
        fun resume(ctx: Context) = start(ctx, Intent(ctx, TripService::class.java).setAction(ACTION_RESUME))

        /** End the recording trip by hand (the car screen's "Stop trip", like the notification's "End trip"). */
        fun stopTrip(ctx: Context) = start(ctx, Intent(ctx, TripService::class.java).setAction(ACTION_STOP))

        fun stop(ctx: Context) { runCatching { ctx.stopService(Intent(ctx, TripService::class.java)) } }

        private fun start(ctx: Context, i: Intent): Boolean = try {
            ContextCompat.startForegroundService(ctx, i); true
        } catch (e: RuntimeException) {
            Log.w(TAG, "start refused", e); false
        }
    }
}
