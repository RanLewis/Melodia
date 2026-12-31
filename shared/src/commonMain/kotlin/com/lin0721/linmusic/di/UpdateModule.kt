package com.lin0721.linmusic.di

import com.lin0721.linmusic.core.update.UpdateChecker
import com.lin0721.linmusic.core.update.data.MelodyReleaseApi
import com.lin0721.linmusic.core.update.data.UpdateRepository
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * 软件更新检查依赖注入模块：唯一数据源为自建 releases 服务。
 * 不访问 GitHub API；currentVersionCode 为 null 表示开发构建，不参与版本比较。
 */
fun updateModule(
    currentVersionCode: Int?,
    currentVersionName: String = "",
    releaseKey: String = "",
    platform: String = ""
): Module = module {
    single {
        UpdateRepository(
            releaseApi = MelodyReleaseApi(releaseKey, platform)
                .takeIf { releaseKey.isNotBlank() && platform.isNotBlank() },
            currentVersionName = currentVersionName
        )
    }
    single { UpdateChecker(updateRepository = get(), settingsPreferences = get(), currentVersionCode = currentVersionCode) }
}
