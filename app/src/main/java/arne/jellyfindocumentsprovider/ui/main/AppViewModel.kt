package arne.jellyfindocumentsprovider.ui.main

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import arne.jellyfindocumentsprovider.data.AppDependencies
import arne.jellyfindocumentsprovider.ui.components.ServerListEntryInfo
import arne.jellyfindocumentsprovider.vfs.JellyfinTokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class AppViewModel : ViewModel() {
    private val _servers = MutableStateFlow<List<ServerListEntryInfo>>(emptyList())
    val servers: StateFlow<List<ServerListEntryInfo>>
        get() = _servers

    fun updateServerList() {
        viewModelScope.launch(Dispatchers.IO) {
            _servers.value = loadServers()
        }
    }

    fun deleteServer(context: Context, info: ServerListEntryInfo) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            val repos = AppDependencies.repos
            val removed = repos.server.findById(info.id)
            repos.write {
                repos.virtualFile.removeByServerId(info.id)
                repos.folderInfo.removeByServerId(info.id)
                repos.server.removeById(info.id)
            }
            if (removed != null && repos.server.findAll().none { it.uuid == removed.uuid }) {
                JellyfinTokenStore.remove(appContext, removed.uuid)
            }
            _servers.value = loadServers()
        }
    }

    private fun loadServers(): List<ServerListEntryInfo> {
        val repos = AppDependencies.repos
        return repos.server.findAll().map {
            ServerListEntryInfo(
                id = it.id,
                name = it.serverName,
                url = it.url,
                user = it.username,
                itemCount = repos.virtualFile.countByServerId(it.id),
                libCount = it.library.size
            )
        }
    }
}
