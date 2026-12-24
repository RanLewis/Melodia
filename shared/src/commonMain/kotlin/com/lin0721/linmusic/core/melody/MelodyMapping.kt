package com.lin0721.linmusic.core.melody

import com.lin0721.linmusic.core.model.isLikedSongsPlaylist
import com.lin0721.linmusic.core.platform.AlbumId
import com.lin0721.linmusic.core.platform.ArtistId
import com.lin0721.linmusic.core.platform.TrackId
import com.lin0721.linmusic.core.platform.UnifiedAlbum
import com.lin0721.linmusic.core.platform.UnifiedArtist
import com.lin0721.linmusic.core.platform.UnifiedTrack
import com.lin0721.linmusic.core.source.MusicPlatform

// DTO → 跨平台统一模型的映射。所有实体 id 都打上 MELODY 平台前缀，避免与网易云 id 混淆。

/** 服务端「我喜欢的音乐」固定 id（melody_playlist_meta 中 sort=0 的那一行），直接记死即可。 */
const val MELODY_LIKED_PLAYLIST_ID = 2410089980L

/** 判断 Melody 歌单是否为「我喜欢的音乐」：以固定 id 为准，名字兜底兼容旧数据。 */
fun isMelodyLikedPlaylist(rawId: String?, name: String = ""): Boolean =
    rawId?.toLongOrNull() == MELODY_LIKED_PLAYLIST_ID ||
        (name.isNotBlank() && isLikedSongsPlaylist(name, MELODY_LIKED_PLAYLIST_ID, null))

fun MelodyArtistDto.toUnifiedArtist(): UnifiedArtist = UnifiedArtist(
    id = if (id > 0L) ArtistId.of(MusicPlatform.MELODY, id.toString()) else null,
    name = name
)

fun MelodyArtistInfoDto.toUnifiedArtist(): UnifiedArtist = UnifiedArtist(
    id = if (id > 0L) ArtistId.of(MusicPlatform.MELODY, id.toString()) else null,
    name = name,
    avatarUrl = img1v1Url.ifBlank { picUrl },
    picUrl = picUrl.ifBlank { img1v1Url }
)

fun MelodyAlbumDto.toUnifiedAlbum(): UnifiedAlbum = UnifiedAlbum(
    id = if (id > 0L) AlbumId.of(MusicPlatform.MELODY, id.toString()) else null,
    name = name,
    coverUrl = picUrl.ifBlank { picStr }
)

fun MelodyAlbumInfoDto.toUnifiedAlbum(): UnifiedAlbum = UnifiedAlbum(
    id = if (id > 0L) AlbumId.of(MusicPlatform.MELODY, id.toString()) else null,
    name = name,
    coverUrl = picUrl?.takeIf { it.isNotBlank() } ?: blurPicUrl.orEmpty(),
    artists = (artists.ifEmpty { listOfNotNull(artist.takeIf { it.id > 0L }) }).map { it.toUnifiedArtist() },
    publishTimeMs = publishTime
)

fun MelodySongDto.toUnifiedTrack(): UnifiedTrack {
    val unifiedArtists = artist.map { it.toUnifiedArtist() }
    val unifiedAlbum = album.toUnifiedAlbum().copy(
        artists = unifiedArtists
    )
    return UnifiedTrack(
        id = TrackId.of(MusicPlatform.MELODY, id.toString()),
        name = name,
        artists = unifiedArtists,
        artistNames = unifiedArtists.joinToString(" / ") { it.name }.ifBlank { artist.joinToString(" / ") { it.name } },
        album = unifiedAlbum,
        durationMs = duration,
        coverUrl = album.picUrl.ifBlank { album.picStr },
        playable = true
    )
}
