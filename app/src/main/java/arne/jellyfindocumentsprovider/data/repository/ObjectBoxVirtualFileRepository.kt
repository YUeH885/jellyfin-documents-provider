package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.VirtualFile
import arne.jellyfindocumentsprovider.vfs.VirtualFile_
import io.objectbox.Box
import io.objectbox.query.QueryBuilder.StringOrder.CASE_SENSITIVE

class ObjectBoxVirtualFileRepository(private val box: Box<VirtualFile>) : VirtualFileRepository {
    private fun library(libId: String, serverId: Long) = box.query()
        .equal(VirtualFile_.libId, libId, CASE_SENSITIVE)
        .equal(VirtualFile_.serverId, serverId)

    // Evaluate the most selective path index before server/library filters.
    private fun childQuery(libId: String, serverId: Long, parent: String?) = box.query().apply {
        if (parent == null) isNull(VirtualFile_.folderPath)
        else equal(VirtualFile_.folderPath, parent, CASE_SENSITIVE)
        equal(VirtualFile_.libId, libId, CASE_SENSITIVE)
        equal(VirtualFile_.serverId, serverId)
    }

    override fun childPaths(libId: String, serverId: Long, parent: String?) =
        childQuery(libId, serverId, parent).build().use { it.property(VirtualFile_.sourcePath).findStrings() }

    override fun children(libId: String, serverId: Long, parent: String?) =
        childQuery(libId, serverId, parent).eager(VirtualFile_.item).build().use { it.find() }

    override fun findByPath(libId: String, serverId: Long, path: String) =
        // Intersecting the server and library indexes visits most of the library for a single path.
        box.query().equal(VirtualFile_.sourcePath, path, CASE_SENSITIVE).build().use { query ->
            query.find().firstOrNull { it.serverId == serverId && it.libId == libId }
        }

    override fun countByServerId(serverId: Long) =
        box.query().equal(VirtualFile_.serverId, serverId).build().use { it.count() }

    override fun put(files: Collection<VirtualFile>) {
        box.put(files)
    }

    override fun removeByLibId(libId: String, serverId: Long) {
        library(libId, serverId).build().use { it.remove() }
    }

    override fun removeByServerId(serverId: Long) {
        box.query().equal(VirtualFile_.serverId, serverId).build().use { it.remove() }
    }
}
