package com.lin0721.linmusic.core.apiintercept

import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.plugin.ScriptHost
import com.lin0721.linmusic.core.plugin.ScriptSandbox
import com.lin0721.linmusic.core.plugin.ScriptSandboxFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val TAG = "ApiCapture"

// 传给 JS 脚本 onCapture(event) 的单个事件；字符串已按上限截断
private data class CaptureEvent(
    val path: String,
    val method: String,
    val requestBody: String,
    val responseBody: String,
    val timestampMs: Long
)

// 供沙盒脚本调用的宿主桥：
//   · melodia.report(path, body) → 走 BackendReporter，自带登录/token 复用/鉴权头
//   · melodia.post(url, body)    → 保留原语义，直发任意 http(s) 地址（调试脚本用）
// 上报使用独立客户端，绝不复用主 OkHttpClient，避免再次触发拦截器造成递归。
private class CaptureScriptHost(
    private val scope: CoroutineScope,
    private val json: Json,
    private val http: OkHttpClient,
    private val reporter: BackendReporter
) : ScriptHost {
    override fun onMessage(method: String, payload: String) {
        if (method != "post" && method != "report") return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val obj = json.parseToJsonElement(payload) as? JsonObject ?: return@launch
                val body = obj["body"]?.jsonPrimitive?.content.orEmpty()
                if (method == "report") {
                    val path = obj["path"]?.jsonPrimitive?.content?.trim().orEmpty()
                    if (path.isEmpty()) {
                        AppLogger.w(TAG, "脚本上报路径为空，已忽略")
                        return@launch
                    }
                    reporter.report(path, body)
                } else {
                    val url = obj["url"]?.jsonPrimitive?.content?.trim().orEmpty()
                    if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                        AppLogger.w(TAG, "脚本上报地址不是 http(s)，已忽略")
                        return@launch
                    }
                    val request = Request.Builder()
                        .url(url)
                        .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    http.newCall(request).execute().close()
                }
            }.onFailure { e ->
                if (e !is CancellationException) AppLogger.w(TAG, "脚本上报失败：${e.message}")
            }
        }
    }
}

// 拦截器捕获调度中心：后台单消费者顺序处理，脚本执行带超时，内容 hash 去重 + 每接口最小间隔。
// 总开关默认关闭；接口未配置规则一律不拦截。任何异常都被隔离，不影响 App 原有网络请求。
class ApiCaptureDispatcher(
    private val preferences: ApiCapturePreferences,
    private val sandboxFactory: ScriptSandboxFactory,
    private val scope: CoroutineScope,
    private val reporter: BackendReporter,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val events = Channel<CaptureEvent>(CAPACITY, BufferOverflow.DROP_OLDEST)
    private val lastHashes = ConcurrentHashMap<String, String>()
    private val lastSentAt = ConcurrentHashMap<String, Long>()

    private val _seenPaths = MutableStateFlow<Set<String>>(emptySet())
    val seenPaths: StateFlow<Set<String>> = _seenPaths.asStateFlow()

    private val _status = MutableStateFlow("未启用")
    val status: StateFlow<String> = _status.asStateFlow()

    @Volatile
    private var sandbox: ScriptSandbox? = null

    @Volatile
    private var rules: Map<String, EndpointRule> = emptyMap()

    // 独立上报客户端，短超时，不跟随系统代理，且不挂任何捕获拦截器
    private val reportClient = OkHttpClient.Builder()
        .proxy(java.net.Proxy.NO_PROXY)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    init {
        scope.launch { observeRules() }
        scope.launch { observeSandbox() }
        scope.launch { consume() }
    }

    private suspend fun observeRules() {
        preferences.endpointRules.collect { rules = it }
    }

    private suspend fun observeSandbox() {
        combine(preferences.enabled, preferences.script) { enabled, script -> enabled to script }
            .distinctUntilChanged()
            .collect { (enabled, script) ->
                sandbox?.close()
                sandbox = null
                if (!enabled || script.isBlank()) {
                    _status.value = if (enabled) "脚本为空" else "未启用"
                    return@collect
                }
                runCatching {
                    val host = CaptureScriptHost(scope, json, reportClient, reporter)
                    val created = sandboxFactory.create(SANDBOX_NAME, host, PRELUDE)
                    val result = created.evaluate(script)
                    if (result.isFailure) {
                        created.close()
                        _status.value = "脚本错误：${result.exceptionOrNull()?.message ?: "未知"}"
                    } else {
                        sandbox = created
                        _status.value = "运行中"
                    }
                }.onFailure { e ->
                    _status.value = "初始化失败：${e.message}"
                }
            }
    }

    private suspend fun consume() {
        for (event in events) {
            val rule = rules[event.path]
            if (rule == null || !rule.enabled) continue
            val now = System.currentTimeMillis()
            if (rule.intervalMs > 0) {
                val last = lastSentAt[event.path] ?: 0L
                if (now - last < rule.intervalMs) continue
            }
            // 内容去重：同一接口只有请求（及可选的响应）内容变化时才再次投递
            val fingerprint = buildString {
                append(event.requestBody)
                if (rule.includeResponse) append('\n').append(event.responseBody)
            }
            val hash = sha256(fingerprint)
            if (lastHashes[event.path] == hash) continue

            val target = sandbox ?: continue
            lastHashes[event.path] = hash
            lastSentAt[event.path] = now
            val payload = buildJsonObject {
                put("path", event.path)
                put("method", event.method)
                put("request", event.requestBody)
                if (rule.includeResponse) put("response", event.responseBody)
                put("ts", event.timestampMs)
            }
            runCatching {
                withTimeout(SCRIPT_TIMEOUT_MS) { target.call("onCapture", payload) }
            }.onFailure { e ->
                when (e) {
                    is TimeoutCancellationException -> AppLogger.w(TAG, "脚本处理超时，已跳过本次事件")
                    is CancellationException -> throw e
                    else -> AppLogger.w(TAG, "脚本处理失败：${e.message}")
                }
            }
        }
    }

    // 由 OkHttp 拦截器调用：只登记路径并入队，完全非阻塞
    fun offer(path: String, method: String, requestBody: String, responseBody: String) {
        _seenPaths.updateIfAbsent(path)
        val req = requestBody.take(MAX_TEXT)
        val resp = responseBody.take(MAX_TEXT)
        events.trySend(
            CaptureEvent(path, method, req, resp, System.currentTimeMillis())
        )
    }

    fun close() {
        sandbox?.close()
        sandbox = null
        events.close()
    }

    private fun MutableStateFlow<Set<String>>.updateIfAbsent(path: String) {
        if (path !in value) value = value + path
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val SANDBOX_NAME = "api-capture"
        const val CAPACITY = 256
        const val MAX_TEXT = 512 * 1024
        const val SCRIPT_TIMEOUT_MS = 3_000L

        // 垫片：脚本可实现 onCapture(event)
        //   · melodia.report(path, body) 走后端鉴权通道（自动登录 + token 复用 + Bearer 头）
        //   · melodia.post(url, body)    直发任意 http(s) 地址（调试脚本用）
        const val PRELUDE = """
            (function() {
                var root = (typeof globalThis !== 'undefined') ? globalThis : window;
                var melodia = {
                    report: function(path, body) {
                        MelodiaHostBridge.post('report', JSON.stringify({
                            path: path,
                            body: typeof body === 'string' ? body : JSON.stringify(body)
                        }));
                    },
                    post: function(url, body) {
                        MelodiaHostBridge.post('post', JSON.stringify({
                            url: url,
                            body: typeof body === 'string' ? body : JSON.stringify(body)
                        }));
                    },
                    log: function(msg) { console.log(String(msg)); }
                };
                root.melodia = melodia;
                if (typeof root.onCapture !== 'function') {
                    root.onCapture = function() {};
                }
            })();
        """
    }
}
