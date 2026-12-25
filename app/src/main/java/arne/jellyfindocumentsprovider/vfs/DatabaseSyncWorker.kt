package arne.jellyfindocumentsprovider.vfs

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import arne.jellyfindocumentsprovider.R
import arne.jellyfindocumentsprovider.data.AppDependencies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class DatabaseSyncWorker(appContext: Context, workerParams: WorkerParameters) :
    CoroutineWorker(appContext, workerParams) {
    companion object {
        const val NOTIFICATION_CHANNEL_ID = "library_sync"
        private const val PROGRESS_NOTIFICATION_ID = 1

        // Manual, first-connection and periodic work share the same library index.
        private val syncLock = Mutex()

        internal fun ensureNotificationChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    "Music library refresh",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private val notificationManager by lazy {
        ensureNotificationChannel(applicationContext)
        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    private val notificationBuilder by lazy {
        ensureNotificationChannel(applicationContext)
        NotificationCompat.Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle("Syncing music library")
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setSilent(true)
    }

    override suspend fun getForegroundInfo() =
        ForegroundInfo(PROGRESS_NOTIFICATION_ID, notificationBuilder.build())

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        syncLock.withLock {
            val serverId = inputData.getLong(LibrarySync.SERVER_ID, 0)
            val servers = AppDependencies.repos.server.findAll().filter {
                it.library.isNotEmpty() && (serverId == 0L || it.id == serverId)
            }
            val silent = LibrarySync.PERIODIC in tags || !notificationManager.areNotificationsEnabled()
            var complete = true
            try {
                servers.forEachIndexed { index, server ->
                    val task = DatabaseSyncTask(server.asAccessor(applicationContext), AppDependencies.repos, server)
                    val synced = task.sync { text, current, total ->
                        if (!silent) {
                            notificationManager.notify(
                                PROGRESS_NOTIFICATION_ID,
                                notificationBuilder
                                    .setProgress(total.coerceAtLeast(0), current, total <= 0)
                                    .setContentTitle("[${index + 1}/${servers.size}] Syncing ${server.name}")
                                    .setContentText(text)
                                    .build()
                            )
                        }
                    }
                    if (!synced) complete = false
                }
            } finally {
                if (!silent) notificationManager.cancel(PROGRESS_NOTIFICATION_ID)
            }
            when {
                complete -> Result.success()
                serverId != 0L && runAttemptCount < 2 -> Result.retry()
                else -> Result.failure()
            }
        }
    }
}
