package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.*
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class RepositoryTest {
    private val store = MyObjectBox.builder().inMemory("test-${UUID.randomUUID()}").build()
    private val files = ObjectBoxVirtualFileRepository(store.boxFor(VirtualFile::class.java))
    private val folders = ObjectBoxFolderInfoRepository(store.boxFor(FolderInfo::class.java))
    private val items = ObjectBoxItemRecordRepository(store.boxFor(ItemRecord::class.java))
    private val cache = ObjectBoxCacheInfoRepository(store.boxFor(CacheInfo::class.java))

    @After
    fun tearDown() = store.close()

    @Test
    fun queryAndRemovalAreScopedToServerLibraryAndParent() {
        val path = "/Music/Live"
        for ((server, library) in listOf(1L to "a", 1L to "b", 2L to "a")) {
            folders.put(listOf(FolderInfo(path = path, libId = library, serverId = server)))
            files.put(listOf(VirtualFile(documentId = "$server-$library", libId = library, serverId = server,
                folderPath = path, sourcePath = "$path/Song.flac")))
        }
        assertEquals(2L, files.countByServerId(1))
        assertEquals("Live", folders.children("a", 1, "/Music").single().name)
        assertTrue(files.children("a", 1, null).isEmpty())
        assertEquals("1-a", files.children("a", 1, path).single().documentId)
        assertEquals(listOf("$path/Song.flac"), files.childPaths("a", 1, path).toList())
        assertEquals("1-b", files.findByPath("b", 1, "$path/Song.flac")?.documentId)
        assertEquals("2-a", files.findByPath("a", 2, "$path/Song.flac")?.documentId)
        assertNull(files.findByPath("b", 2, "$path/Song.flac"))
        assertNull(files.findByPath("a", 1, "$path/song.flac"))

        files.removeByLibId("a", 1)
        folders.removeByLibId("a", 1)
        assertNull(files.findByPath("a", 1, "$path/Song.flac"))
        assertNull(folders.find("a", 1, path))
        assertNotNull(files.findByPath("b", 1, "$path/Song.flac"))
        assertNotNull(files.findByPath("a", 2, "$path/Song.flac"))
        assertNotNull(folders.find("b", 1, path))
        assertNotNull(folders.find("a", 2, path))

        files.removeByServerId(1)
        folders.removeByServerId(1)
        assertEquals(0L, files.countByServerId(1))
        assertNull(folders.find("b", 1, path))
        assertNotNull(files.findByPath("a", 2, "$path/Song.flac"))
        assertNotNull(folders.find("a", 2, path))
    }

    @Test
    fun cacheRangesSurviveLookupByStableItemId() {
        val info = cache.getOrCreate("track", "track.flac")
        info.chunks.add(0L..9L)
        info.chunks.add(90L..99L)
        cache.put(info)

        val restored = cache.getOrCreate("track", "track.flac")
        assertEquals(info.id, restored.id)
        assertEquals(listOf(0L..9L, 90L..99L), restored.chunks.toList())
        cache.delete(restored.id)
        assertTrue(cache.findAll().isEmpty())
    }

    @Test
    fun batchedLookupIncludesIdsBeyondTheFirstPage() {
        val ids = List(1001) { "track-$it" }
        items.put(ids.map { ItemRecord(documentId = it) })
        assertEquals(ids.toSet(), items.findByDocumentIds(ids).map { it.documentId }.toSet())
    }
}
