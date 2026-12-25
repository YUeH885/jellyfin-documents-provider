package arne.jellyfindocumentsprovider.provider

import arne.jellyfindocumentsprovider.vfs.AudioMetadataRanges
import arne.jellyfindocumentsprovider.vfs.CacheChunks
import arne.jellyfindocumentsprovider.vfs.CacheInfo
import io.mockk.mockk
import io.mockk.verify
import java.io.RandomAccessFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RandomAccessBucketTest {
    @Rule @JvmField val folder = TemporaryFolder()

    @Test
    fun sharedReaderClosesOnlyAfterLastDescriptor() {
        val reader = mockk<StreamingReader>(relaxed = true)
        val first = RandomAccessBucket.acquire("shared") { reader }
        val second = RandomAccessBucket.acquire("shared") { error("Reader already open") }
        assertSame(first, second)

        RandomAccessBucket.release("shared")
        verify(exactly = 0) { reader.close() }
        assertTrue("shared" in RandomAccessBucket.openKeys())
        RandomAccessBucket.release("shared")
        verify(exactly = 1) { reader.close() }
        assertFalse("shared" in RandomAccessBucket.openKeys())
    }

    @Test
    fun evictionSkipsOpenFilesAndFilesAccessedAfterSelection() {
        val file = folder.newFile("active")
        val entry = CacheEntry(1, file.name, file.length(), file.lastModified())
        RandomAccessBucket.acquire(file.name) { mockk(relaxed = true) }
        try {
            assertFalse(RandomAccessBucket.evict(entry, file))
        } finally {
            RandomAccessBucket.release(file.name)
        }
        assertTrue(file.setLastModified(entry.accessed + 5000))
        assertFalse(RandomAccessBucket.evict(entry, file))
        assertTrue(file.exists())
    }

    @Test
    fun trimAudioRewritesCompleteFlacToRetainedMetadataAndMarksMetadataOnly() {
        val totalSize = 2 * 1024 * 1024
        val pictureSize = 200 * 1024
        val headerEnd = 4 + 4 + 34 + 4 + pictureSize
        val bytes = ByteArray(totalSize) { (it * 31).toByte() }
        "fLaC".toByteArray().copyInto(bytes, 0)
        bytes[4] = 0x00
        bytes[5] = 0
        bytes[6] = 0
        bytes[7] = 34
        val picPos = 42
        bytes[picPos] = (0x80 or 6).toByte()
        bytes[picPos + 1] = ((pictureSize ushr 16) and 0xFF).toByte()
        bytes[picPos + 2] = ((pictureSize ushr 8) and 0xFF).toByte()
        bytes[picPos + 3] = (pictureSize and 0xFF).toByte()

        val file = folder.newFile("flac-track")
        file.writeBytes(bytes)
        val entry = CacheEntry(1, file.name, file.length(), file.lastModified())
        val info = CacheInfo(
            id = 1,
            vfDocId = file.name,
            localPath = file.path,
            chunks = CacheChunks(mutableListOf(0L until totalSize.toLong())),
        )
        var persisted: CacheInfo? = null
        var deletedId: Long? = null

        assertTrue(
            RandomAccessBucket.trimAudio(
                entry, info, file, totalSize.toLong(),
                persistInfo = { persisted = it },
                deleteInfo = { deletedId = it },
            )
        )
        assertNull(deletedId)
        val updated = requireNotNull(persisted)
        assertTrue(updated.metadataOnly)
        val tailStart = totalSize - AudioMetadataRanges.PROBE_TAIL_BYTES
        assertEquals(listOf(0L until headerEnd.toLong(), tailStart until totalSize.toLong()), updated.chunks.toList())

        // Verify retained header and probe tail bytes are intact at their original offsets.
        val headerCheck = ByteArray(headerEnd)
        val tailCheck = ByteArray(AudioMetadataRanges.PROBE_TAIL_BYTES.toInt())
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(0)
            raf.readFully(headerCheck)
            raf.seek(tailStart)
            raf.readFully(tailCheck)
        }
        assertArrayEquals(bytes.copyOfRange(0, headerEnd), headerCheck)
        assertArrayEquals(bytes.copyOfRange(tailStart.toInt(), totalSize), tailCheck)
    }

    @Test
    fun trimAudioDeletesTrackWithNoCachedMetadata() {
        val totalSize = 20L * 1024 * 1024
        val file = folder.newFile("mid-only")
        RandomAccessFile(file, "rw").use {
            it.seek(10L * 1024 * 1024)
            it.write(ByteArray(128 * 1024) { 7 })
        }
        val entry = CacheEntry(9, file.name, 128L * 1024, file.lastModified())
        val info = CacheInfo(
            id = 9,
            vfDocId = file.name,
            localPath = file.path,
            chunks = CacheChunks(mutableListOf(10L * 1024 * 1024 until 10L * 1024 * 1024 + 128 * 1024)),
        )
        var deletedId: Long? = null

        assertTrue(
            RandomAccessBucket.trimAudio(
                entry, info, file, totalSize,
                persistInfo = { error("Should delete instead of persist") },
                deleteInfo = { deletedId = it },
            )
        )
        assertEquals(9L, deletedId)
        assertFalse(file.exists())
    }
}
