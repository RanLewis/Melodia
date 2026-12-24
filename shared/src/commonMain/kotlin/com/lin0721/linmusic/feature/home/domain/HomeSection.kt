package com.lin0721.linmusic.feature.home.domain

import com.lin0721.linmusic.core.source.MusicPlatform

// 首页区块类型：最近播放网格、日推大卡、货架
sealed interface HomeSection {
    val key: String

    data class Quick(
        val items: List<HomeSectionCard>,
        // 桌面端顶部网格标题；为空时沿用默认的「最近播放」
        val title: String = "",
        override val key: String = "quick"
    ) : HomeSection

    // 歌单网格：Melody 首页「全部歌单」/ Spotify 风格铺满多列
    data class PlaylistGrid(
        val blockCode: String,
        val title: String,
        val cards: List<HomeSectionCard>,
        override val key: String = "playlist_grid_${blockCode}_$title"
    ) : HomeSection

    // 歌曲网格：Melody 首页「为你推荐」从红心随机抽出的歌曲
    data class SongGrid(
        val blockCode: String,
        val title: String,
        val cards: List<HomeSectionCard>,
        override val key: String = "song_grid_${blockCode}_$title"
    ) : HomeSection

    data class Daily(
        val items: List<HomeSectionCard>,
        val platform: MusicPlatform,
        override val key: String = "daily"
    ) : HomeSection

    data class Shelf(
        val blockCode: String,
        val title: String,
        val showRank: Boolean = false,
        val cards: List<HomeSectionCard>,
        override val key: String = "shelf_${blockCode}_$title"
    ) : HomeSection
}

// 首页统一卡片类型
enum class HomeCardKind {
    PLAYLIST,
    ALBUM,
    SONG,
    VOICE,
    RANK
}

// 平台无关的首页卡片模型
data class HomeSectionCard(
    val platform: MusicPlatform,
    val entityId: String,
    val kind: HomeCardKind,
    val title: String,
    val coverUrl: String,
    val caption: String = "",
    val artist: String = "",
    // 网易播客单集播放用 songId，entityId 仍存节目 id 供 key 使用
    val voiceSongId: Long? = null,
    val overlayLikedHeart: Boolean = false
)

// 卡片点击后的平台无关打开目标，供界面层导航
sealed interface HomeCardTarget {
    data class PlaylistEntity(
        val entityId: String,
        val title: String,
        val isAlbum: Boolean = false
    ) : HomeCardTarget

    data object Toplists : HomeCardTarget
    data object Cloud : HomeCardTarget
    data object None : HomeCardTarget
}
