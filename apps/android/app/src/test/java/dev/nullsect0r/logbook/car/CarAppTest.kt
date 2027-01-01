package dev.nullsect0r.logbook.car

import android.app.Application
import android.content.Context
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.signin.InputSignInMethod
import androidx.car.app.model.signin.SignInTemplate
import androidx.car.app.model.GridItem
import androidx.car.app.testing.ScreenController
import androidx.car.app.testing.TestCarContext
import androidx.car.app.testing.TestScreenManager
import androidx.lifecycle.Lifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.nullsect0r.logbook.core.gps.Fix
import dev.nullsect0r.logbook.core.sync.LogbookApi
import dev.nullsect0r.logbook.core.sync.OpKind
import dev.nullsect0r.logbook.core.trip.TripEvent
import dev.nullsect0r.logbook.data.CarBinding
import dev.nullsect0r.logbook.data.Category
import dev.nullsect0r.logbook.data.Entry
import dev.nullsect0r.logbook.data.LogbookDb
import dev.nullsect0r.logbook.data.Repository
import dev.nullsect0r.logbook.data.Settings
import dev.nullsect0r.logbook.data.TokenStore
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.health.Health
import dev.nullsect0r.logbook.trip.Notifications
import dev.nullsect0r.logbook.trip.TripRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Android Auto screens (template type, item counts against the host's limits) and their writes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class CarAppTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: LogbookDb
    private lateinit var repo: Repository
    private lateinit var trips: TripRecorder
    private lateinit var model: CarModel
    private lateinit var car: TestCarContext
    private var clock = 1_000_000L

    @Before fun up() = runBlocking {
        ctx.getSharedPreferences("car", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(ctx, LogbookDb::class.java).allowMainThreadQueries().build()
        val settings = Settings(ctx, CoroutineScope(Dispatchers.Unconfined))
        repo = Repository(db, settings, TokenStore(ctx), LogbookApi({ "http://localhost" }, { null })) {}
        trips = TripRecorder(ctx, db, repo)
        db.refs().upsertVehicles(listOf(
            Vehicle("v1", "GTI", "DISTANCE", "MI", "WHOLE", 1_234_500, 0),
            Vehicle("v2", "Tiguan", "DISTANCE", "MI", "WHOLE", 5_000_000, 1),
        ))
        db.refs().upsertCategories(listOf(
            Category("biz", null, "B", "Business", "TRIP", true, null, 0),
            Category("per", null, "P", "Personal", "TRIP", false, null, 1),
            Category("gas", null, "G", "Gas", "FUEL", false, null, 2),
            Category("info", null, "I", "Info", "NOTE", false, null, 3),
        ))
        db.refs().upsertBinding(CarBinding("v1", "AA:BB:CC:DD:EE:FF", "GTI", 7, "per"))
        Notifications.ensureChannels(ctx)
        car = TestCarContext.createCarContext(ctx)
        model = CarModel(ctx, db, repo, settings, trips, now = { clock })
    }

    @After fun down() = db.close()

    private suspend fun drive(startMs: Long, minutes: Int, metersPerSecond: Double) {
        for (s in 0..minutes * 60 step 2) trips.onFix(Fix(startMs + s * 1000L, 47.6 + (s * metersPerSecond) / 111_320.0, -122.3, 5.0, metersPerSecond))
    }

    // ---- templates ----

    @Test fun homeIsAGridWithinTheGridLimitAndTheTripStatusAsTitle() = runBlocking {
        val home = HomeScreen(car, model)
        home.load()
        val t = home.onGetTemplate() as GridTemplate
        @Suppress("DEPRECATION") assertEquals("No trip", t.title.toString())
        val items = t.singleList!!.items
        assertTrue(items.size <= CarLimits.grid(car))
        assertEquals(minOf(6, CarLimits.grid(car)), items.size)
        assertEquals("Start trip", t.actionStrip!!.actions.single().title.toString())

        trips.handle(TripEvent.Connected("v1", 0))
        drive(0, 10, 20.0)
        home.load()
        val rec = home.onGetTemplate() as GridTemplate
        @Suppress("DEPRECATION") val title = rec.title.toString()
        assertTrue(title.startsWith("Recording · ") && title.endsWith(" mi"), title)
        assertTrue(title.length <= CarLimits.TITLE_MAX)
        assertEquals("Stop trip", rec.actionStrip!!.actions.single().title.toString())
    }

    @Test fun homeTilesOpenTheirScreens() = runBlocking {
        val home = HomeScreen(car, model)
        ScreenController(home).moveToState(Lifecycle.State.CREATED)
        home.load()
        val items = (home.onGetTemplate() as GridTemplate).singleList!!.items.map { it as GridItem }
        assertEquals(listOf("Fuel", "Expense", "Note", "Purpose", "Odometer", "Car"), items.map { it.title.toString() })
        val done = object : androidx.car.app.OnDoneCallback {}
        listOf(0, 4, 5).forEach { items[it].onClickDelegate!!.sendClick(done) }
        val pushed = car.getCarService(TestScreenManager::class.java).screensPushed.filter { it !== home }
        assertTrue(pushed[0] is FuelScreen)
        assertEquals("Odometer", (pushed[1] as NumberScreen).title)
        assertTrue(pushed[2] is VehicleScreen)
    }

    @Test fun homeBeforeLoadingShowsTheLoadingGrid() {
        assertTrue((HomeScreen(car, model).onGetTemplate() as GridTemplate).isLoading)
    }

    @Test fun presetsAreAListCappedAtTheListLimit() = runBlocking {
        val s = PresetScreen(car, model, PresetKind.EXPENSE)
        s.load()
        val t = s.onGetTemplate() as ListTemplate
        assertEquals(listOf("Parking", "Toll", "Car wash", "Tip"), t.singleList!!.items.map { (it as Row).title.toString() })

        model.store.setPresets(PresetKind.NOTE, (1..12).map { Preset("Client visit $it") })
        val many = PresetScreen(car, model, PresetKind.NOTE).apply { load() }.onGetTemplate() as ListTemplate
        assertEquals(CarLimits.list(car), many.singleList!!.items.size)
    }

    @Test fun vehicleScreenListsCarsAndMarksTheOneInUse() = runBlocking {
        val s = VehicleScreen(car, model).apply { load() }
        val rows = (s.onGetTemplate() as ListTemplate).singleList!!.items.map { it as Row }
        assertTrue(rows.size <= CarLimits.list(car))
        assertEquals(listOf("GTI", "Tiguan"), rows.map { it.title.toString() })
        assertEquals("In use", rows[0].texts.single().toString())
    }

    @Test fun fuelWhileDrivingOffersOnlyTheOneTapStop() = runBlocking {
        model.speedMps = 20f
        assertFalse(model.parked)
        val driving = FuelScreen(car, model).apply { load() }.onGetTemplate() as MessageTemplate
        assertEquals(listOf("Fuel stop"), driving.actions.map { it.title.toString() })
        model.speedMps = 0f
        val parked = FuelScreen(car, model).apply { load() }.onGetTemplate() as MessageTemplate
        assertEquals(listOf("Fill up", "Fuel stop"), parked.actions.map { it.title.toString() })
    }

    @Test fun numberEntryIsParkedOnlyOnTheNumericKeyboard() = runBlocking {
        val snap = model.snapshot()
        model.speedMps = 15f
        assertTrue(odometerScreen(car, model, snap).onGetTemplate() is MessageTemplate)
        model.speedMps = null // the car sends no speed: the host's own keyboard lock applies
        val t = odometerScreen(car, model, snap).onGetTemplate() as SignInTemplate
        val m = t.signInMethod as InputSignInMethod
        assertEquals(InputSignInMethod.KEYBOARD_NUMBER, m.keyboardType)
        assertEquals("12345", m.defaultValue?.toString())
        val keep = NumberScreen(car, model, "Odometer", "Odometer", "12345", keep = true, parse = ::positive) {}.onGetTemplate() as SignInTemplate
        assertEquals(listOf("Keep"), keep.actions.map { it.title.toString() })
        @Suppress("DEPRECATION") assertTrue(keep.title.toString().length <= CarLimits.TITLE_MAX)
    }

    // ---- writes (Room + outbox) ----

    @Test fun fuelStopDraftAndFullFillUpGoThroughTheOutbox() = runBlocking {
        val stop = assertNotNull(model.saveFuelStop())
        assertEquals("gas", stop.categoryId)
        assertEquals(1_234_500L, stop.readingTicks)
        assertTrue(stop.readingEstimated)
        assertNull(stop.fuelQty)
        assertEquals(CarModel.FUEL_STOP_NOTE, stop.notes)

        val fill = assertNotNull(model.saveFuel(BigDecimal("11.234"), BigDecimal("3.499"), null))
        assertEquals("39.31", fill.cost) // 11.234 × 3.499 = 39.307766, as the web app rounds it
        assertEquals("11.234", fill.fuelQty)
        assertTrue(fill.readingEstimated) // "Keep" keeps the estimate
        assertEquals(listOf(stop.clientId, fill.clientId), repo.pending().map { it.clientId })
        assertTrue(repo.pending().all { it.kind == OpKind.UPSERT_ENTRY })
    }

    @Test fun costMatchesTheWebApp() {
        assertEquals("30.00", CarModel.cost(BigDecimal("10"), BigDecimal("3")))
        assertEquals("1.00", CarModel.cost(BigDecimal("1.005"), BigDecimal("1"))) // (1.005).toFixed(2) is "1.00" in JS too
    }

    @Test fun presetSavesAtOnceAndTakesAnAmountLater() = runBlocking {
        val e = assertNotNull(model.savePreset(PresetKind.EXPENSE, Preset("Parking")))
        assertEquals("Parking", e.description)
        assertEquals("info", e.categoryId)
        assertNull(e.cost)
        model.setAmount(e.clientId, BigDecimal("4.5"))
        assertEquals("4.50", db.entries().entry(e.clientId)!!.cost)
        assertEquals(2, repo.pending().size)
    }

    @Test fun purposeTogglesTheRecordingTrip() = runBlocking {
        assertNull(model.togglePurpose()) // no trip
        trips.handle(TripEvent.Connected("v1", 0))
        assertEquals(true, model.togglePurpose())
        assertEquals("biz", db.trips().active()!!.categoryId)
        assertEquals(false, model.togglePurpose())
        assertEquals("per", db.trips().active()!!.categoryId)
    }

    @Test fun switchingTheCarMovesTheBindingAndTheTrip() = runBlocking {
        trips.handle(TripEvent.Connected("v1", 0))
        model.switchVehicle("v2")
        assertEquals("v2", db.trips().active()!!.vehicleId)
        assertNull(db.refs().binding("v1"))
        assertEquals("AA:BB:CC:DD:EE:FF", db.refs().binding("v2")!!.btAddress)
        assertEquals("v2", model.vehicleId())
    }

    @Test fun odometerOnTheCarCalibratesTheEstimatedTrip() = runBlocking {
        db.entries().upsert(Entry(clientId = "true", vehicleId = "v1", categoryId = "info", occurredOn = "2026-12-01", readingTicks = 1_234_500))
        trips.handle(TripEvent.Connected("v1", 0))
        drive(0, 10, 20.0)
        trips.handle(TripEvent.Stop(10 * 60_000L))
        val trip = db.entries().log("v1").first().first { it.distanceSource != null }
        assertTrue(trip.readingEstimated)
        model.saveOdometer(1_235_300) // 8.0 mi since the true reading
        val fixed = db.entries().entry(trip.clientId)!!
        assertEquals(1_235_300L, fixed.readingTicks)
        assertFalse(fixed.readingEstimated)
        assertEquals("MANUAL", fixed.distanceSource)
        assertTrue(db.refs().binding("v1")!!.calibrationFactor > 1.0)
    }

    @Test fun odometerWithNothingEstimatedIsItsOwnReading() = runBlocking {
        model.saveOdometer(1_240_000)
        assertEquals(1_240_000L, db.entries().maxReading("v1"))
    }

    // ---- CarInfo ----

    @Test fun carInfoStatusIsStoredOnTheBinding() = runBlocking {
        assertEquals("Not checked yet", CarInfoStatus.describe(model.carInfoStatus()))
        assertEquals(CarInfoStatus.UNIMPLEMENTED, model.onMileage(CarValue.STATUS_UNIMPLEMENTED, null))
        assertEquals(CarInfoStatus.UNIMPLEMENTED, db.refs().binding("v1")!!.lastCarInfoStatus)
        assertEquals("Car does not share odometer", CarInfoStatus.describe(model.carInfoStatus()))
        model.onMileage(CarValue.STATUS_UNKNOWN, null) // a late "not yet" never hides the answer
        assertEquals(CarInfoStatus.UNIMPLEMENTED, db.refs().binding("v1")!!.lastCarInfoStatus)
        assertEquals(CarInfoStatus.UNAVAILABLE, model.onMileage(CarValue.STATUS_UNAVAILABLE, null))
        assertEquals("Car does not share odometer", CarInfoStatus.describe(model.carInfoStatus()))
        assertEquals(CarInfoStatus.UNAVAILABLE, model.onMileage(CarValue.STATUS_SUCCESS, null)) // success without a value
        assertEquals(CarInfoStatus.SUCCESS, model.onMileage(CarValue.STATUS_SUCCESS, 19_870.0))
        assertEquals("Car shares odometer", CarInfoStatus.describe(model.carInfoStatus()))
        val b = db.refs().binding("v1")!!
        assertEquals(1_234_665L, b.lastTrueReadingTicks) // 19 870 km = 12 346.65 mi
        val check = Health.checks(ctx, listOf(b)).single { it.label == Health.CAR_ODOMETER }
        assertTrue(check.ok && check.info)
        assertEquals("Car shares odometer", check.detail)
    }

    @Test fun carInfoWithoutABindingIsKeptForTheHealthCheck() = runBlocking {
        db.refs().deleteBinding("v1")
        model.onMileage(CarValue.STATUS_UNAVAILABLE, null)
        assertEquals(CarInfoStatus.UNAVAILABLE, model.store.lastStatus)
        assertEquals(CarInfoStatus.UNAVAILABLE, model.carInfoStatus())
    }

    @Test fun carOdometerDuringTheTripMakesItACarTripAndRecalibrates() = runBlocking {
        clock = 0
        trips.handle(TripEvent.Connected("v1", 0))
        model.onMileage(CarValue.STATUS_SUCCESS, 20_000.0)
        drive(0, 10, 20.0) // 12 km of GPS
        clock = 10 * 60_000L
        model.onMileage(CarValue.STATUS_SUCCESS, 20_012.3)
        val id = db.trips().active()!!.clientId
        trips.handle(TripEvent.Stop(10 * 60_000L))
        val e = db.entries().entry(id)!!
        assertEquals("CAR", e.distanceSource)
        assertFalse(e.readingEstimated)
        assertEquals(1_242_742L, e.startReadingTicks) // 20 000 km
        assertEquals(1_243_507L, e.readingTicks) // 20 012.3 km
        val b = db.refs().binding("v1")!!
        assertEquals(1_243_507L, b.lastTrueReadingTicks)
        assertTrue(b.calibrationFactor > 1.0) // 12.3 km true against ~12 km GPS
        assertNull(model.store.reading(id))
    }

    @Test fun aStaleCarReadingFallsBackToGps() = runBlocking {
        clock = 0
        trips.handle(TripEvent.Connected("v1", 0))
        model.onMileage(CarValue.STATUS_SUCCESS, 20_000.0) // the car app was open only at the start
        drive(0, 20, 20.0)
        val id = db.trips().active()!!.clientId
        trips.handle(TripEvent.Stop(20 * 60_000L))
        assertEquals("GPS", db.entries().entry(id)!!.distanceSource)
    }
}
