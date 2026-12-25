package arne.jellyfindocumentsprovider.vfs

import io.objectbox.annotation.Entity
import io.objectbox.annotation.Id
import io.objectbox.annotation.Index

@Entity
data class FolderInfo(
    @Id var id: Long = 0,
    @Index val path: String,
    @Index val libId: String,
    val name: String = path.substringAfterLast('/'),
    @Index val serverId: Long,
    @Index val parentPath: String? = path.substringBeforeLast('/', "").ifEmpty { null },
)
