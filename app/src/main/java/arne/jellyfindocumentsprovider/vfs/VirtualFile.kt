package arne.jellyfindocumentsprovider.vfs

import android.webkit.MimeTypeMap
import io.objectbox.annotation.Entity
import io.objectbox.annotation.Id
import io.objectbox.annotation.Index
import io.objectbox.relation.ToOne
import java.time.ZoneOffset
import org.jellyfin.sdk.model.api.BaseItemDto

@Entity
data class VirtualFile(
    @Id var id: Long = 0,
    val documentId: String,
    @Index val libId: String,
    @Index val serverId: Long = 0,
    @Index val folderPath: String?,
    @Index val sourcePath: String = "",
    val itemId: Long = 0,
) {
    lateinit var item: ToOne<ItemRecord>

    companion object {
        fun BaseItemDto.toVirtualFile(
            credential: JellyfinServer, libId: String, itemRecord: ItemRecord,
            path: String = sourcePath() ?: itemRecord.fallbackPath()
        ): VirtualFile {
            val documentId = id.toString()
            return VirtualFile(
                documentId = documentId,
                libId = libId,
                serverId = credential.id,
                folderPath = path.substringBeforeLast('/', "").ifEmpty { null },
                sourcePath = path,
            ).also {
                it.item.target = itemRecord
            }
        }

        fun BaseItemDto.toItemRecord(source: String? = sourcePath()): ItemRecord {
            val mediaSource = mediaSources?.firstOrNull()
            val filename = source?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            val extension = filename?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() }
            val mime = extension.toMIMEType().takeIf { it.startsWith("audio/") }
                ?: (mediaSource?.container ?: container)?.lowercase().toMIMEType()
            val documentId = id.toString()
            return ItemRecord(
                documentId = documentId,
                name = name ?: "Unknown",
                mimeType = mime,
                lastModified = 1000 * (dateCreated?.toEpochSecond(ZoneOffset.UTC) ?: 0),
                size = mediaSource?.size ?: 0,
                duration = runTimeTicks?.div(10000),
                year = productionYear,
                title = name,
                album = album,
                track = indexNumber,
                artist = artists?.takeIf { it.isNotEmpty() }?.joinToString(", "),
                bitrate = mediaSource?.bitrate,
            )
        }

        private fun String?.toMIMEType(): String = when (this) {
            "flac" -> "audio/flac"
            "wav", "wave" -> "audio/x-wav"
            "mp3" -> "audio/mpeg"
            "mp4", "m4a", "m4b" -> "audio/mp4"
            "ogg", "oga", "opus" -> "audio/ogg"
            null -> "application/octet-stream"
            else -> MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(this) ?: "application/octet-stream"
        }
    }
}

internal fun ItemRecord.fallbackPath(): String {
    val original = name.replace('/', '／').replace('\\', '／')
        .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "Unknown"
    val extension = audioExtension(mimeType)
    return if (extension == null || original.endsWith(".$extension", ignoreCase = true)) "/$original"
           else "/$original.$extension"
}

private fun audioExtension(mimeType: String): String? = when (mimeType) {
    "audio/flac", "audio/x-flac" -> "flac"
    "audio/mpeg" -> "mp3"
    "audio/wav", "audio/x-wav" -> "wav"
    "audio/ogg", "application/ogg" -> "ogg"
    "audio/mp4", "audio/x-m4a" -> "m4a"
    else -> if (mimeType.startsWith("audio/")) {
        MimeTypeMap.getSingleton()?.getExtensionFromMimeType(mimeType)
    } else null
}
