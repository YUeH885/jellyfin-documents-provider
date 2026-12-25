package arne.jellyfindocumentsprovider.vfs

import io.objectbox.annotation.Convert
import io.objectbox.annotation.Entity
import io.objectbox.annotation.Id
import io.objectbox.annotation.Index

@Entity
data class CacheInfo(
    @Id var id: Long = 0,
    @Index val vfDocId: String,
    val localPath: String,
    @Convert(converter = CacheChunksConverter::class, dbType = String::class)
    val chunks: CacheChunks = CacheChunks(),
    val lastModified: Long = 0,
    val metadataOnly: Boolean = false,
)
