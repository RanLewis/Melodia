package com.lin0721.linmusic.core.melody

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// lewis-dash /api/melody/** 的响应信封：{ code, data, message }
@Serializable
data class MelodyEnvelope<T>(
    val code: Int = 0,
    val data: T? = null,
    val message: String = ""
)

// ---- 业务 VO（字段对齐后端 song/album/artist/playlist/search/lyric VO） ----

@Serializable
data class MelodyArtistDto(
    val id: Long = 0L,
    val name: String = "",
    val alia: List<String> = emptyList(),
    val alias: List<String> = emptyList()
)

@Serializable
data class MelodyAlbumDto(
    val id: Long = 0L,
    val name: String = "",
    val pic: Long = 0L,
    @SerialName("pic_str") val picStr: String = "",
    val picUrl: String = ""
)

@Serializable
data class MelodySongDto(
    val id: Long = 0L,
    val name: String = "",
    val artist: List<MelodyArtistDto> = emptyList(),
    val album: MelodyAlbumDto = MelodyAlbumDto(),
    val no: Int = 0,
    val cd: String = "",
    // 后端时长单位为毫秒
    val duration: Long = 0L,
    val alia: List<String> = emptyList()
)

@Serializable
data class MelodySongUrlDto(
    val id: Long = 0L,
    val url: String = "",
    val md5: String? = null,
    val type: String? = null,
    val size: Long? = null,
    val br: Int? = null,
    val level: String? = null,
    val gain: Double? = null,
    val peak: Double? = null
)

@Serializable
data class MelodyPlaylistDto(
    val id: Long = 0L,
    val name: String = "",
    val coverImgUrl: String? = null,
    val creator: String? = null,
    val subscribed: Boolean = false,
    val description: String? = null,
    val trackCount: Int = 0
)

@Serializable
data class MelodyPlaylistDetailDto(
    val id: Long = 0L,
    val name: String = "",
    val coverImgUrl: String? = null,
    val creator: String? = null,
    val subscribed: Boolean = false,
    val description: String? = null,
    val tracks: List<MelodySongDto> = emptyList(),
    val trackIds: List<Long> = emptyList()
)

@Serializable
data class MelodySearchDto(
    val total: Long = 0L,
    val songs: List<MelodySongDto>? = null,
    val artists: List<MelodyArtistInfoDto>? = null,
    val albums: List<MelodyAlbumInfoDto>? = null,
    val playlists: List<MelodyPlaylistDto>? = null
)

@Serializable
data class MelodyArtistInfoDto(
    val id: Long = 0L,
    val name: String = "",
    val alias: List<String> = emptyList(),
    val briefDesc: String = "",
    @SerialName("img1v1Url") val img1v1Url: String = "",
    val picUrl: String = "",
    val musicSize: Int = 0,
    val albumSize: Int = 0,
    val mvSize: Int = 0,
    val followed: Boolean = false,
    val trans: String = ""
)

@Serializable
data class MelodyArtistDetailDto(
    val artist: MelodyArtistInfoDto = MelodyArtistInfoDto(),
    val hotSongs: List<MelodySongDto> = emptyList(),
    val more: Boolean = false
)

@Serializable
data class MelodyArtistSongsDto(
    val total: Long = 0L,
    val more: Boolean = false,
    val songs: List<MelodySongDto> = emptyList()
)

@Serializable
data class MelodyAlbumInfoDto(
    val id: Long = 0L,
    val name: String = "",
    val alias: List<String> = emptyList(),
    val picUrl: String? = null,
    val blurPicUrl: String? = null,
    val briefDesc: String? = null,
    val description: String? = null,
    val publishTime: Long = 0L,
    val artist: MelodyArtistInfoDto = MelodyArtistInfoDto(),
    val artists: List<MelodyArtistInfoDto> = emptyList()
)

@Serializable
data class MelodyAlbumDetailDto(
    val songs: List<MelodySongDto> = emptyList(),
    val album: MelodyAlbumInfoDto = MelodyAlbumInfoDto()
)

@Serializable
data class MelodyArtistAlbumDto(
    val artist: MelodyArtistInfoDto = MelodyArtistInfoDto(),
    val hotAlbums: List<MelodyAlbumInfoDto> = emptyList(),
    val more: Boolean = false
)

@Serializable
data class MelodyLyricPartDto(val lyric: String = "")

@Serializable
data class MelodyLyricDto(
    val sgc: Boolean = false,
    val sfy: Boolean = false,
    val qfy: Boolean = false,
    val pureMusic: Boolean = false,
    val uncollected: Boolean = false,
    val lrc: MelodyLyricPartDto = MelodyLyricPartDto(),
    val klyric: MelodyLyricPartDto? = null,
    val tlyric: MelodyLyricPartDto? = null,
    val romalrc: MelodyLyricPartDto? = null,
    val yrc: MelodyLyricPartDto? = null
)

@Serializable
data class MelodyAccountDto(
    val nickname: String = "",
    val userId: Long = 0L,
    val avatarUrl: String = ""
)

// 后端 /api/melody/auth/nuser/account/get 返回 { account, profile }
@Serializable
data class MelodyAccountProfileDto(
    val userId: Long = 0L,
    val nickname: String = "",
    val avatarUrl: String = ""
)

@Serializable
data class MelodyAccountResponseDto(
    val profile: MelodyAccountProfileDto = MelodyAccountProfileDto()
)
