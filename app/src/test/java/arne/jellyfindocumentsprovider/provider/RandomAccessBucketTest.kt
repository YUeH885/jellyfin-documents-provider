package arne.jellyfindocumentsprovider.provider

import io.mockk.mockk
import io.mockk.verify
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
}
