package com.lin0721.linmusic.core.melody

import com.lin0721.linmusic.core.apiintercept.ApiCapturePreferences
import com.lin0721.linmusic.core.network.AppError
import com.lin0721.linmusic.core.network.BackendHttpTransport
import com.lin0721.linmusic.core.network.DefaultBackendHttpTransport
import com.lin0721.linmusic.core.network.applyBackendStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * lewis-dash 自建曲库网关。
 *
 * - 地址/密码/token 复用拦截器设置里已有的 [ApiCapturePreferences]，用户只需在「拦截器」页填一次；
 * - 密码经 POST /api/auth/login（kind=api）换取长期 token，内存 + DataStore 复用，避免频繁登录；
 * - 401/403 清票重登并重放一次；登录失败冷却 30 秒，避免触发后端 IP 限流；
 * - 单独的 OkHttpClient，不挂网易云加密/捕获拦截器。
 */
class MelodyGateway(
    private val preferences: ApiCapturePreferences,
    transport: BackendHttpTransport = DefaultBackendHttpTransport
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .applyBackendStats(transport)
        .build()

    @Volatile
    private var cachedToken: String? = null
    private val loginMutex = Mutex()
    @Volatile
    private var loginFailAtMs = 0L

    private val _playReported = MutableSharedFlow<Long>(extraBufferCapacity = 64)
    /** 上报成功后的曲库 songId，供播放页在首播并发时等上报落库再补拉回忆卡。 */
    val playReported: SharedFlow<Long> = _playReported.asSharedFlow()

    companion object {
        private const val LOGIN_COOLDOWN_MS = 30_000L
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        // 上报 platform 用 melodia-<端> 区分来源；后端 platform 为开放字符串，无需改后端
        const val CLIENT_ANDROID = "melodia-android"
        const val CLIENT_WINDOWS = "melodia-windows"
        const val CLIENT_MACOS = "melodia-macos"
        const val CLIENT_LINUX = "melodia-linux"
        const val CLIENT_DESKTOP = "melodia-desktop"
        const val CLIENT_DEFAULT = "melodia"
    }

    suspend fun effectiveBaseUrl(): String =
        preferences.currentBackendUrl().trim().trimEnd('/').ifBlank { ApiCapturePreferences.DEFAULT_BACKEND_URL }

    private suspend fun ensureToken(force: Boolean): String {
        val cached = cachedToken
        if (!force && !cached.isNullOrBlank()) return cached
        if (!force) {
            val stored = preferences.currentBackendToken().takeIf { it.isNotBlank() }
            if (stored != null) {
                cachedToken = stored
                return stored
            }
        }
        return loginMutex.withLock {
            val locked = cachedToken
            if (!force && !locked.isNullOrBlank()) return@withLock locked
            val fresh = preferences.currentBackendToken().takeIf { it.isNotBlank() }
            if (fresh != null && !force) {
                cachedToken = fresh
                return@withLock fresh
            }
            doLogin()
        }
    }

    private suspend fun doLogin(): String {
        val failAt = loginFailAtMs
        if (failAt > 0L && System.currentTimeMillis() - failAt < LOGIN_COOLDOWN_MS) {
            throw AppError.BizError(-1, "Melody 后端登录失败次数过多，请稍后再试")
        }
        val password = preferences.currentBackendPassword()
        if (password.isBlank()) {
            throw AppError.BizError(-1, "请先在「拦截器」设置里填写后端密码")
        }
        val body = json.encodeToString(
            MelodyLoginRequest.serializer(),
            MelodyLoginRequest(password = password, kind = "api", label = "melodia-platform")
        )
        val request = Request.Builder()
            .url(effectiveBaseUrl() + "/api/auth/login")
            .post(body.toRequestBody(JSON_MEDIA))
            .header("Content-Type", "application/json")
            .build()
        val text = execute(request)
        val envelope = runCatching {
            json.decodeFromString(MelodyEnvelope.serializer(MelodyLoginData.serializer()), text)
        }.getOrElse { throw AppError.BizError(-1, "Melody 后端登录响应解析失败") }
        val token = envelope.data?.token
        if (envelope.code != 200 || token.isNullOrBlank()) {
            loginFailAtMs = System.currentTimeMillis()
            throw AppError.BizError(envelope.code, envelope.message.ifBlank { "Melody 后端登录失败" })
        }
        cachedToken = token
        preferences.setBackendToken(token)
        loginFailAtMs = 0L
        return token
    }

    /** 发起一次已鉴权的 GET，返回解析后的 data；自动处理 401 重登重放。 */
    suspend fun <T> get(
        path: String,
        params: Map<String, Any?> = emptyMap(),
        decoder: KSerializer<T>
    ): T = requestWithAuth(buildUrl(path, params), null, decoder, retried = false)

    /** 发起一次已鉴权的 POST(JSON body 字符串)，返回解析后的 data；自动处理 401 重登重放。 */
    suspend fun <T> post(
        path: String,
        bodyJson: String,
        decoder: KSerializer<T>
    ): T = requestWithAuth(effectiveBaseUrl() + path, bodyJson.toRequestBody(JSON_MEDIA), decoder, retried = false)

    /**
     * 操作型 POST：后端 data 为空（成功只回 code=200）时也视为成功。
     * 歌单增删曲目等接口走 ok(undefined)，data 字段可能缺失，不能用要求 data 非空的 [post]。
     */
    suspend fun postAck(path: String, bodyJson: String) {
        requestAck(
            url = effectiveBaseUrl() + path,
            body = bodyJson.toRequestBody(JSON_MEDIA),
            retried = false
        )
    }

    private suspend fun requestAck(
        url: String,
        body: okhttp3.RequestBody?,
        retried: Boolean
    ) {
        val token = ensureToken(force = false)
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
        if (body != null) builder.header("Content-Type", "application/json")
        if (body != null) builder.post(body) else builder.get()
        val text = execute(builder.build())
        val envelope = runCatching {
            json.decodeFromString(MelodyEnvelope.serializer(JsonElement.serializer()), text)
        }.getOrElse { throw AppError.BizError(-1, "Melody 后端响应解析失败") }
        val unauthorized = envelope.code == 401 || envelope.code == 403
        if (unauthorized && !retried) {
            cachedToken = null
            preferences.setBackendToken("")
            requestAck(url, body, retried = true)
            return
        }
        if (envelope.code != 200) {
            throw AppError.BizError(envelope.code, envelope.message.ifBlank { "Melody 后端返回异常" })
        }
    }

    /** 后端账号资料，用于生成 Melody 平台账号；带 401 重登重放。 */
    suspend fun fetchAccount(): MelodyAccountResponseDto =
        get("/api/melody/auth/nuser/account/get", emptyMap(), MelodyAccountResponseDto.serializer())

    /** 一次播放 = 完整播放整首歌记 1 次；不依赖时长与结束回调，任何平台都可复用。 */
    suspend fun reportPlay(
        songId: Long,
        platform: String = CLIENT_DEFAULT
    ): Result<MelodyPlayReportDto> = runCatching {
        val body = json.encodeToString(
            MelodyPlayReportRequest.serializer(),
            MelodyPlayReportRequest(songId = songId, platform = platform)
        )
        post("/api/melody/play/report", body, MelodyPlayReportDto.serializer()).also {
            _playReported.emit(songId)
        }
    }

    /** 单曲首次收听时间 + 累计次数，用于播放页「回忆坐标」卡片。 */
    suspend fun fetchPlayMemory(songId: Long): Result<MelodyPlayMemoryDto> = runCatching {
        get("/api/melody/play/memory", mapOf("songId" to songId), MelodyPlayMemoryDto.serializer())
    }

    /** 校验地址/密码是否可连接（触发一次登录），成功返回 true。 */
    suspend fun verifyConnection(): Result<Unit> = runCatching {
        ensureToken(force = true)
    }

    /** 我喜欢的歌曲 id 列表（后端 /api/melody/song/like）。 */
    suspend fun fetchLikedSongIds(): List<Long> =
        post("/api/melody/song/like", "{}", ListSerializer(Long.serializer()))

    /** 喜欢 / 取消喜欢（后端 /api/melody/song/radio/like）。 */
    suspend fun setSongLike(trackId: Long, like: Boolean) {
        val body = json.encodeToString(
            MelodyLikeRequest.serializer(),
            MelodyLikeRequest(trackId = trackId, like = like)
        )
        postAck("/api/melody/song/radio/like", body)
    }

    /**
     * 新建 Melody 歌单（后端 /api/melody/playlist/batch/add 为 meta upsert，没有专用创建路由）。
     * 本地生成不与线上冲突的正整数 id（Date.now()*1000 + 3 位随机数，远小于 2^53），
     * 必须带 createTime（schema NOT NULL），仅写 id/name/createTime 避免覆盖已有字段。
     */
    suspend fun createPlaylist(name: String): Long {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "歌单名不能为空" }
        val now = System.currentTimeMillis()
        val id = now * 1000L + kotlin.random.Random.nextLong(1000L)
        val body = json.encodeToString(
            MelodyPlaylistCreateRequest.serializer(),
            MelodyPlaylistCreateRequest(
                playlists = listOf(MelodyPlaylistCreateItem(id = id, name = cleanName, createTime = now))
            )
        )
        postAck("/api/melody/playlist/batch/add", body)
        return id
    }

    private suspend fun buildUrl(path: String, params: Map<String, Any?>): String {
        val base = effectiveBaseUrl()
        if (params.isEmpty()) return base + path
        val builder = (base + path).toHttpUrl().newBuilder()
        params.forEach { (k, v) ->
            if (v != null) builder.addQueryParameter(k, v.toString())
        }
        return builder.build().toString()
    }

    private suspend fun <T> requestWithAuth(
        url: String,
        body: okhttp3.RequestBody?,
        decoder: KSerializer<T>,
        retried: Boolean
    ): T {
        val token = ensureToken(force = false)
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
        if (body != null) builder.header("Content-Type", "application/json")
        if (body != null) builder.post(body) else builder.get()
        val text = execute(builder.build())
        val envelope = runCatching {
            json.decodeFromString(MelodyEnvelope.serializer(decoder), text)
        }.getOrElse { throw AppError.BizError(-1, "Melody 后端响应解析失败") }
        val unauthorized = envelope.code == 401 || envelope.code == 403
        if (unauthorized && !retried) {
            cachedToken = null
            preferences.setBackendToken("")
            return requestWithAuth(url, body, decoder, retried = true)
        }
        if (envelope.code != 200 || envelope.data == null) {
            throw AppError.BizError(envelope.code, envelope.message.ifBlank { "Melody 后端返回异常" })
        }
        return envelope.data!!
    }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful && response.code != 401 && response.code != 403) {
                throw AppError.BizError(response.code, text.take(200))
            }
            text
        }
    }
}

@Serializable
data class MelodyLoginRequest(
    val password: String,
    val kind: String,
    val label: String
)

@Serializable
data class MelodyLoginData(
    val token: String = "",
    val sessionId: Long = 0L
)

@Serializable
data class MelodyPlayReportRequest(
    val songId: Long,
    val platform: String = MelodyGateway.CLIENT_DEFAULT
)

@Serializable
data class MelodyLikeRequest(
    val trackId: Long,
    val like: Boolean
)

@Serializable
data class MelodyPlaylistCreateRequest(
    val playlists: List<MelodyPlaylistCreateItem>
)

@Serializable
data class MelodyPlaylistCreateItem(
    val id: Long,
    val name: String,
    val createTime: Long
)

@Serializable
data class MelodyPlayReportDto(
    val accepted: Int = 0
)

@Serializable
data class MelodyPlayMemoryDto(
    val songId: Long = 0L,
    val firstPlayedAt: Long? = null,
    val firstListenText: String? = null,
    val firstListenSeason: String? = null,
    val firstListenPeriod: String? = null,
    val lastPlayedAt: Long? = null,
    val playCount: Int = 0,
    val totalDurationSec: Int = 0
)
