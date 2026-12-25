package arne.jellyfindocumentsprovider.ui.main

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import arne.jellyfindocumentsprovider.common.preferences
import arne.jellyfindocumentsprovider.provider.StreamingCache
import arne.jellyfindocumentsprovider.vfs.LibrarySync

@Composable
fun SettingScreen() {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text("Automatic refresh", style = MaterialTheme.typography.titleMedium)
        Text(
            "Refresh selected music libraries when online. Audio files are not downloaded.",
            style = MaterialTheme.typography.bodySmall
        )
        PreferenceOptions(
            LibrarySync.INTERVAL, LibrarySync.DEFAULT_DAYS, listOf(0, 1, 3, 7),
            label = {
                when (it) {
                    0 -> "Off"
                    1 -> "1 day"
                    else -> "$it days"
                }
            }
        ) { days -> LibrarySync.schedule(WorkManager.getInstance(context), days) }
        Spacer(Modifier.height(16.dp))
        BackgroundPlaybackSetting()
        Spacer(Modifier.height(16.dp))
        Text("Streaming cache", style = MaterialTheme.typography.titleMedium)
        Text(
            "Remove the least recently used audio first. Files in use, tags, and cover art are kept.",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))
        Text("Size limit", style = MaterialTheme.typography.bodyMedium)
        PreferenceOptions(StreamingCache.LIMIT_GB, StreamingCache.DEFAULT_LIMIT,
            listOf(1, 2, 5, 10), { "$it GB" }) { StreamingCache.requestTrim() }
        Spacer(Modifier.height(8.dp))
        Text("Expire after last access", style = MaterialTheme.typography.bodyMedium)
        PreferenceOptions(StreamingCache.EXPIRY_DAYS, StreamingCache.DEFAULT_EXPIRY,
            listOf(7, 14, 30, 90), { "$it days" }) { StreamingCache.requestTrim() }
    }
}

@Composable
private fun BackgroundPlaybackSetting() {
    val context = LocalContext.current
    Text("Background playback", style = MaterialTheme.typography.titleMedium)
    Text(
        "To keep streaming with the screen off, choose No restrictions in this app's battery settings. This may use more battery.",
        style = MaterialTheme.typography.bodySmall
    )
    OutlinedButton(onClick = { context.openBatterySettings() }) {
        Text("Open battery settings")
    }
}

private fun Context.openBatterySettings() {
    val appUri = Uri.fromParts("package", packageName, null)
    if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
        // HyperOS manages per-app restrictions separately from Android's Doze allowlist.
        val powerDetails = Intent()
            .setData(appUri)
            .putExtra("package_name", packageName)
            .putExtra("package_label", applicationInfo.loadLabel(packageManager).toString())
            .setClassName(
                "com.miui.securitycenter",
                "com.miui.powercenter.legacypowerrank.PowerDetailActivity"
            )
        try {
            startActivity(powerDetails)
            return
        } catch (_: ActivityNotFoundException) {
            // Some versions of Security Center omit the per-app battery screen.
        } catch (_: SecurityException) {
            // Some versions only allow system apps to open it directly.
        }
    }
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri))
}

@Composable
private fun PreferenceOptions(
    key: String, default: Int, options: List<Int>, label: (Int) -> String, onChange: (Int) -> Unit
) {
    val prefs = LocalContext.current.preferences
    var selected by remember(key) { mutableIntStateOf(prefs.getInt(key, default)) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { value ->
            FilterChip(
                selected = selected == value,
                onClick = {
                    if (selected == value) return@FilterChip
                    selected = value
                    prefs.edit().putInt(key, value).apply()
                    onChange(value)
                },
                label = { Text(label(value)) },
            )
        }
    }
}
