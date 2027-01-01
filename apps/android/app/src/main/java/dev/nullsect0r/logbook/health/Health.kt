package dev.nullsect0r.logbook.health

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import dev.nullsect0r.logbook.BuildConfig
import dev.nullsect0r.logbook.car.CarInfoStatus
import dev.nullsect0r.logbook.car.CarStore
import dev.nullsect0r.logbook.cars.Cdm
import dev.nullsect0r.logbook.data.CarBinding

/**
 * "Auto trips: ready / needs …" (PLAN §6). Each failing check carries the intent that fixes it,
 * or a runtime permission to request.
 */
object Health {
    enum class Fix { REQUEST_FINE, REQUEST_BACKGROUND, REQUEST_NOTIFICATIONS, REQUEST_BLUETOOTH, OPEN_INTENT, BIND_CAR, NONE }

    /** [info]: a fact to show, not a problem to fix. */
    data class Check(val label: String, val ok: Boolean, val detail: String, val fix: Fix = Fix.NONE, val intent: Intent? = null, val info: Boolean = false)

    const val PLAY_STORE = "com.android.vending"

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun installer(ctx: Context): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
    }.getOrNull()

    @SuppressLint("BatteryLife") // the exemption prompt is what auto trips need (PLAN §6)
    fun checks(ctx: Context, bindings: List<CarBinding>, placesMissing: Boolean = false): List<Check> {
        val pkg = "package:${ctx.packageName}".toUri()
        val appSettings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        val out = mutableListOf<Check>()
        val fine = granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
        out += Check("Precise location", fine, if (fine) "Allowed" else "Needed to measure trips", Fix.REQUEST_FINE)
        val bg = granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        out += Check("Background location", bg, if (bg) "Allow all the time" else "Choose “Allow all the time” so trips start with the screen off", Fix.REQUEST_BACKGROUND, appSettings)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val n = granted(ctx, Manifest.permission.POST_NOTIFICATIONS)
            out += Check("Notifications", n, if (n) "Allowed" else "Needed for “Trip saved.”", Fix.REQUEST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val bt = granted(ctx, Manifest.permission.BLUETOOTH_CONNECT)
            out += Check("Nearby devices", bt, if (bt) "Allowed" else "Needed to see the car connect", Fix.REQUEST_BLUETOOTH)
        }
        val pm = ctx.getSystemService(PowerManager::class.java)
        val battery = pm.isIgnoringBatteryOptimizations(ctx.packageName)
        out += Check("Battery", battery, if (battery) "Unrestricted" else "Set to Unrestricted so Android doesn't stop trips",
            Fix.OPEN_INTENT, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg))
        val bound = bindings.filter { it.autoTrips }
        val live = bound.any { Cdm.isAssociated(ctx, it) }
        out += Check("Car", live, when {
            bound.isEmpty() -> "Bind a car under Cars"
            !live -> "The binding was removed in system settings; bind again"
            else -> bound.joinToString { it.btName ?: it.btAddress }
        }, Fix.BIND_CAR)
        val installer = installer(ctx)
        val fromPlay = installer == PLAY_STORE
        out += Check("Android Auto", fromPlay,
            if (fromPlay) "Installed from Play" else if (BuildConfig.STORE == "github") "This is the GitHub build; Android Auto only shows apps installed from Play" else "Not installed from Play; Android Auto will hide Logbook",
            Fix.NONE)
        // CarInfo (PLAN §2): what the car said the last time the car app ran.
        val status = bindings.firstNotNullOfOrNull { it.lastCarInfoStatus } ?: CarStore(ctx).lastStatus
        out += Check(CAR_ODOMETER, status == CarInfoStatus.SUCCESS, CarInfoStatus.describe(status), Fix.NONE, info = true)
        // PLAN §8b: an older server has no /api/v1/places; places stay on the phone until it does.
        if (placesMissing) out += Check(SERVER_PLACES, false, "The server has no saved places yet. Places stay on this phone and upload once it is updated.", Fix.NONE, info = true)
        return out
    }

    const val SERVER_PLACES = "Server places"
    const val CAR_ODOMETER = "Car odometer"

    /** Android Auto and the car's odometer are information; auto trips work without them. */
    fun ready(checks: List<Check>) = checks.filter { !it.info && it.label != "Android Auto" }.all { it.ok }
}
