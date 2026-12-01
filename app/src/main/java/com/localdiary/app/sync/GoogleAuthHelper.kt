package com.localdiary.app.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

interface DriveAuthProvider {
    suspend fun acquireAccessToken(launchResolution: suspend (PendingIntent) -> Intent?): String
}

class AuthCancelledException(message: String) : Exception(message)

class AuthFailedException(message: String, cause: Throwable? = null) : Exception(message, cause)

class GoogleDriveAuthProvider(context: Context) : DriveAuthProvider {
    private val appContext = context.applicationContext

    override suspend fun acquireAccessToken(launchResolution: suspend (PendingIntent) -> Intent?): String {
        val playStatus = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext)
        if (playStatus != ConnectionResult.SUCCESS && playStatus != ConnectionResult.SERVICE_UPDATING) {
            throw AuthFailedException(mapPlayServicesUnavailableMessage(playStatus))
        }

        val client = Identity.getAuthorizationClient(appContext)
        val request = AuthorizationRequest.Builder()
            .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
            .build()

        val initialResult = try {
            client.authorize(request).awaitResult()
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            throw mapApiException(error)
        } catch (error: Exception) {
            throw AuthFailedException("发起 Google 授权失败，请确认设备已启用 Google Play 服务。", error)
        }

        val finalResult = if (initialResult.hasResolution()) {
            val pendingIntent = initialResult.pendingIntent
                ?: throw AuthFailedException("Google 授权界面创建失败，请重试。")
            val resultData = launchResolution(pendingIntent)
                ?: throw AuthCancelledException("已取消 Google 账号授权。")
            try {
                client.getAuthorizationResultFromIntent(resultData)
            } catch (error: ApiException) {
                throw mapApiException(error)
            } catch (error: Exception) {
                throw AuthFailedException("读取 Google 授权结果失败，请重试。", error)
            }
        } else {
            initialResult
        }

        val token = finalResult.accessToken
        if (token.isNullOrBlank()) {
            throw AuthFailedException(
                "未获取到 Google Drive 访问令牌，请确认 Google Cloud Console 中已为当前应用包名与签名 SHA-1 配置 Android OAuth 客户端。"
            )
        }
        return token
    }

    private fun mapPlayServicesUnavailableMessage(status: Int): String = when (status) {
        ConnectionResult.SERVICE_MISSING,
        ConnectionResult.SERVICE_INVALID -> "当前设备未安装完整的 Google Play 服务，无法进行 Google Drive 授权。"
        ConnectionResult.SERVICE_DISABLED -> "设备的 Google Play 服务已被禁用，请在系统设置中启用后再试。"
        ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> "设备的 Google Play 服务版本过低，请更新后再试。"
        else -> "当前设备 Google Play 服务不可用（状态码 $status），无法进行 Google Drive 授权。"
    }

    private fun mapApiException(error: ApiException): Exception = when (error.statusCode) {
        CommonStatusCodes.CANCELED -> AuthCancelledException("已取消 Google 账号授权。")
        CommonStatusCodes.NETWORK_ERROR -> AuthFailedException("授权时无法连接 Google 服务，请检查网络或代理设置后重试。", error)
        CommonStatusCodes.TIMEOUT -> AuthFailedException("Google 授权请求超时，请检查网络或代理设置后重试。", error)
        CommonStatusCodes.DEVELOPER_ERROR,
        12500 -> AuthFailedException(
            "Google 授权配置校验失败（错误码 ${error.statusCode}），请检查 Google Cloud Console 的 Android OAuth 客户端（包名与签名 SHA-1）及测试用户配置。",
            error,
        )
        CommonStatusCodes.API_NOT_CONNECTED,
        ConnectionResult.SERVICE_DISABLED,
        ConnectionResult.SERVICE_INVALID -> AuthFailedException("Google Play 服务不可用（错误码 ${error.statusCode}），请确认系统服务正常。", error)
        else -> AuthFailedException("Google 授权失败（错误码 ${error.statusCode}），请检查网络或账号状态后重试。", error)
    }

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { result ->
        if (continuation.isActive) continuation.resume(result)
    }
    addOnFailureListener { error ->
        if (continuation.isActive) continuation.resumeWithException(error)
    }
    addOnCanceledListener {
        if (continuation.isActive) continuation.cancel()
    }
}
