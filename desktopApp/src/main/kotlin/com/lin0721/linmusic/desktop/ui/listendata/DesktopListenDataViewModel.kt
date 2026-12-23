package com.lin0721.linmusic.desktop.ui.listendata

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.core.i18n.strings.ListenDataStrings
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.network.ResourceProvider
import com.lin0721.linmusic.core.network.toUserMessage
import com.lin0721.linmusic.core.platform.TrackId
import com.lin0721.linmusic.core.platform.UnifiedTrack
import com.lin0721.linmusic.core.player.PlaybackController
import com.lin0721.linmusic.core.player.QueueItem
import com.lin0721.linmusic.core.source.MusicPlatform
import com.lin0721.linmusic.feature.listendata.data.ListenDataRepository
import com.lin0721.linmusic.feature.listendata.data.PERIOD_MONTH
import com.lin0721.linmusic.feature.listendata.data.PERIOD_WEEK
import com.lin0721.linmusic.feature.listendata.domain.ListenReport
import com.lin0721.linmusic.feature.listendata.domain.SongRank
import com.lin0721.linmusic.feature.listendata.domain.TodaySong
import com.lin0721.linmusic.feature.listendata.domain.YearStat
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "DesktopListenDataViewModel"

enum class DesktopListenTab {
    TODAY,
    WEEK,
    MONTH,
    YEAR;

    fun label(strings: ListenDataStrings): String = when (this) {
        TODAY -> strings.tabToday
        WEEK -> strings.tabWeek
        MONTH -> strings.tabMonth
        YEAR -> strings.tabYear
    }
}

sealed interface DesktopListenContent {
    data object Loading : DesktopListenContent

    data class Today(val songs: List<TodaySong>) : DesktopListenContent

    // 报告与排行分属两个接口，只挂一个时另一个为 null
    data class Period(val report: ListenReport?, val rank: SongRank?) : DesktopListenContent

    data class Year(val stats: List<YearStat>) : DesktopListenContent

    data class Error(val message: String) : DesktopListenContent
}

data class DesktopListenUiState(
    val totalSeconds: Long = 0L,
    val selectedTab: DesktopListenTab = DesktopListenTab.WEEK,
    val content: DesktopListenContent = DesktopListenContent.Loading
)

// 当前 Tab 可播放曲目的最小字段集，今日与排行共用队列构造
private data class DesktopSongRef(
    val id: Long,
    val name: String,
    val artistName: String,
    val coverUrl: String
)

// 桌面端听歌数据页 ViewModel：数据源由 ListenDataPlatformRouter 按当前平台分流，Melody 账号读自建统计后端
class DesktopListenDataViewModel(
    private val repository: ListenDataRepository,
    private val playerManager: PlaybackController,
    private val userPreferences: UserPreferences,
    private val resourceProvider: ResourceProvider
) : ViewModel() {

    private val _uiState = MutableStateFlow(DesktopListenUiState())
    val uiState: StateFlow<DesktopListenUiState> = _uiState.asStateFlow()

    private val cache = mutableMapOf<DesktopListenTab, DesktopListenContent>()

    init {
        loadTotalDuration()
        selectTab(DesktopListenTab.WEEK)
    }

    fun selectTab(tab: DesktopListenTab) {
        val cached = cache[tab]
        _uiState.update { it.copy(selectedTab = tab, content = cached ?: DesktopListenContent.Loading) }
        if (cached == null) loadTab(tab)
    }

    fun retry() {
        val tab = _uiState.value.selectedTab
        cache.remove(tab)
        _uiState.update { it.copy(content = DesktopListenContent.Loading) }
        if (_uiState.value.totalSeconds == 0L) loadTotalDuration()
        loadTab(tab)
    }

    fun playTodayAt(index: Int) {
        val content = _uiState.value.content as? DesktopListenContent.Today ?: return
        playRefs(content.songs.map { DesktopSongRef(it.id, it.name, it.artistName, it.coverUrl) }, index)
    }

    fun playRankAt(index: Int) {
        val content = _uiState.value.content as? DesktopListenContent.Period ?: return
        playRefs(content.rank?.songs.orEmpty().map { DesktopSongRef(it.id, it.name, it.artistName, it.coverUrl) }, index)
    }

    fun playHighlight(songId: Long) {
        val content = _uiState.value.content as? DesktopListenContent.Period ?: return
        val index = content.rank?.songs.orEmpty().indexOfFirst { it.id == songId }
        if (index >= 0) {
            playRankAt(index)
            return
        }
        val highlight = content.report?.highlights?.firstOrNull { it.songId == songId } ?: return
        playRefs(listOf(DesktopSongRef(highlight.songId, highlight.songName, "", highlight.coverUrl)), 0)
    }

    // Melody 曲目必须带 trackId，否则会被当成网易云正数歌曲取链
    private fun playRefs(refs: List<DesktopSongRef>, index: Int) {
        if (index !in refs.indices) return
        viewModelScope.launch {
            val platform = userPreferences.currentPlatform.first()
            val queue = refs.map { ref ->
                if (platform == MusicPlatform.MELODY) {
                    QueueItem.fromUnified(
                        UnifiedTrack(
                            id = TrackId(MusicPlatform.MELODY, ref.id.toString()),
                            name = ref.name,
                            artistNames = ref.artistName,
                            coverUrl = ref.coverUrl
                        )
                    )
                } else {
                    QueueItem(ref.id, ref.name, ref.artistName, ref.coverUrl)
                }
            }
            playerManager.playQueue(queue, index, AppI18n.current.social.listenData.title)
        }
    }

    private fun loadTotalDuration() {
        viewModelScope.launch {
            runCatching { repository.getTotalDuration().first() }
                .getOrNull()
                ?.onSuccess { seconds -> _uiState.update { it.copy(totalSeconds = seconds) } }
                ?.onFailure { AppLogger.w(TAG, "累计收听时长加载失败", it) }
        }
    }

    private fun loadTab(tab: DesktopListenTab) {
        viewModelScope.launch {
            val content = when (tab) {
                DesktopListenTab.TODAY -> loadToday()
                DesktopListenTab.WEEK -> loadPeriod(PERIOD_WEEK)
                DesktopListenTab.MONTH -> loadPeriod(PERIOD_MONTH)
                DesktopListenTab.YEAR -> loadYear()
            }
            if (content !is DesktopListenContent.Error) cache[tab] = content
            _uiState.update { if (it.selectedTab == tab) it.copy(content = content) else it }
        }
    }

    private suspend fun loadToday(): DesktopListenContent =
        fetch("今日播放") { repository.getTodaySongs().first() }
            .fold(
                onSuccess = { DesktopListenContent.Today(it) },
                onFailure = { DesktopListenContent.Error(it.toUserMessage(resourceProvider)) }
            )

    private suspend fun loadPeriod(period: String): DesktopListenContent {
        val reportDeferred = viewModelScope.async { fetch("收听报告") { repository.getReport(period).first() } }
        val rankDeferred = viewModelScope.async { fetch("播放排行") { repository.getSongRank(period).first() } }
        val report = reportDeferred.await()
        val rank = rankDeferred.await()
        if (report.isFailure && rank.isFailure) {
            val cause = report.exceptionOrNull() ?: rank.exceptionOrNull()
            return DesktopListenContent.Error(
                cause?.toUserMessage(resourceProvider) ?: AppI18n.current.social.listenData.loadFailed
            )
        }
        return DesktopListenContent.Period(report = report.getOrNull(), rank = rank.getOrNull())
    }

    private suspend fun loadYear(): DesktopListenContent =
        fetch("历年收听") { repository.getYearStats().first() }
            .fold(
                onSuccess = { DesktopListenContent.Year(it) },
                onFailure = { DesktopListenContent.Error(it.toUserMessage(resourceProvider)) }
            )

    private suspend fun <T> fetch(label: String, block: suspend () -> Result<T>): Result<T> =
        runCatching { block() }
            .getOrElse { e ->
                AppLogger.w(TAG, "$label 加载异常", e)
                Result.failure(e)
            }
            .onFailure { AppLogger.w(TAG, "$label 加载失败", it) }
}
