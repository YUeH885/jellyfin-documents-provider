package arne.jellyfindocumentsprovider.provider

import arne.jellyfindocumentsprovider.common.readable
import arne.jellyfindocumentsprovider.data.AppDependencies
import arne.jellyfindocumentsprovider.vfs.CacheChunks
import arne.jellyfindocumentsprovider.vfs.FileStreamFactory
import arne.jellyfindocumentsprovider.vfs.ItemRecord
import arne.jellyfindocumentsprovider.vfs.VirtualFile
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Path
import logcat.LogPriority
import logcat.logcat

object RandomAccessBucket {
    fun init(tempFileRoot: Path) {
        this.tempFileRoot = tempFileRoot
    }

    private lateinit var tempFileRoot: Path
    private class Entry(val reader: StreamingReader, var references: Int = 0)
    private val readers = mutableMapOf<String, Entry>()

    @Synchronized
    internal fun acquire(key: String, create: () -> StreamingReader): StreamingReader {
        val entry = readers.getOrPut(key) { Entry(create()) }
        entry.references++
        return entry.reader
    }

    @Synchronized
    internal fun release(key: String) {
        val entry = readers[key] ?: return
        if (--entry.references > 0) return
        readers.remove(key)
        entry.reader.close()
        StreamingCache.onRelease()
        logcat("Network", LogPriority.INFO) { "Stop streaming $key" }
    }

    @Synchronized
    internal fun openKeys() = readers.keys.toSet()

    @Synchronized
    internal fun evict(entry: CacheEntry, file: File): Boolean {
        if (entry.key in readers || file.lastModified() != entry.accessed) return false
        if (!file.delete()) return false
        AppDependencies.repos.cacheInfo.delete(entry.id)
        return true
    }

    internal fun open(
        factory: FileStreamFactory, vf: VirtualFile, traceId: String
    ): StreamingReader {
        val item = vf.item.target ?: throw FileNotFoundException("Missing metadata for ${vf.documentId}")
        val reader = acquire(vf.documentId) { createReader(vf, item, factory, traceId) }
        try {
            when (item.mimeType) {
                "audio/x-wav", "audio/wav" -> reader.prepareWavSize()
            }
            return reader
        } catch (e: Exception) {
            release(vf.documentId)
            throw e
        }
    }

    private fun createReader(
        vf: VirtualFile, item: ItemRecord, factory: FileStreamFactory, traceId: String
    ): StreamingReader {
        val path = tempFileRoot.resolve(vf.documentId).toString()
        val repos = AppDependencies.repos
        val stored = repos.cacheInfo.getOrCreate(vf.documentId, path)
        // Android may have reclaimed the file while its ranges are still indexed.
        val info = if (stored.chunks.isNotEmpty() && !File(stored.localPath).exists()) {
            stored.copy(localPath = path, chunks = CacheChunks()).also(repos.cacheInfo::put)
        } else stored
        logcat("Network", LogPriority.INFO) { "Start streaming ${item.name} (${item.size.readable})" }
        return StreamingReader(
            info, item.size, item.name, factory, traceId,
            onLengthChanged = { size ->
                val latest = repos.itemRecord.findByDocumentIds(listOf(vf.documentId)).firstOrNull() ?: item
                repos.itemRecord.put(listOf(latest.copy(size = size)))
            },
            persist = repos.cacheInfo::put,
            onWrite = StreamingCache::onWrite
        )
    }
}
