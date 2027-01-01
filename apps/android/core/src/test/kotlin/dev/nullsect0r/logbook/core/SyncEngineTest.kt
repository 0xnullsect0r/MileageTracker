package dev.nullsect0r.logbook.core

import dev.nullsect0r.logbook.core.sync.CategoryDto
import dev.nullsect0r.logbook.core.sync.EntryDto
import dev.nullsect0r.logbook.core.sync.LogbookApi
import dev.nullsect0r.logbook.core.sync.OpKind
import dev.nullsect0r.logbook.core.sync.OutboxOp
import dev.nullsect0r.logbook.core.sync.SyncEngine
import dev.nullsect0r.logbook.core.sync.SyncStore
import dev.nullsect0r.logbook.core.sync.VehicleDto
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncEngineTest {
    private lateinit var server: MockWebServer
    private val store = FakeStore()
    private val served = mutableMapOf<String, String>() // clientId -> last body, the server's "table"
    private val script = ArrayDeque<MockResponse>()      // forced responses for PUTs, in order

    @Before fun up() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                assertEquals("Bearer tok", request.getHeader("Authorization"))
                return when {
                    request.method == "PUT" && path.startsWith("/api/v1/entries/") -> script.removeFirstOrNull() ?: run {
                        val id = path.removePrefix("/api/v1/entries/")
                        served[id] = request.body.clone().readUtf8()
                        MockResponse().setBody(served[id]!!.replace("}", ""","id":"srv-$id","updatedAt":"2026-12-31T10:00:00Z"}"""))
                    }
                    request.method == "DELETE" -> MockResponse().setResponseCode(204)
                    path.startsWith("/api/v1/entries") -> MockResponse().setBody("""{"entries":[{"clientId":"w1","vehicleId":"v","occurredOn":"2026-12-30","deletedAt":"2026-12-31T09:00:00Z"}],"serverTime":"2026-12-31T10:00:01Z"}""")
                    path == "/api/v1/vehicles" -> MockResponse().setBody("""{"vehicles":[{"id":"v","name":"GTI","latestReadingTicks":1234500}]}""")
                    path == "/api/v1/categories" -> MockResponse().setBody("""[{"id":"c","name":"Personal","kind":"TRIP"}]""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun down() = server.shutdown()

    private fun engine() = SyncEngine(LogbookApi({ server.url("/").toString() }, { "tok" }), store)

    private fun entry(id: String) = EntryDto(clientId = id, vehicleId = "v", occurredOn = "2026-12-31", readingTicks = 100, distanceSource = "GPS", readingEstimated = true, cost = "12.50")

    @Test fun pushesOutboxInOrderThenPulls() = runTest {
        store.add(OpKind.UPSERT_ENTRY, entry("a"))
        store.add(OpKind.UPSERT_ENTRY, entry("b"))
        store.add(OpKind.DELETE_ENTRY, entry("c"))
        store.add(OpKind.UPSERT_ENTRY, entry("d"))
        assertEquals(SyncEngine.Result.OK, engine().run())
        val calls = List(server.requestCount) { server.takeRequest() }.map { "${it.method} ${it.path}" }
        assertEquals(
            listOf("PUT /api/v1/entries/a", "PUT /api/v1/entries/b", "DELETE /api/v1/entries/c", "PUT /api/v1/entries/d",
                "GET /api/v1/places", "GET /api/v1/entries", "GET /api/v1/vehicles", "GET /api/v1/categories"),
            calls.map { it.substringBefore('?') },
        )
        assertTrue(store.ops.isEmpty())
        assertEquals("srv-a", store.stored["a"]?.id)
        assertEquals("2026-12-31T10:00:01Z", store.serverTime)
        assertEquals(listOf("w1"), store.pulledIds)
        assertEquals(1234500L, store.vehicles.single().latestReadingTicks)
        // Second pass sends the last server time and skips the fresh refs.
        engine().run()
        assertEquals("/api/v1/places", server.takeRequest().path) // 404 here: a server without places
        assertEquals("/api/v1/entries?since=2026-12-31T10%3A00%3A01Z", server.takeRequest().path)
        assertEquals(2, server.requestCount - 8)
    }

    @Test fun retryAfterFailureResendsTheSameClientIdAndKeepsOrder() = runTest {
        store.add(OpKind.UPSERT_ENTRY, entry("a"))
        store.add(OpKind.UPSERT_ENTRY, entry("b"))
        script += MockResponse().setResponseCode(503)
        assertEquals(SyncEngine.Result.RETRY, engine().run())
        assertEquals(1, server.requestCount) // stopped at the first failure: b never jumped ahead
        assertEquals(listOf("a", "b"), store.ops.map { it.clientId })
        assertEquals(1, store.ops.first().attempts)

        assertEquals(SyncEngine.Result.OK, engine().run())
        val first = server.takeRequest()
        val retry = server.takeRequest()
        assertEquals(first.path, retry.path)
        assertEquals(first.body.readUtf8(), retry.body.readUtf8())
        assertEquals(setOf("a", "b"), served.keys) // one row per clientId on the server
        assertTrue(store.ops.isEmpty())
    }

    @Test fun conflictKeepsServerCopy() = runTest {
        store.add(OpKind.UPSERT_ENTRY, entry("a").copy(baseUpdatedAt = "2026-12-01T00:00:00Z"))
        store.add(OpKind.UPSERT_ENTRY, entry("b"))
        script += MockResponse().setResponseCode(409).setBody("""{"error":"Edited on the web since your copy.","code":"conflict","entry":{"clientId":"a","vehicleId":"v","occurredOn":"2026-12-31","readingTicks":999,"updatedAt":"2026-12-31T08:00:00Z"}}""")
        assertEquals(SyncEngine.Result.OK, engine().run())
        assertEquals(999L, store.conflicts["a"]?.readingTicks)
        assertTrue(store.ops.isEmpty())
        assertEquals(setOf("b"), served.keys)
    }

    @Test fun unauthorizedStops() = runTest {
        store.add(OpKind.UPSERT_ENTRY, entry("a"))
        script += MockResponse().setResponseCode(401)
        assertEquals(SyncEngine.Result.UNAUTHORIZED, engine().run())
        assertEquals(1, store.ops.size)
    }

    @Test fun validationErrorIsKeptAndSkipped() = runTest {
        store.add(OpKind.UPSERT_ENTRY, entry("a"))
        store.add(OpKind.UPSERT_ENTRY, entry("b"))
        script += MockResponse().setResponseCode(422).setBody("""{"error":"Choose a category."}""")
        assertEquals(SyncEngine.Result.OK, engine().run())
        assertTrue(store.errors["a"]!!.contains("Choose a category."))
        assertEquals(setOf("b"), served.keys)
    }
}

class FakeStore : SyncStore {
    val ops = mutableListOf<OutboxOp>()
    val bodies = mutableMapOf<String, EntryDto>()
    val stored = mutableMapOf<String, EntryDto>()
    val conflicts = mutableMapOf<String, EntryDto>()
    val errors = mutableMapOf<String, String>()
    var serverTime: String? = null
    var pulledIds = listOf<String>()
    var vehicles = listOf<VehicleDto>()
    var refsAt: Long? = null
    private var seq = 0L

    fun add(kind: OpKind, e: EntryDto) { bodies[e.clientId] = e; ops += OutboxOp(++seq, kind, e.clientId) }

    override suspend fun pending() = ops.toList()
    override suspend fun entryFor(clientId: String) = bodies[clientId]
    override suspend fun pushed(op: OutboxOp, stored: EntryDto?) { ops.removeAll { it.id == op.id }; stored?.let { this.stored[op.clientId] = it } }
    override suspend fun conflict(op: OutboxOp, server: EntryDto?) { ops.removeAll { it.id == op.id }; server?.let { conflicts[op.clientId] = it } }
    override suspend fun rejected(op: OutboxOp, message: String) { ops.removeAll { it.id == op.id }; errors[op.clientId] = message }
    override suspend fun attempted(op: OutboxOp) { val i = ops.indexOfFirst { it.id == op.id }; ops[i] = ops[i].copy(attempts = ops[i].attempts + 1) }
    override suspend fun lastServerTime() = serverTime
    override suspend fun pulled(entries: List<EntryDto>, serverTime: String) { pulledIds = entries.map { it.clientId }; this.serverTime = serverTime }
    override suspend fun refsFetchedAt() = refsAt
    override suspend fun saveRefs(vehicles: List<VehicleDto>, categories: List<CategoryDto>, at: Long) { this.vehicles = vehicles; refsAt = at }
}

class EntryDtoContractTest {
    @Test fun matchesServerBody() {
        val json = dev.nullsect0r.logbook.core.sync.ApiJson.encodeToString(EntryDto.serializer(),
            EntryDto(clientId = "c", vehicleId = "v", categoryId = "k", occurredOn = "2026-12-31", pricePerUnit = "3.499"))
        assertTrue(json.contains("\"pricePerUnit\":\"3.499\""))
        assertTrue(!json.contains("baseUpdatedAt")) // omitted on a first upload
        assertTrue(json.contains("\"source\":\"android\""))
        val back = LogbookApi.parseEntry("""{"entry":{"id":"x","clientId":"c","vehicleId":"v","categoryId":"k","occurredOn":"2026-12-31","cost":"12.50","fuelQty":3.5,"distanceTicks":1240,"economyTicksPerUnit":3120.5,"deletedAt":null}}""")
        assertEquals("3.5", back.fuelQty)
        assertEquals(1240L, back.distanceTicks)
    }
}
