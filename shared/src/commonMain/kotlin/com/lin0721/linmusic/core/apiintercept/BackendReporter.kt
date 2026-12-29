package com.lin0721.linmusic.core.apiintercept

import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.network.BackendHttpTransport
import com.lin0721.linmusic.core.network.DefaultBackendHttpTransport
import com.lin0721.linmusic.core.network.applyBackendStats
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 后端上报器：把 JS 脚本筛选/转换后的数据 POST 到用户后端，并处理鉴权。
 *
 * 关键设计——token 复用（用户明确要求，避免后端分配太多 token）：
 *   · 后端 POST /api/auth/login (kind=api, label=Melodia-auto-report) 签发的 api 令牌
 *     绝对寿命 90 天、不滑动、不轮换；只要不显式重登，同一张票一直有效。
 *   · 登录成功后 token 存内存 + DataStore 持久化，跨重启复用；上报一律带
 *     Authorization: Bearer <token>，绝不每次上报都重新登录。
 *   · 只有收到 401（token 过期/改密码/被吊销）才清票重登一次并重放当次请求。
 *   · 登录用 Mutex 串行化，登录失败有冷却窗口，避免密码错误时反复打登录接口
 *     （后端按 IP 8 次/15 分钟限流）。
 *
 * 上报全部在调用方（CaptureScriptHost）的 IO 协程中执行，异常被隔离，绝不影响播放。
 */
class BackendReporter(
    private val preferences: ApiCapturePreferences,
    private val json: Json = Json { ignoreUnknownKeys = true },
    transport: BackendHttpTransport = DefaultBackendHttpTransport
) {
    private val client = OkHttpClient.Builder()
        .proxy(java.net.Proxy.NO_PROXY)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .applyBackendStats(transport)
        .build()

    private val loginMutex = Mutex()
    private val inflight = Semaphore(MAX_INFLIGHT)
    @Volatile private var cachedToken: String? = null
    @Volatile private var lastLoginFailAt = 0L

    /**
     * 上报一次数据。path 是相对路径（如 /api/melody/lyric/batch/add），body 为 JSON 文本。
     * 返回是否成功发出（含 401 重登重放后的结果）。
     */
    suspend fun report(path: String, body: String): Boolean = inflight.withPermit {
        runCatching {
            val base = preferences.currentBackendUrl().trimEnd('/')
            val password = preferences.currentBackendPassword()
            if (!base.startsWith("http://", ignoreCase = true) && !base.startsWith("https://", ignoreCase = true)) {
                AppLogger.w(TAG, "后端地址不是 http(s)，已忽略")
                return@withPermit false
            }
            if (password.isEmpty()) {
                AppLogger.w(TAG, "未配置后端密码，已忽略上报")
                return@withPermit false
            }
            val url = base + if (path.startsWith("/")) path else "/$path"
            val token = ensureToken(base, password, forceLogin = false) ?: return@withPermit false

            var response = post(url, body, token)
            if (isUnauthorized(response)) {
                // 票失效：清掉重登一次，只重放这一次，避免死循环
                invalidateToken()
                val fresh = ensureToken(base, password, forceLogin = true) ?: return@withPermit false
                response?.close()
                response = post(url, body, fresh)
            }
            val ok = response != null && response.code in 200..299
            response?.close()
            if (!ok) AppLogger.w(TAG, "上报失败 path=$path http=${response?.code}")
            ok
        }.onFailure { e ->
            AppLogger.w(TAG, "上报异常 path=$path：${e.message}")
        }.getOrDefault(false)
    }

    /** 取一张有效 token：内存 → 持久化 → 登录；并发下只登录一次。 */
    private suspend fun ensureToken(base: String, password: String, forceLogin: Boolean): String? {
        cachedToken?.let { if (!forceLogin && it.isNotEmpty()) return it }
        return loginMutex.withLock {
            if (!forceLogin) {
                cachedToken?.let { if (it.isNotEmpty()) return@withLock it }
                val persisted = preferences.currentBackendToken()
                if (persisted.isNotEmpty()) {
                    cachedToken = persisted
                    return@withLock persisted
                }
            }
            val now = System.currentTimeMillis()
            if (!forceLogin && now - lastLoginFailAt < LOGIN_COOLDOWN_MS) {
                AppLogger.w(TAG, "登录处于失败冷却期，跳过本次")
                return@withLock null
            }
            val token = login(base, password)
            if (token != null) {
                cachedToken = token
                preferences.setBackendToken(token)
                lastLoginFailAt = 0L
            } else {
                lastLoginFailAt = System.currentTimeMillis()
            }
            token
        }
    }

    /** 登录并只取 data.token；kind=api 时后端才会在响应体里给明文 token。 */
    private suspend fun login(base: String, password: String): String? {
        val payload = buildJsonObject {
            put("password", password)
            put("kind", "api")
            put("label", LOGIN_LABEL)
        }.toString()
        val request = Request.Builder()
            .url(base.trimEnd('/') + LOGIN_PATH)
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()
        return runCatching {
            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(text) as? JsonObject ?: return@use null
                val code = root["code"]?.jsonPrimitive?.content?.toIntOrNull()
                if (code != 200) {
                    AppLogger.w(TAG, "后端登录失败 code=$code msg=${root["message"]?.jsonPrimitive?.content}")
                    return@use null
                }
                val token = (root["data"] as? JsonObject)?.get("token")?.jsonPrimitive?.content
                if (token.isNullOrEmpty()) {
                    AppLogger.w(TAG, "后端登录响应缺少 token")
                    return@use null
                }
                AppLogger.i(TAG, "后端登录成功，已缓存 token")
                token
            }
        }.onFailure { e ->
            AppLogger.w(TAG, "后端登录异常：${e.message}")
        }.getOrNull()
    }

    private suspend fun post(url: String, body: String, token: String): okhttp3.Response? =
        runCatching {
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .post(body.toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(request).execute()
        }.onFailure { e ->
            AppLogger.w(TAG, "上报请求异常 url=$url：${e.message}")
        }.getOrNull()

    private fun isUnauthorized(response: okhttp3.Response?): Boolean {
        if (response == null) return false
        return response.code == 401 || response.code == 403
    }

    private suspend fun invalidateToken() {
        cachedToken = null
        // 持久化票也清掉，避免下次启动又拿旧票
        preferences.setBackendToken("")
    }

    private companion object {
        const val TAG = "ApiCapture"
        const val LOGIN_PATH = "/api/auth/login"
        const val LOGIN_LABEL = "Melodia-auto-report"
        const val MAX_INFLIGHT = 4
        const val LOGIN_COOLDOWN_MS = 30_000L
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
