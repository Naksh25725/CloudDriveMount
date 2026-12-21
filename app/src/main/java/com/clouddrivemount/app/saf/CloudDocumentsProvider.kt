package com.clouddrivemount.app.saf

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import com.clouddrivemount.app.CloudDriveApp
import com.clouddrivemount.app.R
import com.clouddrivemount.app.data.model.CloudNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Virtual Drive implemented via Android's Storage Access Framework (SAF).
 *
 * Document ID encoding:
 *   "{accountId}::{remoteNodeId}"
 *
 * Benefits:
 * - No root access or FUSE kernel module required.
 * - Mounted cloud folders appear natively inside Android's Files app and every
 *   document picker across the OS.
 * - Files are fetched ON DEMAND only when [openDocument] is called.
 * - Writes sync back to the cloud provider when the caller closes the descriptor.
 */
class CloudDocumentsProvider : DocumentsProvider() {

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val app: CloudDriveApp
        get() = (context?.applicationContext as? CloudDriveApp) ?: CloudDriveApp.instance

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        val mountedAccounts = app.accountStore.accounts.value.filter { it.isMounted }

        mountedAccounts.forEach { account ->
            val available = (account.totalBytes - account.usedBytes).coerceAtLeast(0L)
            result.newRow().apply {
                add(Root.COLUMN_ROOT_ID, account.id)
                add(
                    Root.COLUMN_FLAGS,
                    Root.FLAG_SUPPORTS_CREATE or
                        Root.FLAG_SUPPORTS_IS_CHILD or
                        Root.FLAG_SUPPORTS_SEARCH
                )
                add(Root.COLUMN_ICON, R.drawable.ic_cloud_drive)
                add(Root.COLUMN_TITLE, account.displayName)
                add(Root.COLUMN_SUMMARY, account.email)
                add(Root.COLUMN_DOCUMENT_ID, encodeId(account.id, CloudNode.ROOT_PARENT_ID))
                add(Root.COLUMN_AVAILABLE_BYTES, available)
                add(Root.COLUMN_MIME_TYPES, "*/*")
            }
        }
        return result
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val (accountId, nodeId) = decodeId(documentId)
        val provider = app.getProvider(accountId) ?: return result

        val node = runBlocking(Dispatchers.IO) {
            runCatching { provider.getMetadata(nodeId) }.getOrNull()
        } ?: return result

        includeNode(result, node)
        return result
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val result = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        val (accountId, parentNodeId) = decodeId(parentDocumentId)
        val provider = app.getProvider(accountId) ?: return result

        val children = runBlocking(Dispatchers.IO) {
            runCatching { provider.listChildren(parentNodeId) }.getOrDefault(emptyList())
        }

        children.forEach { includeNode(result, it) }
        result.setNotificationUri(
            context?.contentResolver,
            DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentDocumentId)
        )
        return result
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val (accountId, nodeId) = decodeId(documentId)
        val provider = app.getProvider(accountId)
            ?: throw FileNotFoundException("Account not linked: $accountId")

        val isWrite = mode.contains("w") || mode.contains("t")
        val metadata = runBlocking(Dispatchers.IO) { provider.getMetadata(nodeId) }
            ?: throw FileNotFoundException("Document not found: $documentId")

        if (metadata.isDirectory) {
            throw FileNotFoundException("Cannot open directory as file: $documentId")
        }

        // 1. Check LRU offline cache first
        var localFile: File? = app.cacheManager.getCachedFile(documentId)

        // 2. Cache miss -> fetch on demand
        if (localFile == null) {
            if (app.accountStore.settings.value.wifiOnlyFetch && !app.isOnWifi()) {
                throw IOException("Wi-Fi only fetch is enabled; connect to Wi-Fi to open this file.")
            }
            val dest = app.cacheManager.allocateTempFile(documentId, metadata.name)
            try {
                runBlocking(Dispatchers.IO) {
                    if (signal?.isCanceled == true) throw IOException("Cancelled")
                    provider.downloadToFile(nodeId, dest)
                }
                app.cacheManager.recordCachedFile(documentId, accountId, metadata.name, dest)
                localFile = dest
            } catch (e: Exception) {
                dest.delete()
                throw FileNotFoundException("On-demand fetch failed: ${e.message}")
            }
        }

        val pfdMode = ParcelFileDescriptor.parseMode(mode)

        // 3. Read-only open returns the cached file descriptor directly
        if (!isWrite) {
            return ParcelFileDescriptor.open(localFile, pfdMode)
        }

        // 4. Write open attaches an onCloseListener to upload changes back to the cloud
        val targetFile = localFile
        return ParcelFileDescriptor.open(targetFile, pfdMode, mainHandler) { error ->
            if (error == null && targetFile.exists()) {
                syncScope.launch {
                    runCatching {
                        provider.uploadFromFile(nodeId, targetFile, metadata.mimeType)
                        app.cacheManager.recordCachedFile(
                            documentId,
                            accountId,
                            metadata.name,
                            targetFile
                        )
                        context?.contentResolver?.notifyChange(
                            DocumentsContract.buildChildDocumentsUri(
                                AUTHORITY,
                                encodeId(accountId, metadata.parentId)
                            ),
                            null
                        )
                    }
                }
            }
        }
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String
    ): String {
        val (accountId, parentNodeId) = decodeId(parentDocumentId)
        val provider = app.getProvider(accountId)
            ?: throw FileNotFoundException("Account not found: $accountId")

        val created = runBlocking(Dispatchers.IO) {
            provider.createNode(parentNodeId, displayName, mimeType)
        }

        val newDocId = encodeId(accountId, created.id)
        context?.contentResolver?.notifyChange(
            DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentDocumentId),
            null
        )
        return newDocId
    }

    override fun deleteDocument(documentId: String) {
        val (accountId, nodeId) = decodeId(documentId)
        val provider = app.getProvider(accountId)
            ?: throw FileNotFoundException("Account not found: $accountId")

        val existing = runBlocking(Dispatchers.IO) { provider.getMetadata(nodeId) }
        runBlocking(Dispatchers.IO) { provider.deleteNode(nodeId) }
        app.cacheManager.removeEntry(documentId)

        existing?.let {
            context?.contentResolver?.notifyChange(
                DocumentsContract.buildChildDocumentsUri(AUTHORITY, encodeId(accountId, it.parentId)),
                null
            )
        }
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val (accountId, nodeId) = decodeId(documentId)
        val provider = app.getProvider(accountId)
            ?: throw FileNotFoundException("Account not found: $accountId")

        val updated = runBlocking(Dispatchers.IO) {
            provider.renameNode(nodeId, displayName)
        }
        context?.contentResolver?.notifyChange(
            DocumentsContract.buildChildDocumentsUri(AUTHORITY, encodeId(accountId, updated.parentId)),
            null
        )
        return documentId
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        val (parentAccount, parentNode) = decodeId(parentDocumentId)
        val (childAccount, _) = decodeId(documentId)
        if (parentAccount != childAccount) return false
        return parentNode == CloudNode.ROOT_PARENT_ID || parentDocumentId != documentId
    }

    private fun includeNode(cursor: MatrixCursor, node: CloudNode) {
        val docId = encodeId(node.accountId, node.id)
        val isCached = app.cacheManager.isCached(docId)
        val isPinned = app.cacheManager.isPinned(docId)

        var flags = Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        if (node.isDirectory) {
            flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        } else {
            flags = flags or Document.FLAG_SUPPORTS_WRITE
        }

        val summary = when {
            isPinned -> "Pinned offline"
            isCached -> "Cached locally"
            else -> "Cloud (on-demand)"
        }

        cursor.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, docId)
            add(Document.COLUMN_MIME_TYPE, node.mimeType)
            add(Document.COLUMN_DISPLAY_NAME, node.name)
            add(Document.COLUMN_LAST_MODIFIED, node.lastModifiedMillis)
            add(Document.COLUMN_FLAGS, flags)
            add(Document.COLUMN_SIZE, if (node.isDirectory) 0L else node.sizeBytes)
            add(Document.COLUMN_SUMMARY, summary)
        }
    }

    companion object {
        const val AUTHORITY = "com.clouddrivemount.app.documents"
        private const val SEP = "::"

        fun encodeId(accountId: String, nodeId: String): String = "$accountId$SEP$nodeId"

        fun decodeId(documentId: String): Pair<String, String> {
            val idx = documentId.indexOf(SEP)
            if (idx <= 0) return documentId to CloudNode.ROOT_PARENT_ID
            return documentId.substring(0, idx) to documentId.substring(idx + SEP.length)
        }

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_AVAILABLE_BYTES,
            Root.COLUMN_MIME_TYPES
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE,
            Document.COLUMN_SUMMARY
        )
    }
}
