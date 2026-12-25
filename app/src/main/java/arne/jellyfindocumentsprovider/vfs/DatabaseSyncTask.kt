package arne.jellyfindocumentsprovider.vfs

import arne.jellyfindocumentsprovider.common.StatusEventManager
import arne.jellyfindocumentsprovider.data.AppRepos
import arne.jellyfindocumentsprovider.vfs.VirtualFile.Companion.toItemRecord
import arne.jellyfindocumentsprovider.vfs.VirtualFile.Companion.toVirtualFile
import logcat.LogPriority
import logcat.logcat
import org.jellyfin.sdk.model.api.BaseItemDto

class DatabaseSyncTask(
    private val api: JellyfinApi,
    private val repos: AppRepos,
    private val credential: JellyfinServer,
) {
    suspend fun sync(
        batchSize: Int = 1000,
        onProgress: (text: String, current: Int, currentTotal: Int) -> Unit
    ): Boolean {
        StatusEventManager.startSync(credential.uuid, "[${credential.name}] starting sync...")
        return try {
            syncLibraries(batchSize, onProgress)
        } finally {
            StatusEventManager.finishSync(credential.uuid)
        }
    }

    private suspend fun syncLibraries(
        batchSize: Int,
        onProgress: (String, Int, Int) -> Unit
    ): Boolean {
        onProgress("Getting total items to sync...", 0, -1)
        val libraryTotal = credential.library.keys.mapNotNull { libId ->
            val count = api.queryAudioItems(libId, limit = 0)?.totalRecordCount
            if (count == null) logcat(LogPriority.WARN) { "Skipped unavailable library $libId" }
            count?.let { libId to it }
        }.toMap()

        val total = libraryTotal.values.sum()
        var complete = libraryTotal.size == credential.library.size
        var fetched = 0
        onProgress("Found $total total items", 0, total)

        for ((libId, count) in libraryTotal) {
            val tracks = mutableListOf<BaseItemDto>()
            for (offset in 0 until count step batchSize) {
                val page = api.queryAudioItems(libId, offset, batchSize)?.items ?: break
                if (page.isEmpty()) break
                tracks.addAll(page)
                fetched += page.size
                onProgress("Syncing ${credential.library.getValue(libId)}...", fetched, total)
                StatusEventManager.updateSync(
                    credential.uuid, "[${credential.name}] Syncing $fetched/$total", fetched.toFloat() / total
                )
            }
            // Only replace a library once every page has arrived.
            if (tracks.size != count) {
                logcat(LogPriority.ERROR) { "Incomplete library $libId (${tracks.size}/$count). Keeping existing index." }
                complete = false
                continue
            }
            indexLibrary(libId, tracks)
        }

        if (complete) logcat(LogPriority.INFO) { "[${credential.name}] Synced $total tracks" }
        return complete
    }

    private fun indexLibrary(libId: String, tracks: List<BaseItemDto>) {
        val sources = tracks.map { it.sourcePath() }
        val previous = repos.itemRecord.findByDocumentIds(tracks.map { it.id.toString() })
            .associateBy { it.documentId }
        val folders = linkedMapOf<String, FolderInfo>()
        val changed = mutableListOf<ItemRecord>()
        val records = tracks.mapIndexed { index, track ->
            val source = sources[index]
            var parent = source?.substringBeforeLast('/', "")?.ifEmpty { null }
            while (parent != null && parent !in folders) {
                val info = FolderInfo(path = parent, libId = libId, serverId = credential.id)
                folders[parent] = info
                parent = info.parentPath
            }
            val item = track.toItemRecord(source)
            val existing = previous[item.documentId]
            // A range response may have corrected Jellyfin's reported size since the last sync.
            val record = if (existing == null) item else item.copy(
                id = existing.id,
                size = if (existing.lastModified == item.lastModified && existing.size > 0) existing.size else item.size
            )
            if (record != existing) changed += record
            record
        }
        // Only synthesized names need disambiguation. A real path always wins.
        val used = sources.filterNotNullTo(folders.keys.toMutableSet())
        val filePaths = records.mapIndexed { index, item ->
            sources[index] ?: run {
                val base = item.fallbackPath()
                var path = base
                var number = 2
                val dot = base.lastIndexOf('.').takeIf { it > 1 } ?: base.length
                while (!used.add(path)) path = base.substring(0, dot) + " (${number++})" + base.substring(dot)
                path
            }
        }
        repos.write {
            if (changed.isNotEmpty()) repos.itemRecord.put(changed)
            repos.virtualFile.removeByLibId(libId, credential.id)
            repos.folderInfo.removeByLibId(libId, credential.id)
            if (folders.isNotEmpty()) repos.folderInfo.put(folders.values)
            if (tracks.isNotEmpty()) repos.virtualFile.put(tracks.mapIndexed { index, track ->
                track.toVirtualFile(credential, libId, records[index], filePaths[index])
            })
        }
    }
}
