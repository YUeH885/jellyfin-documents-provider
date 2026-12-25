package arne.jellyfindocumentsprovider.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import arne.jellyfindocumentsprovider.common.readable
import arne.jellyfindocumentsprovider.provider.AudioCacheStats
import arne.jellyfindocumentsprovider.provider.StreamingCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.logcat

private enum class ClearAction { AUDIO, ALL }

@Composable
fun CacheScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<AudioCacheStats?>(null) }
    var busy by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var confirmAction by remember { mutableStateOf<ClearAction?>(null) }

    fun refresh(action: ClearAction? = null) {
        if (action == null && busy) return
        val previous = activeJob
        busy = true
        activeJob = scope.launch {
            try {
                if (action != null) previous?.join()
                stats = withContext(Dispatchers.IO) {
                    when (action) {
                        ClearAction.AUDIO -> StreamingCache.clearAudio(context)
                        ClearAction.ALL -> StreamingCache.clearAll(context)
                        null -> Unit
                    }
                    StreamingCache.stats(context)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR) { "Cache stats failed: ${e.message}" }
            } finally {
                busy = false
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    val audio = stats
    if (audio == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    val audioTracks = audio.complete + audio.partial
    val totalTracks = audioTracks + audio.metadataTracks

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Streaming audio", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { refresh() }, enabled = !busy) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh cache statistics")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(audio.bytes.readable, style = MaterialTheme.typography.headlineLarge)
                Text("Limit of ${audio.limit.readable}", style = MaterialTheme.typography.bodyMedium)
                val progress = if (audio.limit > 0) (audio.bytes.toFloat() / audio.limit).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp)
                )
                TrackCount("Complete tracks", audio.complete)
                Spacer(Modifier.height(8.dp))
                TrackCount("Partial tracks", audio.partial)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.Album, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Metadata & artwork", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(12.dp))
                Text(audio.metadataBytes.readable, style = MaterialTheme.typography.headlineLarge)
                Text(
                    "Not auto-cleared. Kept for fast rescans and cover art.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(16.dp))
                TrackCount("Tracks", audio.metadataTracks)
            }
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { confirmAction = ClearAction.AUDIO },
            enabled = !busy && audioTracks > 0
        ) { Text("Clear audio cache") }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { confirmAction = ClearAction.ALL },
            enabled = !busy && totalTracks > 0
        ) { Text("Clear all cache") }
    }

    confirmAction?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = {
                Text(if (action == ClearAction.AUDIO) "Clear audio cache?" else "Clear all cache?")
            },
            text = {
                Text(
                    if (action == ClearAction.AUDIO) {
                        "Cached audio playback data except tracks in use will be removed. Embedded tags and cover art will be kept."
                    } else {
                        "All cached audio, embedded tags, and cover art except tracks in use will be removed. Your music library index will stay intact."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    refresh(action)
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TrackCount(label: String, count: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(count.toString(), style = MaterialTheme.typography.titleMedium)
    }
}
