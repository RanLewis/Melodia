package com.lin0721.linmusic.core.network

import android.content.Context
import com.google.net.cronet.okhttptransport.CronetInterceptor
import com.lin0721.linmusic.core.log.AppLogger
import okhttp3.OkHttpClient
import org.chromium.net.CronetEngine
import org.chromium.net.ExperimentalCronetEngine
import org.chromium.net.RequestFinishedInfo
import java.net.URI
import java.util.concurrent.Executors

/**
 * Android 自建后端传输层。
 *
 * 仅在用户显式选择「优先 HTTP/3」时创建内嵌 Cronet；
 * 只允许对后端 host 开启 QUIC，其它域名完全不经此客户端；
 * Cronet 加载或握手失败时自动降级到原 OkHttp HTTP/2 链路。
 */
class AndroidBackendHttpTransport(
    context: Context,
    backendUrl: String,
    enableHttp3: Boolean
) : BackendHttpTransport {

    private val engine: CronetEngine? = if (enableHttp3) createEngine(context, backendUrl) else null
    override val usesCronet: Boolean get() = engine != null

    override fun decorate(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        val cronet = engine ?: return builder
        return builder.addInterceptor(CronetInterceptor.newBuilder(cronet).build())
    }

    companion object {
        private const val TAG = "AndroidBackendHttpTransport"
        private const val QUIC_DISK_CACHE_BYTES = 16L * 1024L * 1024L

        private fun createEngine(context: Context, backendUrl: String): CronetEngine? {
            val host = runCatching { URI(backendUrl).host }.getOrNull()?.takeIf { it.isNotBlank() }
            if (host == null) {
                AppLogger.w(TAG, "后端地址无法解析 host，保持 HTTP/2")
                return null
            }
            return runCatching {
                val builder = ExperimentalCronetEngine.Builder(context.applicationContext)
                builder.enableHttp2(true)
                builder.enableQuic(true)
                builder.addQuicHint(host, 443, 443)
                // 仅持久化 QUIC 会话票据（支撑 0-RTT），不缓存任何 HTTP 响应体；
                // 按 Cronet 文档要求，使用磁盘缓存模式前必须先设置 storagePath
                builder.setStoragePath(
                    java.io.File(context.applicationContext.filesDir, "cronet_http_cache").absolutePath
                )
                builder.enableHttpCache(CronetEngine.Builder.HTTP_CACHE_DISK_NO_HTTP, QUIC_DISK_CACHE_BYTES)
                val cronet = builder.build()
                val executor = Executors.newSingleThreadExecutor { r ->
                    Thread(r, "melody-cronet-stats").apply { isDaemon = true }
                }
                cronet.addRequestFinishedListener(
                    object : RequestFinishedInfo.Listener(executor) {
                        override fun onRequestFinished(info: RequestFinishedInfo) {
                            recordCronetRequest(info)
                        }
                    }
                )
                cronet
            }.onFailure { e ->
                AppLogger.w(TAG, "Cronet 初始化失败，自动降级 HTTP/2：${e.message}")
            }.getOrNull()
        }

        private fun recordCronetRequest(info: RequestFinishedInfo) {
            if (!HttpStatsLogger.isEnabled()) return
            val url = info.url.orEmpty()
            val host = runCatching { URI(url).host }.getOrNull().orEmpty()
            if (!HttpStatsLogger.acceptsHost(host)) return

            val responseInfo = info.responseInfo
            val metrics = info.metrics
            val proto = normalizeProtocol(responseInfo?.negotiatedProtocol.orEmpty())
            val ok = info.finishedReason == RequestFinishedInfo.SUCCEEDED
            val err = if (ok) "" else (
                info.exception?.javaClass?.simpleName
                    ?: when (info.finishedReason) {
                        RequestFinishedInfo.CANCELED -> "Canceled"
                        else -> "CronetFailed"
                    }
                )
            val ttfbMs = metrics?.ttfbMs ?: -1L
            val connectStart = metrics?.connectStart
            val connectEnd = metrics?.connectEnd
            val sendingStart = metrics?.sendingStart
            val connMs = if (connectStart != null && connectEnd != null) {
                (connectEnd.time - connectStart.time).coerceAtLeast(0L)
            } else {
                0L
            }
            // Cronet 文档：QUIC 0-RTT 的 connectEnd 是握手确认时刻，可能晚于 sendingStart。
            // 据此作为「疑似 0-RTT」的近似判据（Java API 不直接暴露 early_data_accepted）。
            val zeroRtt = ok && proto == "h3" && metrics != null &&
                !metrics.socketReused &&
                sendingStart != null && connectEnd != null &&
                sendingStart.before(connectEnd)

            HttpStatsLogger.record(
                HttpStatsLogger.Entry(
                    ts = System.currentTimeMillis(),
                    mode = "cronet",
                    proto = proto,
                    ok = ok,
                    stage = if (ok) (if (metrics?.socketReused == true) "reused" else "connect") else "cronet",
                    err = err,
                    connMs = connMs,
                    ttfbMs = ttfbMs,
                    zeroRtt = zeroRtt,
                    host = host
                )
            )
        }

        private fun normalizeProtocol(raw: String): String = when {
            raw.equals("h3", ignoreCase = true) || raw.contains("quic", ignoreCase = true) -> "h3"
            raw.equals("h2", ignoreCase = true) || raw.contains("spdy", ignoreCase = true) -> "h2"
            raw.isBlank() -> ""
            else -> "h1"
        }
    }
}
