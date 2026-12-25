package arne.jellyfindocumentsprovider.vfs

import arne.jellyfindocumentsprovider.data.AppRepos
import io.mockk.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class FilesystemServiceTest {
    private val repos = AppRepos(mockk(), mockk(relaxed = true), mockk(relaxed = true), mockk(), mockk())
    private val server = JellyfinServer(
        id = 1, uuid = "user-1", url = "https://srv", serverName = "Server",
        username = "user", library = mapOf("l1" to "Songs", "l2" to "Other")
    )
    private val api = mockk<JellyfinApi>()
    private val service = FilesystemService(repos) { api }
    private val folder = "/Music/Disc 1"
    private val path = "$folder/01. Title.FLAC"
    private val file = VirtualFile(
        documentId = "track-id", libId = "l1", serverId = 1, folderPath = folder, sourcePath = path
    ).also {
        it.item.target = ItemRecord(name = "Title", mimeType = "audio/flac", size = 500)
    }

    @Before
    fun setup() {
        every { repos.server.findAll() } returns listOf(server)
        every { repos.virtualFile.findByPath(any(), any(), any()) } returns null
        every { repos.folderInfo.find(any(), any(), any()) } returns null
    }

    @Test
    fun rootListsSharedPhysicalFoldersOnceWithoutLibraryNames() {
        val root = service.getRoots().single()
        assertEquals("user-1", root.server.uuid)
        assertEquals("/", root.documentId)
        for (lib in server.library.keys) {
            every { repos.folderInfo.children(lib, 1, null) } returns
                listOf(FolderInfo(path = "/Music", libId = lib, serverId = 1))
        }
        val row = service.getChildren("/", includeMetadata = true).single()
        assertEquals(DocumentEntry("/Music", "Music"), row)
    }

    @Test
    fun listingQueryAndOpenUseIdenticalPhysicalPath() {
        every { repos.virtualFile.children("l1", 1, folder) } returns listOf(file)
        every { repos.virtualFile.findByPath("l1", 1, path) } returns file
        val factory: FileStreamFactory = { _, _, _ -> error("Unexpected audio request") }
        every { api.getAudioStreamFactory("track-id") } returns factory
        val row = service.getChildren(folder, includeMetadata = true).single()
        val doc = row.documentId
        assertEquals(path, doc)
        assertEquals(file.item.target, row.item)
        assertEquals(row, service.getOne(doc, includeMetadata = true))
        assertTrue(service.isChild("/Music", doc))
        assertFalse(service.isChild("/Mus", doc))
        assertSame(factory, service.openAudio(doc)!!.second)
    }

    @Test
    fun pathListingSkipsFileAndItemLoadingAndDeduplicatesSharedPaths() {
        for (lib in server.library.keys) {
            every { repos.virtualFile.childPaths(lib, 1, folder) } returns arrayOf(path)
        }
        val row = service.getChildren(folder, includeMetadata = false).single()
        assertEquals(DocumentEntry(path), row)
        verify(exactly = 0) { repos.virtualFile.children(any(), any(), any()) }
    }

    @Test
    fun onlySelectedLibrariesAreQueried() {
        val hidden = server.copy(library = mapOf("l2" to "Other"))
        every { repos.server.findAll() } returns listOf(hidden)
        assertNull(service.openAudio(path))
        assertNull(service.getOne(path, includeMetadata = true))
        verify(exactly = 0) { repos.virtualFile.findByPath("l1", any(), any()) }
    }

    @Test
    fun folderLookupUsesCompletePathEvenIfItLooksLikeAnAudioFile() {
        val dir = FolderInfo(path = "/Music/Live.flac", libId = "l2", serverId = 1)
        every { repos.folderInfo.find("l2", 1, dir.path) } returns dir
        val row = service.getOne(dir.path, includeMetadata = true)
        assertEquals(DocumentEntry(dir.path, "Live.flac"), row)
        assertNull(service.openAudio(dir.path))
    }

    @Test
    fun noServersExposeNoDocuments() {
        every { repos.server.findAll() } returns emptyList()
        assertTrue(service.getRoots().isEmpty())
        assertTrue(service.getChildren("/", includeMetadata = true).isEmpty())
        assertNull(service.openAudio(path))
    }
}
