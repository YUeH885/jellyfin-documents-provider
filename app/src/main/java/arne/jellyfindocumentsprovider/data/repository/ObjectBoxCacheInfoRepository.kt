package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.CacheInfo
import arne.jellyfindocumentsprovider.vfs.CacheInfo_
import io.objectbox.Box
import io.objectbox.query.QueryBuilder.StringOrder.CASE_SENSITIVE

class ObjectBoxCacheInfoRepository(
    private val box: Box<CacheInfo>
) : CacheInfoRepository {
    override fun getOrCreate(documentId: String, path: String): CacheInfo {
        return box.query().equal(CacheInfo_.vfDocId, documentId, CASE_SENSITIVE).build().use { it.findFirst() } ?: CacheInfo(
            vfDocId = documentId, localPath = path
        ).apply { box.put(this) }
    }

    override fun put(cacheInfo: CacheInfo) {
        box.put(cacheInfo)
    }

    override fun findAll() = box.all

    override fun delete(id: Long) {
        box.remove(id)
    }

}
