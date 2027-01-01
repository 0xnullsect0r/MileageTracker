package dev.nullsect0r.logbook.car

import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.Mileage
import androidx.car.app.hardware.info.Speed
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.BuildConfig
import dev.nullsect0r.logbook.data.TripRunState
import dev.nullsect0r.logbook.trip.TripService
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Android Auto (PLAN §7). Debug builds accept any host; release only the known Android Auto hosts.
 * The exported service is guarded by the host validator, not a permission.
 */
class LogbookCarAppService : CarAppService() {
    @android.annotation.SuppressLint("PrivateResource") // the library's own host list, as its docs say to use it
    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(sessionInfo: SessionInfo): Session = LogbookSession()
}

/**
 * One car session. It starts CarInfo as soon as it exists (also when the host binds only for
 * notifications), makes sure the bound car's trip is recording, and posts "Trip started".
 */
class LogbookSession : Session() {
    private lateinit var model: CarModel
    private var watch: Job? = null
    private var mileage: OnCarDataAvailableListener<Mileage>? = null
    private var speed: OnCarDataAvailableListener<Speed>? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                val g = (carContext.applicationContext as App).graph
                model = CarModel(carContext.applicationContext, g.db, g.repo, g.settings, g.trips, scope = g.scope)
                CarNotifications.connected = true
                startCarInfo()
                ensureTrip()
                watchTrips()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                CarNotifications.connected = false
                watch?.cancel()
                stopCarInfo()
                model.speedMps = null
            }
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        askPermissions()
        return HomeScreen(carContext, model)
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(carContext, p) == PackageManager.PERMISSION_GRANTED

    /** CAR_MILEAGE and CAR_SPEED go through the car host, the first time the car app opens (PLAN §2). */
    private fun askPermissions() {
        val missing = PERMISSIONS.filterNot(::granted)
        if (missing.isEmpty() || model.store.permissionsAsked) return
        model.store.permissionsAsked = true
        runCatching {
            carContext.requestPermissions(missing) { ok, _ -> if (ok.isNotEmpty()) { stopCarInfo(); startCarInfo() } }
        }.onFailure { Log.w(TAG, "permission request failed", it) }
    }

    private fun startCarInfo() {
        val info = runCatching { carContext.getCarService(CarHardwareManager::class.java).carInfo }
            .onFailure { Log.w(TAG, "no CarHardwareManager", it) }.getOrNull() ?: return
        val exec = ContextCompat.getMainExecutor(carContext)
        if (granted(PERMISSIONS[0])) {
            val l = OnCarDataAvailableListener<Mileage> { m ->
                // car-app 1.8's getOdometerInKilometers; older hosts filled only the deprecated getter, which
                // despite its name carries kilometres too.
                @Suppress("DEPRECATION")
                val v = m.odometerInKilometers.takeIf { it.status == androidx.car.app.hardware.common.CarValue.STATUS_SUCCESS }
                    ?: m.odometerMeters.takeIf { it.status == androidx.car.app.hardware.common.CarValue.STATUS_SUCCESS }
                    ?: m.odometerInKilometers
                model.scope.launch { model.onMileage(v.status, v.value?.toDouble()) }
            }
            runCatching { info.addMileageListener(exec, l); mileage = l }.onFailure { Log.w(TAG, "mileage listener refused", it) }
        }
        if (granted(PERMISSIONS[1])) {
            val l = OnCarDataAvailableListener<Speed> { s ->
                val v = s.rawSpeedMetersPerSecond.takeIf { it.status == androidx.car.app.hardware.common.CarValue.STATUS_SUCCESS }
                    ?: s.displaySpeedMetersPerSecond
                model.speedMps = if (v.status == androidx.car.app.hardware.common.CarValue.STATUS_SUCCESS) v.value?.let { kotlin.math.abs(it) } else null
            }
            runCatching { info.addSpeedListener(exec, l); speed = l }.onFailure { Log.w(TAG, "speed listener refused", it) }
        }
        // Logged only: the first drive tells us what this car shares at all.
        runCatching { info.fetchModel(exec) { m -> Log.i(TAG, "car model ${m.manufacturer.value} ${m.name.value} ${m.year.value} (${m.name.status})") } }
        runCatching { info.fetchEnergyProfile(exec) { e -> Log.i(TAG, "energy profile fuel=${e.fuelTypes.value} (${e.fuelTypes.status})") } }
    }

    private fun stopCarInfo() {
        val info = runCatching { carContext.getCarService(CarHardwareManager::class.java).carInfo }.getOrNull() ?: return
        mileage?.let { runCatching { info.removeMileageListener(it) } }
        speed?.let { runCatching { info.removeSpeedListener(it) } }
        mileage = null; speed = null
    }

    /** PLAN §6 wake-up chain step 3: a car session means the bound car's trip should be recording. */
    private fun ensureTrip() = model.scope.launch {
        val t = model.db.trips().active()
        if (t != null && t.state == TripRunState.RECORDING) return@launch
        val b = model.db.refs().bindingList().firstOrNull { it.autoTrips } ?: return@launch
        TripService.connected(carContext.applicationContext, b.vehicleId, b.btName)
    }

    /** "Trip started" once per trip, with an Open action for the car screen (the odometer only arrives while it's open). */
    private fun watchTrips() {
        watch = model.scope.launch {
            model.trips.load()
            model.trips.active.collect { t ->
                if (t == null || t.state != TripRunState.RECORDING || model.store.startedNotified == t.clientId) return@collect
                model.store.startedNotified = t.clientId
                CarNotifications.tripStarted(model.ctx, t.clientId, model.db.refs().vehicle(t.vehicleId)?.name)
            }
        }
    }

    companion object {
        private const val TAG = "LogbookCar"
        val PERMISSIONS = listOf("com.google.android.gms.permission.CAR_MILEAGE", "com.google.android.gms.permission.CAR_SPEED")
    }
}
