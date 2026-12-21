package com.clouddrivemount.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clouddrivemount.app.CloudDriveApp
import com.clouddrivemount.app.data.model.CacheSettings
import com.clouddrivemount.app.data.model.CacheStats
import com.clouddrivemount.app.data.model.CloudAccount
import com.clouddrivemount.app.data.model.CloudNode
import com.clouddrivemount.app.data.model.CloudProviderType
import com.clouddrivemount.app.saf.CloudDocumentsProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class BrowserItem(
    val node: CloudNode,
    val documentId: String,
    val isCached: Boolean,
    val isPinned: Boolean
)

data class CloudUiState(
    val accounts: List<CloudAccount> = emptyList(),
    val selectedAccountId: String? = null,
    val currentFolderId: String = CloudNode.ROOT_PARENT_ID,
    val folderStack: List<Pair<String, String>> = listOf(CloudNode.ROOT_PARENT_ID to "Root"),
    val items: List<BrowserItem> = emptyList(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val cacheStats: CacheStats = CacheStats(),
    val settings: CacheSettings = CacheSettings()
)

class CloudViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as CloudDriveApp
    private val _uiState = MutableStateFlow(CloudUiState())
    val uiState: StateFlow<CloudUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                app.accountStore.accounts,
                app.cacheManager.stats,
                app.accountStore.settings
            ) { accounts, stats, settings ->
                Triple(accounts, stats, settings)
            }.collect { (accounts, stats, settings) ->
                val currentSelected = _uiState.value.selectedAccountId
                val nextSelected = if (accounts.any { it.id == currentSelected }) {
                    currentSelected
                } else {
                    accounts.firstOrNull()?.id
                }
                _uiState.update {
                    it.copy(
                        accounts = accounts,
                        selectedAccountId = nextSelected,
                        cacheStats = stats,
                        settings = settings
                    )
                }
                if (nextSelected != null && _uiState.value.items.isEmpty() && !_uiState.value.isLoading) {
                    loadFolder(nextSelected, _uiState.value.currentFolderId)
                }
            }
        }
    }

    fun selectAccount(accountId: String) {
        _uiState.update {
            it.copy(
                selectedAccountId = accountId,
                currentFolderId = CloudNode.ROOT_PARENT_ID,
                folderStack = listOf(CloudNode.ROOT_PARENT_ID to "Root"),
                items = emptyList(),
                statusMessage = null
            )
        }
        loadFolder(accountId, CloudNode.ROOT_PARENT_ID)
    }

    fun openFolder(node: CloudNode) {
        val accountId = _uiState.value.selectedAccountId ?: return
        _uiState.update {
            it.copy(
                currentFolderId = node.id,
                folderStack = it.folderStack + (node.id to node.name),
                statusMessage = null
            )
        }
        loadFolder(accountId, node.id)
    }

    fun navigateUp() {
        val state = _uiState.value
        val accountId = state.selectedAccountId ?: return
        if (state.folderStack.size <= 1) return
        val newStack = state.folderStack.dropLast(1)
        val parentId = newStack.last().first
        _uiState.update {
            it.copy(currentFolderId = parentId, folderStack = newStack, statusMessage = null)
        }
        loadFolder(accountId, parentId)
    }

    fun refreshCurrentFolder() {
        val state = _uiState.value
        val accountId = state.selectedAccountId ?: return
        loadFolder(accountId, state.currentFolderId)
    }

    private fun loadFolder(accountId: String, folderId: String) {
        val provider = app.getProvider(accountId) ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, statusMessage = null) }
            runCatching {
                val children = provider.listChildren(folderId)
                children.map { node ->
                    val docId = CloudDocumentsProvider.encodeId(accountId, node.id)
                    BrowserItem(
                        node = node,
                        documentId = docId,
                        isCached = app.cacheManager.isCached(docId),
                        isPinned = app.cacheManager.isPinned(docId)
                    )
                }
            }.onSuccess { mapped ->
                _uiState.update { it.copy(items = mapped, isLoading = false) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        items = emptyList(),
                        isLoading = false,
                        statusMessage = "Load failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun fetchFileToCache(node: CloudNode, onReady: (String) -> Unit) {
        val accountId = node.accountId
        val docId = CloudDocumentsProvider.encodeId(accountId, node.id)
        val existing = app.cacheManager.getCachedFile(docId)
        if (existing != null) {
            onReady(docId)
            refreshCurrentFolder()
            return
        }

        if (app.accountStore.settings.value.wifiOnlyFetch && !app.isOnWifi()) {
            _uiState.update { it.copy(statusMessage = "Wi-Fi only fetch enabled. Connect to Wi-Fi.") }
            return
        }

        val provider = app.getProvider(accountId) ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, statusMessage = "Fetching ${node.name}...") }
            val dest = app.cacheManager.allocateTempFile(docId, node.name)
            runCatching {
                provider.downloadToFile(node.id, dest)
                app.cacheManager.recordCachedFile(docId, accountId, node.name, dest)
            }.onSuccess {
                _uiState.update { it.copy(isLoading = false, statusMessage = "Cached ${node.name}") }
                refreshCurrentFolder()
                onReady(docId)
            }.onFailure { err ->
                dest.delete()
                _uiState.update {
                    it.copy(isLoading = false, statusMessage = "Fetch failed: ${err.message}")
                }
            }
        }
    }

    fun togglePin(item: BrowserItem) {
        if (item.isPinned) {
            app.cacheManager.setPinned(item.documentId, false)
            refreshCurrentFolder()
        } else if (item.isCached) {
            app.cacheManager.setPinned(item.documentId, true)
            refreshCurrentFolder()
        } else {
            fetchFileToCache(item.node) { docId ->
                app.cacheManager.setPinned(docId, true)
                refreshCurrentFolder()
            }
        }
    }

    fun createSampleFile(name: String) {
        val state = _uiState.value
        val accountId = state.selectedAccountId ?: return
        val provider = app.getProvider(accountId) ?: return
        viewModelScope.launch {
            runCatching {
                val created = provider.createNode(state.currentFolderId, name, "text/plain")
                val tmp = app.cacheManager.allocateTempFile(
                    CloudDocumentsProvider.encodeId(accountId, created.id),
                    created.name
                )
                tmp.writeText("Created from CloudDrive Mount on ${java.util.Date()}\n")
                provider.uploadFromFile(created.id, tmp, "text/plain")
                app.cacheManager.recordCachedFile(
                    CloudDocumentsProvider.encodeId(accountId, created.id),
                    accountId,
                    created.name,
                    tmp
                )
            }.onSuccess {
                refreshCurrentFolder()
                _uiState.update { it.copy(statusMessage = "Created $name and synced to cloud.") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = "Create failed: ${err.message}") }
            }
        }
    }

    fun toggleAccountMount(accountId: String, mounted: Boolean) {
        app.accountStore.setMounted(accountId, mounted)
        app.notifySafRootsChanged()
    }

    fun removeAccount(accountId: String) {
        app.accountStore.removeAccount(accountId)
        app.invalidateProvider(accountId)
    }

    fun addDemoAccount() {
        val id = "demo_${UUID.randomUUID().toString().take(6)}"
        app.accountStore.addAccount(
            CloudAccount(
                id = id,
                provider = CloudProviderType.DEMO_CLOUD,
                displayName = "Sandbox Drive (${id.takeLast(3).uppercase()})",
                email = "$id@clouddrivemount.app",
                isMounted = true,
                usedBytes = 1480L,
                totalBytes = 15L * 1024L * 1024L * 1024L
            )
        )
        app.notifySafRootsChanged()
    }

    fun connectGoogleDriveWithToken(displayName: String, email: String, accessToken: String) {
        val id = "gdrive_${email.hashCode().toUInt()}"
        app.accountStore.addAccount(
            CloudAccount(
                id = id,
                provider = CloudProviderType.GOOGLE_DRIVE,
                displayName = displayName.ifBlank { "Google Drive" },
                email = email,
                accessToken = accessToken,
                isMounted = true
            )
        )
        app.invalidateProvider(id)
        viewModelScope.launch {
            val quota = app.getProvider(id)?.fetchStorageQuota()
            if (quota != null) {
                app.accountStore.updateQuota(id, quota.first, quota.second)
            }
        }
    }

    fun connectTeraBoxWithToken(displayName: String, email: String, accessToken: String) {
        val id = "terabox_${email.hashCode().toUInt()}"
        app.accountStore.addAccount(
            CloudAccount(
                id = id,
                provider = CloudProviderType.TERABOX,
                displayName = displayName.ifBlank { "TeraBox (1 TB)" },
                email = email,
                accessToken = accessToken,
                isMounted = true,
                totalBytes = 1024L * 1024L * 1024L * 1024L
            )
        )
        app.invalidateProvider(id)
        viewModelScope.launch {
            val quota = app.getProvider(id)?.fetchStorageQuota()
            if (quota != null) {
                app.accountStore.updateQuota(id, quota.first, quota.second)
            }
        }
    }

    fun updateCacheSettings(settings: CacheSettings) {
        app.accountStore.updateSettings(settings)
        app.cacheManager.enforceLimit()
    }

    fun clearCache(includePinned: Boolean) {
        app.cacheManager.clearCache(includePinned)
        refreshCurrentFolder()
        _uiState.update {
            it.copy(statusMessage = if (includePinned) "Cleared entire cache." else "Cleared unpinned cache.")
        }
    }
}
