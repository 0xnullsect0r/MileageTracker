package dev.nullsect0r.logbook

import android.content.Context
import dev.nullsect0r.logbook.core.gps.LocationSource
import dev.nullsect0r.logbook.location.PlatformLocationSource

/** GitHub flavour: platform LocationManager only (checked by scripts/check-no-gms.sh). */
object Locations {
    fun create(ctx: Context): LocationSource = PlatformLocationSource(ctx)
}
