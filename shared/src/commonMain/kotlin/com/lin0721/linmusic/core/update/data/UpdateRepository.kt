package com.lin0721.linmusic.core.update.data

import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.update.domain.UpdateInfo
import com.lin0721.linmusic.core.update.domain.VersionCodeResolver
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "UpdateRepository"

class UpdateRepository(
    private val api: GithubReleaseApi,
    private val releaseApi: MelodyReleaseApi? = null,
    private val currentVersionName: String = ""
) {

    // 按渠道过滤后取 versionCode 最大的一条，仅当高于当前安装版本才视为"有更新"
    suspend fun fetchLatestUpdate(currentVersionCode: Int, allowPrerelease: Boolean): Result<UpdateInfo?> {
        // 优先走自建更新源；凭据未配置或网络失败时静默回退原 GitHub Release 检查，不影响可用性
        val release = releaseApi
        if (release != null && currentVersionName.isNotBlank()) {
            val result = release.check(currentVersionName)
            if (result.isSuccess) {
                val dto = result.getOrThrow()
                if (!dto.updateAvailable) return Result.success(null)
                val resolvedCode = VersionCodeResolver.resolve(dto.latestVersion) ?: (currentVersionCode + 1)
                return Result.success(
                    UpdateInfo(
                        versionName = dto.latestVersion,
                        versionCode = resolvedCode,
                        isPrerelease = false,
                        changelog = buildReleaseNotes(dto),
                        releasePageUrl = dto.downloadUrl.ifBlank { "$RELEASES_URL/tag/${dto.latestVersion}" },
                        downloadUrl = dto.downloadUrl.ifBlank { null },
                        sha256 = dto.sha256.ifBlank { null },
                        size = dto.size,
                        forceUpdate = dto.forceUpdate
                    )
                )
            }
            AppLogger.w(TAG, "自建更新源不可用，回退 GitHub Release")
        }
        return try {
            val releases = api.listReleases(GITHUB_OWNER, GITHUB_REPO)
            val candidate = releases
                .asSequence()
                .filterNot { it.draft }
                .filter { allowPrerelease || !it.prerelease }
                .mapNotNull { dto ->
                    val versionCode = VersionCodeResolver.resolve(dto.tagName) ?: return@mapNotNull null
                    UpdateInfo(
                        versionName = dto.tagName,
                        versionCode = versionCode,
                        isPrerelease = dto.prerelease,
                        changelog = dto.body.orEmpty(),
                        releasePageUrl = dto.htmlUrl.ifBlank { "$RELEASES_URL/tag/${dto.tagName}" }
                    )
                }
                .maxByOrNull { it.versionCode }

            val hasUpdate = candidate != null && candidate.versionCode > currentVersionCode
            Result.success(if (hasUpdate) candidate else null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildReleaseNotes(dto: MelodyReleaseCheckDto): String = buildString {
        append("Version ${dto.latestVersion}")
        if (dto.size > 0L) append(" · ${dto.size} bytes")
        if (dto.sha256.isNotBlank()) append("\nSHA-256: ${dto.sha256}")
    }

    companion object {
        private const val GITHUB_OWNER = "ShuiGongYU"
        private const val GITHUB_REPO = "Melodia"
        const val REPOSITORY_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO"
        const val RELEASES_URL = "$REPOSITORY_URL/releases"
    }
}
