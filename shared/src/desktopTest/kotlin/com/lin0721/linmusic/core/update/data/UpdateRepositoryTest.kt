package com.lin0721.linmusic.core.update.data

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

class UpdateRepositoryTest {

    private fun withRepository(
        body: String,
        code: Int = 200,
        block: suspend (UpdateRepository, MockWebServer) -> Unit
    ) = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(code).setBody(body))
            val api = MelodyReleaseApi(
                releaseKey = "test-release-key",
                platform = "android",
                baseUrl = server.url("/api/releases").toString().trimEnd('/'),
                client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
            )
            block(UpdateRepository(releaseApi = api, currentVersionName = "1.3.5"), server)
        }
    }

    @Test
    fun `自建源返回更新时解包并使用签名下载链`() = withRepository(
        """
        {"code":200,"data":{
          "app":"melodia","platform":"android","currentVersion":"1.3.5","latestVersion":"1.3.6",
          "updateAvailable":true,"forceUpdate":false,"fileName":"Melodia-v1.3.6-release.apk",
          "size":13928186,"sha256":"a0f0b3a3c76ee349",
          "downloadUrl":"https://r2.example.com/signed","downloadExpiresAt":9999999999
        },"message":"ok"}
        """.trimIndent()
    ) { repo, server ->
        val info = repo.fetchLatestUpdate(currentVersionCode = 1030599).getOrThrow()
        assertEquals("1.3.6", info?.versionName)
        assertEquals("https://r2.example.com/signed", info?.downloadUrl)
        assertEquals("a0f0b3a3c76ee349", info?.sha256)
        assertEquals(13928186L, info?.size)
        val request = server.takeRequest()
        assertEquals("/api/releases/check", request.path)
        assertEquals("test-release-key", request.getHeader(MELODY_RELEASE_KEY_HEADER))
    }

    @Test
    fun `已是最新版时返回空`() = withRepository(
        """{"code":200,"data":{"updateAvailable":false,"latestVersion":"1.3.5"},"message":"ok"}"""
    ) { repo, _ ->
        assertNull(repo.fetchLatestUpdate(currentVersionCode = 1030599).getOrThrow())
    }

    @Test
    fun `后端 HTTP 错误时返回失败`() = withRepository(
        """{"code":401,"message":"invalid key"}""",
        code = 401
    ) { repo, _ ->
        assertTrue(repo.fetchLatestUpdate(currentVersionCode = 1030599).isFailure)
    }

    @Test
    fun `缺少下载链时视为失败而不是跳发布页`() = withRepository(
        """{"code":200,"data":{"updateAvailable":true,"latestVersion":"1.3.6","downloadUrl":""},"message":"ok"}"""
    ) { repo, _ ->
        assertTrue(repo.fetchLatestUpdate(currentVersionCode = 1030599).isFailure)
    }

    @Test
    fun `未配置自建源时直接失败不回退其他源`() = runTest {
        val repo = UpdateRepository(releaseApi = null, currentVersionName = "1.3.5")
        assertTrue(repo.fetchLatestUpdate(currentVersionCode = 1030599).isFailure)
    }
}
