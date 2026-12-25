package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.FolderInfo
import arne.jellyfindocumentsprovider.vfs.FolderInfo_
import io.objectbox.Box
import io.objectbox.query.QueryBuilder.StringOrder.CASE_SENSITIVE

class ObjectBoxFolderInfoRepository(private val box: Box<FolderInfo>) : FolderInfoRepository {
    override fun children(libId: String, serverId: Long, parent: String?) = box.query().apply {
        if (parent == null) isNull(FolderInfo_.parentPath)
        else equal(FolderInfo_.parentPath, parent, CASE_SENSITIVE)
        equal(FolderInfo_.libId, libId, CASE_SENSITIVE)
        equal(FolderInfo_.serverId, serverId)
    }.build().use { it.find() }

    override fun find(libId: String, serverId: Long, path: String) =
        box.query().equal(FolderInfo_.path, path, CASE_SENSITIVE).build().use { query ->
            query.find().firstOrNull { it.serverId == serverId && it.libId == libId }
        }

    override fun put(folders: Collection<FolderInfo>) {
        box.put(folders)
    }

    override fun removeByLibId(libId: String, serverId: Long) {
        box.query()
            .equal(FolderInfo_.libId, libId, CASE_SENSITIVE)
            .equal(FolderInfo_.serverId, serverId)
            .build().use { it.remove() }
    }

    override fun removeByServerId(serverId: Long) {
        box.query().equal(FolderInfo_.serverId, serverId).build().use { it.remove() }
    }
}
