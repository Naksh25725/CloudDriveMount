package com.clouddrivemount.app

import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clouddrivemount.app.saf.CloudDocumentsProvider
import com.clouddrivemount.app.ui.CloudViewModel
import com.clouddrivemount.app.ui.screens.AccountsScreen
import com.clouddrivemount.app.ui.screens.BrowserScreen
import com.clouddrivemount.app.ui.screens.HomeScreen
import com.clouddrivemount.app.ui.screens.SettingsScreen
import com.clouddrivemount.app.ui.theme.CloudDriveTheme
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope

enum class AppTab(val label: String) {
    HOME("Mount"),
    FILES("Browse"),
    ACCOUNTS("Accounts"),
    SETTINGS("Cache")
}

class MainActivity : ComponentActivity() {

    private lateinit var cloudViewModel: CloudViewModel

    private val driveAuthLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            runCatching {
                val authResult = Identity.getAuthorizationClient(this)
                    .getAuthorizationResultFromIntent(result.data!!)
                val token = authResult.accessToken
                if (!token.isNullOrBlank()) {
                    cloudViewModel.connectGoogleDriveWithToken(
                        displayName = "Google Drive",
                        email = "google-drive-linked",
                        accessToken = token
                    )
                    Toast.makeText(this, "Google Drive connected & mounted!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "No access token returned by Google.", Toast.LENGTH_LONG).show()
                }
            }.onFailure { err ->
                Toast.makeText(this, "Google Sign-In failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "Google Sign-In cancelled.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        cloudViewModel = ViewModelProvider(this)[CloudViewModel::class.java]

        setContent {
            CloudDriveTheme {
                CloudDriveScaffold(
                    vm = cloudViewModel,
                    onOpenInSystemFiles = ::openSystemFilesAtRoot,
                    onOpenDocumentExternally = ::openDocumentExternally,
                    onStartGoogleOneTapSignIn = ::startGoogleDriveAuthorization
                )
            }
        }
    }

    private fun startGoogleDriveAuthorization() {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive")))
            .build()

        Identity.getAuthorizationClient(this)
            .authorize(request)
            .addOnSuccessListener { authResult ->
                if (authResult.hasResolution()) {
                    val pendingIntent = authResult.pendingIntent
                    if (pendingIntent != null) {
                        try {
                            driveAuthLauncher.launch(
                                IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                            )
                        } catch (e: IntentSender.SendIntentException) {
                            Toast.makeText(this, "Could not open Google consent: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                } else {
                    val token = authResult.accessToken
                    if (!token.isNullOrBlank()) {
                        cloudViewModel.connectGoogleDriveWithToken(
                            displayName = "Google Drive",
                            email = "google-drive-linked",
                            accessToken = token
                        )
                        Toast.makeText(this, "Google Drive connected & mounted!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Authorization succeeded but token was empty.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .addOnFailureListener { err ->
                Toast.makeText(
                    this,
                    "Google Auth error: ${err.message}. Verify Package Name + SHA-1 in Google Cloud Console.",
                    Toast.LENGTH_LONG
                ).show()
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
    onOpenDocumentExternally: (String, String) -> Unit,
    onStartGoogleOneTapSignIn: () -> Unit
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
                onConnectTeraBox = vm::connectTeraBoxWithToken,
                onGoogleOneTapSignIn = onStartGoogleOneTapSignIn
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
