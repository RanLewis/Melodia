package com.lin0721.linmusic.core.network

import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Protocol
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * 仅用于自建后端 OkHttpClient 的传输层统计监听器。
 *
 * 只采集连接/TLS 建连失败、协商协议与首字节耗时，不采集 URL、请求头或业务响应内容；
 * 仅在 HttpStatsLogger 开启且目标 host 命中后端地址时落盘。
 */
class BackendHttpStatsEventListener : EventListener() {

    override fun callStart(call: Call) {
        HttpStatsLogger.beginCall(call)
    }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        val state = HttpStatsLogger.stateOf(call) ?: return
        if (state.connectStartMs == 0L) state.connectStartMs = System.currentTimeMillis()
        state.stage = "connect"
    }

    override fun secureConnectStart(call: Call) {
        val state = HttpStatsLogger.stateOf(call) ?: return
        state.tlsStartMs = System.currentTimeMillis()
        state.stage = "tls"
    }

    override fun connectEnd(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?
    ) {
        val state = HttpStatsLogger.stateOf(call) ?: return
        state.connectEndMs = System.currentTimeMillis()
        state.proto = normalizeProtocol(protocol)
    }

    override fun connectionAcquired(call: Call, connection: Connection) {
        val state = HttpStatsLogger.stateOf(call) ?: return
        if (state.proto.isBlank()) state.proto = normalizeProtocol(connection.protocol())
    }

    override fun connectFailed(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
        throwable: IOException
    ) {
        val state = HttpStatsLogger.stateOf(call) ?: return
        state.connectEndMs = System.currentTimeMillis()
        state.stage = if (state.tlsStartMs > 0L || isTlsFailure(throwable)) "tls" else "connect"
        state.err = errorName(throwable)
    }

    override fun responseHeadersStart(call: Call) {
        val state = HttpStatsLogger.stateOf(call) ?: return
        if (state.responseStartMs == 0L) state.responseStartMs = System.currentTimeMillis()
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        val state = HttpStatsLogger.stateOf(call) ?: return
        if (state.proto.isBlank()) state.proto = normalizeProtocol(response.protocol)
    }

    override fun callFailed(call: Call, ioe: IOException) {
        val state = HttpStatsLogger.stateOf(call) ?: return
        val canceled = ioe.message?.contains("canceled", ignoreCase = true) == true
        if (!canceled) {
            if (state.err.isBlank()) state.err = errorName(ioe)
            if (state.stage == "connect" && state.responseStartMs > 0L) state.stage = "read"
            emit(call, state, ok = false)
        }
        HttpStatsLogger.endCall(call)
    }

    override fun callEnd(call: Call) {
        val state = HttpStatsLogger.stateOf(call)
        if (state != null) {
            emit(call, state, ok = true)
            HttpStatsLogger.endCall(call)
        }
    }

    private fun emit(call: Call, state: HttpStatsLogger.CallState, ok: Boolean) {
        val now = System.currentTimeMillis()
        val host = runCatching { call.request().url.host }.getOrDefault("")
        val connMs = when {
            state.connectStartMs <= 0L -> 0L
            state.connectEndMs > state.connectStartMs -> state.connectEndMs - state.connectStartMs
            else -> (now - state.connectStartMs).coerceAtLeast(0L)
        }
        val ttfbMs = when {
            !ok -> -1L
            state.responseStartMs > 0L && state.requestStartMs > 0L ->
                (state.responseStartMs - state.requestStartMs).coerceAtLeast(0L)
            else -> -1L
        }
        HttpStatsLogger.record(
            HttpStatsLogger.Entry(
                ts = now,
                mode = "okhttp",
                proto = state.proto.ifBlank { if (state.stage == "tls" || state.stage == "connect") "" else "h2" },
                ok = ok,
                stage = state.stage,
                err = if (ok) "" else state.err.ifBlank { "IOException" },
                connMs = connMs,
                ttfbMs = ttfbMs,
                zeroRtt = false,
                host = host
            )
        )
    }

    private fun normalizeProtocol(protocol: Protocol?): String = when (protocol) {
        null -> ""
        Protocol.HTTP_2 -> "h2"
        Protocol.HTTP_1_1 -> "h1"
        else -> protocol.name.lowercase()
    }

    private fun isTlsFailure(e: IOException): Boolean =
        e is SSLException || e is SSLPeerUnverifiedException ||
            e.javaClass.simpleName.contains("Ssl", ignoreCase = true) ||
            e.javaClass.simpleName.contains("Tls", ignoreCase = true)

    private fun errorName(e: IOException): String = e.javaClass.simpleName.ifBlank { "IOException" }
}
