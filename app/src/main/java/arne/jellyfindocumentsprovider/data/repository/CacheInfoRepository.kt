package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.CacheInfo

interface CacheInfoRepository {
    fun getOrCreate(documentId: String, path: String): CacheInfo
    fun put(cacheInfo: CacheInfo)
    fun findAll(): List<CacheInfo>
    fun delete(id: Long)
}
