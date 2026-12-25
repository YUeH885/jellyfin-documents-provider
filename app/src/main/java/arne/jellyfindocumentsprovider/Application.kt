package arne.jellyfindocumentsprovider

import android.app.Application
import arne.jellyfindocumentsprovider.common.InMemoryLogBuffer
import arne.jellyfindocumentsprovider.data.AppDependencies
import arne.jellyfindocumentsprovider.provider.RandomAccessBucket
import arne.jellyfindocumentsprovider.provider.StreamingCache
import arne.jellyfindocumentsprovider.vfs.DatabaseSyncWorker
import arne.jellyfindocumentsprovider.vfs.LibrarySync
import logcat.LogcatLogger

class Application : Application() {
    override fun onCreate() {
        super.onCreate()
        initializeIfNeeded()
        DatabaseSyncWorker.ensureNotificationChannel(this)
        StreamingCache.start(this)
        LibrarySync.restore(this)
    }

    // Android creates the documents provider before Application.onCreate.
    private val dependencies by lazy {
        LogcatLogger.install()
        LogcatLogger.loggers += InMemoryLogBuffer
        AppDependencies.init(this)
        RandomAccessBucket.init(StreamingCache.cacheDir(this).toPath())
    }

    internal fun initializeIfNeeded() = dependencies
}
