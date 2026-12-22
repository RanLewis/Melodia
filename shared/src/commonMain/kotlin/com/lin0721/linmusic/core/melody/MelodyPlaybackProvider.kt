package com.lin0721.linmusic.core.melody

import com.lin0721.linmusic.core.platform.TrackId
import com.lin0721.linmusic.core.platform.UnifiedAudioQuality
import com.lin0721.linmusic.core.player.PlaybackTrackMeta
import com.lin0721.linmusic.core.player.PlatformPlaybackProvider
import com.lin0721.linmusic.core.player.TrackLoudness
import com.lin0721.linmusic.core.player.data.SongPlaybackInfo
import com.lin0721.linmusic.core.player.domain.LyricLine
import com.lin0721.linmusic.core.player.domain.LyricParser
import com.lin0721.linmusic.core.source.MusicPlatform
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Lewis Melody 播放提供者：播放链接与歌词都取自自建曲库后端。
 * 注册进 PlatformPlaybackRouter 后，与酷狗一样由播放控制器按平台分发。
 */
class MelodyPlaybackProvider(
    private val gateway: MelodyGateway
) : PlatformPlaybackProvider {

    override val platform: MusicPlatform = MusicPlatform.MELODY

    override suspend fun resolvePlayback(
        trackId: TrackId,
        preferredQuality: UnifiedAudioQuality,
        meta: PlaybackTrackMeta?
    ): Result<SongPlaybackInfo> {
        if (trackId.platform != MusicPlatform.MELODY) {
            return Result.failure(IllegalArgumentException("不支持的平台: ${trackId.platform.key}"))
        }
        val id = trackId.rawId.toLongOrNull()
            ?: return Result.failure(IllegalArgumentException("无效 Melody 歌曲 ID: ${trackId.rawId}"))
        val body = Json {}.encodeToString(
            MelodyPlayerUrlRequest.serializer(),
            MelodyPlayerUrlRequest(ids = listOf(id), level = preferredQuality.neteaseCode)
        )
        return runCatching {
            gateway.post(
                "/api/melody/song/batch/player/url/v1",
                body,
                kotlinx.serialization.builtins.ListSerializer(MelodySongUrlDto.serializer())
            )
        }.mapCatching { rows ->
            val row = rows.firstOrNull { it.id == id } ?: rows.firstOrNull()
            val url = row?.url?.trim().orEmpty()
            if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                throw IllegalStateException("Melody 后端未返回有效的播放直链")
            }
            SongPlaybackInfo(
                url = url,
                isFreeTrial = false,
                level = row?.level?.takeIf { it.isNotBlank() },
                loudness = if (row?.gain != null || row?.peak != null) {
                    TrackLoudness(lufs = row.gain ?: 0.0, peak = row.peak ?: 0.0)
                } else null
            )
        }
    }

    override suspend fun getRawLyrics(trackId: TrackId, meta: PlaybackTrackMeta?): Result<String> {
        if (trackId.platform != MusicPlatform.MELODY) {
            return Result.failure(IllegalArgumentException("不支持的平台: ${trackId.platform.key}"))
        }
        val id = trackId.rawId.toLongOrNull()
            ?: return Result.failure(IllegalArgumentException("无效 Melody 歌曲 ID: ${trackId.rawId}"))
        return runCatching {
            gateway.get("/api/melody/lyric", mapOf("id" to id), MelodyLyricDto.serializer())
        }.mapCatching { dto ->
            if (dto.uncollected || dto.pureMusic) {
                ""
            } else {
                dto.lrc.lyric.ifBlank { "" }
            }
        }
    }

    override suspend fun getLyrics(trackId: TrackId, meta: PlaybackTrackMeta?): Result<List<LyricLine>> =
        getRawLyrics(trackId, meta).map { raw -> LyricParser.parseLrc(raw) }
}

@kotlinx.serialization.Serializable
data class MelodyPlayerUrlRequest(val ids: List<Long>, val level: String)
