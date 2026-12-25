package arne.jellyfindocumentsprovider.provider

import android.database.Cursor
import android.database.MatrixCursor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.MediaStore.Audio.AudioColumns
import arne.jellyfindocumentsprovider.R
import arne.jellyfindocumentsprovider.vfs.DocumentEntry
import arne.jellyfindocumentsprovider.vfs.VPath

private val DEFAULT_DOCUMENT_PROJECTION: Array<String> = arrayOf(
    Document.COLUMN_DOCUMENT_ID,
    Document.COLUMN_MIME_TYPE,
    Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_LAST_MODIFIED,
    Document.COLUMN_FLAGS,
    Document.COLUMN_SIZE,
    Document.COLUMN_ICON,
)

internal class DocumentProjection(projection: Array<String>?) {
    val columns = projection?.takeIf { it.isNotEmpty() } ?: DEFAULT_DOCUMENT_PROJECTION
    val needsMetadata = columns.any {
        when (it) {
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_FLAGS, Document.COLUMN_ICON -> false
            else -> true
        }
    }

    fun cursor(entries: List<DocumentEntry>): Cursor = MatrixCursor(columns, entries.size).apply {
        for (entry in entries) {
            val row = newRow()
            for (column in columns) row.add(entry.value(column))
        }
    }
}

internal fun DocumentEntry.value(column: String): Any? = when (column) {
    Document.COLUMN_DOCUMENT_ID -> documentId
    Document.COLUMN_DISPLAY_NAME -> directoryName ?: documentId.substringAfterLast('/')
    Document.COLUMN_MIME_TYPE -> item?.mimeType ?: Document.MIME_TYPE_DIR
    Document.COLUMN_SIZE -> item?.size ?: 0L
    Document.COLUMN_LAST_MODIFIED -> item?.lastModified ?: 0L
    Document.COLUMN_FLAGS -> 0
    AudioColumns.DURATION -> item?.duration
    AudioColumns.TITLE -> item?.title
    AudioColumns.ALBUM -> item?.album
    AudioColumns.TRACK -> item?.track
    AudioColumns.ARTIST -> item?.artist
    AudioColumns.BITRATE -> item?.bitrate
    AudioColumns.YEAR -> item?.year
    else -> null
}

private val DEFAULT_ROOT_PROJECTION = arrayOf(
    Root.COLUMN_ROOT_ID,
    Root.COLUMN_DOCUMENT_ID,
    Root.COLUMN_SUMMARY,
    Root.COLUMN_TITLE,
    Root.COLUMN_FLAGS,
    Root.COLUMN_MIME_TYPES,
    Root.COLUMN_AVAILABLE_BYTES,
    Root.COLUMN_ICON,
)

internal fun List<VPath>.rootCursor(projection: Array<String>?): Cursor {
    val columns = projection?.takeIf { it.isNotEmpty() } ?: DEFAULT_ROOT_PROJECTION
    val cursor = MatrixCursor(columns, size)
    for (root in this) {
        val row = cursor.newRow()
        for (column in columns) {
            row.add(when (column) {
                Root.COLUMN_ROOT_ID -> root.server.uuid
                Root.COLUMN_DOCUMENT_ID -> root.documentId
                Root.COLUMN_SUMMARY -> root.server.username
                Root.COLUMN_TITLE -> root.server.serverName
                Root.COLUMN_FLAGS -> Root.FLAG_SUPPORTS_IS_CHILD
                Root.COLUMN_MIME_TYPES -> "audio/*"
                Root.COLUMN_AVAILABLE_BYTES -> null
                Root.COLUMN_ICON -> R.drawable.ic_launcher_foreground
                else -> null
            })
        }
    }
    return cursor
}
