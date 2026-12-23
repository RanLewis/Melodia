package com.lin0721.linmusic.core.melody

import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.core.platform.PlatformEnablement
import com.lin0721.linmusic.core.source.MusicPlatform
import com.lin0721.linmusic.feature.listendata.data.ListenDataRepository
import com.lin0721.linmusic.feature.listendata.domain.DayDuration
import com.lin0721.linmusic.feature.listendata.domain.DistributionItem
import com.lin0721.linmusic.feature.listendata.domain.Highlight
import com.lin0721.linmusic.feature.listendata.domain.ListenReport
import com.lin0721.linmusic.feature.listendata.domain.RankSong
import com.lin0721.linmusic.feature.listendata.domain.SongRank
import com.lin0721.linmusic.feature.listendata.domain.TimePeriod
import com.lin0721.linmusic.feature.listendata.domain.TodaySong
import com.lin0721.linmusic.feature.listendata.domain.TopArtist
import com.lin0721.linmusic.feature.listendata.domain.YearStat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable

/**
 * Melody 自建听歌数据仓储：直接消费 /api/melody/play/ 系列接口，映射成 Melodia 已有的 ListenData 领域模型，
 * 使「累计时长 / 今日 / 周月排行与报告 / 历年」在 Melody 平台下完整可用，无需改动 ViewModel 与 UI。
 */
class MelodyListenDataRepository(
    private val gateway: MelodyGateway
) : ListenDataRepository {

    override fun getTotalDuration(): Flow<Result<Long>> = flow {
        emit(runCatching {
            gateway.get("/api/melody/play/stats", mapOf("period" to "all"), MelodyPlayTotalDto.serializer()).totalDuration
        })
    }

    override fun getTodaySongs(): Flow<Result<List<TodaySong>>> = flow {
        emit(runCatching {
            gateway.get("/api/melody/play/stats", mapOf("period" to "today"), MelodyPlayTodayDto.serializer())
                .songs.map { TodaySong(id = it.id, name = it.name, artistName = it.artistName, coverUrl = it.coverUrl) }
        })
    }

    override fun getSongRank(period: String): Flow<Result<SongRank>> = flow {
        emit(runCatching {
            val dto = gateway.get(
                "/api/melody/play/rank",
                mapOf("period" to period, "limit" to 20),
                MelodyPlayRankDto.serializer()
            )
            SongRank(
                totalCount = dto.totalCount,
                songs = dto.songs.map {
                    RankSong(
                        id = it.id, name = it.name, artistName = it.artistName,
                        coverUrl = it.coverUrl, playCount = it.playCount,
                        playDurationSeconds = it.playDurationSec
                    )
                }
            )
        })
    }

    override fun getReport(period: String): Flow<Result<ListenReport>> = flow {
        emit(runCatching {
            val dto = gateway.get(
                "/api/melody/play/stats",
                mapOf("period" to period),
                MelodyPlayStatsDto.serializer()
            )
            dto.toListenReport()
        })
    }

    override fun getYearStats(): Flow<Result<List<YearStat>>> = flow {
        emit(runCatching {
            gateway.get("/api/melody/play/stats", mapOf("period" to "year"), MelodyPlayYearDto.serializer())
                .yearItems.map { YearStat(year = it.year, playCount = it.playCount, durationSeconds = it.playDuration) }
        })
    }
}

/**
 * 听歌数据按当前登录主平台分流：切换到 Melody 账号时读自建后端，其余账号继续读网易云。
 * 这样一个后端既能服务 Melody 平台，也不会影响网易云/酷狗账号的历史听歌报告。
 */
class ListenDataPlatformRouter(
    private val netease: ListenDataRepository,
    private val melody: ListenDataRepository?,
    private val userPreferences: UserPreferences?,
    private val enablement: PlatformEnablement?
) : ListenDataRepository {

    private suspend fun useMelody(): Boolean =
        melody != null &&
            (enablement?.isEnabled(MusicPlatform.MELODY) ?: false) &&
            userPreferences?.currentPlatform?.first() == MusicPlatform.MELODY

    private suspend fun active(): ListenDataRepository =
        if (useMelody()) melody!! else netease

    override fun getTotalDuration(): Flow<Result<Long>> = flow { emit(active().getTotalDuration().first()) }
    override fun getTodaySongs(): Flow<Result<List<TodaySong>>> = flow { emit(active().getTodaySongs().first()) }
    override fun getSongRank(period: String): Flow<Result<SongRank>> = flow { emit(active().getSongRank(period).first()) }
    override fun getReport(period: String): Flow<Result<ListenReport>> = flow { emit(active().getReport(period).first()) }
    override fun getYearStats(): Flow<Result<List<YearStat>>> = flow { emit(active().getYearStats().first()) }
}

@Serializable
data class MelodyPlayTotalDto(
    val totalDuration: Long = 0L,
    val totalPlays: Int = 0,
    val distinctSongCount: Int = 0
)

@Serializable
data class MelodyPlayTodayDto(
    val songs: List<MelodyRankSongDto> = emptyList(),
    val listenMinutes: Int = 0,
    val totalPlays: Int = 0,
    val hourlyDistribution: List<MelodyDistributionDto> = emptyList()
)

@Serializable
data class MelodyPlayRankDto(val totalCount: Int = 0, val songs: List<MelodyRankSongDto> = emptyList())

@Serializable
data class MelodyRankSongDto(
    val id: Long = 0L,
    val name: String = "",
    val artistName: String = "",
    val coverUrl: String = "",
    val playCount: Int = 0,
    val playDurationSec: Long = 0L
)

@Serializable
data class MelodyPlayStatsDto(
    val playMinutes: Int = 0,
    val listenDays: Int = 0,
    val dailyDurations: List<MelodyDayDurationDto> = emptyList(),
    val timePeriods: List<MelodyTimePeriodDto> = emptyList(),
    val topSongs: List<MelodyRankSongDto> = emptyList(),
    val topArtists: List<MelodyTopArtistDto> = emptyList(),
    val distinctSongCount: Int = 0,
    val totalPlays: Int = 0,
    val totalDurationSec: Long = 0L,
    val platformDistribution: List<MelodyDistributionDto> = emptyList(),
    val hourlyDistribution: List<MelodyDistributionDto> = emptyList(),
    val dayOfWeekDistribution: List<MelodyDistributionDto> = emptyList()
)

@Serializable
data class MelodyDayDurationDto(
    val label: String = "",
    val fullLabel: String = "",
    val minutes: Int = 0,
    val playCount: Int = 0
)

@Serializable
data class MelodyTimePeriodDto(
    val key: String = "",
    val label: String = "",
    val minutes: Int = 0,
    val playCount: Int = 0
)

@Serializable
data class MelodyDistributionDto(
    val key: String = "",
    val label: String = "",
    val playCount: Int = 0,
    val minutes: Int = 0,
    val percent: Double = 0.0
)

@Serializable
data class MelodyTopArtistDto(
    val id: Long = 0L,
    val name: String = "",
    val coverUrl: String = "",
    val playCount: Int = 0,
    val playDurationSec: Long = 0L,
    val countText: String = ""
)

@Serializable
data class MelodyPlayYearDto(
    val yearItems: List<MelodyYearItemDto> = emptyList(),
    val totalPlays: Int = 0,
    val totalDurationSec: Long = 0L
)

@Serializable
data class MelodyYearItemDto(
    val year: Int = 0,
    val playCount: Int = 0,
    val playDuration: Long = 0L
)

private fun MelodyPlayStatsDto.toListenReport(): ListenReport = ListenReport(
    playMinutes = playMinutes,
    beyondPercentText = "",
    achievementTitle = "",
    achievementSubtitle = "",
    listenDays = listenDays,
    wallpaperUrls = topSongs.map { it.coverUrl }.filter { it.isNotBlank() }.take(20),
    songCount = distinctSongCount,
    highlights = topSongs.take(3).map {
        Highlight(
            songId = it.id,
            songName = it.name,
            coverUrl = it.coverUrl,
            label = "收听最多",
            valueText = "${it.playCount}次"
        )
    },
    dailyDurations = dailyDurations.map { DayDuration(it.label, it.fullLabel, it.minutes) },
    timePeriods = timePeriods.map { TimePeriod(it.key, it.label, it.minutes) },
    topArtists = topArtists.map { TopArtist(it.id, it.name, it.coverUrl, it.countText) },
    genreName = "",
    ageLabel = "",
    languageName = "",
    vipItems = emptyList(),
    podcastMinutes = 0,
    podcastEpisodes = 0,
    friendsListening = emptyList(),
    friendKeywords = emptyList(),
    totalPlays = totalPlays,
    totalDurationSeconds = totalDurationSec,
    platformDistribution = platformDistribution.map { it.toDomain() },
    hourlyDistribution = hourlyDistribution.map { it.toDomain() },
    dayOfWeekDistribution = dayOfWeekDistribution.map { it.toDomain() }
)

private fun MelodyDistributionDto.toDomain(): DistributionItem = DistributionItem(
    key = key,
    label = distributionLabel(key, label),
    playCount = playCount,
    minutes = minutes,
    percent = percent
)

// 播放上报的 platform 为 melodia-android 这类客户端标识，统计展示时换成易读名称
private fun distributionLabel(key: String, fallback: String): String = when {
    key.startsWith("melodia-android") -> "Android"
    key.startsWith("melodia-windows") -> "Windows"
    key.startsWith("melodia-macos") -> "macOS"
    key.startsWith("melodia-linux") -> "Linux"
    key.startsWith("melodia-desktop") -> "Desktop"
    fallback.isNotBlank() -> fallback
    else -> key.ifBlank { "—" }
}
