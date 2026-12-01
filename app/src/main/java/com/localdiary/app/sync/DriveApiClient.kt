package com.localdiary.app.sync

import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject

sealed class DriveClientException(message: String, cause: Throwable? = null) : IOException(message, cause)

class DriveNotFoundException(message: String) : DriveClientException(message)

class DriveAuthExpiredException(message: String) : DriveClientException(message)

class DriveNetworkException(message: String, cause: Throwable? = null) : DriveClientException(message, cause)

class DriveApiException(val statusCode: Int, message: String) : DriveClientException(message)

interface DriveApiGateway {
    suspend fun findFolder(accessToken: String, name: String, parentId: String): String?
    suspend fun createFolder(accessToken: String, name: String, parentId: String): String
    suspend fun findFile(accessToken: String, name: String, parentId: String): String?
    suspend fun uploadMultipartFile(
        accessToken: String,
        name: String,
        parentId: String,
        mediaMimeType: String,
        file: File,
    ): String

    suspend fun uploadMultipartBytes(
        accessToken: String,
        name: String,
        parentId: String,
        mediaMimeType: String,
        bytes: ByteArray,
    ): String

    suspend fun updateFileMedia(
        accessToken: String,
        fileId: String,
        mediaMimeType: String,
        bytes: ByteArray,
    ): String
}

class DriveApiClient(
    private val client: OkHttpClient = defaultOkHttpClient(),
    private val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    private val uploadBaseUrl: String = DEFAULT_UPLOAD_BASE_URL,
) : DriveApiGateway {

    override suspend fun findFolder(accessToken: String, name: String, parentId: String): String? {
        val escapedName = escapeDriveQueryLiteral(name)
        val escapedParent = escapeDriveQueryLiteral(parentId)
        val query = "name = '$escapedName' and '$escapedParent' in parents and mimeType = '$FOLDER_MIME_TYPE' and trashed = false"
        return queryFirstId(accessToken, query)
    }

    override suspend fun findFile(accessToken: String, name: String, parentId: String): String? {
        val escapedName = escapeDriveQueryLiteral(name)
        val escapedParent = escapeDriveQueryLiteral(parentId)
        val query = "name = '$escapedName' and '$escapedParent' in parents and mimeType != '$FOLDER_MIME_TYPE' and trashed = false"
        return queryFirstId(accessToken, query)
    }

    private suspend fun queryFirstId(accessToken: String, query: String): String? {
        val url = "$apiBaseUrl/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id,name)")
            .addQueryParameter("pageSize", "10")
            .addQueryParameter("spaces", "drive")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val body = executeJson(request)
        val files = body.optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    override suspend fun createFolder(accessToken: String, name: String, parentId: String): String {
        val url = "$apiBaseUrl/files".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id")
            .build()
        val metadata = JSONObject()
            .put("name", name)
            .put("mimeType", FOLDER_MIME_TYPE)
            .put("parents", JSONArray().put(parentId))
            .toString()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .post(metadata.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(request).getString("id")
    }

    override suspend fun uploadMultipartFile(
        accessToken: String,
        name: String,
        parentId: String,
        mediaMimeType: String,
        file: File,
    ): String {
        val metadata = buildFileMetadataJson(name, parentId, mediaMimeType)
        val body = MultipartRelatedRequestBody(metadata, mediaMimeType) { sink ->
            file.source().use { source -> sink.writeAll(source) }
        }
        return postMultipart(accessToken, body)
    }

    override suspend fun uploadMultipartBytes(
        accessToken: String,
        name: String,
        parentId: String,
        mediaMimeType: String,
        bytes: ByteArray,
    ): String {
        val metadata = buildFileMetadataJson(name, parentId, mediaMimeType)
        val body = MultipartRelatedRequestBody(metadata, mediaMimeType) { sink ->
            sink.write(bytes)
        }
        return postMultipart(accessToken, body)
    }

    private suspend fun postMultipart(accessToken: String, body: RequestBody): String {
        val url = "$uploadBaseUrl/files".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", "id")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        return executeJson(request).getString("id")
    }

    override suspend fun updateFileMedia(
        accessToken: String,
        fileId: String,
        mediaMimeType: String,
        bytes: ByteArray,
    ): String {
        val url = "$uploadBaseUrl/files/$fileId".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "media")
            .addQueryParameter("fields", "id")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .patch(bytes.toRequestBody(mediaMimeType.toMediaType()))
            .build()
        return executeJson(request).getString("id")
    }

    private fun buildFileMetadataJson(name: String, parentId: String, mimeType: String): String =
        JSONObject()
            .put("name", name)
            .put("mimeType", mimeType)
            .put("parents", JSONArray().put(parentId))
            .toString()

    private suspend fun executeJson(request: Request): JSONObject {
        val response = try {
            client.newCall(request).awaitResponse()
        } catch (error: CancellationException) {
            throw error
        } catch (error: SocketTimeoutException) {
            throw DriveNetworkException("连接 Google Drive 超时，请检查网络或代理设置后重试。", error)
        } catch (error: UnknownHostException) {
            throw DriveNetworkException("无法解析 Google Drive 服务器，请检查网络或代理连接后重试。", error)
        } catch (error: ConnectException) {
            throw DriveNetworkException("无法连接 Google Drive，请检查网络或代理设置后重试。", error)
        } catch (error: SSLException) {
            throw DriveNetworkException("与 Google Drive 建立安全连接失败，请检查网络、代理或系统时间。", error)
        } catch (error: IOException) {
            throw DriveNetworkException("访问 Google Drive 时网络异常，请检查网络连接后重试。", error)
        }

        return response.use { res ->
            val rawBody = res.body?.string().orEmpty()
            when (res.code) {
                in 200..299 -> {
                    if (rawBody.isBlank()) JSONObject() else JSONObject(rawBody)
                }
                401 -> throw DriveAuthExpiredException("Google 授权已失效或过期，请重新点击同步并授权。")
                404 -> throw DriveNotFoundException(parseDriveError(rawBody).ifBlank { "云端目标文件或目录不存在（404）" })
                403 -> {
                    val detail = parseDriveError(rawBody)
                    val msg = if (detail.contains("quota", ignoreCase = true) || detail.contains("storage", ignoreCase = true)) {
                        "Google Drive 云端存储空间不足，请清理空间后重试。"
                    } else {
                        "Google Drive 拒绝访问（HTTP 403）：${detail.ifBlank { "权限不足或请求受限" }}"
                    }
                    throw DriveApiException(403, msg)
                }
                429 -> throw DriveApiException(429, "Google Drive 请求过于频繁（HTTP 429），请稍后再试。")
                in 500..599 -> throw DriveApiException(res.code, "Google Drive 服务暂时异常（HTTP ${res.code}），请稍后重试。")
                else -> {
                    val detail = parseDriveError(rawBody)
                    throw DriveApiException(res.code, "Google Drive 请求失败（HTTP ${res.code}）：${detail.ifBlank { res.message }}")
                }
            }
        }
    }

    private fun parseDriveError(rawBody: String): String = runCatching {
        JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
    }.getOrDefault("")

    private fun escapeDriveQueryLiteral(value: String): String =
        value.replace("\\", "\\\\").replace("'", "\\'")

    companion object {
        private const val DEFAULT_API_BASE_URL = "https://www.googleapis.com/drive/v3"
        private const val DEFAULT_UPLOAD_BASE_URL = "https://www.googleapis.com/upload/drive/v3"
        private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}

private class MultipartRelatedRequestBody(
    private val metadataJson: String,
    private val mediaMimeType: String,
    private val writeMediaPayload: (BufferedSink) -> Unit,
) : RequestBody() {
    private val boundary = "diary-drive-${UUID.randomUUID()}"

    override fun contentType() = "multipart/related; boundary=$boundary".toMediaType()

    override fun writeTo(sink: BufferedSink) {
        sink.writeUtf8("--$boundary\r\n")
        sink.writeUtf8("Content-Type: application/json; charset=UTF-8\r\n\r\n")
        sink.writeUtf8(metadataJson)
        sink.writeUtf8("\r\n--$boundary\r\n")
        sink.writeUtf8("Content-Type: $mediaMimeType\r\n\r\n")
        writeMediaPayload(sink)
        sink.writeUtf8("\r\n--$boundary--\r\n")
    }
}

private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resume(response)
            } else {
                response.close()
            }
        }
    })
}
