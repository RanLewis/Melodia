package com.lin0721.linmusic.core.apiintercept

import okhttp3.Interceptor
import okhttp3.Response
import okio.Buffer

// 挂在 HeaderInterceptor 之后、CryptoInterceptor 之前：
// - 请求阶段：Crypto 尚未加密，读到明文 JSON 请求体
// - 响应阶段：Crypto 已完成 xeapi 解密，peekBody 读到明文响应体
// 拦截器本身只做入队，不做任何 IO 或脚本调用，不阻塞网络线程。
class ApiCaptureInterceptor(private val dispatcher: ApiCaptureDispatcher?) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val target = dispatcher ?: return chain.proceed(chain.request())
        val request = chain.request()
        val path = request.url.encodedPath

        // 请求体是一次性可读的，必须在 proceed 之前读取；仅 API 路径需要
        val interested = isApiPath(path)
        val requestBody = if (interested) readRequestBody(request.body) else ""

        val response: Response = chain.proceed(request)
        if (!interested) return response

        val responseBody = runCatching { response.peekBody(MAX_PEEK).string() }.getOrDefault("")
        target.offer(path, request.method, requestBody, responseBody)
        return response
    }

    private fun readRequestBody(body: okhttp3.RequestBody?): String {
        if (body == null) return ""
        return runCatching {
            val buffer = Buffer()
            body.writeTo(buffer)
            buffer.readUtf8()
        }.getOrDefault("")
    }

    private fun isApiPath(path: String): Boolean =
        path.contains("/eapi/") || path.contains("/weapi/") ||
            path.contains("/xeapi/") || path.contains("/linux/api/") ||
            path.contains("/api/")

    private companion object {
        const val MAX_PEEK = 1024L * 1024L
    }
}
