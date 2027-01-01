package dev.nullsect0r.logbook.core.sync

import java.io.IOException

enum class OpKind { UPSERT_ENTRY, DELETE_ENTRY }

data class OutboxOp(val id: Long, val kind: OpKind, val clientId: String, val attempts: Int = 0)

/** What the sync engine needs from local storage (Room on the phone, a fake in tests). */
interface SyncStore {
    /** Pending operations, oldest first. */
    suspend fun pending(): List<OutboxOp>
    suspend fun entryFor(clientId: String): EntryDto?
    suspend fun pushed(op: OutboxOp, stored: EntryDto?)
    /** Edited on the web after our base: keep the server copy and mark it. */
    suspend fun conflict(op: OutboxOp, server: EntryDto?)
    /** A permanent rejection (4xx): drop the op and keep the error on the entry. */
    suspend fun rejected(op: OutboxOp, message: String)
    suspend fun attempted(op: OutboxOp)
    suspend fun lastServerTime(): String?
    suspend fun pulled(entries: List<EntryDto>, serverTime: String)
    suspend fun refsFetchedAt(): Long?
    suspend fun saveRefs(vehicles: List<VehicleDto>, categories: List<CategoryDto>, at: Long)
}

/**
 * One sync pass (PLAN §5): push the outbox in order, then pull changes since the last server
 * time, then refresh vehicles and categories if older than an hour. Idempotency comes from the
 * clientId, so a retry after a lost response never duplicates.
 */
class SyncEngine(
    private val api: LogbookApi,
    private val store: SyncStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val refsMaxAgeMs: Long = 60 * 60_000L,
) {
    enum class Result { OK, RETRY, UNAUTHORIZED,
        /** 403 code=must_change_password: the web wants a new password first. */
        MUST_CHANGE_PASSWORD }

    suspend fun run(): Result {
        try {
            for (op in store.pending()) {
                when (val r = push(op)) {
                    Result.OK -> Unit
                    else -> return r
                }
            }
            val page = api.entriesSince(store.lastServerTime())
            store.pulled(page.entries, page.serverTime)
            val fetched = store.refsFetchedAt()
            if (fetched == null || now() - fetched > refsMaxAgeMs) store.saveRefs(api.vehicles(), api.categories(), now())
            return Result.OK
        } catch (e: ApiException) {
            return authResult(e) ?: Result.RETRY
        } catch (e: IOException) {
            return Result.RETRY
        } catch (e: kotlinx.serialization.SerializationException) {
            return Result.RETRY
        }
    }

    private fun authResult(e: ApiException): Result? = when {
        e.code == 401 -> Result.UNAUTHORIZED
        e.code == 403 && e.body?.contains("must_change_password") == true -> Result.MUST_CHANGE_PASSWORD
        else -> null
    }

    private suspend fun push(op: OutboxOp): Result {
        try {
            when (op.kind) {
                OpKind.UPSERT_ENTRY -> {
                    val body = store.entryFor(op.clientId)
                    if (body == null) { store.pushed(op, null); return Result.OK }
                    store.pushed(op, api.putEntry(body))
                }
                OpKind.DELETE_ENTRY -> {
                    try { api.deleteEntry(op.clientId) } catch (e: ApiException) { if (e.code != 404) throw e }
                    store.pushed(op, null)
                }
            }
            return Result.OK
        } catch (e: ApiException) {
            return when {
                authResult(e) != null -> authResult(e)!!
                e.code == 409 -> {
                    store.conflict(op, e.body?.let { runCatching { LogbookApi.parseEntry(it) }.getOrNull() })
                    Result.OK
                }
                e.code in 400..499 && e.code != 408 && e.code != 429 -> {
                    store.rejected(op, e.body?.take(300) ?: e.message.orEmpty()); Result.OK
                }
                else -> { store.attempted(op); Result.RETRY }
            }
        } catch (e: IOException) {
            store.attempted(op)
            return Result.RETRY
        }
    }
}
