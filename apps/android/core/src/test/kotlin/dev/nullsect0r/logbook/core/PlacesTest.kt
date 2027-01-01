package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.places.PlaceAutoFill
import dev.nullsect0r.logbook.core.places.PlaceMatcher
import dev.nullsect0r.logbook.core.places.PlacePoint
import dev.nullsect0r.logbook.core.places.TripText
import dev.nullsect0r.logbook.core.sync.ApiJson
import dev.nullsect0r.logbook.core.sync.CategoryDto
import dev.nullsect0r.logbook.core.sync.EntryDto
import dev.nullsect0r.logbook.core.sync.LogbookApi
import dev.nullsect0r.logbook.core.sync.OpKind
import dev.nullsect0r.logbook.core.sync.OutboxOp
import dev.nullsect0r.logbook.core.sync.PlaceDto
import dev.nullsect0r.logbook.core.sync.SyncEngine
import dev.nullsect0r.logbook.core.sync.SyncStore
import dev.nullsect0r.logbook.core.sync.VehicleDto
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Points about 100 m apart going north: 0.0009° of latitude ≈ 100 m. */
private const val M100 = 0.0009

class PlaceMatcherTest {
    private val home = PlacePoint("h", "Home", 40.0, -75.0)
    private val school = PlacePoint("s", "School", 40.05, -75.0)

    @Test fun matchesInsideTheDefaultRadius() {
        assertEquals(home, PlaceMatcher.match(40.0 + M100, -75.0, listOf(home, school)))
        assertNull(PlaceMatcher.match(40.0 + 2 * M100, -75.0, listOf(home, school))) // ~200 m > 150 m
        assertNull(PlaceMatcher.match(null, -75.0, listOf(home)))
    }

    @Test fun globalDefaultAndPerPlaceOverride() {
        val p = 40.0 + 2 * M100 // ~200 m from home
        assertEquals(home, PlaceMatcher.match(p, -75.0, listOf(home), defaultRadiusM = 250))
        assertEquals("h", PlaceMatcher.match(p, -75.0, listOf(home.copy(radiusM = 300)))?.id)
        assertNull(PlaceMatcher.match(40.0 + M100, -75.0, listOf(home.copy(radiusM = 50)), defaultRadiusM = 1000)) // override beats the default
        assertEquals(50, PlaceMatcher.clampDefault(10)); assertEquals(1000, PlaceMatcher.clampDefault(5000))
    }

    @Test fun overlappingRadiiNearestWins() {
        val shop = PlacePoint("shop", "Shop", 40.0 + 3 * M100, -75.0, radiusM = 500)
        // 100 m from home, 200 m from the shop: both contain it, home is nearer.
        assertEquals(home, PlaceMatcher.match(40.0 + M100, -75.0, listOf(shop, home)))
        // 250 m from home (outside 150 m), 50 m from the shop.
        assertEquals(shop, PlaceMatcher.match(40.0 + 2.5 * M100, -75.0, listOf(home, shop)))
    }

    @Test fun equalDistanceSmallerRadiusWins() {
        val big = PlacePoint("big", "Campus", 40.0, -75.0, radiusM = 800)
        val small = PlacePoint("small", "Library", 40.0, -75.0, radiusM = 60)
        assertEquals(small, PlaceMatcher.match(40.0, -75.0, listOf(big, small)))
        assertEquals(small, PlaceMatcher.match(40.0, -75.0, listOf(small, big)))
    }
}

class PlaceAutoFillTest {
    private val home = PlacePoint("h", "Home", 40.0, -75.0)
    private val school = PlacePoint("s", "School", 40.05, -75.0)

    @Test fun bothEnds() =
        assertEquals(TripText("School", "From Home to School"), PlaceAutoFill.fill(home, school, "1 Elm St", "2 Oak Ave"))

    @Test fun endOnly() {
        assertEquals(TripText("School", "To School"), PlaceAutoFill.fill(null, school))
        assertEquals(TripText("School", "To School from 1 Elm St"), PlaceAutoFill.fill(null, school, startAddress = "1 Elm St"))
    }

    @Test fun startOnly() {
        assertEquals(TripText("2 Oak Ave", "From Home"), PlaceAutoFill.fill(home, null, endAddress = "2 Oak Ave"))
        assertEquals(TripText(null, "From Home"), PlaceAutoFill.fill(home, null, endAddress = " "))
    }

    @Test fun none() = assertNull(PlaceAutoFill.fill(null, null, "1 Elm St", "2 Oak Ave"))

    @Test fun userEditedTextIsUntouched() {
        val typed = TripText("Dentist", "Check-up")
        assertEquals(typed, PlaceAutoFill.apply(typed, handEdited = true, fill = PlaceAutoFill.fill(home, school)))
        assertEquals(TripText("School", "From Home to School"), PlaceAutoFill.apply(TripText(null, null), handEdited = false, fill = PlaceAutoFill.fill(home, school)))
        // Re-matched after the place was deleted: our old text goes back to blank.
        assertEquals(TripText(null, null), PlaceAutoFill.apply(TripText("School", "To School"), handEdited = false, fill = null))
    }

    @Test fun notificationRoute() {
        assertEquals("Home → School", PlaceAutoFill.route(home, school))
        assertEquals("From Home", PlaceAutoFill.route(home, null))
        assertEquals("To School", PlaceAutoFill.route(null, school))
        assertNull(PlaceAutoFill.route(null, null))
    }
}

class PlacesSyncTest {
    private lateinit var server: MockWebServer
    private val store = PlaceStore()
    private val placesOnServer = mutableMapOf<String, String>()
    private var placesEndpoint = true

    @Before fun up() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                return when {
                    path.startsWith("/api/v1/places") && !placesEndpoint -> MockResponse().setResponseCode(404)
                    request.method == "PUT" && path.startsWith("/api/v1/places/") -> {
                        val id = path.removePrefix("/api/v1/places/")
                        val body = request.body.readUtf8()
                        placesOnServer[id] = body
                        MockResponse().setBody("""{"place":${body.dropLast(1)},"id":"$id","updatedAt":"2026-12-31T10:00:00Z"}}""")
                    }
                    request.method == "DELETE" && path.startsWith("/api/v1/places/") -> MockResponse().setResponseCode(404) // already gone
                    request.method == "PUT" && path.startsWith("/api/v1/entries/") -> {
                        val body = request.body.readUtf8()
                        // The server's rule: an entry naming a place it hasn't seen is a 400.
                        val named = ApiJson.parseToJsonElement(body).jsonObject["endPlaceId"]?.toString()?.trim('"')
                        if (named != null && named !in placesOnServer) MockResponse().setResponseCode(400).setBody("""{"error":"Unknown place"}""")
                        else MockResponse().setBody(body)
                    }
                    path.startsWith("/api/v1/places") -> MockResponse().setBody(
                        """{"places":[{"id":"w","name":"Work","lat":40.1,"lng":-75.1,"radiusM":null,"updatedAt":"2026-12-31T09:00:00Z"},
                           {"id":"gone","name":"Old","lat":1.0,"lng":2.0,"deletedAt":"2026-12-31T09:30:00Z"}],"serverTime":"2026-12-31T10:00:01Z"}""")
                    path.startsWith("/api/v1/entries") -> MockResponse().setBody("""{"entries":[],"serverTime":"2026-12-31T10:00:01Z"}""")
                    path == "/api/v1/vehicles" -> MockResponse().setBody("[]")
                    path == "/api/v1/categories" -> MockResponse().setBody("[]")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun down() = server.shutdown()

    private fun engine() = SyncEngine(LogbookApi({ server.url("/").toString() }, { "tok" }), store)

    @Test fun placesPushBeforeEntriesEvenWhenQueuedLater() = runTest {
        // The trip was queued first; "Save end as place" queued the place after it.
        store.addEntry(EntryDto(clientId = "t1", vehicleId = "v", occurredOn = "2026-12-31", endLat = 40.05, endLng = -75.0, endPlaceId = "p1"))
        store.addPlace(PlaceDto("p1", "School", 40.05, -75.0, radiusM = null))
        store.ops += OutboxOp(99, OpKind.DELETE_PLACE, "old")
        assertEquals(SyncEngine.Result.OK, engine().run())
        val calls = List(server.requestCount) { server.takeRequest() }
        assertEquals(
            listOf("PUT /api/v1/places/p1", "DELETE /api/v1/places/old", "PUT /api/v1/entries/t1", "GET /api/v1/places", "GET /api/v1/entries"),
            calls.take(5).map { "${it.method} ${it.path!!.substringBefore('?')}" },
        )
        assertTrue(store.errors.isEmpty(), "no 400 for the entry: ${store.errors}")
        assertTrue(store.ops.isEmpty())
        // The PUT body: name, lat, lng and an explicit null radius (the global default).
        val body = ApiJson.parseToJsonElement(placesOnServer.getValue("p1")).jsonObject
        assertEquals(setOf("name", "lat", "lng", "radiusM"), body.keys)
        assertEquals("null", body["radiusM"].toString())
        // Pulled with tombstones, and the places clock is kept apart from the entries'.
        assertEquals(listOf("w", "gone"), store.pulled.map { it.id })
        assertEquals("2026-12-31T09:30:00Z", store.pulled.last().deletedAt)
        assertEquals("2026-12-31T10:00:01Z", store.placesTime)
    }

    @Test fun serverWithoutPlacesKeepsThemQueuedAndStillSyncsEntries() = runTest {
        placesEndpoint = false
        store.addPlace(PlaceDto("p1", "School", 40.05, -75.0))
        store.addEntry(EntryDto(clientId = "t1", vehicleId = "v", occurredOn = "2026-12-31"))
        assertEquals(SyncEngine.Result.OK, engine().run())
        assertEquals(listOf("p1"), store.ops.map { it.clientId })
        assertEquals(1, store.ops.single().attempts)
        assertTrue("t1" in store.pushedEntries)
        assertEquals(true, store.missing) // the health check says the server lacks places
        placesEndpoint = true
        engine().run()
        assertEquals(false, store.missing)
    }
}

private class PlaceStore : SyncStore {
    val ops = mutableListOf<OutboxOp>()
    val entries = mutableMapOf<String, EntryDto>()
    val places = mutableMapOf<String, PlaceDto>()
    val errors = mutableMapOf<String, String>()
    val pushedEntries = mutableListOf<String>()
    var pulled = listOf<PlaceDto>()
    var placesTime: String? = null
    private var seq = 0L

    fun addEntry(e: EntryDto) { entries[e.clientId] = e; ops += OutboxOp(++seq, OpKind.UPSERT_ENTRY, e.clientId) }
    fun addPlace(p: PlaceDto) { places[p.id] = p; ops += OutboxOp(++seq, OpKind.UPSERT_PLACE, p.id) }

    override suspend fun pending() = ops.toList()
    override suspend fun entryFor(clientId: String) = entries[clientId]
    override suspend fun pushed(op: OutboxOp, stored: EntryDto?) { ops.removeAll { it.id == op.id }; pushedEntries += op.clientId }
    override suspend fun conflict(op: OutboxOp, server: EntryDto?) { ops.removeAll { it.id == op.id } }
    override suspend fun rejected(op: OutboxOp, message: String) { ops.removeAll { it.id == op.id }; errors[op.clientId] = message }
    override suspend fun attempted(op: OutboxOp) { val i = ops.indexOfFirst { it.id == op.id }; ops[i] = ops[i].copy(attempts = ops[i].attempts + 1) }
    override suspend fun lastServerTime(): String? = null
    override suspend fun pulled(entries: List<EntryDto>, serverTime: String) {}
    override suspend fun refsFetchedAt(): Long? = null
    override suspend fun saveRefs(vehicles: List<VehicleDto>, categories: List<CategoryDto>, at: Long) {}
    override suspend fun placeFor(id: String) = places[id]
    override suspend fun placePushed(op: OutboxOp, stored: PlaceDto?) { ops.removeAll { it.id == op.id } }
    override suspend fun placesServerTime() = placesTime
    var missing: Boolean? = null
    override suspend fun placesMissing(missing: Boolean) { this.missing = missing }
    override suspend fun pulledPlaces(places: List<PlaceDto>, serverTime: String) { pulled = places; placesTime = serverTime }
}
