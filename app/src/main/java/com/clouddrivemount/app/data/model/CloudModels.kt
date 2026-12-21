package com.clouddrivemount.app.data.model

enum class CloudProviderType(val displayName: String) {
    GOOGLE_DRIVE("Google Drive"),
    TERABOX("TeraBox"),
    DEMO_CLOUD("Demo Virtual Cloud")
}

data class CloudAccount(
    val id: String,
    val provider: CloudProviderType,
    val displayName: String,
    val email: String,
    val accessToken: String? = null,
    val isMounted: Boolean = true,
    val usedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val connectedAtMillis: Long = System.currentTimeMillis()
)

data class CloudNode(
    val id: String,
    val accountId: String,
    val parentId: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val isDirectory: Boolean = mimeType == FOLDER_MIME_TYPE
) {
    companion object {
        const val FOLDER_MIME_TYPE = "vnd.android.document/directory"
        const val ROOT_PARENT_ID = "root"
    }
}

data class CachedEntry(
    val documentId: String,
    val accountId: String,
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long,
    val lastAccessedMillis: Long,
    val downloadedAtMillis: Long,
    val isPinned: Boolean = false
)

data class CacheSettings(
    val maxCacheBytes: Long = 250L * 1024L * 1024L, // 250 MB default
    val ttlHours: Int = 72,
    val wifiOnlyFetch: Boolean = false
)

data class CacheStats(
    val usedBytes: Long = 0L,
    val maxBytes: Long = 250L * 1024L * 1024L,
    val fileCount: Int = 0,
    val pinnedCount: Int = 0,
    val hitCount: Long = 0L,
    val missCount: Long = 0L
) {
    val usageFraction: Float
        get() = if (maxBytes <= 0L) 0f else (usedBytes.toFloat() / maxBytes.toFloat()).coerceIn(0f, 1f)
}
