package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.ItemRecord

interface ItemRecordRepository {
    fun findByDocumentIds(ids: List<String>): List<ItemRecord>
    fun put(records: Collection<ItemRecord>)
}
