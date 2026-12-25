package arne.jellyfindocumentsprovider.vfs

import arne.jellyfindocumentsprovider.vfs.VirtualFile.Companion.toItemRecord
import arne.jellyfindocumentsprovider.vfs.VirtualFile.Companion.toVirtualFile
import java.time.LocalDateTime
import java.util.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaProtocol
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaSourceType
import org.jellyfin.sdk.model.api.MediaStreamProtocol
import org.jellyfin.sdk.model.api.MediaType
import org.junit.Assert.*
import org.junit.Test

class VirtualFileTest {

    private val credential = JellyfinServer(
        uuid = "user-1", url = "https://srv", serverName = "Srv",
        username = "u1", library = mapOf()
    )

    private fun mediaSource(
        container: String? = null,
        size: Long? = null,
        bitrate: Int? = null,
    ) = MediaSourceInfo(
        protocol = MediaProtocol.FILE,
        id = null, path = null, encoderPath = null, encoderProtocol = null,
        type = MediaSourceType.DEFAULT, container = container,
        size = size, name = null, isRemote = false, eTag = null,
        runTimeTicks = null, readAtNativeFramerate = false,
        ignoreDts = false, ignoreIndex = false, genPtsInput = false,
        supportsTranscoding = false, supportsDirectStream = false,
        supportsDirectPlay = false, isInfiniteStream = false,
        requiresOpening = false, openToken = null, requiresClosing = false,
        liveStreamId = null, bufferMs = null, requiresLooping = false,
        supportsProbing = false, videoType = null, isoType = null,
        video3dFormat = null, mediaStreams = emptyList(),
        mediaAttachments = emptyList(), formats = emptyList(),
        bitrate = bitrate, timestamp = null, requiredHttpHeaders = null,
        transcodingUrl = null, transcodingSubProtocol = MediaStreamProtocol.HTTP,
        transcodingContainer = null, analyzeDurationMs = null,
        defaultAudioStreamIndex = null, defaultSubtitleStreamIndex = null,
        hasSegments = false,
    )

    @Test
    fun toVirtualFile_basicFieldsAndMultipleArtists() {
        val dto = BaseItemDto(
            name = "Test Song",
            id = UUID.randomUUID(),
            type = BaseItemKind.AUDIO,
            mediaType = MediaType.AUDIO,
            runTimeTicks = 5_000_000L,
            productionYear = 2024,
            indexNumber = 3,
            artists = listOf("Alice", "Bob"),
            album = "Album Name",
            dateCreated = LocalDateTime.of(2024, 1, 15, 0, 0),
            mediaSources = listOf(
                mediaSource(container = "flac", size = 15_000_000L, bitrate = 1411),
                mediaSource(container = "mp3", size = 2_000_000L, bitrate = 320),
            )
        )

        val itemRecord = dto.toItemRecord()
        val vf = dto.toVirtualFile(credential, "lib-1", itemRecord)
        val item = vf.item.target

        assertEquals("Test Song", item.name)
        assertEquals(dto.id.toString(), vf.documentId)
        assertEquals("audio/flac", item.mimeType)
        assertEquals(15_000_000L, item.size)
        assertEquals(500L, item.duration)
        assertEquals(2024, item.year)
        assertEquals("Test Song", item.title)
        assertEquals("Album Name", item.album)
        assertEquals(3, item.track)
        assertEquals("Alice, Bob", item.artist)
        assertEquals(1411, item.bitrate)
        assertNull(vf.folderPath)
        assertEquals("lib-1", vf.libId)
    }

    @Test
    fun toVirtualFile_missingFieldsStayNullAndUnknownContainerFallsBack() {
        val dto = BaseItemDto(
            name = null, id = UUID.randomUUID(),
            type = BaseItemKind.AUDIO, mediaType = MediaType.AUDIO,
            artists = emptyList(),
            mediaSources = listOf(mediaSource(container = "xyzunknown"))
        )
        val itemRecord = dto.toItemRecord()
        val vf = dto.toVirtualFile(credential, "lib-1", itemRecord)
        val item = vf.item.target

        assertEquals("Unknown", item.name)
        assertEquals("application/octet-stream", item.mimeType)
        assertEquals(0L, item.size)
        assertNull(item.duration)
        assertNull(item.track)
        assertNull(item.artist)
        assertNull(item.bitrate)
        assertNull(vf.folderPath)
    }

    @Test
    fun fileExtensionTakesPrecedenceOverContainerForAudioMime() {
        val dto = BaseItemDto(
            name = "Track", path = "/Music/01. Track.WAV", id = UUID.randomUUID(),
            type = BaseItemKind.AUDIO, mediaType = MediaType.AUDIO,
            mediaSources = listOf(mediaSource(container = "mp3"))
        )
        assertEquals("audio/x-wav", dto.toItemRecord().mimeType)
    }

    @Test
    fun serverPathNormalizesSlashesAndPreservesOriginalName() {
        val path = "/Music/ゲーム「ハミダシクリエイティブ凸」Vocal Album／Madosoft/1.07.Little Silent Snow.flac"
        val dto = BaseItemDto(
            name = "Little Silent Snow", path = "\\Music\\\\Artist\\01. Song.flac", id = UUID.randomUUID(),
            type = BaseItemKind.AUDIO, mediaType = MediaType.AUDIO
        )
        assertEquals("/Music/Artist/01. Song.flac", dto.sourcePath())
        val original = dto.copy(path = path)
        val item = original.toItemRecord()
        val vf = original.toVirtualFile(credential, "lib-1", item)
        assertEquals(path, vf.sourcePath)
        assertEquals(path.substringBeforeLast('/'), vf.folderPath)
    }

    @Test
    fun rejectsRemoteUrlsAndUsesMediaSourceFilePath() {
        val dto = BaseItemDto(
            name = "Title", path = "https://example.com/audio?token=private", id = UUID.randomUUID(),
            type = BaseItemKind.AUDIO, mediaType = MediaType.AUDIO,
            mediaSources = listOf(mediaSource().copy(path = "/Music/f_track.MP3"))
        )
        assertEquals("/Music/f_track.MP3", dto.sourcePath())
        assertNull(dto.copy(mediaSources = emptyList()).sourcePath())
    }

    @Test
    fun missingPathGetsAudioSuffixWithoutCreatingExtraFolders() {
        assertEquals("/Part 1. A／B.flac", ItemRecord(name = "Part 1. A/B", mimeType = "audio/flac").fallbackPath())
        assertEquals("/Song.WAV", ItemRecord(name = "Song.WAV", mimeType = "audio/x-wav").fallbackPath())
        assertEquals("/Unknown.mp3", ItemRecord(name = "..", mimeType = "audio/mpeg").fallbackPath())
    }
}
