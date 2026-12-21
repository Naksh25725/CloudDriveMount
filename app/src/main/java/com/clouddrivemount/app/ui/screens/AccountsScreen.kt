package com.clouddrivemount.app.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.clouddrivemount.app.ui.CloudUiState
import com.clouddrivemount.app.ui.components.StatusBadge
import com.clouddrivemount.app.ui.components.formatBytes

private enum class LinkDialogProvider { GOOGLE_DRIVE, TERABOX }

@Composable
fun AccountsScreen(
    state: CloudUiState,
    modifier: Modifier = Modifier,
    onToggleMount: (String, Boolean) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onAddDemoAccount: () -> Unit,
    onConnectGoogleDrive: (String, String, String) -> Unit,
    onConnectTeraBox: (String, String, String) -> Unit,
    onGoogleOneTapSignIn: () -> Unit
) {
    val context = LocalContext.current
    var activeDialog by remember { mutableStateOf<LinkDialogProvider?>(null) }
    var label by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var oauthToken by remember { mutableStateOf("") }
    var dialogError by remember { mutableStateOf<String?>(null) }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "Linked Cloud Accounts",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Sign in or register for free cloud storage (Google Drive 15 GB / TeraBox 1 TB), then mount it in Android Files.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onGoogleOneTapSignIn,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Text("  Sign in with Google Drive (One-Tap)")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            label = "Google Drive"
                            dialogError = null
                            activeDialog = LinkDialogProvider.GOOGLE_DRIVE
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Token Fallback")
                    }
                    Button(
                        onClick = {
                            label = "TeraBox (1 TB)"
                            dialogError = null
                            activeDialog = LinkDialogProvider.TERABOX
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Text("  TeraBox")
                    }
                }
                OutlinedButton(onClick = onAddDemoAccount, modifier = Modifier.fillMaxWidth()) {
                    Text("+ Add Sandbox Demo Drive")
                }
            }
        }

        items(state.accounts, key = { it.id }) { account ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    if (account.totalBytes > 0L) {
                        Text(
                            "Storage: ${formatBytes(account.usedBytes)} / ${formatBytes(account.totalBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Switch(
                                checked = account.isMounted,
                                onCheckedChange = { onToggleMount(account.id, it) }
                            )
                            Text(if (account.isMounted) "Mounted in SAF" else "Unmounted")
                        }
                        IconButton(onClick = { onRemoveAccount(account.id) }) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Disconnect",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }

    activeDialog?.let { provider ->
        val isGoogle = provider == LinkDialogProvider.GOOGLE_DRIVE
        val signupUrl = if (isGoogle) "https://developers.google.com/oauthplayground/" else "https://www.terabox.com/"
        val title = if (isGoogle) "Link Google Drive (15 GB free)" else "Link TeraBox (1 TB free)"
        val hint = if (isGoogle) {
            "Sign in with your Google account and paste an OAuth 2.0 bearer token (scope: drive)."
        } else {
            "Register or log in at TeraBox and paste your Open Platform OAuth access token."
        }

        AlertDialog(
            onDismissRequest = { activeDialog = null },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(hint, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { openUrl(signupUrl) }) {
                        Icon(Icons.Rounded.OpenInBrowser, contentDescription = null)
                        Text(if (isGoogle) "  Get ya29. Token (OAuth Playground)" else "  Register / Sign in to TeraBox")
                    }
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("Drive label") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Account email") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = oauthToken,
                        onValueChange = {
                            oauthToken = it
                            dialogError = null
                        },
                        label = { Text("OAuth access token (starts with ya29.)") },
                        placeholder = { Text("ya29.a0...") },
                        singleLine = true,
                        isError = dialogError != null
                    )
                    dialogError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = oauthToken.trim().removeSurrounding("\"").removePrefix("Bearer ").trim()
                        when {
                            email.isBlank() || cleaned.isBlank() -> {
                                dialogError = "Email and access token are required."
                            }
                            isGoogle && cleaned.startsWith("4/") -> {
                                dialogError = "That is an Authorization Code (4/...). Click 'Exchange authorization code for tokens' and paste the ya29. Access token instead."
                            }
                            isGoogle && cleaned.startsWith("1//") -> {
                                dialogError = "That is a Refresh Token (1//...). Paste the ya29. Access token instead."
                            }
                            else -> {
                                if (isGoogle) {
                                    onConnectGoogleDrive(label.trim(), email.trim(), cleaned)
                                } else {
                                    onConnectTeraBox(label.trim(), email.trim(), cleaned)
                                }
                                activeDialog = null
                                email = ""
                                oauthToken = ""
                                dialogError = null
                            }
                        }
                    }
                ) { Text("Connect & Mount") }
            },
            dismissButton = {
                TextButton(onClick = { activeDialog = null }) { Text("Cancel") }
            }
        )
    }
}
