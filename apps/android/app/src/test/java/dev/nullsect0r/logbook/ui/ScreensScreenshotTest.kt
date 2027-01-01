package dev.nullsect0r.logbook.ui

import kotlinx.coroutines.cancel
import android.app.Application
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import dev.nullsect0r.logbook.Graph
import dev.nullsect0r.logbook.LocalGraph
import dev.nullsect0r.logbook.Tabs
import dev.nullsect0r.logbook.Updates
import dev.nullsect0r.logbook.data.CarBinding
import dev.nullsect0r.logbook.data.Category
import dev.nullsect0r.logbook.data.Entry
import dev.nullsect0r.logbook.data.LogbookDb
import dev.nullsect0r.logbook.data.Place
import dev.nullsect0r.logbook.data.Vehicle
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.LogbookTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.util.Locale
import java.util.TimeZone

/**
 * The phone screens (PLAN §10 M3) at 360 and 411 dp, light and dark, rendered on the JVM
 * (Robolectric, native graphics) and compared with the PNGs in src/test/screenshots by Roborazzi.
 * Each screen is the real composable on an in-memory database with fixed data.
 *
 *   record: ./gradlew :app:recordRoborazziGithubDebug    verify: ./gradlew :app:verifyRoborazziGithubDebug
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h2200dp-xxhdpi")
class ScreensScreenshotTest(private val width: Int, private val dark: Boolean) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}dp dark={1}")
        fun params() = listOf(arrayOf<Any>(360, false), arrayOf<Any>(411, false), arrayOf<Any>(360, true), arrayOf<Any>(411, true))
    }

    @get:Rule val compose = createComposeRule()
    private val fx = Fixtures()

    @Before fun up() = fx.up()
    @After fun down() = fx.down()

    private val suffix get() = "${width}dp_${if (dark) "dark" else "light"}"

    private fun show(tall: Boolean = false, height: Int? = null, content: @Composable ColumnScope.() -> Unit) =
        fx.show(compose, width, height ?: if (tall) 1150 else if (width == 360) 800 else 891, dark, largeText = false, content)

    @Test fun log() {
        show { Shell("log") { LogScreen(onOpen = {}) } }
        fx.waitFor(compose, "Oil change")
        fx.shot(compose, "log_$suffix")
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun addFuel() {
        show(tall = true) { EntryScreen(null, EntryKind.FUEL, onDone = {}, today = LocalDate.of(2026, 12, 31)) }
        fx.waitFor(compose, "Add fuel")
        // Price and quantity typed: the cost fills itself (two of three).
        val boxes = compose.onAllNodes(hasSetTextAction())
        boxes[1].performTextInput("48246")
        boxes[2].performTextInput("3.279")
        boxes[3].performTextInput("11.2")
        fx.waitFor(compose, "36.72")
        fx.shot(compose, "add_fuel_$suffix")
    }

    @Test fun tripDetail() {
        show(tall = true) { EntryScreen("t3", onDone = {}) }
        fx.waitFor(compose, "Car odometer")
        fx.shot(compose, "trip_detail_$suffix")
    }

    @Test fun places() {
        show { PlacesScreen(onOpen = {}) }
        fx.waitFor(compose, "School")
        fx.shot(compose, "places_$suffix")
    }

    @Test fun cars() {
        show(tall = true) { Shell("cars") { CarsScreen() } }
        fx.waitFor(compose, "Bound to GTI Bluetooth")
        fx.waitFor(compose, "Personal") // purposes load after the bindings
        fx.shot(compose, "cars_$suffix")
    }

    @Test fun settings() {
        runBlocking { fx.graph.settings.setPlacesMissing(true) } // an older server: the health check says so
        show(height = 1750) { Shell("settings") { SettingsScreen(onSignedOut = {}) } }
        fx.waitFor(compose, "Server places")
        fx.shot(compose, "settings_$suffix")
    }

    @Test fun backgroundLocation() {
        show { BackgroundLocationScreen(onContinue = {}, onNotNow = {}) }
        fx.waitFor(compose, "What leaves the phone")
        fx.shot(compose, "background_location_$suffix")
    }
}

/** Log with large text (the server's `largeText`): type and touch targets a quarter larger. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h2200dp-xxhdpi")
class LargeTextScreenshotTest(private val width: Int) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}dp")
        fun params() = listOf(arrayOf<Any>(360), arrayOf<Any>(411))
    }

    @get:Rule val compose = createComposeRule()
    private val fx = Fixtures()

    @Before fun up() = fx.up()
    @After fun down() = fx.down()

    @Test fun logLargeText() {
        fx.show(compose, width, if (width == 360) 800 else 891, dark = false, largeText = true) { Shell("log") { LogScreen(onOpen = {}) } }
        fx.waitFor(compose, "Oil change")
        fx.shot(compose, "log_large_${width}dp_light")
    }
}

/** The app's chrome around a tab: top bar with the vehicle switcher, the screen, the tabs. */
@Composable
private fun ColumnScope.Shell(route: String, content: @Composable () -> Unit) {
    TopBar()
    Box(Modifier.weight(1f)) { content() }
    Tabs(route) {}
}

private const val FRAME = "frame"

private class Fixtures {
    val ctx: Application = ApplicationProvider.getApplicationContext()
    lateinit var db: LogbookDb
    lateinit var graph: Graph
    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005f))

    fun up() = runBlocking {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        Locale.setDefault(Locale.US)
        Updates.checkOnOpen = false
        ctx.getSharedPreferences("car", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(ctx, LogbookDb::class.java).allowMainThreadQueries().build()
        graph = Graph(ctx, db)
        val s = graph.settings
        s.setUser("ari@example.com", "Ari", largeText = false)
        s.setActiveVehicle("gti")
        s.setPlacesMissing(false)
        s.setPlaceRadius(150)
        db.refs().upsertVehicles(listOf(
            Vehicle("gti", "GTI", "DISTANCE", "MI", "WHOLE", 4_823_100, 0),
            Vehicle("tig", "Tiguan", "DISTANCE", "MI", "TENTHS", 2_104_550, 1),
        ))
        db.refs().upsertCategories(listOf(
            Category("biz", null, "B", "Business", "TRIP", true, null, 0),
            Category("per", null, "P", "Personal", "TRIP", false, null, 1),
            Category("gas", null, "G", "Gas", "FUEL", false, null, 2),
            Category("svc", null, "S", "Service", "SERVICE", false, null, 3),
            Category("note", null, "N", "Parking & tolls", "NOTE", false, null, 4),
        ))
        db.refs().upsertBinding(CarBinding("gti", "AA:BB:CC:DD:EE:FF", "GTI Bluetooth", 7, "biz", lastCarInfoStatus = "SUCCESS",
            calibrationFactor = 1.024, lastTrueReadingTicks = 4_823_100, lastTrueReadingAt = 0))
        db.places().upsert(Place("home", "Home", 45.5122, -122.6587))
        db.places().upsert(Place("school", "Lincoln High", 45.5190, -122.6900, radiusM = 200))
        db.places().upsert(Place("office", "Office", 45.5231, -122.6814))
        db.entries().upsertAll(listOf(
            Entry(
                clientId = "t3", serverId = "s3", vehicleId = "gti", categoryId = "biz", occurredOn = "2026-12-30",
                readingTicks = 4_823_100, startReadingTicks = 4_822_040, distanceTicks = 1_060, distanceSource = "CAR",
                startedAt = "2026-12-30T16:02:00Z", endedAt = "2026-12-30T16:31:00Z", description = "Lincoln High", notes = "From Home to Lincoln High",
                startLat = 45.5122, startLng = -122.6587, endLat = 45.5190, endLng = -122.6900, startPlaceId = "home", endPlaceId = "school",
                startAddress = "2210 SE Ankeny St, Portland", endAddress = "1600 SW Salmon St, Portland",
            ),
            Entry(
                clientId = "t2", vehicleId = "gti", categoryId = "per", occurredOn = "2026-12-29", readingTicks = 4_822_040, startReadingTicks = 4_820_710,
                distanceTicks = 1_330, distanceSource = "GPS", readingEstimated = true, gpsMeters = 20_900, dirty = true,
                startedAt = "2026-12-29T22:10:00Z", endedAt = "2026-12-29T22:41:00Z", description = "Costco",
            ),
            Entry(clientId = "f1", serverId = "s1", vehicleId = "gti", categoryId = "gas", occurredOn = "2026-12-28", readingTicks = 4_820_710,
                fuelQty = "11.2", pricePerUnit = "3.279", cost = "36.72", vendor = "Fred Meyer"),
            Entry(
                clientId = "t1", serverId = "s0", vehicleId = "gti", categoryId = "biz", occurredOn = "2026-12-27", readingTicks = 4_819_950, startReadingTicks = 4_818_200,
                distanceTicks = 1_750, distanceSource = "MANUAL", startedAt = "2026-12-27T17:00:00Z", endedAt = "2026-12-27T17:38:00Z", handEdited = true,
            ),
            Entry(clientId = "s2", serverId = "s2", vehicleId = "gti", categoryId = "svc", occurredOn = "2026-12-20", readingTicks = 4_815_000,
                description = "Oil change", cost = "64.00", vendor = "Bob's Garage"),
        ))
    }

    // The composition outlives @After (the compose rule disposes it later), so closing the
    // database here raced its last queries. Stop background work; the in-memory db is dropped with the test.
    fun down() = graph.scope.cancel()

    fun show(compose: androidx.compose.ui.test.junit4.ComposeContentTestRule, width: Int, height: Int, dark: Boolean, largeText: Boolean, content: @Composable ColumnScope.() -> Unit) {
        if (largeText) runBlocking { graph.settings.setLargeText(true) }
        compose.setContent {
            CompositionLocalProvider(LocalGraph provides graph) {
                LogbookTheme(largeText = largeText, dark = dark) {
                    Column(Modifier.width(width.dp).height(height.dp).background(LocalPalette.current.paper).testTag(FRAME), content = content)
                }
            }
        }
    }

    /** Room answers on its own threads; wait until the screen shows [text]. */
    fun waitFor(compose: androidx.compose.ui.test.junit4.ComposeContentTestRule, text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    fun shot(compose: androidx.compose.ui.test.junit4.ComposeContentTestRule, name: String) {
        compose.waitForIdle()
        compose.onNodeWithTag(FRAME).captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }
}
