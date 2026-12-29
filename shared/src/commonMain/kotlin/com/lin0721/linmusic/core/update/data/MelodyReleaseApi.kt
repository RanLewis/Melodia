package com.lin0721.linmusic.core.update.data

import com.lin0721.linmusic.core.log.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Proxy
import java.util.concurrent.TimeUnit

private const val TAG = "MelodyReleaseApi"

const val MELODY_RELEASE_BASE_URL = "https://dash.ranlewis.us.ci/api/releases"
const val MELODY_RELEASE_APP = "melodia"
const val MELODY_RELEASE_KEY_HEADER = "X-Release-Key"

@Serializable
data class MelodyReleaseCheckDto(
    val app: String = "",
    val platform: String = "",
    @SerialName("currentVersion") val currentVersion: String = "",
    @SerialName("latestVersion") val latestVersion: String = "",
    @SerialName("updateAvailable") val updateAvailable: Boolean = false,
    @SerialName("forceUpdate") val forceUpdate: Boolean = false,
    val fileName: String = "",
    val size: Long = 0L,
    val sha256: String = "",
    @SerialName("releasedAt") val releasedAt: Long = 0L,
    @SerialName("downloadUrl") val downloadUrl: String = "",
    @SerialName("downloadExpiresAt") val downloadExpiresAt: Long = 0L
)

/**
 * 自建更新源客户端（与网易云业务网络、后端统计链路完全隔离）。
 * 使用软件级 X-Release-Key 查询指定软件-平台的最新版本，返回限时签名下载链与 sha256。
 */
class MelodyReleaseApi(
    private val releaseKey: String,
    private val platform: String,
    private val baseUrl: String = MELODY_RELEASE_BASE_URL,
    private val app: String = MELODY_RELEASE_APP,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(version: String): Result<MelodyReleaseCheckDto> = withContext(Dispatchers.IO) {
        runCatching {
            val body = json.encodeToString(
                MelodyReleaseCheckRequest(app = app, platform = platform, version = version)
            ).toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$baseUrl/check")
                .header(MELODY_RELEASE_KEY_HEADER, releaseKey)
                .post(body)
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("release check HTTP ${response.code}: ${text.take(160)}")
                }
                val wrapped = json.decodeFromString<MelodyReleaseCheckResponse>(text)
                wrapped.data ?: throw IllegalStateException("release check empty data")
            }
        }.onFailure { e ->
            AppLogger.w(TAG, "自建更新源检查失败：${e.message}")
        }
    }
}

@Serializable
private data class MelodyReleaseCheckRequest(
    val app: String,
    val platform: String,
    val version: String
)

@Serializable
private data class MelodyReleaseCheckResponse(
    val code: Int = 0,
    val data: MelodyReleaseCheckDto? = null,
    val message: String = ""
)
