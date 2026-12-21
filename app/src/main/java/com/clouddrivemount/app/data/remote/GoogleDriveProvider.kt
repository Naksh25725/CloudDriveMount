package com.clouddrivemount.app.data.remote

import com.clouddrivemount.app.data.model.CloudNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Production Google Drive REST API v3 adapter.
 * Uses an OAuth 2.0 bearer token obtained via Google Sign-In / AuthorizationClient
 * with scope: https://www.googleapis.com/auth/drive
 */
class GoogleDriveProvider(
    override val accountId: String,
    private val tokenProvider: () -> String?
) : CloudProvider {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun requireToken(): String {
        val raw = tokenProvider()?.trim()?.removeSurrounding("\"")?.removePrefix("Bearer ")?.trim()
        if (raw.isNullOrBlank()) {
            throw IOException("Missing OAuth access token for Google Drive account")
        }
        return raw
    }

    private fun formatError(action: String, code: Int, body: String?): IOException {
        val detail = runCatching {
            val err = JSONObject(body.orEmpty()).optJSONObject("error")
            err?.optString("message").orEmpty()
        }.getOrDefault("")
        val suffix = if (detail.isNotBlank()) " — $detail" else ""
        return IOException("Google Drive $action failed: HTTP $code$suffix")
    }

    private fun Request.Builder.authorized(): Request.Builder =
        header("Authorization", "Bearer ${requireToken()}")

    override suspend fun listChildren(parentId: String): List<CloudNode> = withContext(Dispatchers.IO) {
        val query = "'$parentId' in parents and trashed = false"
        val encodedQuery = URLEncoder.encode(query, Charsets.UTF_8.name())
        val fields = URLEncoder.encode(
            "files(id,name,mimeType,size,modifiedTime,parents)",
            Charsets.UTF_8.name()
        )
        val url = "$API_BASE/files?q=$encodedQuery&fields=$fields&pageSize=100&orderBy=folder,name"
        val request = Request.Builder().url(url).authorized().get().build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw formatError("list", response.code, rawBody)
            }
            val json = JSONObject(rawBody)
            val files = json.optJSONArray("files") ?: return@withContext emptyList()
            buildList(files.length()) {
                for (i in 0 until files.length()) {
                    add(parseFile(files.getJSONObject(i), parentId))
                }
            }
        }
    }

    override suspend fun getMetadata(nodeId: String): CloudNode? = withContext(Dispatchers.IO) {
        val fields = URLEncoder.encode("id,name,mimeType,size,modifiedTime,parents", Charsets.UTF_8.name())
        val url = "$API_BASE/files/$nodeId?fields=$fields"
        val request = Request.Builder().url(url).authorized().get().build()

        client.newCall(request).execute().use { response ->
            if (response.code == 404) return@withContext null
            if (!response.isSuccessful) throw IOException("Google Drive metadata failed: HTTP ${response.code}")
            parseFile(JSONObject(response.body?.string().orEmpty()), CloudNode.ROOT_PARENT_ID)
        }
    }

    override suspend fun downloadToFile(nodeId: String, destinationFile: File): File = withContext(Dispatchers.IO) {
        val url = "$API_BASE/files/$nodeId?alt=media"
        val request = Request.Builder().url(url).authorized().get().build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Google Drive download failed: HTTP ${response.code}")
            }
            destinationFile.parentFile?.mkdirs()
            val body = response.body ?: throw IOException("Empty response body")
            body.byteStream().use { input ->
                destinationFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
        }
        destinationFile
    }

    override suspend fun createNode(
        parentId: String,
        displayName: String,
        mimeType: String
    ): CloudNode = withContext(Dispatchers.IO) {
        val driveMime = if (mimeType == CloudNode.FOLDER_MIME_TYPE) DRIVE_FOLDER_MIME else mimeType
        val payload = JSONObject().apply {
            put("name", displayName)
            put("mimeType", driveMime)
            put("parents", listOf(parentId))
        }
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url("$API_BASE/files?fields=id,name,mimeType,size,modifiedTime,parents")
            .authorized()
            .post(body)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Google Drive create failed: HTTP ${response.code}")
            parseFile(JSONObject(response.body?.string().orEmpty()), parentId)
        }
    }

    override suspend fun uploadFromFile(nodeId: String, sourceFile: File, mimeType: String) = withContext(Dispatchers.IO) {
        val url = "$UPLOAD_BASE/files/$nodeId?uploadType=media"
        val mediaType = mimeType.ifBlank { "application/octet-stream" }.toMediaType()
        val request = Request.Builder()
            .url(url)
            .authorized()
            .patch(sourceFile.asRequestBody(mediaType))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Google Drive upload failed: HTTP ${response.code}")
        }
    }

    override suspend fun deleteNode(nodeId: String) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$API_BASE/files/$nodeId")
            .authorized()
            .delete()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful && response.code != 404) {
                throw IOException("Google Drive delete failed: HTTP ${response.code}")
            }
        }
    }

    override suspend fun renameNode(nodeId: String, newName: String): CloudNode = withContext(Dispatchers.IO) {
        val body = JSONObject().put("name", newName).toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url("$API_BASE/files/$nodeId?fields=id,name,mimeType,size,modifiedTime,parents")
            .authorized()
            .patch(body)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Google Drive rename failed: HTTP ${response.code}")
            parseFile(JSONObject(response.body?.string().orEmpty()), CloudNode.ROOT_PARENT_ID)
        }
    }

    override suspend fun fetchStorageQuota(): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$API_BASE/about?fields=storageQuota(usage,limit)")
            .authorized()
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext 0L to 0L
            val quota = JSONObject(response.body?.string().orEmpty()).optJSONObject("storageQuota")
                ?: return@withContext 0L to 0L
            quota.optString("usage").toLongOrNull().orZero() to quota.optString("limit").toLongOrNull().orZero()
        }
    }

    private fun parseFile(obj: JSONObject, fallbackParent: String): CloudNode {
        val rawMime = obj.optString("mimeType", "application/octet-stream")
        val normalizedMime = if (rawMime == DRIVE_FOLDER_MIME) CloudNode.FOLDER_MIME_TYPE else rawMime
        val parents = obj.optJSONArray("parents")
        val parentId = if (parents != null && parents.length() > 0) parents.optString(0) else fallbackParent
        val modified = runCatching {
            Instant.parse(obj.optString("modifiedTime")).toEpochMilli()
        }.getOrDefault(System.currentTimeMillis())
        return CloudNode(
            id = obj.getString("id"),
            accountId = accountId,
            parentId = parentId,
            name = obj.optString("name", "Untitled"),
            mimeType = normalizedMime,
            sizeBytes = obj.optString("size").toLongOrNull().orZero(),
            lastModifiedMillis = modified
        )
    }

    private fun Long?.orZero(): Long = this ?: 0L

    companion object {
        private const val API_BASE = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
        private const val DRIVE_FOLDER_MIME = "application/vnd.google-apps.folder"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
