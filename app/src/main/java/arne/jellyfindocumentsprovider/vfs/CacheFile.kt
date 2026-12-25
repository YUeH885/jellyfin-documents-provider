package arne.jellyfindocumentsprovider.vfs

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantReadWriteLock

internal class CacheFile(file: File, initialChunks: CacheChunks) : Closeable {
    private val chunks = initialChunks.snapshot()
    private val handle = RandomAccessFile(file, "rw")
    private val channel = handle.channel
    private val ioLock = ReentrantReadWriteLock()
    @Volatile private var closed = false

    fun offsetInChunks(offset: Long): LongRange? = chunks.offsetInChunks(offset)

    fun nextStartAfter(offset: Long): Long? = chunks.nextStartAfter(offset)

    fun snapshotChunks(): CacheChunks = chunks.snapshot()

    fun read(offset: Long, size: Int, data: ByteArray): Int {
        if (size <= 0) return 0
        val lock = ioLock.readLock()
        lock.lock()
        try {
            if (closed) return -1
            val buffer = ByteBuffer.wrap(data, 0, size)
            var position = offset
            while (buffer.hasRemaining()) {
                val n = channel.read(buffer, position)
                if (n < 0) return if (buffer.position() == 0) -1 else buffer.position()
                if (n == 0) break
                position += n
            }
            return buffer.position()
        } finally {
            lock.unlock()
        }
    }

    fun write(offset: Long, data: ByteArray, length: Int = data.size): Boolean {
        if (length <= 0) return false
        // Positional FileChannel pwrite/pread are safe concurrently; writeLock is reserved for close().
        val lock = ioLock.readLock()
        lock.lock()
        try {
            if (closed) return false
            val buffer = ByteBuffer.wrap(data, 0, length)
            var position = offset
            while (buffer.hasRemaining()) {
                position += channel.write(buffer, position)
            }
            // Mark the range available only after pwrite completes so concurrent readers never see unwritten bytes.
            chunks.add(offset until offset + length)
            return true
        } finally {
            lock.unlock()
        }
    }

    override fun close() {
        val lock = ioLock.writeLock()
        lock.lock()
        try {
            if (closed) return
            closed = true
            handle.close()
        } finally {
            lock.unlock()
        }
    }
}
