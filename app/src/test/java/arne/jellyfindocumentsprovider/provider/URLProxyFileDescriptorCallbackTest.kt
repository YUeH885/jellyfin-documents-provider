package arne.jellyfindocumentsprovider.provider

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test

class URLProxyFileDescriptorCallbackTest {

    @Test
    fun onReadClampsNegativeCountsToZero() {
        val data = ByteArray(10)
        val ra = mockk<RandomAccess>(relaxed = true) {
            every { read(0, 10, data) } returns -1
        }
        assertEquals(0, URLProxyFileDescriptorCallback(ra) {}.onRead(0, 10, data))
    }

    @Test
    fun onReleaseRunsCleanupEvenWhenCursorCloseThrows() {
        var released = false
        val ra = mockk<RandomAccess>(relaxed = true) {
            every { close() } throws IllegalStateException("boom")
        }
        val callback = URLProxyFileDescriptorCallback(ra) { released = true }

        assertThrows(IllegalStateException::class.java) { callback.onRelease() }
        verify(exactly = 1) { ra.close() }
        assertTrue(released)
    }
}
