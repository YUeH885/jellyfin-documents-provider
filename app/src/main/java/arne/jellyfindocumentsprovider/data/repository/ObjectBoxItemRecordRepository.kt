package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.ItemRecord
import arne.jellyfindocumentsprovider.vfs.ItemRecord_
import io.objectbox.Box
import io.objectbox.query.QueryBuilder.StringOrder.CASE_SENSITIVE

class ObjectBoxItemRecordRepository(
    private val box: Box<ItemRecord>
) : ItemRecordRepository {
    override fun findByDocumentIds(ids: List<String>) = ids.chunked(1000).flatMap { batch ->
        box.query().`in`(ItemRecord_.documentId, batch.toTypedArray(), CASE_SENSITIVE).build().use { it.find() }
    }

    override fun put(records: Collection<ItemRecord>) {
        box.put(records)
    }
}
