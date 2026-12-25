package arne.jellyfindocumentsprovider.vfs

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import arne.jellyfindocumentsprovider.common.preferences
import java.util.concurrent.TimeUnit

internal object LibrarySync {
    const val INTERVAL = "library_refresh_days"
    const val DEFAULT_DAYS = 3
    const val PERIODIC = "periodic-library-refresh"
    const val SERVER_ID = "server_id"
    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun restore(context: Context) {
        val days = context.preferences.getInt(INTERVAL, DEFAULT_DAYS)
        schedule(WorkManager.getInstance(context), days, ExistingPeriodicWorkPolicy.KEEP)
    }

    fun schedule(
        manager: WorkManager,
        days: Int,
        policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE
    ) {
        if (days <= 0) {
            manager.cancelUniqueWork(PERIODIC)
            return
        }
        val request = PeriodicWorkRequestBuilder<DatabaseSyncWorker>(days.toLong(), TimeUnit.DAYS)
            .setInitialDelay(days.toLong(), TimeUnit.DAYS)
            .setConstraints(connected)
            .addTag(PERIODIC)
            .build()
        manager.enqueueUniquePeriodicWork(PERIODIC, policy, request)
    }

    fun firstConnection(manager: WorkManager, server: JellyfinServer) {
        if (server.library.isEmpty()) return
        val request = OneTimeWorkRequestBuilder<DatabaseSyncWorker>()
            .setInputData(workDataOf(SERVER_ID to server.id))
            .setConstraints(connected)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        manager.enqueueUniqueWork("initial-library-refresh-${server.id}", ExistingWorkPolicy.KEEP, request)
    }

    fun refreshNow(manager: WorkManager) {
        val request = OneTimeWorkRequestBuilder<DatabaseSyncWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        manager.enqueueUniqueWork("manual-library-refresh", ExistingWorkPolicy.KEEP, request)
    }
}
