package dev.nullsect0r.logbook.trip

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.IntentCompat
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.cars.Cdm
import kotlinx.coroutines.launch

/**
 * Backup (PLAN §6 step 4, Blindspot's Receivers.kt pattern): ACL connect/disconnect for the bound
 * address. It ends trips and logs a diagnostic. It only starts trips on Android 10–11, where
 * there's no CDM presence observing and background service starts are still allowed.
 */
class AclReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val dev = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val address = dev.address ?: return
        val g = (ctx.applicationContext as App).graph
        val pending = goAsync()
        g.scope.launch {
            try {
                val b = g.db.refs().bindingByAddress(address) ?: return@launch
                Log.i(TAG, "${intent.action} for bound car ${b.btName}")
                when (intent.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED ->
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && b.autoTrips) TripService.connected(ctx, b.vehicleId, b.btName)
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val active = g.trips.load()
                        if (active != null && active.vehicleId == b.vehicleId && active.disconnectedAt == null) TripService.disconnected(ctx)
                    }
                }
            } finally { pending.finish() }
        }
    }

    private companion object { const val TAG = "AclReceiver" }
}

/** Re-arm presence observing after a reboot, resume an interrupted trip, prune old points. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val g = (ctx.applicationContext as App).graph
        val pending = goAsync()
        g.scope.launch {
            try {
                Cdm.observeAll(ctx, g.db.refs().bindingList())
                g.trips.prune()
                if (g.trips.load() != null) TripCheckWorker.schedule(ctx, 0)
            } finally { pending.finish() }
        }
    }
}

/** [Business] / [Personal] on "Trip saved.": updates the entry and re-queues sync. */
class TripActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION_PURPOSE) return
        val id = intent.getStringExtra(EXTRA_CLIENT_ID) ?: return
        val business = intent.getBooleanExtra(EXTRA_BUSINESS, false)
        val g = (ctx.applicationContext as App).graph
        val pending = goAsync()
        g.scope.launch {
            try {
                g.repo.setPurpose(id, business)
                val e = g.db.entries().entry(id)
                val v = e?.let { g.db.refs().vehicle(it.vehicleId) }
                val cat = e?.categoryId?.let { c -> g.db.refs().categoryList().firstOrNull { it.id == c } }
                if (e != null && v != null) {
                    val d = dev.nullsect0r.logbook.core.units.Units.formatDistance(e.distanceTicks ?: 0, v.units)
                    val pts = g.repo.placePoints().associateBy { it.id }
                    val route = dev.nullsect0r.logbook.core.places.PlaceAutoFill.route(e.startPlaceId?.let(pts::get), e.endPlaceId?.let(pts::get))
                    Notifications.tripSaved(ctx, id, Notifications.savedText(d, e.readingEstimated, e.distanceSource == "CAR", cat?.name, v.name, route), cat?.isBusiness)
                }
            } finally { pending.finish() }
        }
    }

    companion object {
        const val ACTION_PURPOSE = "dev.nullsect0r.logbook.SET_PURPOSE"
        const val EXTRA_CLIENT_ID = "clientId"
        const val EXTRA_BUSINESS = "business"
    }
}
