package dev.nullsect0r.logbook

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.nullsect0r.logbook.core.gps.Fix
import dev.nullsect0r.logbook.core.sync.EntryDto
import dev.nullsect0r.logbook.core.sync.LogbookApi
import dev.nullsect0r.logbook.core.sync.OpKind
import dev.nullsect0r.logbook.core.sync.OutboxOp
import dev.nullsect0r.logbook.core.trip.TripEvent
import dev.nullsect0r.logbook.data.CarBinding
import dev.nullsect0r.logbook.data.Category
import dev.nullsect0r.logbook.data.LogbookDb
import dev.nullsect0r.logbook.data.Repository
import dev.nullsect0r.logbook.data.Settings
import dev.nullsect0r.logbook.data.TokenStore
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.trip.Notifications
import dev.nullsect0r.logbook.trip.TripRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A trip from connect to saved entry + outbox, on a real (in-memory) Room database. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class TripRecorderTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: LogbookDb
    private lateinit var repo: Repository
    private lateinit var trips: TripRecorder
    private var kicks = 0

    @Before fun up() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ctx, LogbookDb::class.java).allowMainThreadQueries().build()
        val settings = Settings(ctx, CoroutineScope(Dispatchers.Unconfined))
        repo = Repository(db, settings, TokenStore(ctx), LogbookApi({ "http://localhost" }, { null })) { kicks++ }
        trips = TripRecorder(ctx, db, repo)
        db.refs().upsertVehicles(listOf(Vehicle("v1", "GTI", "DISTANCE", "MI", "WHOLE", 1_234_500, 0)))
        db.refs().upsertCategories(listOf(
            Category("biz", null, "B", "Business", "TRIP", true, null, 0),
            Category("per", null, "P", "Personal", "TRIP", false, null, 1),
        ))
        db.refs().upsertBinding(CarBinding("v1", "AA:BB:CC:DD:EE:FF", "GTI", 7, "per", calibrationFactor = 1.02))
        Notifications.ensureChannels(ctx)
    }

    @After fun down() = db.close()

    private suspend fun drive(startMs: Long, minutes: Int, metersPerSecond: Double) {
        for (s in 0..minutes * 60 step 2) {
            trips.onFix(Fix(startMs + s * 1000L, 47.6 + (s * metersPerSecond) / 111_320.0, -122.3, 5.0, metersPerSecond))
        }
    }

    @Test fun tripBecomesAnEstimatedEntryInTheOutbox() = runBlocking {
        trips.handle(TripEvent.Connected("v1", 0))
        val t = assertNotNull(trips.active.value)
        drive(0, 10, 20.0) // 12 km
        trips.handle(TripEvent.Stop(10 * 60_000L))
        assertNull(trips.active.value)

        val e = assertNotNull(db.entries().entry(t.clientId))
        assertEquals("GPS", e.distanceSource)
        assertTrue(e.readingEstimated)
        assertEquals("per", e.categoryId)
        assertEquals(1_234_500L, e.startReadingTicks)
        val d = e.distanceTicks!!
        // 12 km = 7.46 mi, × 1.02 calibration = 7.61 mi
        assertTrue(d in 750..770, "distance $d")
        assertEquals(e.startReadingTicks!! + d, e.readingTicks)
        assertEquals(47.6, e.startLat!!, 1e-6)
        assertTrue(e.endLat!! > 47.7)
        assertTrue(e.dirty)
        assertEquals(listOf(OpKind.UPSERT_ENTRY), repo.pending().map { it.kind })
        assertTrue(kicks > 0)
        val dto = assertNotNull(repo.entryFor(t.clientId))
        assertEquals("android", dto.source)
        assertEquals(47.6, dto.startLat!!, 1e-6) // the server stores trip endpoints (PLAN §8b)
    }

    @Test fun shortIdleTripIsDiscarded() = runBlocking {
        trips.handle(TripEvent.Connected("v1", 0))
        val t = trips.active.value!!
        drive(0, 2, 0.5)
        trips.handle(TripEvent.Stop(2 * 60_000L))
        assertNull(db.entries().entry(t.clientId))
        assertNull(db.trips().trip(t.clientId))
    }

    @Test fun purposeToggleAndSyncBookkeeping() = runBlocking {
        trips.handle(TripEvent.Connected("v1", 0))
        val id = trips.active.value!!.clientId
        drive(0, 5, 20.0)
        trips.handle(TripEvent.Stop(5 * 60_000L))
        repo.setPurpose(id, business = true)
        assertEquals("biz", db.entries().entry(id)!!.categoryId)
        val ops = repo.pending()
        assertEquals(2, ops.size) // both changes queued, in order
        repo.pushed(ops[0], EntryDto(clientId = id, vehicleId = "v1", categoryId = "per", occurredOn = "2026-12-31", id = "srv", updatedAt = "2026-12-31T10:00:00Z"))
        assertTrue(db.entries().entry(id)!!.dirty) // a newer change is still queued
        repo.pushed(ops[1], EntryDto(clientId = id, vehicleId = "v1", categoryId = "biz", occurredOn = "2026-12-31", id = "srv", updatedAt = "2026-12-31T10:00:05Z"))
        val e = db.entries().entry(id)!!
        assertFalse(e.dirty)
        assertEquals("2026-12-31T10:00:05Z", e.baseUpdatedAt)
        assertEquals(47.6, e.startLat!!, 1e-6) // local-only columns survive the server copy
        repo.conflict(OutboxOp(99, OpKind.UPSERT_ENTRY, id), EntryDto(clientId = id, vehicleId = "v1", categoryId = "per", occurredOn = "2026-12-30", updatedAt = "2026-12-31T11:00:00Z"))
        assertTrue(db.entries().entry(id)!!.editedOnWeb)
    }

    @Test fun savedTextMarksTheSource() {
        assertEquals("~12.4 mi · Personal · GTI", Notifications.savedText("12.4 mi", estimated = true, fromCar = false, purpose = "Personal", car = "GTI"))
        assertEquals("12.4 mi odometer · Business · GTI", Notifications.savedText("12.4 mi", estimated = false, fromCar = true, purpose = "Business", car = "GTI"))
        assertEquals("https://mileage.example.com", Settings.normaliseServer(" mileage.example.com/ "))
    }
}
