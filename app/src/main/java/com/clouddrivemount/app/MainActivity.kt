package com.clouddrivemount.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clouddrivemount.app.saf.CloudDocumentsProvider
import com.clouddrivemount.app.ui.CloudViewModel
import com.clouddrivemount.app.ui.screens.AccountsScreen
import com.clouddrivemount.app.ui.screens.BrowserScreen
import com.clouddrivemount.app.ui.screens.HomeScreen
import com.clouddrivemount.app.ui.screens.SettingsScreen
import com.clouddrivemount.app.ui.theme.CloudDriveTheme

enum class AppTab(val label: String) {
    HOME("Mount"),
    FILES("Browse"),
    ACCOUNTS("Accounts"),
    SETTINGS("Cache")
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            CloudDriveTheme {
                val vm: CloudViewModel = viewModel()
                CloudDriveScaffold(
                    vm = vm,
                    onOpenInSystemFiles = ::openSystemFilesAtRoot,
                    onOpenDocumentExternally = ::openDocumentExternally
                )
            }
        }
    }

    private fun openSystemFilesAtRoot(accountId: String) {
        val rootUri = DocumentsContract.buildRootUri(CloudDocumentsProvider.AUTHORITY, accountId)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(rootUri, DocumentsContract.Root.MIME_TYPE_ITEM)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(
                this,
                "Open Android's Files app → Menu → CloudDrive Mount to browse.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openDocumentExternally(documentId: String, mimeType: String) {
        val uri: Uri = DocumentsContract.buildDocumentUri(CloudDocumentsProvider.AUTHORITY, documentId)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "No app installed to open $mimeType", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun CloudDriveScaffold(
    vm: CloudViewModel,
    onOpenInSystemFiles: (String) -> Unit,
    onOpenDocumentExternally: (String, String) -> Unit
) {
    var activeTab by remember { mutableStateOf(AppTab.HOME) }
    val state by vm.uiState.collectAsState()

    Scaffold(
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        AppTab.HOME -> Icons.Rounded.Home
                        AppTab.FILES -> Icons.Rounded.FolderOpen
                        AppTab.ACCOUNTS -> Icons.Rounded.AccountCircle
                        AppTab.SETTINGS -> Icons.Rounded.Settings
                    }
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        val modifier = Modifier.padding(innerPadding)
        when (activeTab) {
            AppTab.HOME -> HomeScreen(
                state = state,
                modifier = modifier,
                onOpenFiles = { accId -> onOpenInSystemFiles(accId) },
                onBrowseClick = { accId ->
                    vm.selectAccount(accId)
                    activeTab = AppTab.FILES
                },
                onClearCache = { vm.clearCache(includePinned = false) },
                onRefresh = { vm.refreshCurrentFolder() }
            )

            AppTab.FILES -> BrowserScreen(
                state = state,
                modifier = modifier,
                onSelectAccount = vm::selectAccount,
                onOpenFolder = vm::openFolder,
                onNavigateUp = vm::navigateUp,
                onFetchAndOpen = { node ->
                    vm.fetchFileToCache(node) { docId ->
                        onOpenDocumentExternally(docId, node.mimeType)
                    }
                },
                onTogglePin = vm::togglePin,
                onCreateTextFile = vm::createSampleFile,
                onRefresh = vm::refreshCurrentFolder
            )

            AppTab.ACCOUNTS -> AccountsScreen(
                state = state,
                modifier = modifier,
                onToggleMount = vm::toggleAccountMount,
                onRemoveAccount = vm::removeAccount,
                onAddDemoAccount = vm::addDemoAccount,
                onConnectGoogleDrive = vm::connectGoogleDriveWithToken,
                onConnectTeraBox = vm::connectTeraBoxWithToken
            )

            AppTab.SETTINGS -> SettingsScreen(
                state = state,
                modifier = modifier,
                onUpdateSettings = vm::updateCacheSettings,
                onClearUnpinned = { vm.clearCache(includePinned = false) },
                onClearAll = { vm.clearCache(includePinned = true) }
            )
        }
    }
}
