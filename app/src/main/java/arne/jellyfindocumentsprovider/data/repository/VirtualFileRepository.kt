package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.VirtualFile

interface VirtualFileRepository {
    fun childPaths(libId: String, serverId: Long, parent: String?): Array<String>
    fun children(libId: String, serverId: Long, parent: String?): List<VirtualFile>
    fun findByPath(libId: String, serverId: Long, path: String): VirtualFile?
    fun countByServerId(serverId: Long): Long
    fun put(files: Collection<VirtualFile>)
    fun removeByLibId(libId: String, serverId: Long)
    fun removeByServerId(serverId: Long)
}
