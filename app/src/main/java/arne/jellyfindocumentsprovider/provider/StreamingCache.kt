package arne.jellyfindocumentsprovider.provider

import android.content.Context
import android.system.Os
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import arne.jellyfindocumentsprovider.common.preferences
import arne.jellyfindocumentsprovider.data.AppDependencies
import arne.jellyfindocumentsprovider.vfs.CacheInfo
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.logcat

internal data class CacheEntry(val id: Long, val key: String, val bytes: Long, val accessed: Long)

internal data class AudioCacheStats(val bytes: Long, val limit: Long, val complete: Int, val partial: Int)

internal fun evictionCandidates(
    entries: List<CacheEntry>, active: Set<String>, limit: Long, cutoff: Long
): List<CacheEntry> {
    var total = entries.sumOf { it.bytes }
    return entries.sortedBy { it.accessed }.filter {
        if (it.key !in active && (it.accessed <= cutoff || total > limit)) {
            total -= it.bytes
            true
        } else false
    }
}

object StreamingCache {
    const val LIMIT_GB = "streaming_cache_gb"
    const val EXPIRY_DAYS = "streaming_cache_days"
    const val DEFAULT_LIMIT = 2
    const val DEFAULT_EXPIRY = 14

    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val headroom = AtomicLong(0)
    private val started = AtomicBoolean(false)

    fun start(context: Context) {
        val appContext = context.applicationContext
        if (started.compareAndSet(false, true)) {
            CoroutineScope(Dispatchers.IO).launch {
                for (request in requests) {
                    try {
                        trim(appContext)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR) { "Cache trim failed: ${e.message}" }
                    }
                }
            }
        }
        requestTrim()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            "expire-streaming-cache", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CacheExpiryWorker>(1, TimeUnit.DAYS).build()
        )
    }

    fun requestTrim() {
        requests.trySend(Unit)
    }

    fun onWrite(bytes: Long) {
        if (headroom.addAndGet(-bytes) <= 0) requestTrim()
    }

    fun onRelease() {
        if (headroom.get() <= 0) requestTrim()
    }

    private fun limitBytes(context: Context): Long {
        val prefs = context.preferences
        return prefs.getInt(LIMIT_GB, DEFAULT_LIMIT) * 1024L * 1024 * 1024
    }

    private fun CacheInfo.streamingEntry(dir: File): CacheEntry? {
        val file = File(localPath)
        if (file.parentFile != dir || file.name != vfDocId) return null
        val stat = try {
            Os.stat(file.path)
        } catch (_: android.system.ErrnoException) {
            return null
        }
        // A sparse tail read extends the logical length without allocating the skipped bytes.
        return CacheEntry(id, vfDocId, stat.st_blocks * 512, file.lastModified())
    }

    internal fun stats(context: Context): AudioCacheStats {
        val dir = context.cacheDir
        var bytes = 0L
        var count = 0
        val contiguous = mutableMapOf<String, Long>()
        for (info in AppDependencies.repos.cacheInfo.findAll()) {
            val entry = info.streamingEntry(dir) ?: continue
            bytes += entry.bytes
            count++
            val chunk = info.chunks.singleOrNull()
            if (chunk?.first == 0L) contiguous[info.vfDocId] = chunk.last + 1
        }
        // A sync replaces VirtualFile rows, but the Jellyfin item ID stays stable.
        val complete = AppDependencies.repos.itemRecord.findByDocumentIds(contiguous.keys.toList())
            .distinctBy { it.documentId }
            .count { it.size > 0 && contiguous.getValue(it.documentId) >= it.size }
        return AudioCacheStats(bytes, limitBytes(context), complete, (count - complete).coerceAtLeast(0))
    }

    @Synchronized
    internal fun clear(context: Context) {
        val dir = context.cacheDir
        val active = RandomAccessBucket.openKeys()
        for (info in AppDependencies.repos.cacheInfo.findAll()) {
            val entry = info.streamingEntry(dir)
            if (entry == null) {
                if (info.vfDocId !in active && !File(info.localPath).exists()) {
                    AppDependencies.repos.cacheInfo.delete(info.id)
                }
                continue
            }
            RandomAccessBucket.evict(entry, File(info.localPath))
        }
        requestTrim()
    }

    @Synchronized
    fun trim(context: Context) {
        val prefs = context.preferences
        val limit = limitBytes(context)
        val days = prefs.getInt(EXPIRY_DAYS, DEFAULT_EXPIRY)
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days.toLong())
        val dir = context.cacheDir
        val previous = headroom.get()
        val active = RandomAccessBucket.openKeys()
        val entries = buildList {
            for (info in AppDependencies.repos.cacheInfo.findAll()) {
                val entry = info.streamingEntry(dir)
                if (entry != null) {
                    add(entry)
                } else if (info.vfDocId !in active && !File(info.localPath).exists()) {
                    AppDependencies.repos.cacheInfo.delete(info.id)
                }
            }
        }
        var total = entries.sumOf { it.bytes }
        for (entry in evictionCandidates(entries, active, limit, cutoff)) {
            val file = File(dir, entry.key)
            if (RandomAccessBucket.evict(entry, file)) total -= entry.bytes
        }
        headroom.addAndGet(limit - total - previous)
    }
}

class CacheExpiryWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        StreamingCache.trim(applicationContext)
        return Result.success()
    }
}
