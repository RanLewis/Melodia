package com.lin0721.linmusic.core.melody

import com.lin0721.linmusic.core.platform.AlbumId
import com.lin0721.linmusic.core.platform.ArtistId
import com.lin0721.linmusic.core.platform.TrackId
import com.lin0721.linmusic.core.platform.UnifiedAlbum
import com.lin0721.linmusic.core.platform.UnifiedArtist
import com.lin0721.linmusic.core.platform.UnifiedTrack
import com.lin0721.linmusic.core.source.MusicPlatform

// DTO → 跨平台统一模型的映射。所有实体 id 都打上 MELODY 平台前缀，避免与网易云 id 混淆。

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
