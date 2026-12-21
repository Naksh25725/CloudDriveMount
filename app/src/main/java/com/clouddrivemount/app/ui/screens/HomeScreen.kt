package com.clouddrivemount.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.clouddrivemount.app.ui.CloudUiState
import com.clouddrivemount.app.ui.components.StatusBadge
import com.clouddrivemount.app.ui.components.UsageMeterCard
import com.clouddrivemount.app.ui.components.formatBytes

@Composable
fun HomeScreen(
    state: CloudUiState,
    modifier: Modifier = Modifier,
    onOpenFiles: (String) -> Unit,
    onBrowseClick: (String) -> Unit,
    onClearCache: () -> Unit,
    onRefresh: () -> Unit
) {
    val mounted = state.accounts.filter { it.isMounted }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                "CloudDrive Mount",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                "SAF Virtual Drive • On-Demand Fetch • LRU Offline Cache",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        Icons.Rounded.CloudDone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (mounted.isNotEmpty()) "${mounted.size} Virtual Drive(s) Active" else "No Drives Mounted",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Visible in Android Files app under CloudDrive Mount",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusBadge(if (mounted.isNotEmpty()) "LIVE" else "OFF", emphasized = mounted.isNotEmpty())
                }
            }
        }

        item {
            UsageMeterCard(
                title = "Offline Cache Usage",
                subtitle = "${formatBytes(state.cacheStats.usedBytes)} / ${formatBytes(state.cacheStats.maxBytes)} • " +
                    "${state.cacheStats.fileCount} cached (${state.cacheStats.pinnedCount} pinned) • " +
                    "Hits: ${state.cacheStats.hitCount} / Misses: ${state.cacheStats.missCount}",
                fraction = state.cacheStats.usageFraction
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onRefresh, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Text("  Refresh")
                }
                OutlinedButton(onClick = onClearCache, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                    Text("  Trim Cache")
                }
            }
        }

        item {
            Text(
                "Mounted Roots",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        items(mounted, key = { it.id }) { account ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(account.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(account.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusBadge(account.provider.displayName)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { onBrowseClick(account.id) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                            Text("  Browse")
                        }
                        OutlinedButton(onClick = { onOpenFiles(account.id) }, modifier = Modifier.weight(1f)) {
                            Text("System Files")
                        }
                    }
                }
            }
        }
    }
}
