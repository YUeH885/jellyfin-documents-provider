package arne.jellyfindocumentsprovider.vfs

import org.junit.Assert.*
import org.junit.Test

class CacheChunksTest {

    @Test
    fun addMaintainsSortedDisjointRangesAndIgnoresEmpty() {
        val chunks = CacheChunks(mutableListOf(5L..10L, 10L..9L, 1L..3L))
        assertEquals(listOf(1L..3L, 5L..10L), chunks.toList())
        chunks.add(4L..19L)
        chunks.add(25L..30L)
        chunks.add(12L..14L)
        assertEquals(listOf(1L..19L, 25L..30L), chunks.toList())
        assertEquals(1L..19L, chunks.offsetInChunks(19))
        assertNull(chunks.offsetInChunks(20))
        assertEquals(25L, chunks.nextStartAfter(19))
        assertEquals(25L, chunks.nextStartAfter(24))
        assertNull(chunks.nextStartAfter(25))
    }

    @Test
    fun converterRoundTripsRangesAndHandlesEmptyInputs() {
        val converter = CacheChunksConverter()
        val original = CacheChunks(mutableListOf(1L..5L, 10L..20L, 30L..40L))
        val restored = converter.convertToEntityProperty(converter.convertToDatabaseValue(original))
        assertEquals(original.toList(), restored.toList())
        assertTrue(converter.convertToEntityProperty(null).isEmpty())
        assertTrue(converter.convertToEntityProperty("").isEmpty())
        assertEquals("", converter.convertToDatabaseValue(CacheChunks()))
    }

    @Test
    fun intersectAndTotalBytesClipToRetainedRanges() {
        val cached = CacheChunks(mutableListOf(0L..999L, 5000L..5999L))
        assertEquals(2000L, cached.totalBytes())
        val clipped = cached.intersect(listOf(0L..399L, 5500L..7000L, 8000L..9000L))
        assertEquals(listOf(0L..399L, 5500L..5999L), clipped.toList())
        assertEquals(900L, clipped.totalBytes())
        assertTrue(cached.intersect(listOf(2000L..3000L)).isEmpty())
    }
}
