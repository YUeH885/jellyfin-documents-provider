package arne.jellyfindocumentsprovider.ui.serverWizard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import arne.jellyfindocumentsprovider.data.AppDependencies
import arne.jellyfindocumentsprovider.vfs.JellyfinServer
import arne.jellyfindocumentsprovider.vfs.JellyfinTokenStore
import arne.jellyfindocumentsprovider.vfs.LibrarySync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.logcat

private data class Library(val id: String, val name: String, val type: String?)

@Composable
fun LibrarySelectionScreen(
    server: JellyfinServer,
    onSaved: () -> Unit,
    accessToken: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val checked = remember(server) { mutableStateMapOf<String, Boolean>() }
    var libraries by remember(server) { mutableStateOf<List<Library>?>(null) }
    var failed by remember(server) { mutableStateOf(false) }
    var saving by remember(server) { mutableStateOf(false) }
    var reloadAttempt by remember(server) { mutableIntStateOf(0) }

    LaunchedEffect(server, reloadAttempt) {
        failed = false
        libraries = null
        try {
            val available = withContext(Dispatchers.IO) {
                server.asAccessor(context, accessToken).libraries().orEmpty().map {
                    Library(it.id.toString(), it.name ?: "Unknown", it.collectionType?.name)
                }
            }
            available.forEach { checked.putIfAbsent(it.id, it.id in server.library) }
            libraries = available
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR) { "Failed to load libraries: ${e.javaClass.simpleName}: ${e.message}" }
            failed = true
        }
    }

    val available = libraries
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            failed -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Could not load libraries")
                OutlinedButton(onClick = { reloadAttempt++ }) { Text("Retry") }
            }
            available == null -> CircularProgressIndicator()
            available.isEmpty() -> Text("No libraries found")
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                available.forEach { library ->
                    val selected = checked[library.id] == true
                    ElevatedCard(
                        modifier = Modifier.padding(bottom = 16.dp),
                        enabled = !saving,
                        onClick = { checked[library.id] = !selected }
                    ) {
                        ListItem(
                            headlineContent = { Text(library.name) },
                            supportingContent = { Text(library.type ?: "Unknown type") },
                            trailingContent = { Checkbox(checked = selected, onCheckedChange = null) }
                        )
                    }
                }
                Button(
                    enabled = !saving,
                    onClick = {
                        saving = true
                        val selected = available.filter { checked[it.id] == true }.associate { it.id to it.name }
                        val updated = server.copy(library = selected)
                        val removedLibs = server.library.keys - selected.keys
                        val addedLibs = selected.keys - server.library.keys
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    if (accessToken != null) {
                                        JellyfinTokenStore.save(context, updated.uuid, accessToken)
                                    }
                                    val repos = AppDependencies.repos
                                    repos.write {
                                        repos.server.put(updated)
                                        if (updated.id != 0L) {
                                            for (libId in removedLibs) {
                                                repos.virtualFile.removeByLibId(libId, updated.id)
                                                repos.folderInfo.removeByLibId(libId, updated.id)
                                            }
                                        }
                                    }
                                    if (addedLibs.isNotEmpty()) {
                                        LibrarySync.firstConnection(WorkManager.getInstance(context), updated)
                                    }
                                }
                                onSaved()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                logcat(LogPriority.ERROR) { "Failed to save libraries: ${e.message}" }
                                saving = false
                            }
                        }
                    }
                ) { Text("Save") }
            }
        }
    }
}
