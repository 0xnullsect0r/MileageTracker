package dev.nullsect0r.logbook.data

import androidx.room.withTransaction
import dev.nullsect0r.logbook.core.sync.CategoryDto
import dev.nullsect0r.logbook.core.sync.EntryDto
import dev.nullsect0r.logbook.core.sync.LogbookApi
import dev.nullsect0r.logbook.core.sync.OpKind
import dev.nullsect0r.logbook.core.sync.OutboxOp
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
        db.withTransaction { entries.clearOutbox(); entries.clearEntries() }
    }

    fun signedIn() = tokens.get() != null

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
    suspend fun saveReadingCorrection(edited: Entry, trueTicks: Long) {
        val vehicle = refs.vehicle(edited.vehicleId) ?: return save(edited.copy(readingTicks = trueTicks), handEdited = true)
        val base = entries.lastTrueBelow(edited.vehicleId, trueTicks)?.readingTicks
        val old = edited.readingTicks
        if (base == null || old == null || !edited.readingEstimated) {
            return save(edited.copy(readingTicks = trueTicks, readingEstimated = false, distanceSource = edited.distanceSource?.let { DistanceSource.MANUAL.name }), handEdited = true)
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
                    readingEstimated = t.estimated, distanceSource = if (isEdited) DistanceSource.MANUAL.name else e.distanceSource,
                ),
                handEdited = isEdited,
            )
        }
        c.span?.let { s ->
            refs.addSpan(CalibrationSpan(vehicleId = vehicle.id, trueTicks = s.trueTicks, gpsTicks = s.gpsTicks, at = System.currentTimeMillis()))
            val factor = Calibration.factor(refs.spans(vehicle.id).reversed().map { Span(it.trueTicks, it.gpsTicks) })
            refs.binding(vehicle.id)?.let { b -> refs.upsertBinding(b.copy(calibrationFactor = factor, lastTrueReadingTicks = trueTicks, lastTrueReadingAt = System.currentTimeMillis())) }
        }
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
