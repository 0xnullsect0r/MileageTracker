package dev.nullsect0r.logbook.cars

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.IntentCompat
import dev.nullsect0r.logbook.data.CarBinding

/**
 * CompanionDeviceManager: "Bind this car" shows the system device picker (no scan permission),
 * then presence observing wakes [dev.nullsect0r.logbook.trip.LogbookCompanionService].
 */
object Cdm {
    private const val TAG = "Cdm"

    data class Picked(val address: String, val name: String?, val associationId: Int?)

    fun manager(ctx: Context): CompanionDeviceManager? = ctx.getSystemService(CompanionDeviceManager::class.java)

    /**
     * Opens the picker. [launch] starts the IntentSender (an ActivityResult launcher);
     * [onCreated] fires on Android 13+ with the association; older versions read the result
     * intent with [parseResult].
     */
    fun associate(ctx: Context, launch: (IntentSender) -> Unit, onCreated: (Picked) -> Unit, onError: (String) -> Unit) {
        val cdm = manager(ctx) ?: return onError("This phone has no companion device support.")
        val req = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().build())
            .setSingleDevice(false)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.associate(req, ctx.mainExecutor, object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) = launch(intentSender)
                override fun onAssociationCreated(associationInfo: AssociationInfo) {
                    val mac = associationInfo.deviceMacAddress?.toString()?.uppercase() ?: return onError("No Bluetooth address.")
                    onCreated(Picked(mac, associationInfo.displayName?.toString(), associationInfo.id))
                }
                override fun onFailure(error: CharSequence?) = onError(error?.toString() ?: "Pairing cancelled.")
            })
        } else {
            @Suppress("DEPRECATION")
            cdm.associate(req, object : CompanionDeviceManager.Callback() {
                @Deprecated("Android 12 and older")
                override fun onDeviceFound(intentSender: IntentSender) = launch(intentSender)
                override fun onFailure(error: CharSequence?) = onError(error?.toString() ?: "Pairing cancelled.")
            }, Handler(Looper.getMainLooper()))
        }
    }

    /** Android 10–12: the picker's result carries the chosen BluetoothDevice. */
    @SuppressLint("MissingPermission") // name needs BLUETOOTH_CONNECT on 12; null without it
    fun parseResult(data: Intent?): Picked? {
        if (data == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return null
        @Suppress("DEPRECATION")
        val dev = IntentCompat.getParcelableExtra(data, CompanionDeviceManager.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return null
        return Picked(dev.address.uppercase(), runCatching { dev.name }.getOrNull(), null)
    }

    /** startObservingDevicePresence: the String form on API 31–35, the request form on 36+. */
    @SuppressLint("MissingPermission") // REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE is a normal permission
    fun observe(ctx: Context, b: CarBinding) {
        val cdm = manager(ctx) ?: return
        try {
            when {
                Build.VERSION.SDK_INT >= 36 && b.cdmAssociationId != null -> observe36(cdm, b.cdmAssociationId)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> @Suppress("DEPRECATION") cdm.startObservingDevicePresence(b.btAddress)
                else -> Unit // Android 10–11: the ACL receiver starts trips
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "observe failed for ${b.btName}", e)
        }
    }

    @RequiresApi(36)
    private fun observe36(cdm: CompanionDeviceManager, id: Int) =
        cdm.startObservingDevicePresence(ObservingDevicePresenceRequest.Builder().setAssociationId(id).build())

    @SuppressLint("MissingPermission")
    fun unbind(ctx: Context, b: CarBinding) {
        val cdm = manager(ctx) ?: return
        runCatching {
            when {
                Build.VERSION.SDK_INT >= 36 && b.cdmAssociationId != null ->
                    cdm.stopObservingDevicePresence(ObservingDevicePresenceRequest.Builder().setAssociationId(b.cdmAssociationId).build())
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> @Suppress("DEPRECATION") cdm.stopObservingDevicePresence(b.btAddress)
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && b.cdmAssociationId != null) cdm.disassociate(b.cdmAssociationId)
            else @Suppress("DEPRECATION") cdm.disassociate(b.btAddress)
        }
    }

    fun observeAll(ctx: Context, bindings: List<CarBinding>) = bindings.filter { it.autoTrips }.forEach { observe(ctx, it) }

    /** Whether CDM still knows this binding (it can be removed in system settings). */
    fun isAssociated(ctx: Context, b: CarBinding): Boolean {
        val cdm = manager(ctx) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.myAssociations.any { it.id == b.cdmAssociationId || it.deviceMacAddress?.toString().equals(b.btAddress, true) }
        } else @Suppress("DEPRECATION") cdm.associations.any { it.equals(b.btAddress, true) }
    }
}
