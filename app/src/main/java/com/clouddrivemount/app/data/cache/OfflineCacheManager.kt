package com.clouddrivemount.app.data.cache

import android.content.Context
import com.clouddrivemount.app.data.model.CacheSettings
import com.clouddrivemount.app.data.model.CacheStats
import com.clouddrivemount.app.data.model.CachedEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Bounded LRU offline cache backed by app-private cacheDir.
 * - Tracks access timestamps so least-recently-used unpinned files are evicted first.
 * - Supports pinning critical files so they remain offline and skip automatic eviction.
 * - Expires stale unpinned entries according to configurable TTL hours.
 */
class OfflineCacheManager(
    context: Context,
    private val settingsProvider: () -> CacheSettings
) {
    private val cacheRoot = File(context.cacheDir, "virtual_drive_cache").apply { mkdirs() }
    private val indexFile = File(cacheRoot, "cache_index.json")

    private val lock = Any()
    private val entries = linkedMapOf<String, CachedEntry>()
    private var hitCount = 0L
    private var missCount = 0L

    private val _stats = MutableStateFlow(CacheStats())
    val stats: StateFlow<CacheStats> = _stats.asStateFlow()

    init {
        loadIndex()
        pruneExpiredAndEnforceLimit()
        publishStats()
    }

    fun getCachedFile(documentId: String): File? = synchronized(lock) {
        val entry = entries[documentId] ?: run {
            missCount++
            publishStats()
            return null
        }
        val file = File(entry.localPath)
        val ttlMillis = settingsProvider().ttlHours * 3_600_000L
        val isExpired = !entry.isPinned && ttlMillis > 0 &&
            (System.currentTimeMillis() - entry.downloadedAtMillis > ttlMillis)

        if (!file.exists() || isExpired) {
            file.delete()
            entries.remove(documentId)
            saveIndex()
            missCount++
            publishStats()
            return null
        }

        entries[documentId] = entry.copy(lastAccessedMillis = System.currentTimeMillis())
        saveIndex()
        hitCount++
        publishStats()
        file
    }

    fun allocateTempFile(documentId: String, fileName: String): File {
        val safeName = sha256(documentId).take(16) + "_" + fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(cacheRoot, safeName)
    }

    fun recordCachedFile(
        documentId: String,
        accountId: String,
        fileName: String,
        file: File,
        isPinned: Boolean = entries[documentId]?.isPinned ?: false
    ) = synchronized(lock) {
        val now = System.currentTimeMillis()
        entries[documentId] = CachedEntry(
            documentId = documentId,
            accountId = accountId,
            fileName = fileName,
            localPath = file.absolutePath,
            sizeBytes = file.length(),
            lastAccessedMillis = now,
            downloadedAtMillis = now,
            isPinned = isPinned
        )
        pruneExpiredAndEnforceLimit()
        saveIndex()
        publishStats()
    }

    fun isCached(documentId: String): Boolean = synchronized(lock) {
        val entry = entries[documentId] ?: return false
        File(entry.localPath).exists()
    }

    fun isPinned(documentId: String): Boolean = synchronized(lock) {
        entries[documentId]?.isPinned == true
    }

    fun setPinned(documentId: String, pinned: Boolean): Boolean = synchronized(lock) {
        val existing = entries[documentId] ?: return false
        entries[documentId] = existing.copy(isPinned = pinned, lastAccessedMillis = System.currentTimeMillis())
        saveIndex()
        publishStats()
        true
    }

    fun removeEntry(documentId: String) = synchronized(lock) {
        entries.remove(documentId)?.let { File(it.localPath).delete() }
        saveIndex()
        publishStats()
    }

    fun clearCache(includePinned: Boolean = false) = synchronized(lock) {
        val toRemove = entries.values.filter { includePinned || !it.isPinned }.toList()
        toRemove.forEach {
            File(it.localPath).delete()
            entries.remove(it.documentId)
        }
        saveIndex()
        publishStats()
    }

    fun enforceLimit() = synchronized(lock) {
        pruneExpiredAndEnforceLimit()
        saveIndex()
        publishStats()
    }

    private fun pruneExpiredAndEnforceLimit() {
        val settings = settingsProvider()
        val now = System.currentTimeMillis()
        val ttlMillis = settings.ttlHours * 3_600_000L

        // 1. Remove missing or expired unpinned files
        val deadKeys = entries.values.filter { entry ->
            val missing = !File(entry.localPath).exists()
            val expired = !entry.isPinned && ttlMillis > 0 && (now - entry.downloadedAtMillis > ttlMillis)
            missing || expired
        }.map { it.documentId }

        deadKeys.forEach { key ->
            entries.remove(key)?.let { File(it.localPath).delete() }
        }

        // 2. Evict least-recently-used unpinned entries until under maxCacheBytes
        var total = entries.values.sumOf { it.sizeBytes }
        if (total > settings.maxCacheBytes) {
            val evictCandidates = entries.values
                .filter { !it.isPinned }
                .sortedBy { it.lastAccessedMillis }

            for (candidate in evictCandidates) {
                if (total <= settings.maxCacheBytes) break
                File(candidate.localPath).delete()
                entries.remove(candidate.documentId)
                total -= candidate.sizeBytes
            }
        }
    }

    private fun publishStats() {
        val settings = settingsProvider()
        val totalBytes = entries.values.sumOf { it.sizeBytes }
        _stats.value = CacheStats(
            usedBytes = totalBytes,
            maxBytes = settings.maxCacheBytes,
            fileCount = entries.size,
            pinnedCount = entries.values.count { it.isPinned },
            hitCount = hitCount,
            missCount = missCount
        )
    }

    private fun loadIndex() {
        synchronized(lock) {
            if (!indexFile.exists()) return
            runCatching {
                val array = JSONArray(indexFile.readText())
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val entry = CachedEntry(
                        documentId = obj.getString("documentId"),
                        accountId = obj.getString("accountId"),
                        fileName = obj.getString("fileName"),
                        localPath = obj.getString("localPath"),
                        sizeBytes = obj.getLong("sizeBytes"),
                        lastAccessedMillis = obj.getLong("lastAccessedMillis"),
                        downloadedAtMillis = obj.getLong("downloadedAtMillis"),
                        isPinned = obj.optBoolean("isPinned", false)
                    )
                    if (File(entry.localPath).exists()) {
                        entries[entry.documentId] = entry
                    }
                }
            }
        }
    }

    private fun saveIndex() {
        val array = JSONArray()
        entries.values.forEach { e ->
            array.put(
                JSONObject().apply {
                    put("documentId", e.documentId)
                    put("accountId", e.accountId)
                    put("fileName", e.fileName)
                    put("localPath", e.localPath)
                    put("sizeBytes", e.sizeBytes)
                    put("lastAccessedMillis", e.lastAccessedMillis)
                    put("downloadedAtMillis", e.downloadedAtMillis)
                    put("isPinned", e.isPinned)
                }
            )
        }
        val tmp = File(cacheRoot, "cache_index.json.tmp")
        tmp.writeText(array.toString())
        tmp.renameTo(indexFile)
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
