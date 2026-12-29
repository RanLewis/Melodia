package com.lin0721.linmusic.core.network

/** 自建后端协议选择；默认仅 HTTP/2，保证现有链路行为不变。 */
enum class MelodyHttp3Mode(val storageValue: String) {
    H2_ONLY("h2_only"),
    H3_PREFERRED("h3_preferred"),
    AUTO("auto");

    companion object {
        fun fromStorage(value: String?): MelodyHttp3Mode =
            entries.firstOrNull { it.storageValue == value } ?: H2_ONLY
    }
}
