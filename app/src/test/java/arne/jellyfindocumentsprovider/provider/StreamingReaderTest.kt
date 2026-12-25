package arne.jellyfindocumentsprovider.provider

import arne.jellyfindocumentsprovider.vfs.CacheInfo
import arne.jellyfindocumentsprovider.vfs.CancelSignal
import arne.jellyfindocumentsprovider.vfs.JellyfinApi.Stream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamingReaderTest {
    @Rule @JvmField val folder = TemporaryFolder()
    private val requests = Collections.synchronizedList(mutableListOf<LongRange>())
    private val fileSize = 40L * 1024 * 1024
    private val file by lazy { folder.newFile() }
    private val cache by lazy { CacheInfo(vfDocId = "track", localPath = file.path) }

    private fun seed(offset: Long, data: ByteArray) {
        java.io.RandomAccessFile(file, "rw").use {
            it.seek(offset)
            it.write(data)
        }
        cache.chunks.add(offset until offset + data.size)
    }

    private fun reader(indexedSize: Long = fileSize) = StreamingReader(
        cache, indexedSize, "Song", { start, end, _ ->
            val requested = start..end
            requests += requested
            val range = start..minOf(requested.last, fileSize - 1)
            val bytes = ByteArray(range.count()) { (start + it).toByte() }
            Stream(ByteArrayInputStream(bytes), range.takeUnless { it.isEmpty() }, fileSize)
        }, "test"
    )

    @Test
    fun reopeningSparseCacheReusesOnlyPersistedRanges() {
        var saved = cache
        val bytes = ByteArray(4096)
        StreamingReader(cache, fileSize, "Song", { start, end, _ ->
            Stream(ByteArrayInputStream(ByteArray((end - start + 1).toInt()) { 42 }), start..end)
        }, "test", persist = { saved = it }).use {
            it.Cursor().read(fileSize - bytes.size, bytes.size, bytes)
        }
        assertEquals(listOf(fileSize - bytes.size until fileSize), saved.chunks.toList())
        StreamingReader(saved, fileSize, "Song", { _, _, _ -> error("Unexpected fetch") }, "test").use {
            assertNull(it.completeFile())
            bytes.fill(0)
            assertEquals(bytes.size, it.Cursor().read(fileSize - bytes.size, bytes.size, bytes))
            assertTrue(bytes.all { byte -> byte == 42.toByte() })
        }
    }

    @Test
    fun readOnlyHitsDoNotRewriteTheCacheIndex() {
        seed(0, ByteArray(4096))
        for (size in listOf(fileSize, 4096L)) {
            StreamingReader(cache, size, "Song", { _, _, _ -> error("Unexpected fetch") },
                "test", persist = { error("Unchanged cache index") }).use {
                if (size == fileSize) {
                    assertEquals(4096, it.Cursor().read(0, 4096, ByteArray(4096)))
                } else {
                    assertEquals(file, it.completeFile())
                }
            }
        }
    }

    @Test
    fun tagReadsLeaveTheAudioBodyUncached() {
        reader().use { reader ->
            val ra = reader.Cursor()
            assertEquals(fileSize, ra.length)
            assertTrue(requests.isEmpty())
            val buf = ByteArray(131072)
            assertEquals(16384, ra.read(0, 16384, buf))
            assertEquals(131072, ra.read(16384, 131072, buf))
            assertEquals(4096, ra.read(1183744, 4096, buf))
            assertEquals(4096, ra.read(fileSize - 4096, 4096, buf))
            assertEquals(16384, ra.read(0, 16384, buf))
            assertEquals(
                listOf(0L until 256L * 1024, 1183744L until 1183744L + 256L * 1024, fileSize - 4096 until fileSize),
                requests
            )
        }
    }

    @Test
    fun sequentialReadsFillGapsWithoutRefetchingTheTrailer() {
        reader().use { reader ->
            val ra = reader.Cursor()
            val buf = ByteArray(131072)
            ra.read(300000, 4096, buf)
            ra.read(0, 8192, buf)
            assertEquals(buf.size, ra.read(200000, buf.size, buf))
            assertArrayEquals(ByteArray(buf.size) { (200000 + it).toByte() }, buf)
            assertEquals(262144L until 300000L, requests.last())
            assertEquals(3, requests.size)
        }
    }

    @Test
    fun serverSizeOverridesStaleMetadataAndStopsReadsAtEof() {
        reader(fileSize + 50).use { reader ->
            val ra = reader.Cursor()
            val buf = ByteArray(8192)
            assertEquals(4096, ra.read(fileSize - 4096, buf.size, buf))
            assertEquals(fileSize, ra.length)
            assertEquals(0, ra.read(fileSize, buf.size, buf))
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun unsatisfiableRangeEndsWithoutRetry() {
        reader(fileSize + 50).use { reader ->
            val ra = reader.Cursor()
            assertEquals(0, ra.read(fileSize, 4096, ByteArray(4096)))
            assertEquals(fileSize, ra.length)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun ignoredSeekDoesNotCacheBytesAtTheWrongOffset() {
        StreamingReader(cache, fileSize, "Song", { _, _, _ ->
            Stream(ByteArrayInputStream(ByteArray(1024)), null)
        }, "test", persist = { error("Invalid data was cached") }).use {
            assertThrows(IOException::class.java) { it.Cursor().read(4096, 1, ByteArray(1)) }
        }
    }

    @Test
    fun uncachedWavPrepareDoesNotHitTheNetwork() {
        StreamingReader(cache, 1084, "Song", { _, _, _ -> error("Unexpected network read") }, "test").use {
            it.prepareWavSize()
            assertEquals(1084L, it.length)
        }
    }

    @Test
    fun cachedWavReportsConfirmedRiffSizeBeforeFirstSeek() {
        val header = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(992).put("WAVE".toByteArray()).array()
        seed(0, header)
        seed(990, ByteArray(10))
        var corrected = 0L
        StreamingReader(cache, 1084, "Song", { _, _, _ -> error("Unexpected fetch") },
            "test", onLengthChanged = { corrected = it }).use {
            it.prepareWavSize()
            assertEquals(1000L, it.length)
            assertEquals(1000L, corrected)
        }
    }

    @Test
    fun retriesTruncatedRangesAtFirstMissingByte() {
        val bytes = ByteArray(65536) { (it % 251).toByte() }
        val ra = StreamingReader(cache, bytes.size.toLong(), "Song", { start, end, _ ->
            val range = start..end
            requests += range
            val count = if (start == 0L) 3000 else range.count()
            Stream(ByteArrayInputStream(bytes, start.toInt(), count), range)
        }, "test")
        ra.use {
            val actual = ByteArray(bytes.size)
            assertEquals(bytes.size, it.Cursor().read(0, bytes.size, actual))
            assertArrayEquals(bytes, actual)
            assertEquals(file, it.completeFile())
            assertEquals(listOf(0L..65535L, 3000L..65535L), requests)
        }
    }

    @Test
    fun networkRetriesAreBounded() {
        var attempts = 0
        StreamingReader(cache, 1024, "Song", { _, _, _ ->
            attempts++
            throw java.net.SocketTimeoutException()
        }, "test").use {
            assertThrows(IOException::class.java) { it.Cursor().read(0, 100, ByteArray(100)) }
            assertEquals(3, attempts)
        }
    }

    @Test
    fun seekRestartsTheDelayAndLimitsReadAhead() {
        val mb = 1024 * 1024
        val kb = 1024
        val buf = ByteArray(128 * kb)
        seed(0, ByteArray(mb))
        seed(2L * mb, ByteArray(2 * mb))
        val fetched = CountDownLatch(1)
        var now = 0L
        StreamingReader(cache, fileSize, "Song", { start, end, _ ->
            requests += start..end
            Stream(ByteArrayInputStream(ByteArray((end - start + 1).toInt())), start..end)
        }, "test", onWrite = { fetched.countDown() }, nanoTime = { now }).use { reader ->
            val cursor = reader.Cursor()
            cursor.read(0, 4096, buf)
            now = TimeUnit.SECONDS.toNanos(10)
            cursor.read(2L * mb, 128 * kb, buf)
            now += TimeUnit.MILLISECONDS.toNanos(5999)
            cursor.read(2L * mb + 128 * kb, 128 * kb, buf)
            assertTrue(fetched.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(4L * mb until 2L * mb + 256L * kb + 16L * mb), requests)
        }
    }

    @Test
    fun delayedPlaybackCachesThroughEofInOneContinuousRequestWithoutRefetchingTrailer() {
        var now = 0L
        val complete = CountDownLatch(1)
        val prefix = ByteArray(256 * 1024)
        seed(0, prefix)
        seed(fileSize - 4096, ByteArray(4096))
        StreamingReader(cache, fileSize, "Song", { start, end, _ ->
            requests += start..end
            Stream(ByteArrayInputStream(ByteArray((end - start + 1).toInt())), start..end)
        }, "test", persist = {
            if (it.chunks.singleOrNull() == 0L until fileSize) complete.countDown()
        }, nanoTime = { now }).use { reader ->
            val cursor = reader.Cursor()
            val half = prefix.size / 2
            assertEquals(half, cursor.read(0, half, prefix))
            now = TimeUnit.SECONDS.toNanos(6)
            assertEquals(half, cursor.read(half.toLong(), half, prefix))
            assertTrue(complete.await(5, TimeUnit.SECONDS))
            assertEquals(file, reader.completeFile())
            assertEquals(listOf(prefix.size.toLong() until fileSize - 4096), requests)
        }
    }

    @Test
    fun sequentialMissPastThresholdHandsOffDirectlyToPrefetch() {
        val kb = 1024
        val buf = ByteArray(128 * kb)
        seed(0, ByteArray(192 * kb))
        val prefetched = CountDownLatch(1)
        StreamingReader(cache, fileSize, "Song", { start, end, _ ->
            requests += start..end
            Stream(ByteArrayInputStream(ByteArray((end - start + 1).toInt()) { 9 }), start..end)
        }, "test", onWrite = { prefetched.countDown() }).use { reader ->
            val cursor = reader.Cursor()
            assertEquals(128 * kb, cursor.read(0, 128 * kb, buf))
            assertEquals(128 * kb, cursor.read(128L * kb, 128 * kb, buf))
            assertEquals(9.toByte(), buf[128 * kb - 1])
            assertTrue(prefetched.await(5, TimeUnit.SECONDS))
            // One single continuous prefetch stream covers both the missing demand bytes and read-ahead.
            assertEquals(listOf(192L * kb until 192L * kb + 16L * 1024 * 1024), requests)
        }
    }

    @Test
    fun advancingSlightlyDuringPrefetchDoesNotTriggerTinyFollowUpRequest() {
        val kb = 1024
        val buf = ByteArray(128 * kb)
        seed(0, ByteArray(512 * kb))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        StreamingReader(cache, fileSize, "Song", { start, end, _ ->
            requests += start..end
            val range = start..end
            val input = object : ByteArrayInputStream(ByteArray(range.count())) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos == 0) {
                        started.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    return super.read(b, off, len)
                }
            }
            Stream(input, range, fileSize)
        }, "test", onWrite = { finished.countDown() }).use { reader ->
            val cursor = reader.Cursor()
            assertEquals(128 * kb, cursor.read(0, 128 * kb, buf))
            assertEquals(128 * kb, cursor.read(128L * kb, 128 * kb, buf))
            assertTrue(started.await(5, TimeUnit.SECONDS))
            // Advance 128 KiB while the 16 MiB prefetch is still in flight.
            assertEquals(128 * kb, cursor.read(256L * kb, 128 * kb, buf))
            release.countDown()
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(512L * kb until 256L * kb + 16L * 1024 * 1024), requests)
        }
    }

    @Test
    fun tagProbeDoesNotInterruptPlaybackOrWaitForItsCheckpoint() {
        val kb = 1024
        val buf = ByteArray(128 * kb)
        seed(0, ByteArray(256 * kb))
        val writing = CountDownLatch(1)
        val resume = CountDownLatch(1)
        var now = 0L
        val complete = CountDownLatch(1)
        StreamingReader(cache, fileSize, "Song", { start, end, _ ->
            Stream(ByteArrayInputStream(ByteArray((end - start + 1).toInt()) { 42 }), start..end)
        }, "test", persist = {
            if (it.chunks.singleOrNull() == 0L until fileSize) {
                complete.countDown()
            } else {
                writing.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
            }
        }, nanoTime = { now }).use { reader ->
            val playback = reader.Cursor()
            val tags = reader.Cursor()
            try {
                assertEquals(128 * kb, playback.read(0, 128 * kb, buf))
                now = TimeUnit.SECONDS.toNanos(6)
                assertEquals(128 * kb, playback.read(128L * kb, 128 * kb, buf))
                assertTrue(writing.await(5, TimeUnit.SECONDS))
                tags.use { assertEquals(4096, it.read(0, 4096, buf)) }
                assertEquals(4096, playback.read(256L * kb, 4096, buf))
                assertEquals(42.toByte(), buf[0])
            } finally {
                resume.countDown()
            }
            assertTrue(complete.await(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun playbackCanConsumePrefixBeforeTheRestArrives() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val kb = 1024
        seed(0, ByteArray(256 * kb))
        val ra = StreamingReader(cache, fileSize, "Song", { start, end, _ ->
            val range = start..end
            val input = object : ByteArrayInputStream(ByteArray(range.count()) { 42 }) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos == 0) {
                        started.countDown()
                        return super.read(b, off, 8192)
                    }
                    check(release.await(5, TimeUnit.SECONDS))
                    return super.read(b, off, len)
                }
            }
            Stream(input, range, fileSize)
        }, "test")
        ra.use {
            val cursor = ra.Cursor()
            val buf = ByteArray(128 * kb)
            repeat(2) { i -> cursor.read(i.toLong() * buf.size, buf.size, buf) }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            try {
                assertEquals(8192, cursor.read(256L * kb, 8192, buf))
                assertEquals(42.toByte(), buf[8191])
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun seekStopsStalePrefetchAndCancelsActiveRequestWithoutBlockingCachedReads() {
        assertPrefetchCancelled { playback, _, buf ->
            assertEquals(4096, playback.read(0, 4096, buf))
        }
    }

    @Test
    fun closingPlaybackStopsPrefetchAndCancelsActiveRequestWhileAnotherDescriptorRemainsOpen() {
        assertPrefetchCancelled { playback, tags, buf ->
            playback.close()
            assertEquals(4096, tags.read(0, 4096, buf))
        }
    }

    private fun assertPrefetchCancelled(action: (RandomAccess, RandomAccess, ByteArray) -> Unit) {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val kb = 1024
        seed(0, ByteArray(256 * kb))
        val ra = StreamingReader(cache, fileSize, "Song", { start, end, cancel ->
            cancel.attach {
                cancelled.set(true)
                release.countDown()
            }
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            val range = start..end
            val input = object : ByteArrayInputStream(ByteArray(range.count())) {
                override fun close() = finished.countDown()
            }
            Stream(input, range, fileSize)
        }, "test")
        ra.use {
            val cursor = ra.Cursor()
            val buf = ByteArray(128 * kb)
            repeat(2) { i -> assertEquals(buf.size, cursor.read(i.toLong() * buf.size, buf.size, buf)) }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            try {
                action(cursor, ra.Cursor(), buf)
            } finally {
                release.countDown()
            }
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            assertTrue(cancelled.get())
            assertEquals(256L * kb, file.length())
        }
    }

    @Test
    fun scanMarksMetadataOnlyUntilPlaybackWritesAudioPayload() {
        val flacHeader = ByteArray(128 * 1024)
        "fLaC".toByteArray().copyInto(flacHeader, 0)
        flacHeader[4] = 0x80.toByte() // single metadata block
        val metaLen = 64 * 1024
        flacHeader[5] = ((metaLen ushr 16) and 0xFF).toByte()
        flacHeader[6] = ((metaLen ushr 8) and 0xFF).toByte()
        flacHeader[7] = (metaLen and 0xFF).toByte()

        var saved = cache
        val factory: (Long, Long, CancelSignal) -> Stream = { start, end, _ ->
            val range = start..minOf(end, fileSize - 1)
            val bytes = ByteArray(range.count()) { i ->
                val pos = start + i
                if (pos < flacHeader.size) flacHeader[pos.toInt()] else 0x55
            }
            Stream(ByteArrayInputStream(bytes), range, fileSize)
        }

        // Metadata scan reads header and tail only.
        StreamingReader(saved, fileSize, "Track.flac", factory, "scan", persist = { saved = it }).use {
            val cursor = it.Cursor()
            val buf = ByteArray(64 * 1024)
            assertEquals(buf.size, cursor.read(0, buf.size, buf))
            assertEquals(4096, cursor.read(fileSize - 4096, 4096, buf))
        }
        assertTrue(saved.metadataOnly)

        // Sequential playback writes audio payload and transitions back to audio cache.
        StreamingReader(saved, fileSize, "Track.flac", factory, "play", persist = { saved = it }).use {
            val cursor = it.Cursor()
            val buf = ByteArray(128 * 1024)
            repeat(12) { i ->
                assertEquals(buf.size, cursor.read(i.toLong() * buf.size, buf.size, buf))
            }
        }
        assertFalse(saved.metadataOnly)
    }
}
