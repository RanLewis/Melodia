package com.lin0721.linmusic.core.update.domain

// 一次可用更新的领域模型；来源固定为自建 releases 服务
data class UpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val changelog: String,
    val downloadUrl: String,
    val sha256: String? = null,
    val size: Long = 0L,
    val forceUpdate: Boolean = false,
    val isPrerelease: Boolean = false
)
