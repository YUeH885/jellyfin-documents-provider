package arne.jellyfindocumentsprovider.data

import android.content.Context
import arne.jellyfindocumentsprovider.data.repository.ObjectBoxCacheInfoRepository
import arne.jellyfindocumentsprovider.data.repository.ObjectBoxFolderInfoRepository
import arne.jellyfindocumentsprovider.data.repository.ObjectBoxItemRecordRepository
import arne.jellyfindocumentsprovider.data.repository.ObjectBoxServerRepository
import arne.jellyfindocumentsprovider.data.repository.ObjectBoxVirtualFileRepository
import arne.jellyfindocumentsprovider.vfs.CacheInfo
import arne.jellyfindocumentsprovider.vfs.FilesystemService
import arne.jellyfindocumentsprovider.vfs.FolderInfo
import arne.jellyfindocumentsprovider.vfs.ItemRecord
import arne.jellyfindocumentsprovider.vfs.JellyfinServer
import arne.jellyfindocumentsprovider.vfs.MyObjectBox
import arne.jellyfindocumentsprovider.vfs.VirtualFile

object AppDependencies {
    lateinit var repos: AppRepos
        private set
    lateinit var filesystemService: FilesystemService
        private set

    fun init(context: Context) {
        val appContext = context.applicationContext
        val store = MyObjectBox.builder().androidContext(appContext).build()
        repos = AppRepos(
            server = ObjectBoxServerRepository(store.boxFor(JellyfinServer::class.java)),
            virtualFile = ObjectBoxVirtualFileRepository(store.boxFor(VirtualFile::class.java)),
            folderInfo = ObjectBoxFolderInfoRepository(store.boxFor(FolderInfo::class.java)),
            cacheInfo = ObjectBoxCacheInfoRepository(store.boxFor(CacheInfo::class.java)),
            itemRecord = ObjectBoxItemRecordRepository(store.boxFor(ItemRecord::class.java)),
            write = { block -> store.runInTx { block() } },
        )
        filesystemService = FilesystemService(repos) { server -> server.asAccessor(appContext) }
    }
}
