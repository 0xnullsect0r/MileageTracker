package dev.nullsect0r.logbook.data

import androidx.room.withTransaction
import dev.nullsect0r.logbook.core.sync.CategoryDto
import dev.nullsect0r.logbook.core.sync.EntryDto
import dev.nullsect0r.logbook.core.sync.LogbookApi
import dev.nullsect0r.logbook.core.sync.OpKind
import dev.nullsect0r.logbook.core.sync.OutboxOp
import dev.nullsect0r.logbook.core.sync.PlaceDto
import dev.nullsect0r.logbook.core.places.PlaceAutoFill
import dev.nullsect0r.logbook.core.places.PlaceMatcher
import dev.nullsect0r.logbook.core.places.PlacePoint
import dev.nullsect0r.logbook.core.places.TripText
import dev.nullsect0r.logbook.core.sync.SyncStore
import dev.nullsect0r.logbook.core.sync.VehicleDto
import dev.nullsect0r.logbook.core.trip.Calibration
import dev.nullsect0r.logbook.core.trip.DistanceSource
import dev.nullsect0r.logbook.core.trip.EstimatedTrip
import dev.nullsect0r.logbook.core.trip.Span
import dev.nullsect0r.logbook.core.units.Units
import java.io.IOException

/**
 * Local-first data (PLAN §5). Every local write goes to Room and the outbox in one
 * transaction, then [onLocalWrite] asks WorkManager to sync.
 */
class Repository(
    private val db: LogbookDb,
    private val settings: Settings,
    private val tokens: TokenStore,
    val api: LogbookApi,
    private val onLocalWrite: () -> Unit,
) : SyncStore {
    private val refs = db.refs()
    private val entries = db.entries()
    private val places = db.places()

    // ---- account ----

    suspend fun login(server: String, email: String, password: String, deviceName: String) {
        settings.setServer(server)
        val r = api.login(email.trim(), password, deviceName)
        tokens.set(r.token)
        settings.setUser(r.user.email, r.user.name, r.user.largeText)
        saveRefs(api.vehicles(), api.categories(), System.currentTimeMillis())
        onLocalWrite()
    }

    suspend fun signOut(revoke: Boolean) {
        if (revoke) runCatching { api.logout() }
        tokens.set(null)
        settings.clearAccount()
        db.withTransaction { entries.clearOutbox(); entries.clearEntries(); places.clear() }
    }

    fun signedIn() = tokens.get() != null

    /** Large text follows the person's setting on the web (GET /api/v1/me), checked on every sync. */
    suspend fun refreshMe() {
        val me = api.me()
        settings.setUser(me.email, me.name, me.largeText)
    }

    // ---- entries ----

    /** Save a local change and queue it. [handEdited] marks a person's edit (calibration leaves it alone). */
    suspend fun save(e: Entry, handEdited: Boolean = false) {
        db.withTransaction {
            entries.upsert(e.copy(dirty = true, syncError = null, handEdited = e.handEdited || handEdited))
            entries.enqueue(Outbox(kind = OpKind.UPSERT_ENTRY.name, clientId = e.clientId))
        }
        onLocalWrite()
    }

    suspend fun delete(clientId: String) {
        val e = entries.entry(clientId) ?: return
        db.withTransaction {
            entries.upsert(e.copy(deletedAt = java.time.Instant.now().toString(), dirty = true))
            entries.enqueue(Outbox(kind = OpKind.DELETE_ENTRY.name, clientId = clientId))
        }
        onLocalWrite()
    }

    /** Business/Personal from the notification: the first TRIP category of that kind for the car. */
    suspend fun setPurpose(clientId: String, business: Boolean) {
        val e = entries.entry(clientId) ?: return
        val cat = tripCategory(e.vehicleId, business) ?: return
        save(e.copy(categoryId = cat.id))
    }

    suspend fun tripCategory(vehicleId: String, business: Boolean): Category? = refs.categoryList()
        .filter { it.kind == "TRIP" && it.isBusiness == business && (it.vehicleId == null || it.vehicleId == vehicleId) }
        .minWithOrNull(compareBy({ it.vehicleId == null }, { it.sortOrder }))

    suspend fun lastKnownReading(vehicleId: String): Long? =
        listOfNotNull(entries.maxReading(vehicleId), refs.vehicle(vehicleId)?.latestReadingTicks).maxOrNull()

    /**
     * A hand-entered odometer on an estimated trip is a true reading (PLAN §2 MANUAL): snap it,
     * spread the difference over the estimated trips since the last true reading, and learn
     * the calibration factor.
     */
    suspend fun saveReadingCorrection(edited: Entry, trueTicks: Long, source: DistanceSource? = DistanceSource.MANUAL) {
        val byHand = source == DistanceSource.MANUAL
        val vehicle = refs.vehicle(edited.vehicleId) ?: return save(edited.copy(readingTicks = trueTicks), handEdited = byHand)
        val base = entries.lastTrueBelow(edited.vehicleId, trueTicks)?.readingTicks
        val old = edited.readingTicks
        if (base == null || old == null || !edited.readingEstimated) {
            return save(edited.copy(readingTicks = trueTicks, readingEstimated = false, distanceSource = edited.distanceSource?.let { source?.name ?: it }), handEdited = byHand)
        }
        val chain = entries.estimatedAbove(edited.vehicleId, base).filter { (it.readingTicks ?: 0) <= old }
            .filter { it.clientId != edited.clientId } + edited
        val est = chain.map {
            EstimatedTrip(
                clientId = it.clientId,
                startTicks = it.startReadingTicks ?: base,
                endTicks = it.readingTicks!!,
                gpsTicks = Units.metersToTicks((it.gpsMeters ?: 0).toDouble(), vehicle.units.distanceUnit),
                locked = it.handEdited && it.clientId != edited.clientId,
            )
        }
        val c = Calibration.applyManual(trueTicks, base, est)
        val byId = chain.associateBy { it.clientId }
        for (t in c.trips) {
            val e = byId.getValue(t.clientId)
            val isEdited = t.clientId == edited.clientId
            save(
                e.copy(
                    readingTicks = t.endTicks, startReadingTicks = if (e.startReadingTicks != null) t.startTicks else null,
                    readingEstimated = t.estimated, distanceSource = if (isEdited && source != null) source.name else e.distanceSource,
                ),
                handEdited = isEdited && byHand,
            )
        }
        c.span?.let { s ->
            refs.addSpan(CalibrationSpan(vehicleId = vehicle.id, trueTicks = s.trueTicks, gpsTicks = s.gpsTicks, at = System.currentTimeMillis()))
            val factor = Calibration.factor(refs.spans(vehicle.id).reversed().map { Span(it.trueTicks, it.gpsTicks) })
            refs.binding(vehicle.id)?.let { b -> refs.upsertBinding(b.copy(calibrationFactor = factor, lastTrueReadingTicks = trueTicks, lastTrueReadingAt = System.currentTimeMillis())) }
        }
    }

    enum class Calibrated {
        /** The estimated trips since the last true reading now end at it, and the factor learned. */
        SPREAD,
        /** No estimated trip to correct: kept as a reading of its own. */
        SAVED,
        /** Below the last true reading. */
        TOO_LOW,
    }

    /** The entry holding the vehicle's highest reading, estimated or not. */
    suspend fun latestReading(vehicleId: String): Entry? {
        val max = entries.maxReading(vehicleId) ?: return null
        return entries.estimatedAbove(vehicleId, max - 1).firstOrNull { it.readingTicks == max }
            ?: entries.lastTrueBelow(vehicleId, max + 1)?.takeIf { it.readingTicks == max }
    }

    /**
     * The odometer now, typed on the phone's Cars screen (PLAN §2 MANUAL), the same as the car's
     * Odometer screen: [tripTicks] (a trip recording now) is taken off to get the reading at the
     * last trip's end; an estimated last trip takes it and spreads the difference back.
     */
    suspend fun calibrateOdometer(vehicleId: String, ticks: Long, tripTicks: Long = 0, today: String = java.time.LocalDate.now().toString()): Calibrated {
        val atLastEnd = ticks - tripTicks
        val latest = latestReading(vehicleId)
        entries.lastTrueBelow(vehicleId, Long.MAX_VALUE)?.readingTicks?.let { if (atLastEnd < it) return Calibrated.TOO_LOW }
        if (latest != null && latest.readingEstimated && atLastEnd >= (latest.startReadingTicks ?: 0)) {
            saveReadingCorrection(latest, atLastEnd)
            return Calibrated.SPREAD
        }
        val note = refs.categoryList().filter { it.kind == "NOTE" && (it.vehicleId == null || it.vehicleId == vehicleId) }
            .minWithOrNull(compareBy({ it.vehicleId == null }, { it.sortOrder }))
        save(Entry(
            clientId = java.util.UUID.randomUUID().toString(), vehicleId = vehicleId, categoryId = note?.id, occurredOn = today,
            readingTicks = atLastEnd, readingEstimated = false, description = "Odometer", source = "android",
        ), handEdited = true)
        return Calibrated.SAVED
    }

    /**
     * A car odometer value at a trip's start is a true reading for the end of the trip before it
     * (PLAN §2): spread the difference back over the estimated trips, like a manual correction,
     * except that nothing becomes hand-edited. Call before saving the new trip.
     */
    suspend fun carReadingAtStart(vehicleId: String, startTicks: Long) {
        val latest = latestReading(vehicleId) ?: return
        if (!latest.readingEstimated || latest.readingTicks == startTicks) return
        if (startTicks < (latest.startReadingTicks ?: 0)) return
        saveReadingCorrection(latest, startTicks, source = null)
    }

    // ---- saved places (PLAN §8b) ----

    suspend fun placePoints(): List<PlacePoint> = places.liveList().map { it.toPoint() }

    /** Match an entry's ends against the saved places and fill its text unless a person edited it. */
    suspend fun matched(e: Entry): Entry = matchPlaces(e, placePoints(), settings.now().placeRadiusM)

    /**
     * Save a place and re-match the trips that are still ours to fill. [forEntry] (from "Save
     * start/end as place" on a trip) also names this place on that trip's [end] or start.
     */
    suspend fun savePlace(p: Place, forEntry: String? = null, end: Boolean = false) {
        db.withTransaction {
            places.upsert(p.copy(dirty = true, deletedAt = null))
            entries.enqueue(Outbox(kind = OpKind.UPSERT_PLACE.name, clientId = p.id))
        }
        rematch()
        forEntry?.let { entries.entry(it) }?.let { e ->
            val named = if (end) e.copy(endPlaceId = p.id) else e.copy(startPlaceId = p.id)
            val pts = placePoints().associateBy { it.id }
            val text = PlaceAutoFill.apply(
                TripText(named.description, named.notes), named.handEdited,
                PlaceAutoFill.fill(named.startPlaceId?.let(pts::get), named.endPlaceId?.let(pts::get), named.startAddress, named.endAddress),
            )
            if (named != e || text != TripText(e.description, e.notes)) save(named.copy(description = text.description, notes = text.notes))
        }
        onLocalWrite()
    }

    suspend fun deletePlace(id: String) {
        val p = places.place(id) ?: return
        db.withTransaction {
            places.upsert(p.copy(deletedAt = java.time.Instant.now().toString(), dirty = true))
            entries.enqueue(Outbox(kind = OpKind.DELETE_PLACE.name, clientId = id))
        }
        rematch()
        onLocalWrite()
    }

    suspend fun setPlaceRadius(m: Int) {
        settings.setPlaceRadius(m)
        rematch()
    }

    /** PLAN §8b: places are re-matched when they change, until the trip is hand-edited or synced. */
    suspend fun rematch() {
        val pts = placePoints()
        val radius = settings.now().placeRadiusM
        for (e in places.rematchable()) {
            val m = matchPlaces(e, pts, radius)
            if (m != e) save(m)
        }
    }

    override suspend fun placeFor(id: String): PlaceDto? = places.place(id)?.takeIf { it.deletedAt == null }?.toDto()

    override suspend fun placePushed(op: OutboxOp, stored: PlaceDto?) {
        db.withTransaction {
            entries.done(op.id)
            val stillQueued = entries.outbox().any { it.clientId == op.clientId }
            val local = places.place(op.clientId)
            when {
                local == null -> Unit
                stored != null && !stillQueued -> places.upsert(Place.of(stored))
                stored != null -> places.upsert(local.copy(updatedAt = stored.updatedAt))
                !stillQueued -> places.upsert(local.copy(dirty = false))
            }
        }
    }

    override suspend fun placesServerTime(): String? = settings.now().placesServerTime

    override suspend fun placesMissing(missing: Boolean) { if (settings.now().placesMissing != missing) settings.setPlacesMissing(missing) }

    override suspend fun pulledPlaces(places: List<PlaceDto>, serverTime: String) {
        var changed = false
        db.withTransaction {
            val queued = entries.outbox().map { it.clientId }.toSet()
            for (d in places) {
                if (d.id in queued) continue // our newer copy goes up next pass
                val next = Place.of(d)
                if (this.places.place(d.id) != next) { this.places.upsert(next); changed = true }
            }
        }
        settings.setPlacesServerTime(serverTime)
        if (changed) rematch()
    }

    // ---- SyncStore ----

    override suspend fun pending(): List<OutboxOp> = entries.outbox().mapNotNull { o ->
        runCatching { OutboxOp(o.id, OpKind.valueOf(o.kind), o.clientId, o.attempts) }.getOrNull()
    }

    override suspend fun entryFor(clientId: String): EntryDto? {
        val e = entries.entry(clientId) ?: return null
        if (e.categoryId != null) return e.toDto()
        // A trip saved before categories arrived: fill the car's default purpose now.
        val cat = refs.binding(e.vehicleId)?.defaultCategoryId ?: tripCategory(e.vehicleId, business = false)?.id
            ?: throw IOException("No categories yet")
        val fixed = e.copy(categoryId = cat)
        entries.upsert(fixed)
        return fixed.toDto()
    }

    override suspend fun pushed(op: OutboxOp, stored: EntryDto?) {
        db.withTransaction {
            entries.done(op.id)
            val local = entries.entry(op.clientId)
            // Only clear the dirty flag when no newer change for this entry is still queued.
            val stillQueued = entries.outbox().any { it.clientId == op.clientId }
            if (local != null && stored != null) entries.upsert(local.fromServer(stored).copy(dirty = stillQueued))
            else if (local != null && !stillQueued) entries.upsert(local.copy(dirty = false, syncError = null))
        }
    }

    override suspend fun conflict(op: OutboxOp, server: EntryDto?) {
        db.withTransaction {
            entries.done(op.id)
            val local = entries.entry(op.clientId)
            if (local != null && server != null) entries.upsert(local.fromServer(server).copy(editedOnWeb = true))
        }
    }

    override suspend fun rejected(op: OutboxOp, message: String) {
        db.withTransaction {
            entries.done(op.id)
            entries.entry(op.clientId)?.let { entries.upsert(it.copy(syncError = message)) }
        }
    }

    override suspend fun attempted(op: OutboxOp) = entries.attempted(op.id)

    override suspend fun lastServerTime(): String? = settings.now().lastServerTime

    override suspend fun pulled(entries: List<EntryDto>, serverTime: String) {
        db.withTransaction {
            val queued = this.entries.outbox().map { it.clientId }.toSet()
            for (d in entries) {
                if (d.clientId in queued) continue // our newer copy goes up next pass
                val local = this.entries.entry(d.clientId) ?: Entry.blank(d.clientId, d.vehicleId, d.occurredOn)
                this.entries.upsert(local.fromServer(d))
            }
        }
        settings.setServerTime(serverTime)
    }

    override suspend fun refsFetchedAt(): Long? = settings.now().refsAt

    override suspend fun saveRefs(vehicles: List<VehicleDto>, categories: List<CategoryDto>, at: Long) {
        db.withTransaction {
            refs.clearVehicles(); refs.upsertVehicles(vehicles.map(Vehicle::of))
            refs.clearCategories(); refs.upsertCategories(categories.map(Category::of))
        }
        settings.setRefsAt(at)
        val p = settings.now()
        if (p.activeVehicleId == null || vehicles.none { it.id == p.activeVehicleId }) vehicles.firstOrNull()?.let { settings.setActiveVehicle(it.id) }
    }
}

/** Match [e]'s start and end against [pts] (PLAN §8b) and fill its text unless it was hand-edited. */
fun matchPlaces(e: Entry, pts: List<PlacePoint>, radiusM: Int): Entry {
    val start = PlaceMatcher.match(e.startLat, e.startLng, pts, radiusM)
    val end = PlaceMatcher.match(e.endLat, e.endLng, pts, radiusM)
    val text = PlaceAutoFill.apply(TripText(e.description, e.notes), e.handEdited, PlaceAutoFill.fill(start, end, e.startAddress, e.endAddress))
    return e.copy(startPlaceId = start?.id, endPlaceId = end?.id, description = text.description, notes = text.notes)
}
