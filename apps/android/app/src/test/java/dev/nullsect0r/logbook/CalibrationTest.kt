package dev.nullsect0r.logbook

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.nullsect0r.logbook.core.sync.LogbookApi
import dev.nullsect0r.logbook.core.units.Units
import dev.nullsect0r.logbook.core.units.DistanceUnit
import dev.nullsect0r.logbook.data.CarBinding
import dev.nullsect0r.logbook.data.Category
import dev.nullsect0r.logbook.data.Entry
import dev.nullsect0r.logbook.data.LogbookDb
import dev.nullsect0r.logbook.data.Repository
import dev.nullsect0r.logbook.data.Settings
import dev.nullsect0r.logbook.data.TokenStore
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.ui.presetsOf
import dev.nullsect0r.logbook.car.Preset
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
import kotlin.test.assertTrue

/** The phone's odometer calibration and a car reading at a trip's start (PLAN §2), on in-memory Room. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class CalibrationTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: LogbookDb
    private lateinit var repo: Repository

    @Before fun up() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ctx, LogbookDb::class.java).allowMainThreadQueries().build()
        repo = Repository(db, Settings(ctx, CoroutineScope(Dispatchers.Unconfined)), TokenStore(ctx), LogbookApi({ "http://localhost" }, { null })) {}
        db.refs().upsertVehicles(listOf(Vehicle("v1", "GTI", "DISTANCE", "MI", "WHOLE", 1_000_000, 0)))
        db.refs().upsertCategories(listOf(Category("per", null, "P", "Personal", "TRIP", false, null, 0), Category("info", null, "I", "Info", "NOTE", false, null, 1)))
        db.refs().upsertBinding(CarBinding("v1", "AA:BB:CC:DD:EE:FF", "GTI", 7, "per"))
        val tenMiles = Units.ticksToMeters(1_000, DistanceUnit.MI).toInt()
        db.entries().upsertAll(listOf(
            Entry(clientId = "base", vehicleId = "v1", categoryId = "info", occurredOn = "2026-12-01", readingTicks = 1_000_000),
            trip("t1", 1_000_000, 1_001_000, tenMiles, "2026-12-02"),
            trip("t2", 1_001_000, 1_002_000, tenMiles, "2026-12-03"),
        ))
    }

    private fun trip(id: String, start: Long, end: Long, gps: Int, on: String) = Entry(
        clientId = id, vehicleId = "v1", categoryId = "per", occurredOn = on, startReadingTicks = start, readingTicks = end,
        distanceTicks = end - start, distanceSource = "GPS", readingEstimated = true, gpsMeters = gps, startedAt = "${on}T08:00:00Z",
    )

    @After fun down() = db.close()

    @Test fun carReadingAtStartSpreadsBackLikeAManualCorrection() = runBlocking {
        repo.carReadingAtStart("v1", 1_002_200)
        val t1 = db.entries().entry("t1")!!
        val t2 = db.entries().entry("t2")!!
        assertEquals(1_001_100, t1.readingTicks) // 22 mi over two 10-mi estimates: 11 each
        assertEquals(1_002_200, t2.readingTicks)
        assertEquals(1_001_100, t2.startReadingTicks)
        assertTrue(t1.readingEstimated)
        assertFalse(t2.readingEstimated) // its end is the car's true value now
        assertEquals("GPS", t2.distanceSource) // measured by GPS, not typed: not MANUAL
        assertFalse(t1.handEdited || t2.handEdited)
        assertEquals(1.10, db.refs().binding("v1")!!.calibrationFactor, 1e-9)
    }

    @Test fun carReadingThatMatchesChangesNothing() = runBlocking {
        repo.carReadingAtStart("v1", 1_002_000)
        assertTrue(db.entries().entry("t2")!!.readingEstimated)
    }

    @Test fun phoneCalibrationSpreadsAndMarksManual() = runBlocking {
        assertEquals(Repository.Calibrated.SPREAD, repo.calibrateOdometer("v1", 1_002_100))
        val t2 = db.entries().entry("t2")!!
        assertEquals(1_002_100, t2.readingTicks)
        assertEquals("MANUAL", t2.distanceSource)
        assertTrue(t2.handEdited)
    }

    @Test fun phoneCalibrationTakesOffTheTripSoFar() = runBlocking {
        assertEquals(Repository.Calibrated.SPREAD, repo.calibrateOdometer("v1", 1_002_600, tripTicks = 500))
        assertEquals(1_002_100, db.entries().entry("t2")!!.readingTicks)
    }

    @Test fun belowTheLastTrueReadingIsRefused() = runBlocking {
        assertEquals(Repository.Calibrated.TOO_LOW, repo.calibrateOdometer("v1", 999_000))
    }

    @Test fun withNothingEstimatedItIsAReading() = runBlocking {
        repo.calibrateOdometer("v1", 1_002_100)
        assertEquals(Repository.Calibrated.SAVED, repo.calibrateOdometer("v1", 1_003_000, today = "2026-12-31"))
        val saved = db.entries().entry(db.entries().outbox().last().clientId)!!
        assertEquals(1_003_000, saved.readingTicks)
        assertEquals("info", saved.categoryId)
        assertFalse(saved.readingEstimated)
    }

    @Test fun presetRowsDropBlanksAndKeepCents() {
        assertEquals(listOf(Preset("Parking", "4.50"), Preset("Toll")), presetsOf(listOf("Parking" to "4.5", "  " to "3", "Toll" to "")))
        assertEquals(6, presetsOf(List(9) { "P$it" to "" }).size)
    }
}
