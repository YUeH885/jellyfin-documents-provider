package arne.jellyfindocumentsprovider.vfs

import arne.jellyfindocumentsprovider.common.StatusEventManager
import arne.jellyfindocumentsprovider.data.AppRepos
import arne.jellyfindocumentsprovider.data.repository.*
import io.mockk.*
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaType
import org.junit.Assert.*
import org.junit.Test

class DatabaseSyncTaskTest {

    private val api = mockk<JellyfinApi>(relaxed = true)
    private val serverRepo = mockk<ServerRepository>(relaxed = true)
    private val vfRepo = mockk<VirtualFileRepository>(relaxed = true)
    private val folderInfoRepo = mockk<FolderInfoRepository>(relaxed = true)
    private val itemRecordRepo = mockk<ItemRecordRepository>(relaxed = true)

    private val repos = AppRepos(
        server = serverRepo,
        virtualFile = vfRepo,
        folderInfo = folderInfoRepo,
        cacheInfo = mockk(relaxed = true),
        itemRecord = itemRecordRepo,
    )

    private val credential = JellyfinServer(
        id = 42, uuid = "u1", url = "https://srv", serverName = "Srv",
        username = "user", library = mapOf("lib1" to "Music")
    )

    init {
        every { itemRecordRepo.findByDocumentIds(any()) } returns emptyList()
    }

    private val task get() = DatabaseSyncTask(api, repos, credential)

    private fun audioItem(name: String = "Song") =
        BaseItemDto(
            id = UUID.randomUUID(), name = name, type = BaseItemKind.AUDIO, mediaType = MediaType.AUDIO,
            runTimeTicks = 1000, indexNumber = 1, artists = listOf("Artist"),
        )

    private fun queryResult(total: Int, items: List<BaseItemDto> = emptyList(), startIndex: Int = 0) =
        BaseItemDtoQueryResult(items = items, totalRecordCount = total, startIndex = startIndex)

    @Test
    fun sync_emptyLibrary_noErrors() {
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(0)

        val progress = mutableListOf<String>()
        runBlocking { task.sync { text, _, _ -> progress.add(text) } }

        assertTrue(progress.isNotEmpty())
        verify { vfRepo.removeByLibId("lib1", credential.id) }
        coVerify(exactly = 1) { api.queryAudioItems("lib1", limit = 0) }
    }

    @Test
    fun failedSecondPageKeepsEarlierIndex() {
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(3)
        coEvery { api.queryAudioItems("lib1", 0, 2) } returns queryResult(3, listOf(audioItem(), audioItem()))
        coEvery { api.queryAudioItems("lib1", 2, 2) } returns null

        assertFalse(runBlocking { task.sync(batchSize = 2) { _, _, _ -> } })

        verify(exactly = 0) {
            vfRepo.removeByLibId(any(), any())
            folderInfoRepo.removeByLibId(any(), any())
            itemRecordRepo.put(any())
        }
    }

    @Test
    fun lastPartialPageCompletesTheLibraryAndReportsTotalProgress() {
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(3)
        coEvery { api.queryAudioItems("lib1", 0, 2) } returns queryResult(3, listOf(audioItem(), audioItem()))
        coEvery { api.queryAudioItems("lib1", 2, 2) } returns queryResult(3, listOf(audioItem()), 2)

        val progress = mutableListOf<Pair<Int, Int>>()
        assertTrue(runBlocking {
            task.sync(batchSize = 2) { _, current, total -> progress.add(current to total) }
        })
        assertEquals(listOf(2 to 3, 3 to 3), progress.takeLast(2))
        verify(exactly = 1) { vfRepo.put(match { it.size == 3 }) }
    }

    @Test
    fun sync_preservesOriginalNamesAndFolderHierarchy() {
        val item = audioItem(name = "Title").copy(path = "/music/Artist/Live/01. Intro.FLAC")
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(1)
        coEvery { api.queryAudioItems("lib1", 0, 1000) } returns queryResult(1, listOf(item))

        runBlocking { task.sync { _, _, _ -> } }

        verify {
            folderInfoRepo.put(match {
                it.toList() == listOf(
                    FolderInfo(path = "/music/Artist/Live", libId = "lib1", serverId = credential.id),
                    FolderInfo(path = "/music/Artist", libId = "lib1", serverId = credential.id),
                    FolderInfo(path = "/music", libId = "lib1", serverId = credential.id),
                )
            })
            vfRepo.put(match { list ->
                val vf = list.single()
                vf.sourcePath == item.path && vf.folderPath == "/music/Artist/Live" &&
                    vf.serverId == credential.id &&
                    vf.item.target.title == "Title" && vf.item.target.mimeType == "audio/flac"
            })
        }
    }

    @Test
    fun preservesCorrectedFileSizeAcrossSyncAndSkipsUnchangedRecordWrite() {
        val item = audioItem(name = "Track").copy(path = "/Track.flac")
        val existing = ItemRecord(
            id = 7, documentId = item.id.toString(), name = "Track", mimeType = "audio/flac",
            lastModified = 0L, size = 12345L, duration = 0L, title = "Track", track = 1, artist = "Artist"
        )
        every { itemRecordRepo.findByDocumentIds(listOf(existing.documentId)) } returns listOf(existing)
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(1)
        coEvery { api.queryAudioItems("lib1", 0, 1000) } returns queryResult(1, listOf(item))

        assertTrue(runBlocking { task.sync { _, _, _ -> } })
        verify(exactly = 0) { itemRecordRepo.put(any()) }
        verify { vfRepo.put(match { it.single().item.target.size == 12345L }) }
    }

    @Test
    fun partialMultiLibraryFailureIndexesAvailableLibraryAndReturnsFalse() {
        val multi = credential.copy(library = mapOf("lib1" to "Music", "lib2" to "Missing"))
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(1)
        coEvery { api.queryAudioItems("lib1", 0, 1000) } returns queryResult(1, listOf(audioItem()))
        coEvery { api.queryAudioItems("lib2", limit = 0) } returns null

        assertFalse(runBlocking { DatabaseSyncTask(api, repos, multi).sync { _, _, _ -> } })
        verify(exactly = 1) { vfRepo.removeByLibId("lib1", multi.id) }
        verify(exactly = 0) { vfRepo.removeByLibId("lib2", multi.id) }
    }

    @Test
    fun missingPathsNeverDisplaceARealFile() {
        val missing = audioItem(name = "Intro").copy(container = "mp3")
        val real = audioItem(name = "Title").copy(path = "/Intro.mp3")
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(2)
        coEvery { api.queryAudioItems("lib1", 0, 1000) } returns queryResult(2, listOf(missing, real))
        runBlocking { task.sync { _, _, _ -> } }
        verify {
            vfRepo.put(match {
                it.map(VirtualFile::sourcePath) == listOf("/Intro (2).mp3", "/Intro.mp3")
            })
        }
    }

    @Test
    fun unavailableLibraryDoesNotEraseTheIndex() {
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns null
        assertFalse(runBlocking { task.sync { _, _, _ -> } })
        verify(exactly = 0) { vfRepo.removeByLibId(any(), any()) }
    }

    @Test
    fun cancelledRefreshClearsProgressAndPreservesIndex() {
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(1)
        coEvery { api.queryAudioItems("lib1", 0, 1000) } throws CancellationException()
        assertThrows(CancellationException::class.java) {
            runBlocking { task.sync { _, _, _ -> } }
        }
        assertTrue(StatusEventManager.events.value.none { it.id == credential.uuid })
        verify(exactly = 0) { vfRepo.removeByLibId(any(), any()) }
    }

    @Test
    fun incompletePageDoesNotEraseTheIndex() {
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(10)
        coEvery { api.queryAudioItems("lib1", 0, 1000) } returns queryResult(0, emptyList())

        assertFalse(runBlocking { task.sync { _, _, _ -> } })

        coVerify(exactly = 1) { api.queryAudioItems("lib1", 0, 1000) }
        verify(exactly = 0) { vfRepo.removeByLibId(any(), any()) }
    }

    @Test
    fun missingPathUsesTheServerRoot() {
        coEvery { api.queryAudioItems("lib1", limit = 0) } returns queryResult(1)
        coEvery { api.queryAudioItems("lib1", 0, 1000) } returns queryResult(1,
            listOf(audioItem(name = "NoAlbumTrack")))

        runBlocking { task.sync { _, _, _ -> } }
        verify { vfRepo.put(match { it.single().folderPath == null }) }
        verify(exactly = 0) { folderInfoRepo.put(any()) }
    }
}
