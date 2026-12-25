package arne.jellyfindocumentsprovider.vfs

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CacheFileTest {
    @Rule @JvmField val folder = TemporaryFolder()

    @Test
    fun partialWritesOnlyMarkTheWrittenPrefix() {
        CacheFile(folder.newFile(), CacheChunks()).use { file ->
            assertTrue(file.write(10, byteArrayOf(1, 2, 3, 4), length = 2))
            assertTrue(file.write(20, byteArrayOf(5, 6)))
            assertEquals(listOf(10L..11L, 20L..21L), file.snapshotChunks().toList())
            val bytes = ByteArray(2)
            assertEquals(2, file.read(20, bytes.size, bytes))
            assertArrayEquals(byteArrayOf(5, 6), bytes)
            assertEquals(-1, file.read(100, bytes.size, bytes))
        }
    }

    @Test
    fun overlappingWritesMergeRangesAndReplaceBytes() {
        val cacheFile = CacheFile(folder.newFile(), CacheChunks())
        cacheFile.use { file ->
            assertTrue(file.write(0, byteArrayOf(1, 2, 3)))
            assertTrue(file.write(2, byteArrayOf(4, 5)))
            assertEquals(0L..3L, file.snapshotChunks().single())
            val bytes = ByteArray(8)
            assertEquals(4, file.read(0, bytes.size, bytes))
            assertArrayEquals(byteArrayOf(1, 2, 4, 5), bytes.copyOf(4))
        }
        assertFalse(cacheFile.write(0, byteArrayOf(9)))
        assertEquals(-1, cacheFile.read(0, 1, ByteArray(1)))
    }

    @Test
    fun concurrentReadsAndWritesDoNotCorruptOffsets() {
        val blockSize = 4096
        val blocks = 64
        CacheFile(folder.newFile(), CacheChunks()).use { file ->
            file.write(0, ByteArray(blockSize) { 7 })
            val done = CountDownLatch(2)
            var failure: Throwable? = null
            val writer = thread {
                try {
                    for (i in 1 until blocks) {
                        val payload = ByteArray(blockSize) { (i % 127).toByte() }
                        assertTrue(file.write(i.toLong() * blockSize, payload))
                    }
                } catch (e: Throwable) {
                    failure = e
                } finally {
                    done.countDown()
                }
            }
            val reader = thread {
                try {
                    val buf = ByteArray(blockSize)
                    repeat(blocks) {
                        assertEquals(blockSize, file.read(0, blockSize, buf))
                        assertTrue(buf.all { it == 7.toByte() })
                    }
                } catch (e: Throwable) {
                    failure = e
                } finally {
                    done.countDown()
                }
            }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            writer.join()
            reader.join()
            assertNull(failure)
            assertEquals(0L until blocks.toLong() * blockSize, file.snapshotChunks().single())
        }
    }
}
