package dev.nullsect0r.logbook.trip

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import dev.nullsect0r.logbook.MainActivity
import dev.nullsect0r.logbook.R
import dev.nullsect0r.logbook.car.CarNotifications

/**
 * Channels (PLAN §6): `trip_events` (default importance) for "Trip saved.", `trip_recording`
 * (low) for the foreground service, `trip_prompt` (high) for "Tap to record trip".
 */
object Notifications {
    const val TRIP_EVENTS = "trip_events"
    const val TRIP_RECORDING = "trip_recording"
    const val TRIP_PROMPT = "trip_prompt"
    const val ACCOUNT = "account"

    const val ID_RECORDING = 1
    const val ID_PROMPT = 2
    const val ID_ACCOUNT = 3

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(listOf(
            NotificationChannel(TRIP_EVENTS, ctx.getString(R.string.channel_trip_events), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = ctx.getString(R.string.channel_trip_events_desc) },
            NotificationChannel(TRIP_RECORDING, ctx.getString(R.string.channel_trip_recording), NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(TRIP_PROMPT, ctx.getString(R.string.channel_trip_prompt), NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(ACCOUNT, ctx.getString(R.string.channel_account), NotificationManager.IMPORTANCE_DEFAULT),
        ))
    }

    /** Deep link into the Edit entry screen. */
    fun editUri(clientId: String) = "logbook://entry/$clientId".toUri()

    fun editIntent(ctx: Context, clientId: String): PendingIntent = PendingIntent.getActivity(
        ctx, clientId.hashCode(),
        Intent(Intent.ACTION_VIEW, editUri(clientId), ctx, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * The body line: "12.4 mi · Personal · GTI", `~` when estimated, "odometer" from the car.
     * A trip matched to saved places leads with the route instead: "Home → School · 4.2 mi" (PLAN §8b).
     */
    fun savedText(distance: String, estimated: Boolean, fromCar: Boolean, purpose: String?, car: String, route: String? = null): String {
        val d = (if (estimated) "~" else "") + distance + (if (fromCar) " odometer" else "")
        return if (route != null) "$route · $d" else listOfNotNull(d, purpose, car).joinToString(" · ")
    }

    /** "Trip saved." with [Business]/[Personal] (whichever isn't set) and [Edit]. */
    fun tripSaved(ctx: Context, clientId: String, text: String, isBusiness: Boolean?) {
        val tag = clientId
        fun purpose(business: Boolean) = PendingIntent.getBroadcast(
            ctx, (clientId + business).hashCode(),
            Intent(ctx, TripActionReceiver::class.java).setAction(TripActionReceiver.ACTION_PURPOSE)
                .putExtra(TripActionReceiver.EXTRA_CLIENT_ID, clientId).putExtra(TripActionReceiver.EXTRA_BUSINESS, business),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(ctx, TRIP_EVENTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.trip_saved))
            .setContentText(text)
            .setContentIntent(editIntent(ctx, clientId))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        if (isBusiness != true) b.addAction(0, ctx.getString(R.string.action_business), purpose(true))
        if (isBusiness != false) b.addAction(0, ctx.getString(R.string.action_personal), purpose(false))
        b.addAction(0, ctx.getString(R.string.action_edit), editIntent(ctx, clientId))
        // Android Auto: "Trip saved." on the car too when the trip ended with the car still connected.
        CarNotifications.extendSaved(ctx, b, clientId, text)
        post(ctx, tag, 0, b.build())
    }

    fun cancelTrip(ctx: Context, clientId: String) = NotificationManagerCompat.from(ctx).cancel(clientId, 0)

    /** Fallback when Android refuses a location service from the background (PLAN §6 step 2). */
    fun tapToRecord(ctx: Context, carName: String, vehicleId: String?) {
        val open = PendingIntent.getActivity(
            ctx, 20, Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_RECORD_TRIP).putExtra(TripService.EXTRA_VEHICLE, vehicleId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        post(ctx, null, ID_PROMPT, NotificationCompat.Builder(ctx, TRIP_PROMPT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.tap_to_record))
            .setContentText(ctx.getString(R.string.tap_to_record_text, carName))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open).setAutoCancel(true).build())
    }

    fun cancelPrompt(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_PROMPT)

    fun signedOut(ctx: Context, mustChangePassword: Boolean) {
        val open = PendingIntent.getActivity(ctx, 30, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        post(ctx, null, ID_ACCOUNT, NotificationCompat.Builder(ctx, ACCOUNT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.signed_out))
            .setContentText(ctx.getString(if (mustChangePassword) R.string.must_change_password_text else R.string.signed_out_text))
            .setContentIntent(open).setAutoCancel(true).build())
    }

    fun recording(ctx: Context, title: String, text: String): Notification {
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(ctx, 1, Intent(ctx, TripService::class.java).setAction(TripService.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(ctx, TRIP_RECORDING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentText(text)
            .setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, ctx.getString(R.string.action_stop), stop)
            .build()
    }

    /** Android 12 and older need no runtime permission; the app can still be blocked in settings. */
    fun canPost(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
        (android.os.Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    @SuppressLint("MissingPermission")
    private fun post(ctx: Context, tag: String?, id: Int, n: Notification) {
        if (!canPost(ctx)) return
        runCatching { NotificationManagerCompat.from(ctx).notify(tag, id, n) }
    }
}
