package com.lin0721.linmusic.core.update.data

import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.update.domain.UpdateInfo
import com.lin0721.linmusic.core.update.domain.VersionCodeResolver
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "UpdateRepository"

/**
 * 唯一更新源：自建 releases 服务。
 * 不访问 GitHub API，不回退到任何上游仓库；未配置凭据或网络失败时直接返回失败结果。
 */
class UpdateRepository(
    private val releaseApi: MelodyReleaseApi? = null,
    private val currentVersionName: String = ""
) {

    suspend fun fetchLatestUpdate(currentVersionCode: Int): Result<UpdateInfo?> {
        val release = releaseApi
        if (release == null || currentVersionName.isBlank()) {
            val message = "自建更新源未配置（缺少 release key 或 platform）"
            AppLogger.w(TAG, message)
            return Result.failure(IllegalStateException(message))
        }
        return try {
            val dto = release.check(currentVersionName).getOrThrow()
            if (!dto.updateAvailable) return Result.success(null)
            if (dto.downloadUrl.isBlank()) {
                return Result.failure(IllegalStateException("自建更新源未返回下载链"))
            }
            val resolvedCode = VersionCodeResolver.resolve(dto.latestVersion) ?: (currentVersionCode + 1)
            Result.success(
                UpdateInfo(
                    versionName = dto.latestVersion,
                    versionCode = resolvedCode,
                    changelog = buildReleaseNotes(dto),
                    downloadUrl = dto.downloadUrl,
                    sha256 = dto.sha256.ifBlank { null },
                    size = dto.size,
                    forceUpdate = dto.forceUpdate
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "自建更新源检查失败：${e.message}")
            Result.failure(e)
        }
    }

    private fun buildReleaseNotes(dto: MelodyReleaseCheckDto): String = buildString {
        append("Version ${dto.latestVersion}")
        if (dto.size > 0L) append(" · ${dto.size} bytes")
        if (dto.sha256.isNotBlank()) append("\nSHA-256: ${dto.sha256}")
    }
}
