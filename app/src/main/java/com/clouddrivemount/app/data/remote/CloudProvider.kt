package com.clouddrivemount.app.data.remote

import com.clouddrivemount.app.data.model.CloudNode
import java.io.File

/**
 * Common abstraction for any cloud backend mounted through SAF.
 * Implement this interface to add Dropbox, OneDrive, S3, or WebDAV.
 */
interface CloudProvider {
    val accountId: String

    suspend fun listChildren(parentId: String): List<CloudNode>

    suspend fun getMetadata(nodeId: String): CloudNode?

    /**
     * Streams the remote file contents directly into [destinationFile].
     * Called on-demand by [com.clouddrivemount.app.saf.CloudDocumentsProvider]
     * only when a user or another app opens the document.
     */
    suspend fun downloadToFile(nodeId: String, destinationFile: File): File

    suspend fun createNode(
        parentId: String,
        displayName: String,
        mimeType: String
    ): CloudNode

    suspend fun uploadFromFile(nodeId: String, sourceFile: File, mimeType: String)

    suspend fun deleteNode(nodeId: String)

    suspend fun renameNode(nodeId: String, newName: String): CloudNode

    suspend fun fetchStorageQuota(): Pair<Long, Long>
}
