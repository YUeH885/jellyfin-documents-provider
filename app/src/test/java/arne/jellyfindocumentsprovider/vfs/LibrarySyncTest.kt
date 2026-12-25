package arne.jellyfindocumentsprovider.vfs

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySyncTest {
    private val manager = mockk<WorkManager>(relaxed = true)
    private val server = JellyfinServer(
        id = 42, uuid = "user", url = "https://example.invalid", serverName = "Test",
        library = mapOf("lib" to "Music"), username = "user"
    )

    @Test
    fun periodicRefreshWaitsForNetworkAndOneFullInterval() {
        val request = slot<PeriodicWorkRequest>()
        LibrarySync.schedule(manager, LibrarySync.DEFAULT_DAYS)
        verify {
            manager.enqueueUniquePeriodicWork(
                LibrarySync.PERIODIC, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, capture(request)
            )
        }
        val spec = request.captured.workSpec
        assertEquals(TimeUnit.DAYS.toMillis(3), spec.intervalDuration)
        assertEquals(spec.intervalDuration, spec.initialDelay)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertTrue(LibrarySync.PERIODIC in request.captured.tags)
    }

    @Test
    fun disablingPeriodicRefreshStillAllowsImmediateSetupForOneServer() {
        val request = slot<OneTimeWorkRequest>()
        LibrarySync.schedule(manager, 0)
        LibrarySync.firstConnection(manager, server)
        verify {
            manager.cancelUniqueWork(LibrarySync.PERIODIC)
            manager.enqueueUniqueWork("initial-library-refresh-42", ExistingWorkPolicy.KEEP, capture(request))
        }
        val spec = request.captured.workSpec
        assertEquals(42L, spec.input.getLong(LibrarySync.SERVER_ID, 0L))
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(0L, spec.initialDelay)
        assertFalse(LibrarySync.PERIODIC in request.captured.tags)
    }

    @Test
    fun firstConnectionWaitsForLibrarySelection() {
        LibrarySync.firstConnection(manager, server.copy(library = emptyMap()))
        verify(exactly = 0) { manager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) }
    }
}
