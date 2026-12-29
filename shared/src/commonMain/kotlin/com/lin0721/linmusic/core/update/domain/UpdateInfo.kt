package com.lin0721.linmusic.core.update.domain

// 一次可用更新的领域模型
data class UpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val isPrerelease: Boolean,
    val changelog: String,
    val releasePageUrl: String,
    // 自建更新源返回：签名下载链与校验和；为空表示来自 GitHub Release，沿用发布页跳转
    val downloadUrl: String? = null,
    val sha256: String? = null,
    val size: Long = 0L,
    val forceUpdate: Boolean = false
)
