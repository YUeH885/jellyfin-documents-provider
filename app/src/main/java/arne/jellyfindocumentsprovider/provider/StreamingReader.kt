package arne.jellyfindocumentsprovider.provider

import arne.jellyfindocumentsprovider.common.StatusEventManager
import arne.jellyfindocumentsprovider.vfs.AudioMetadataRanges
import arne.jellyfindocumentsprovider.vfs.CacheChunks
import arne.jellyfindocumentsprovider.vfs.CacheFile
import arne.jellyfindocumentsprovider.vfs.CacheInfo
import arne.jellyfindocumentsprovider.vfs.CancelSignal
import arne.jellyfindocumentsprovider.vfs.FileStreamFactory
import arne.jellyfindocumentsprovider.vfs.InvalidRangeResponse
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import logcat.LogPriority
import logcat.logcat

class StreamingReader(
    private var cacheInfo: CacheInfo,
    initialLength: Long,
    private val name: String,
    private val fileStreamFactory: FileStreamFactory,
    private val traceId: String,
    private val onLengthChanged: (Long) -> Unit = {},
    private val persist: (CacheInfo) -> Unit = {},
    private val onWrite: (Long) -> Unit = {},
    private val nanoTime: () -> Long = System::nanoTime,
) : Closeable {
    private companion object {
        const val INITIAL_WINDOW = 256 * 1024
        const val MAX_WINDOW = 1024 * 1024
        const val PLAYBACK_THRESHOLD = 256 * 1024
        const val FULL_CACHE_DELAY_NS = 6_000_000_000L
        const val PREFETCH_BLOCK = 16L * 1024 * 1024
        const val PREFETCH_RETRY_DELAY_NS = 2_000_000_000L
        const val CHECKPOINT_INTERVAL = 16L * 1024 * 1024
        const val DEMAND_IO_BUFFER = 64 * 1024
        const val PREFETCH_IO_BUFFER = 128 * 1024
    }

    @Volatile
    var length = initialLength
        private set

    private val file = File(cacheInfo.localPath)
    private val cache = CacheFile(file, cacheInfo.chunks)
    private var cacheChanged = false
    private val progress = Object()
    private val demandLock = Any()
    private val buffer by lazy { ByteArray(DEMAND_IO_BUFFER) }
    private class Prefetch(
        val owner: Cursor,
        val job: Job,
        val cancel: CancelSignal,
        val start: Long,
        @Volatile var target: Long,
    )
    private var prefetch: Prefetch? = null
    private var prefetchRetryAfterNs = 0L
    @Volatile private var accessed = false
    @Volatile private var closed = false

    // A sparse file can have its final size while still missing audio in the middle.
    fun completeFile(): File? {
        if (length <= 0 || cache.offsetInChunks(0)?.last != length - 1 || file.length() != length) return null
        accessed = true
        return file
    }

    // Android fixes the descriptor size before the first read. WAV readers seek to the
    // trailing ID3 chunk using that size, so a later correction can be too late.
    fun prepareWavSize() {
        if ((cache.offsetInChunks(0)?.last ?: -1L) < 11L) return
        val header = ByteArray(12)
        if (cache.read(0, header.size, header) != header.size) return
        if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") return
        val riffSize = (ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(4).toLong() and 0xffffffffL) + 8
        // A RIFF file can have trailing data. Only trust a cached size if the end agrees.
        if (riffSize != length && file.length() == riffSize &&
            cache.offsetInChunks(riffSize - 1) != null) {
            updateLength(riffSize)
        }
    }

    private fun updateLength(actual: Long) {
        if (actual != length) {
            length = actual
            onLengthChanged(actual)
        }
    }

    // Players can hold separate descriptors for playback and metadata probes.
    // Share the cached bytes, but keep read patterns and prefetch ownership separate.
    inner class Cursor(private val readId: String = traceId) : RandomAccess {
        override val length get() = this@StreamingReader.length
        private var sequentialBytes = 0L
        private var sequenceStarted = 0L
        private var lastReadEnd = -1L
        private var window = INITIAL_WINDOW
        private var demandSequential = false

        private fun cancelPrefetch() = synchronized(progress) {
            prefetchRetryAfterNs = 0L
            val pending = prefetch ?: return@synchronized
            if (pending.owner !== this) return@synchronized
            prefetch = null
            pending.cancel.cancel()
            pending.job.cancel()
            progress.notifyAll()
        }

        override fun close() = cancelPrefetch()

        override fun read(offset: Long, size: Int, data: ByteArray): Int {
            if (offset < 0 || offset >= length || size <= 0) return 0
            val started = nanoTime()
            if (offset != lastReadEnd) {
                sequentialBytes = 0
                sequenceStarted = started
                window = INITIAL_WINDOW
                demandSequential = false
                cancelPrefetch()
            }
            val requestedEnd = offset + minOf(size, data.size)
            val effectiveEnd = minOf(requestedEnd, length)
            val projectedSequential = sequentialBytes + (effectiveEnd - offset)
            val cacheToEnd = started - sequenceStarted >= FULL_CACHE_DELAY_NS
            val ready = cache.offsetInChunks(offset)?.let { it.last + 1 } ?: offset
            val prefetchedBeforeRead = projectedSequential >= PLAYBACK_THRESHOLD
            if (prefetchedBeforeRead) {
                bufferPlayback(this, if (ready < effectiveEnd) ready else effectiveEnd, cacheToEnd)
            }
            val missed = ready < effectiveEnd
            if (missed) fill(ready, requestedEnd)
            val available = minOf(requestedEnd, length) - offset
            if (available <= 0) return 0
            val count = cache.read(offset, available.toInt(), data)
            if (count > 0) {
                accessed = true
                sequentialBytes += count
                lastReadEnd = offset + count
                if (sequentialBytes >= PLAYBACK_THRESHOLD && (missed || !prefetchedBeforeRead)) {
                    bufferPlayback(this, lastReadEnd, started - sequenceStarted >= FULL_CACHE_DELAY_NS)
                }
            }
            val elapsed = (nanoTime() - started) / 1_000_000
            if (elapsed >= 100) logcat(LogPriority.WARN) {
                "[$readId] Slow read: ${elapsed}ms at $offset, requested=$size, buffered=${ready - offset}"
            }
            return count
        }

        // Only cache misses serialize. A blocked network request must not delay a cached read.
        private fun fill(start: Long, requestedEnd: Long) {
            var position = start
            while (!closed && position < minOf(requestedEnd, length)) {
                synchronized(progress) {
                    val pending = prefetch
                    if (pending != null && pending.owner === this && position in pending.start until pending.target) {
                        while (!closed && prefetch === pending && pending.job.isActive && position < length && cache.offsetInChunks(position) == null) {
                            progress.wait()
                        }
                    }
                }
                if (closed) break
                val cached = cache.offsetInChunks(position)
                if (cached != null) {
                    position = cached.last + 1
                    continue
                }
                synchronized(demandLock) {
                    if (closed || position >= length || cache.offsetInChunks(position) != null) return@synchronized
                    window = if (demandSequential) minOf(window * 2, MAX_WINDOW) else INITIAL_WINDOW
                    val wanted = maxOf(window.toLong(), requestedEnd - position)
                    val end = gapEnd(position, position + wanted)
                    val written = fetch(position, end, buffer, requiredEnd = requestedEnd)
                    demandSequential = true
                    if (written <= 0L && position < minOf(requestedEnd, length) && cache.offsetInChunks(position) == null) {
                        return
                    }
                }
            }
        }
    }

    private fun gapEnd(start: Long, exclusiveEnd: Long): Long {
        val nextCached = cache.nextStartAfter(start)
        return minOf(length, nextCached ?: length, exclusiveEnd) - 1
    }

    // Tail probes and artwork seeks must not turn a metadata scan into a full download.
    private fun bufferPlayback(owner: Cursor, position: Long, cacheToEnd: Boolean): Unit = synchronized(progress) {
        if (closed || position >= length) return@synchronized
        val ready = cache.offsetInChunks(position)?.let { it.last + 1 } ?: position
        if (ready >= length) return@synchronized
        val target = if (cacheToEnd) length else minOf(length, position + PREFETCH_BLOCK)
        val active = prefetch
        if (active != null && active.job.isActive) {
            // Avoid tiny trailing HTTP requests as playback advances a few hundred KiB during prefetch.
            if (active.owner === owner && target > active.target &&
                (cacheToEnd || target - active.target >= PREFETCH_BLOCK / 2)
            ) {
                active.target = target
            }
            return@synchronized
        }
        if (nanoTime() < prefetchRetryAfterNs) return@synchronized
        if (!cacheToEnd && ready - position >= PREFETCH_BLOCK / 2) return@synchronized
        val cancel = CancelSignal()
        var current: Prefetch? = null
        val job = CoroutineScope(Dispatchers.IO).launch(start = CoroutineStart.LAZY) {
            val backgroundBuffer = ByteArray(PREFETCH_IO_BUFFER)
            var start = ready
            var uncheckpointed = 0L
            try {
                while (isActive && !closed && !cancel.isCancelled) {
                    val targetNow = current?.target ?: target
                    if (start >= minOf(length, targetNow)) break
                    val hit = cache.offsetInChunks(start)
                    if (hit != null) {
                        start = hit.last + 1
                    } else {
                        // Fetch the entire contiguous gap in one sequential HTTP stream to minimize HDD seeks.
                        val end = gapEnd(start, targetNow)
                        val written = fetch(
                            start, end, backgroundBuffer,
                            job = coroutineContext[Job],
                            cancel = cancel,
                            onProgress = { delta ->
                                uncheckpointed += delta
                                if (uncheckpointed >= CHECKPOINT_INTERVAL) {
                                    uncheckpointed = 0L
                                    checkpoint()
                                }
                            }
                        )
                        if (written <= 0L) break
                        start += written
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!cancel.isCancelled && !closed) {
                    synchronized(progress) { prefetchRetryAfterNs = nanoTime() + PREFETCH_RETRY_DELAY_NS }
                    logcat(LogPriority.WARN) { "[$traceId] Buffering stopped at $start: ${e.message}" }
                }
            } finally {
                synchronized(progress) {
                    if (prefetch === current) prefetch = null
                    progress.notifyAll()
                }
                if (uncheckpointed > 0L && !closed) checkpoint()
            }
        }
        current = Prefetch(owner, job, cancel, ready, target)
        prefetch = current
        job.invokeOnCompletion {
            cancel.cancel()
            synchronized(progress) {
                if (prefetch === current) prefetch = null
                progress.notifyAll()
            }
        }
        job.start()
    }

    private fun fetch(
        start: Long,
        end: Long,
        bytes: ByteArray,
        requiredEnd: Long = end + 1,
        job: Job? = null,
        cancel: CancelSignal = CancelSignal(),
        onProgress: ((Long) -> Unit)? = null,
    ): Long {
        val docId = cacheInfo.vfDocId
        var position = start
        var retries = 0
        StatusEventManager.startNetwork(docId, "Downloading $name")
        try {
            while (!closed && !cancel.isCancelled && job?.isActive != false && position <= end && position < length) {
                val attemptStart = position
                try {
                    val stream = fileStreamFactory(position, end, cancel)
                    stream.inputStream.use { input ->
                        if (closed || cancel.isCancelled || job?.isActive == false) return position - start
                        stream.totalLength?.let(::updateLength)
                        if (position >= length) return position - start
                        if (stream.range?.first != position && !(position == 0L && stream.range == null)) {
                            throw InvalidRangeResponse("Unexpected range ${stream.range} for offset $position")
                        }
                        val limit = minOf(end + 1, length, stream.range?.let { it.last + 1 } ?: length)
                        if (limit <= position) throw InvalidRangeResponse("Empty range at $position")
                        while (position < limit) {
                            val n = input.read(bytes, 0, minOf(bytes.size.toLong(), limit - position).toInt())
                            if (n <= 0) throw EOFException("Truncated range at $position of $limit")
                            if (closed || cancel.isCancelled || job?.isActive == false) return position - start
                            if (!cache.write(position, bytes, n)) return position - start
                            synchronized(cache) { cacheChanged = true }
                            position += n
                            retries = 0
                            if (job != null) {
                                synchronized(progress) {
                                    prefetchRetryAfterNs = 0L
                                    progress.notifyAll()
                                }
                            }
                            onProgress?.invoke(n.toLong())
                        }
                    }
                } catch (e: IOException) {
                    if (closed || cancel.isCancelled || job?.isActive == false || position >= requiredEnd) {
                        return position - start
                    }
                    if (position > attemptStart) retries = 0
                    if (e is InvalidRangeResponse || retries == 2) throw e
                    // Retry only the missing suffix. Replaying already cached bytes wastes bandwidth.
                    if (cancel.sleepOrCancelled(200L shl retries++)) return position - start
                } finally {
                    cancel.clear()
                }
            }
            return position - start
        } finally {
            if (position > start) onWrite(position - start)
            StatusEventManager.finishNetwork(docId)
        }
    }

    // ObjectBox can wait for a disk sync. Release the file lock before persisting.
    @Synchronized
    private fun checkpoint(allowWhenClosed: Boolean = false) {
        if (closed && !allowWhenClosed) return
        val chunks = synchronized(cache) {
            if (!cacheChanged) return
            cacheChanged = false
            cache.snapshotChunks()
        }
        val metadataOnly = allowWhenClosed && AudioMetadataRanges.isMetadataOnly(file, length, chunks)
        val updated = cacheInfo.copy(chunks = chunks, metadataOnly = metadataOnly)
        try {
            persist(updated)
            cacheInfo = updated
        } catch (e: Throwable) {
            synchronized(cache) { cacheChanged = true }
            throw e
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        synchronized(progress) {
            val pending = prefetch
            prefetch = null
            pending?.cancel?.cancel()
            pending?.job?.cancel()
            progress.notifyAll()
        }
        cache.close()
        checkpoint(allowWhenClosed = true)
        if (accessed) file.setLastModified(System.currentTimeMillis())
    }
}
