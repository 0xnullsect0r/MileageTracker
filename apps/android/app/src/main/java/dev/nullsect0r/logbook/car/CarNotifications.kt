package dev.nullsect0r.logbook.car

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.notification.CarPendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.nullsect0r.logbook.R
import dev.nullsect0r.logbook.trip.Notifications

/**
 * Car notifications through [CarAppExtender] (PLAN §6): "Trip started" with an Open action, and
 * "Trip saved." for a trip that ends while the car is still connected. Both use the `trip_events`
 * channel; on the phone they read like the other trip notifications.
 */
object CarNotifications {
    const val ID_STARTED = 10
    const val ID_FUEL = 11

    /** True while a car session is alive (the car app is open, or the host bound it for notifications). */
    @Volatile var connected = false

    const val ACTION_OPEN = "dev.nullsect0r.logbook.car.OPEN"
    const val EXTRA_TRIP = "tripId"

    /** Opens the car app on the car screen. */
    fun openCarApp(ctx: Context, tripId: String?) = CarPendingIntent.getCarApp(
        ctx, (tripId ?: "open").hashCode(),
        Intent(ACTION_OPEN).setComponent(ComponentName(ctx, LogbookCarAppService::class.java)).putExtra(EXTRA_TRIP, tripId),
        0,
    )

    fun tripStarted(ctx: Context, tripId: String, carName: String?) {
        val title = ctx.getString(R.string.car_trip_started)
        val text = ctx.getString(R.string.car_trip_started_text, carName ?: ctx.getString(R.string.app_name))
        val open = openCarApp(ctx, tripId)
        val n = NotificationCompat.Builder(ctx, Notifications.TRIP_EVENTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentText(text)
            .setOnlyAlertOnce(true).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .extend(CarAppExtender.Builder()
                .setContentTitle(title).setContentText(text)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(open)
                .addAction(R.drawable.ic_car_odometer, ctx.getString(R.string.car_open), open)
                .build())
            .build()
        post(ctx, ID_STARTED, n)
    }

    /** Extends the phone's "Trip saved." for the car when a car session is alive. */
    fun extendSaved(ctx: Context, b: NotificationCompat.Builder, tripId: String, text: String): NotificationCompat.Builder {
        if (!connected) return b
        val open = openCarApp(ctx, tripId)
        NotificationManagerCompat.from(ctx).cancel(ID_STARTED)
        return b.extend(CarAppExtender.Builder()
            .setContentTitle(ctx.getString(R.string.trip_saved)).setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .addAction(R.drawable.ic_car_purpose, ctx.getString(R.string.car_purpose), open)
            .build())
    }

    /** Phone: the draft from "Fuel stop" asks for gallons and price later. */
    fun fuelStopSaved(ctx: Context, clientId: String) {
        val n = NotificationCompat.Builder(ctx, Notifications.TRIP_EVENTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.car_fuel_saved))
            .setContentText(ctx.getString(R.string.car_fuel_saved_text))
            .setContentIntent(Notifications.editIntent(ctx, clientId))
            .setAutoCancel(true)
            .addAction(0, ctx.getString(R.string.action_edit), Notifications.editIntent(ctx, clientId))
            .build()
        post(ctx, ID_FUEL, n)
    }

    @SuppressLint("MissingPermission")
    private fun post(ctx: Context, id: Int, n: android.app.Notification) {
        if (!Notifications.canPost(ctx)) return
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }
}
