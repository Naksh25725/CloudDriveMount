package com.clouddrivemount.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.clouddrivemount.app.ui.CloudUiState
import com.clouddrivemount.app.ui.components.UsageMeterCard
import com.clouddrivemount.app.ui.components.formatBytes
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: CloudUiState,
    modifier: Modifier = Modifier,
    onUpdateSettings: (com.clouddrivemount.app.data.model.CacheSettings) -> Unit,
    onClearUnpinned: () -> Unit,
    onClearAll: () -> Unit
) {
    val maxMb = (state.settings.maxCacheBytes / (1024L * 1024L)).toFloat().coerceIn(50f, 2048f)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Cache & Storage", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        UsageMeterCard(
            title = "Current Cache Footprint",
            subtitle = "${formatBytes(state.cacheStats.usedBytes)} used of ${formatBytes(state.cacheStats.maxBytes)} • " +
                "${state.cacheStats.pinnedCount} pinned offline",
            fraction = state.cacheStats.usageFraction
        )

        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Max Cache Size: ${maxMb.roundToInt()} MB", fontWeight = FontWeight.SemiBold)
                Slider(
                    value = maxMb,
                    onValueChange = { mb ->
                        val bytes = mb.roundToInt().toLong() * 1024L * 1024L
                        onUpdateSettings(state.settings.copy(maxCacheBytes = bytes))
                    },
                    valueRange = 50f..2048f
                )
                Text("Cache Expiry (TTL): ${state.settings.ttlHours} hours", fontWeight = FontWeight.SemiBold)
                Slider(
                    value = state.settings.ttlHours.toFloat(),
                    onValueChange = { hrs ->
                        onUpdateSettings(state.settings.copy(ttlHours = hrs.roundToInt()))
                    },
                    valueRange = 1f..720f
                )
            }
        }

        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Wi-Fi Only On-Demand Fetch", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Prevent mobile data usage when opening uncached files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.settings.wifiOnlyFetch,
                    onCheckedChange = { onUpdateSettings(state.settings.copy(wifiOnlyFetch = it)) }
                )
            }
        }

        OutlinedButton(onClick = onClearUnpinned, modifier = Modifier.fillMaxWidth()) {
            Text("Clear Unpinned Cache (Keep Offline Pins)")
        }

        Button(
            onClick = onClearAll,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Clear All Cached Files")
        }
    }
}
