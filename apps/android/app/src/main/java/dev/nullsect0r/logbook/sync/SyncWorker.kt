package dev.nullsect0r.logbook.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.nullsect0r.logbook.App
import dev.nullsect0r.logbook.core.sync.SyncEngine
import dev.nullsect0r.logbook.trip.Notifications
import java.util.concurrent.TimeUnit

/**
 * PLAN §5: unique work with network, exponential backoff from 30 s, after every local write
 * and on app open, plus every 6 h. A 401 signs out and says so.
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val g = (applicationContext as App).graph
        if (!g.repo.signedIn()) return Result.success()
        return when (SyncEngine(g.repo.api, g.repo).run()) {
            SyncEngine.Result.OK -> { runCatching { g.repo.refreshMe() }; Result.success() }
            SyncEngine.Result.RETRY -> Result.retry()
            SyncEngine.Result.UNAUTHORIZED -> {
                g.repo.signOut(revoke = false)
                Notifications.signedOut(applicationContext, mustChangePassword = false)
                Result.failure()
            }
            SyncEngine.Result.MUST_CHANGE_PASSWORD -> {
                Notifications.signedOut(applicationContext, mustChangePassword = true)
                Result.failure()
            }
        }
    }

    companion object {
        private const val NOW = "sync"
        private const val PERIODIC = "sync-periodic"
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun kick(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(net)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            // APPEND_OR_REPLACE: a write during a running sync gets its own pass afterwards.
            WorkManager.getInstance(ctx).enqueueUniqueWork(NOW, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }

        fun schedulePeriodic(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(net)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
