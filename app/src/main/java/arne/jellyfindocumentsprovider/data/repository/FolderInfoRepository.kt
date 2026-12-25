package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.FolderInfo

interface FolderInfoRepository {
    fun children(libId: String, serverId: Long, parent: String?): List<FolderInfo>
    fun find(libId: String, serverId: Long, path: String): FolderInfo?
    fun put(folders: Collection<FolderInfo>)
    fun removeByLibId(libId: String, serverId: Long)
    fun removeByServerId(serverId: Long)
}
