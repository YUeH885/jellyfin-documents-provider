package arne.jellyfindocumentsprovider.data

import arne.jellyfindocumentsprovider.data.repository.CacheInfoRepository
import arne.jellyfindocumentsprovider.data.repository.FolderInfoRepository
import arne.jellyfindocumentsprovider.data.repository.ItemRecordRepository
import arne.jellyfindocumentsprovider.data.repository.ServerRepository
import arne.jellyfindocumentsprovider.data.repository.VirtualFileRepository

data class AppRepos(
    val server: ServerRepository,
    val virtualFile: VirtualFileRepository,
    val folderInfo: FolderInfoRepository,
    val cacheInfo: CacheInfoRepository,
    val itemRecord: ItemRecordRepository,
    val write: (() -> Unit) -> Unit = { it() },
)
