package com.lin0721.linmusic.core.network

import okhttp3.OkHttpClient

/**
 * 自建后端专用传输层抽象。
 *
 * 默认实现纯 OkHttp（HTTP/2 + EventListener 统计）；
 * Android 在用户显式开启「优先 HTTP/3」时可替换为 Cronet 实现，
 * 并保留加载失败/QUIC 不可用自动降级到 OkHttp 的能力。
 */
interface BackendHttpTransport {
    val usesCronet: Boolean
    fun decorate(builder: OkHttpClient.Builder): OkHttpClient.Builder
}

object DefaultBackendHttpTransport : BackendHttpTransport {
    override val usesCronet: Boolean = false
    override fun decorate(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder
}

fun OkHttpClient.Builder.applyBackendStats(transport: BackendHttpTransport): OkHttpClient.Builder {
    val decorated = transport.decorate(this)
    if (!transport.usesCronet) decorated.eventListener(BackendHttpStatsEventListener())
    return decorated
}
