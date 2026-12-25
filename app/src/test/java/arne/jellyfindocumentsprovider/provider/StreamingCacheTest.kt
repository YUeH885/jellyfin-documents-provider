package arne.jellyfindocumentsprovider.provider

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingCacheTest {
    private val old = CacheEntry(1, "old", 50, 10)
    private val recent = CacheEntry(2, "recent", 40, 20)
    private val playing = CacheEntry(3, "playing", 90, 1)
    private val entries = listOf(recent, playing, old)

    @Test
    fun evictsOldestFirstAndCountsActiveBytesWithoutDeletingThem() {
        assertEquals(listOf(old), evictionCandidates(entries, setOf("playing"), 130, 0))
        assertEquals(listOf(old, recent), evictionCandidates(entries, setOf("playing"), 80, 0))
    }

    @Test
    fun removesExpiredEntriesEvenBelowLimit() {
        assertEquals(listOf(old), evictionCandidates(entries, setOf("playing"), 500, 10))
    }
}
