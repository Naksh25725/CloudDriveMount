package com.clouddrivemount.app.data.remote

import com.clouddrivemount.app.data.model.CloudNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * TeraBox Cloud Storage adapter (1 TB free tier).
 * Uses an Open Platform / OAuth access token linked from the Accounts screen.
 *
 * Docs / OAuth registration: https://www.terabox.com/
 */
class TeraBoxProvider(
    override val accountId: String,
    private val tokenProvider: () -> String?
) : CloudProvider {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun requireToken(): String =
        tokenProvider() ?: throw IOException("Missing TeraBox access token")

    private fun normalizeDir(nodeId: String): String =
        if (nodeId == CloudNode.ROOT_PARENT_ID || nodeId.isBlank()) "/" else nodeId

    override suspend fun listChildren(parentId: String): List<CloudNode> = withContext(Dispatchers.IO) {
        val dir = URLEncoder.encode(normalizeDir(parentId), Charsets.UTF_8.name())
        val token = URLEncoder.encode(requireToken(), Charsets.UTF_8.name())
        val url = "$API_BASE/openapi/api/list?access_token=$token&dir=$dir&order=name&limit=100"
        val request = Request.Builder().url(url).get().build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("TeraBox list failed: HTTP ${response.code}")
            }
            val json = JSONObject(response.body?.string().orEmpty())
            val list = json.optJSONArray("list") ?: return@withContext emptyList()
            buildList(list.length()) {
                for (i in 0 until list.length()) {
                    val obj = list.getJSONObject(i)
                    val isDir = obj.optInt("isdir", 0) == 1
                    val path = obj.optString("path", "/")
                    val name = obj.optString("server_filename", path.substringAfterLast('/'))
                    val mime = if (isDir) CloudNode.FOLDER_MIME_TYPE else guessMimeType(name)
                    add(
                        CloudNode(
                            id = path,
                            accountId = accountId,
                            parentId = parentId,
                            name = name,
                            mimeType = mime,
                            sizeBytes = obj.optLong("size", 0L),
                            lastModifiedMillis = obj.optLong("server_mtime", 0L) * 1000L
                        )
                    )
                }
            }
        }
    }

    override suspend fun getMetadata(nodeId: String): CloudNode? = withContext(Dispatchers.IO) {
        if (nodeId == CloudNode.ROOT_PARENT_ID || nodeId == "/") {
            return@withContext CloudNode(
                id = CloudNode.ROOT_PARENT_ID,
                accountId = accountId,
                parentId = "",
                name = "TeraBox",
                mimeType = CloudNode.FOLDER_MIME_TYPE,
                sizeBytes = 0L,
                lastModifiedMillis = System.currentTimeMillis()
            )
        }
        val name = nodeId.substringAfterLast('/')
        val parent = nodeId.substringBeforeLast('/').ifBlank { CloudNode.ROOT_PARENT_ID }
        CloudNode(
            id = nodeId,
            accountId = accountId,
            parentId = parent,
            name = name,
            mimeType = guessMimeType(name),
            sizeBytes = 0L,
            lastModifiedMillis = System.currentTimeMillis()
        )
    }

    override suspend fun downloadToFile(nodeId: String, destinationFile: File): File = withContext(Dispatchers.IO) {
        val token = URLEncoder.encode(requireToken(), Charsets.UTF_8.name())
        val path = URLEncoder.encode(nodeId, Charsets.UTF_8.name())
        val metaUrl = "$API_BASE/openapi/api/filemetas?access_token=$token&dlink=1&target=[$path]"
        val metaReq = Request.Builder().url(metaUrl).get().build()

        val dlink = client.newCall(metaReq).execute().use { response ->
            if (!response.isSuccessful) throw IOException("TeraBox metadata failed: HTTP ${response.code}")
            val json = JSONObject(response.body?.string().orEmpty())
            val info = json.optJSONArray("info")?.optJSONObject(0)
                ?: throw IOException("TeraBox file link not found for $nodeId")
            info.optString("dlink")
        }

        if (dlink.isBlank()) throw IOException("Empty download link from TeraBox")
        val dlReq = Request.Builder().url("$dlink&access_token=$token").get().build()
        client.newCall(dlReq).execute().use { response ->
            if (!response.isSuccessful) throw IOException("TeraBox download failed: HTTP ${response.code}")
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

    override suspend fun createNode(parentId: String, displayName: String, mimeType: String): CloudNode {
        val base = normalizeDir(parentId).trimEnd('/')
        val fullPath = "$base/$displayName"
        return CloudNode(
            id = fullPath,
            accountId = accountId,
            parentId = parentId,
            name = displayName,
            mimeType = mimeType,
            sizeBytes = 0L,
            lastModifiedMillis = System.currentTimeMillis()
        )
    }

    override suspend fun uploadFromFile(nodeId: String, sourceFile: File, mimeType: String) {
        // Upload requires TeraBox Open Platform precreate/upload/create flow with an approved app key.
        throw UnsupportedOperationException(
            "TeraBox write-back requires TeraBox Open Platform upload credentials (read/on-demand fetch works with access token)."
        )
    }

    override suspend fun deleteNode(nodeId: String) {
        throw UnsupportedOperationException("TeraBox delete requires Open Platform filemanager scope.")
    }

    override suspend fun renameNode(nodeId: String, newName: String): CloudNode {
        throw UnsupportedOperationException("TeraBox rename requires Open Platform filemanager scope.")
    }

    override suspend fun fetchStorageQuota(): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val token = URLEncoder.encode(requireToken(), Charsets.UTF_8.name())
        val req = Request.Builder().url("$API_BASE/openapi/api/quota?access_token=$token").get().build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) return@withContext 0L to (1024L * 1024L * 1024L * 1024L)
            val json = JSONObject(response.body?.string().orEmpty())
            val used = json.optLong("used", 0L)
            val total = json.optLong("total", 1024L * 1024L * 1024L * 1024L)
            used to total
        }
    }

    private fun guessMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "txt", "md", "csv", "log" -> "text/plain"
        "json" -> "application/json"
        "pdf" -> "application/pdf"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "mp4" -> "video/mp4"
        "mp3" -> "audio/mpeg"
        else -> "application/octet-stream"
    }

    companion object {
        private const val API_BASE = "https://www.terabox.com"
    }
}
