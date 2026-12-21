package com.clouddrivemount.app.data.remote

import com.clouddrivemount.app.data.model.CloudNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Built-in virtual cloud provider so users can immediately test SAF mounting,
 * on-demand downloads, offline caching, pinning, and write-back without
 * configuring Google Cloud OAuth credentials first.
 */
class DemoCloudProvider(
    override val accountId: String
) : CloudProvider {

    private val nodes = linkedMapOf<String, CloudNode>()
    private val contents = linkedMapOf<String, ByteArray>()

    init {
        val now = System.currentTimeMillis()
        val docsId = "demo_folder_docs"
        val mediaId = "demo_folder_media"
        val projectsId = "demo_folder_projects"

        nodes[docsId] = CloudNode(docsId, accountId, CloudNode.ROOT_PARENT_ID, "Documents", CloudNode.FOLDER_MIME_TYPE, 0L, now)
        nodes[mediaId] = CloudNode(mediaId, accountId, CloudNode.ROOT_PARENT_ID, "Media", CloudNode.FOLDER_MIME_TYPE, 0L, now)
        nodes[projectsId] = CloudNode(projectsId, accountId, CloudNode.ROOT_PARENT_ID, "Projects", CloudNode.FOLDER_MIME_TYPE, 0L, now)

        putSample(
            id = "demo_welcome",
            parentId = CloudNode.ROOT_PARENT_ID,
            name = "Welcome_to_CloudDriveMount.txt",
            mimeType = "text/plain",
            text = """
                CloudDrive Mount — Virtual Local Drive via Android SAF
                ======================================================
                This file lives inside your virtual cloud root.
                It was downloaded ON DEMAND only when you opened it.

                Try opening this folder from Android's Files app or any editor:
                1. Open Files -> Hamburger Menu -> CloudDrive Mount
                2. Open any file -> It fetches into the bounded LRU cache
                3. Pin a file in the app -> Keep it available offline
                4. Create or edit a file -> It syncs back when closed!
            """.trimIndent(),
            modified = now - 3_600_000L
        )

        putSample(
            id = "demo_notes",
            parentId = docsId,
            name = "Meeting_Notes.md",
            mimeType = "text/markdown",
            text = """
                # Q4 Mobile Sync Architecture
                - Zero-root virtual mount using `DocumentsProvider`
                - On-demand streaming fetch into app cacheDir
                - LRU eviction + pinned offline files + TTL expiry
                - Write-back sync triggered via ParcelFileDescriptor close listener
            """.trimIndent(),
            modified = now - 86_400_000L
        )

        putSample(
            id = "demo_budget",
            parentId = docsId,
            name = "Budget_2026.csv",
            mimeType = "text/csv",
            text = "Category,Planned,Actual\nCloud Storage,20,12\nCompute,45,39\nBackups,15,15\n",
            modified = now - 172_800_000L
        )

        putSample(
            id = "demo_manifest",
            parentId = projectsId,
            name = "virtual_drive_config.json",
            mimeType = "application/json",
            text = """{"mount":"saf","onDemand":true,"cachePolicy":"LRU","maxCacheMb":250}""",
            modified = now - 43_200_000L
        )

        putSample(
            id = "demo_caption",
            parentId = mediaId,
            name = "photo_album_index.txt",
            mimeType = "text/plain",
            text = "Remote gallery items appear here as lightweight metadata entries until opened.\n",
            modified = now - 259_200_000L
        )
    }

    private fun putSample(
        id: String,
        parentId: String,
        name: String,
        mimeType: String,
        text: String,
        modified: Long
    ) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        contents[id] = bytes
        nodes[id] = CloudNode(id, accountId, parentId, name, mimeType, bytes.size.toLong(), modified)
    }

    override suspend fun listChildren(parentId: String): List<CloudNode> = withContext(Dispatchers.IO) {
        nodes.values.filter { it.parentId == parentId }
            .sortedWith(compareByDescending<CloudNode> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    override suspend fun getMetadata(nodeId: String): CloudNode? = withContext(Dispatchers.IO) {
        if (nodeId == CloudNode.ROOT_PARENT_ID) {
            CloudNode(
                id = CloudNode.ROOT_PARENT_ID,
                accountId = accountId,
                parentId = "",
                name = "Demo Virtual Cloud",
                mimeType = CloudNode.FOLDER_MIME_TYPE,
                sizeBytes = 0L,
                lastModifiedMillis = System.currentTimeMillis()
            )
        } else {
            nodes[nodeId]
        }
    }

    override suspend fun downloadToFile(nodeId: String, destinationFile: File): File = withContext(Dispatchers.IO) {
        // Simulate a brief network fetch so on-demand behavior is visible in UX
        delay(350)
        val data = contents[nodeId] ?: error("Remote file not found: $nodeId")
        destinationFile.parentFile?.mkdirs()
        destinationFile.writeBytes(data)
        destinationFile
    }

    override suspend fun createNode(
        parentId: String,
        displayName: String,
        mimeType: String
    ): CloudNode = withContext(Dispatchers.IO) {
        val id = "demo_${UUID.randomUUID().toString().take(8)}"
        val node = CloudNode(
            id = id,
            accountId = accountId,
            parentId = parentId,
            name = displayName,
            mimeType = mimeType,
            sizeBytes = 0L,
            lastModifiedMillis = System.currentTimeMillis()
        )
        nodes[id] = node
        if (!node.isDirectory) contents[id] = ByteArray(0)
        node
    }

    override suspend fun uploadFromFile(nodeId: String, sourceFile: File, mimeType: String) = withContext(Dispatchers.IO) {
        val bytes = sourceFile.readBytes()
        contents[nodeId] = bytes
        val existing = nodes[nodeId] ?: return@withContext
        nodes[nodeId] = existing.copy(
            sizeBytes = bytes.size.toLong(),
            lastModifiedMillis = System.currentTimeMillis()
        )
    }

    override suspend fun deleteNode(nodeId: String) {
        withContext(Dispatchers.IO) {
            nodes.remove(nodeId)
            contents.remove(nodeId)
        }
    }

    override suspend fun renameNode(nodeId: String, newName: String): CloudNode = withContext(Dispatchers.IO) {
        val existing = nodes[nodeId] ?: error("Node not found: $nodeId")
        val updated = existing.copy(name = newName, lastModifiedMillis = System.currentTimeMillis())
        nodes[nodeId] = updated
        updated
    }

    override suspend fun fetchStorageQuota(): Pair<Long, Long> {
        val used = contents.values.sumOf { it.size.toLong() }
        val total = 15L * 1024L * 1024L * 1024L // Simulated 15 GB quota
        return used to total
    }
}
