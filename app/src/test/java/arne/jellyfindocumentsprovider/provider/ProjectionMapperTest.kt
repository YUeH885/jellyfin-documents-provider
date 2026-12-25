package arne.jellyfindocumentsprovider.provider

import android.provider.DocumentsContract.Document
import android.provider.MediaStore.Audio.AudioColumns
import arne.jellyfindocumentsprovider.vfs.DocumentEntry
import arne.jellyfindocumentsprovider.vfs.ItemRecord
import org.junit.Assert.*
import org.junit.Test

class ProjectionMapperTest {
    @Test
    fun directoryHasNoAudioMetadata() {
        val dir = DocumentEntry("/", "MyDir")
        assertEquals("/", dir.value(Document.COLUMN_DOCUMENT_ID))
        assertEquals("MyDir", dir.value(Document.COLUMN_DISPLAY_NAME))
        assertEquals(Document.MIME_TYPE_DIR, dir.value(Document.COLUMN_MIME_TYPE))
        assertEquals(0L, dir.value(Document.COLUMN_SIZE))
        assertEquals(0L, dir.value(Document.COLUMN_LAST_MODIFIED))
        assertNull(dir.value(AudioColumns.TITLE))
    }

    @Test
    fun fileColumnsUseOriginalNameAndIndexedMetadata() {
        val item = ItemRecord(
            mimeType = "audio/mpeg", lastModified = 2000L, size = 10000L,
            duration = 300L, year = 2024, title = "Song Title", album = "Album Name",
            track = 5, artist = "Artist Name", bitrate = 320
        )
        val entry = DocumentEntry("/Music/song.mp3", item = item)
        val expected = mapOf(
            Document.COLUMN_DOCUMENT_ID to "/Music/song.mp3",
            Document.COLUMN_DISPLAY_NAME to "song.mp3",
            Document.COLUMN_MIME_TYPE to "audio/mpeg",
            Document.COLUMN_SIZE to 10000L,
            Document.COLUMN_LAST_MODIFIED to 2000L,
            Document.COLUMN_FLAGS to 0,
            AudioColumns.DURATION to 300L,
            AudioColumns.TITLE to "Song Title",
            AudioColumns.ALBUM to "Album Name",
            AudioColumns.TRACK to 5,
            AudioColumns.ARTIST to "Artist Name",
            AudioColumns.BITRATE to 320,
            AudioColumns.YEAR to 2024,
            "unknown" to null,
        )
        for ((column, value) in expected) assertEquals(column, value, entry.value(column))
    }

    @Test
    fun onlyPathColumnsSkipMetadata() {
        val paths = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID, Document.COLUMN_FLAGS)
        assertFalse(DocumentProjection(paths).needsMetadata)
        assertTrue(DocumentProjection(paths + Document.COLUMN_MIME_TYPE).needsMetadata)
        assertTrue(DocumentProjection(arrayOf(AudioColumns.ALBUM)).needsMetadata)
        assertTrue(DocumentProjection(null).needsMetadata)
        assertArrayEquals(DocumentProjection(null).columns, DocumentProjection(emptyArray()).columns)
    }
}
