package arne.jellyfindocumentsprovider.provider

import android.content.Context
import android.content.pm.PackageManager
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import androidx.test.core.app.ApplicationProvider
import arne.jellyfindocumentsprovider.data.AppDependencies
import arne.jellyfindocumentsprovider.vfs.JellyfinServer
import java.io.FileNotFoundException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class DocumentsProviderInstrumentedTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun providerIsRegistered_inManifest() {
        val providers = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PROVIDERS
        ).providers
        assertNotNull("No providers registered in manifest", providers)
        assertTrue(providers!!.any { it.authority == "arne.jellyfindocumentsprovider" })
    }

    @Test
    fun originalPathSurvivesTreeQueriesAndPathLookup() {
        val provider = DocumentsProvider()
        val user = "test-${System.nanoTime()}"
        val server = JellyfinServer(uuid = user, url = "https://example.invalid", serverName = "Test",
            library = mapOf("lib" to "Unrelated label"), username = "test")
        AppDependencies.repos.server.put(server)
        try {
            val root = provider.queryRoots(arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID)).use {
                generateSequence { if (it.moveToNext()) it.getString(0) to it.getString(1) else null }
                    .first { row -> row.first == user }.second
            }
            val folder = root + "Music"
            val track = "$folder/Disc 1/01. Song.flac"
            assertTrue(provider.isChildDocument(root, track))
            assertTrue(provider.isChildDocument(folder, track))
            assertFalse(provider.isChildDocument(root + "Mus", track))
            val full = requireNotNull(provider.findDocumentPath(null, track))
            assertEquals(user, full.rootId)
            assertEquals(listOf(root, folder, "$folder/Disc 1", track), full.path)
            val relative = requireNotNull(provider.findDocumentPath(folder, track))
            assertNull(relative.rootId)
            assertEquals(full.path.drop(1), relative.path)
            assertThrows(FileNotFoundException::class.java) { provider.findDocumentPath(root + "Mus", track) }
            provider.queryDocument(root, arrayOf(Document.COLUMN_DOCUMENT_ID)).use {
                assertTrue(it.moveToFirst())
                assertEquals(root, it.getString(0))
            }
            provider.queryDocument(track, null).use { assertEquals(0, it.count) }
        } finally {
            AppDependencies.repos.server.removeById(server.id)
        }
    }
}
