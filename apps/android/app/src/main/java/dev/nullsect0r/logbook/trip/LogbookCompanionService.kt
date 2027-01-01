package dev.nullsect0r.logbook.trip

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.data.CarBinding
import kotlinx.coroutines.launch

/**
 * Primary wake-up (PLAN §6 step 1): CompanionDeviceManager binds this service when the bound car
 * appears or disappears. The CDM association lets it start the foreground service from the
 * background. Android 12 calls the address forms, 13+ the AssociationInfo forms, 16+ presence events.
 */
@RequiresApi(Build.VERSION_CODES.S)
class LogbookCompanionService : CompanionDeviceService() {
    private val g get() = (application as App).graph

    private fun appeared(find: suspend () -> CarBinding?) {
        g.scope.launch {
            val b = find() ?: return@launch
            if (!b.autoTrips) return@launch
            Log.i(TAG, "car appeared: ${b.btName}")
            if (!TripService.connected(this@LogbookCompanionService, b.vehicleId, b.btName)) {
                Notifications.tapToRecord(this@LogbookCompanionService, b.btName ?: "Car", b.vehicleId)
            }
        }
    }

    private fun disappeared(find: suspend () -> CarBinding?) {
        g.scope.launch {
            val b = find() ?: return@launch
            Log.i(TAG, "car gone: ${b.btName}")
            val active = g.trips.load()
            if (active != null && active.vehicleId == b.vehicleId) TripService.disconnected(this@LogbookCompanionService)
        }
    }

    @Deprecated("Android 12 form")
    override fun onDeviceAppeared(address: String) = appeared { g.db.refs().bindingByAddress(address) }

    @Deprecated("Android 12 form")
    override fun onDeviceDisappeared(address: String) = disappeared { g.db.refs().bindingByAddress(address) }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    @Deprecated("Android 13–15 form")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) = appeared { byInfo(associationInfo) }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    @Deprecated("Android 13–15 form")
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) = disappeared { byInfo(associationInfo) }

    @RequiresApi(36)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        val id = event.associationId
        when (event.event) {
            DevicePresenceEvent.EVENT_BT_CONNECTED, DevicePresenceEvent.EVENT_BLE_APPEARED -> appeared { g.db.refs().bindingByAssociation(id) }
            DevicePresenceEvent.EVENT_BT_DISCONNECTED, DevicePresenceEvent.EVENT_BLE_DISAPPEARED -> disappeared { g.db.refs().bindingByAssociation(id) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun byInfo(info: AssociationInfo): CarBinding? =
        g.db.refs().bindingByAssociation(info.id) ?: info.deviceMacAddress?.toString()?.let { g.db.refs().bindingByAddress(it) }

    private companion object { const val TAG = "CompanionService" }
}
