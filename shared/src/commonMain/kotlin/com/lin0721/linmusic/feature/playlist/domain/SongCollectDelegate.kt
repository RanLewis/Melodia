package com.lin0721.linmusic.feature.playlist.domain

import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.core.librarystore.LibraryListStore
import com.lin0721.linmusic.core.librarystore.PlaylistContentStore
import com.lin0721.linmusic.core.melody.MELODY_LIKED_PLAYLIST_ID
import com.lin0721.linmusic.core.melody.isMelodyLikedPlaylist
import com.lin0721.linmusic.core.model.isLikedSongsPlaylist
import com.lin0721.linmusic.core.network.ResourceProvider
import com.lin0721.linmusic.core.network.toUserMessage
import com.lin0721.linmusic.core.platform.AccountId
import com.lin0721.linmusic.core.platform.PlaylistId
import com.lin0721.linmusic.core.platform.TrackId
import com.lin0721.linmusic.core.platform.UnifiedTrack
import com.lin0721.linmusic.core.platform.repository.PlatformLibraryRouter
import com.lin0721.linmusic.core.platform.repository.PlatformPlaylistRouter
import com.lin0721.linmusic.core.platform.repository.UnifiedUserPlaylist
import com.lin0721.linmusic.core.platform.toDisplayTrack
import com.lin0721.linmusic.core.platform.toLegacyExternalTrackOrNull
import com.lin0721.linmusic.core.platform.toUnified
import com.lin0721.linmusic.core.player.QueueItem
import com.lin0721.linmusic.core.playlistexternal.ExternalSongLikes
import com.lin0721.linmusic.core.playlistexternal.PlaylistCoverMeta
import com.lin0721.linmusic.core.playlistexternal.PlaylistCoverResolver
import com.lin0721.linmusic.core.playlistexternal.PlaylistExternalEntry
import com.lin0721.linmusic.core.playlistexternal.PlaylistExternalTrackStore
import com.lin0721.linmusic.core.playlistexternal.PlaylistUnifiedEntry
import com.lin0721.linmusic.core.playlistexternal.ResolvedPlaylistCover
import com.lin0721.linmusic.core.playlistmutation.PlaylistMutationBus
import com.lin0721.linmusic.core.playlistmutation.PlaylistMutationEvent
import com.lin0721.linmusic.core.preferences.SettingsPreferences
import com.lin0721.linmusic.core.songlike.SongLikeRepository
import com.lin0721.linmusic.core.source.ExternalTrack
import com.lin0721.linmusic.core.source.MusicPlatform
import com.lin0721.linmusic.core.ui.components.CollectPromptEvent
import com.lin0721.linmusic.core.ui.components.PlaylistCollectItem
import com.lin0721.linmusic.core.ui.components.PlaylistCollectState
import com.lin0721.linmusic.core.userplaylist.UserPlaylist
import com.lin0721.linmusic.core.userplaylist.UserPlaylistRepository
import com.lin0721.linmusic.feature.playlist.data.PlaylistRepository
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.absoluteValue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// “收藏到歌单”弹窗的共享状态与操作，由 artist/playlist 等域各自持有一个实例
class SongCollectDelegate(
    private val userPlaylistRepository: UserPlaylistRepository,
    private val playlistRepository: PlaylistRepository,
    private val songLikeRepository: SongLikeRepository,
    private val createPlaylistAndAddSongUseCase: CreatePlaylistAndAddSongUseCase,
    private val userPreferences: UserPreferences,
    private val resourceProvider: ResourceProvider,
    private val externalStore: PlaylistExternalTrackStore,
    private val externalSongLikes: ExternalSongLikes,
    private val platformLibraryRouter: PlatformLibraryRouter? = null,
    private val platformPlaylistRouter: PlatformPlaylistRouter? = null,
    private val settingsPreferences: SettingsPreferences? = null,
    private val playlistMutationBus: PlaylistMutationBus? = null,
    private val playlistContentStore: PlaylistContentStore? = null,
    private val libraryListStore: LibraryListStore? = null
) {

    companion object {
        // 自建歌单列表缓存 (用户 uid -> 歌单列表)
        private val userPlaylistsCache = ConcurrentHashMap<Long, List<UserPlaylist>>()
        // 歌单包含歌曲 ID 集合缓存 (歌单 id -> 歌曲 ID Set)
        private val playlistTrackIdsCache = ConcurrentHashMap<Long, MutableSet<Long>>()
        // 酷狗自建歌单及曲目缓存 (按 accountKey / account+playlist 隔离)
        private val kugouPlaylistsCache = ConcurrentHashMap<String, List<UnifiedUserPlaylist>>()
        private val kugouPlaylistTrackKeysCache = ConcurrentHashMap<String, MutableSet<String>>()

        private fun kugouTrackCacheKey(accountId: AccountId, playlistId: PlaylistId): String =
            "${accountId.canonical}|${playlistId.canonical}"

        fun clearKugouCache() {
            kugouPlaylistsCache.clear()
            kugouPlaylistTrackKeysCache.clear()
        }

        fun clearNeteaseCache() {
            userPlaylistsCache.clear()
            playlistTrackIdsCache.clear()
        }

        fun clearCache() {
            clearNeteaseCache()
            clearKugouCache()
        }
    }

    private val _state = MutableStateFlow(PlaylistCollectState())
    val state: StateFlow<PlaylistCollectState> = _state.asStateFlow()

    private val _collectPromptEvent = MutableSharedFlow<CollectPromptEvent>(extraBufferCapacity = 8)
    val collectPromptEvent: SharedFlow<CollectPromptEvent> = _collectPromptEvent.asSharedFlow()

    private suspend fun isKugouActive(): Boolean =
        (settingsPreferences?.kugouPlatformEnabled?.first() ?: true) &&
            platformLibraryRouter != null &&
            platformPlaylistRouter != null &&
            userPreferences.activeAccountOf(MusicPlatform.KUGOU).first() != null

    private fun kugouUiPlaylistId(playlistId: PlaylistId): Long =
        -1L - playlistId.canonical.hashCode().toLong().absoluteValue

    private suspend fun requirePrimaryLogin(onToast: suspend (String) -> Unit): MusicPlatform? {
        val currentPlatform = userPreferences.currentPlatform.first()
        val s = AppI18n.current.playlist
        return when (currentPlatform) {
            MusicPlatform.KUGOU -> {
                val enabled = settingsPreferences?.kugouPlatformEnabled?.first() ?: true
                if (!enabled) {
                    onToast(s.toastKugouDisabled)
                    null
                } else if (userPreferences.activeAccountOf(MusicPlatform.KUGOU).first() == null) {
                    onToast(s.toastLoginKugouFirst)
                    null
                } else {
                    MusicPlatform.KUGOU
                }
            }

            MusicPlatform.NETEASE -> {
                if (userPreferences.userProfile.first() == null) {
                    onToast(s.toastLoginRequired)
                    null
                } else {
                    MusicPlatform.NETEASE
                }
            }

            MusicPlatform.MELODY -> {
                val enabled = settingsPreferences?.melodyPlatformEnabled?.first() ?: true
                if (!enabled) {
                    onToast(s.toastMelodyDisabled)
                    null
                } else if (userPreferences.activeAccountOf(MusicPlatform.MELODY).first() == null) {
                    onToast(s.toastLoginMelodyFirst)
                    null
                } else {
                    MusicPlatform.MELODY
                }
            }

            else -> {
                onToast(s.toastLoginRequired)
                null
            }
        }
    }

    // 一键收藏到“已点赞的歌曲”（按当前主平台存储），成功后发出 CollectPromptEvent
    suspend fun quickLike(songId: Long, onToast: suspend (String) -> Unit) {
        if (songId == -1L) return
        if (songId < 0L) {
            val track = externalSongLikes.find(songId)?.toUnified()
                ?: externalSongLikes.findUnified(legacySongId = songId)
            if (track == null) {
                onToast(AppI18n.current.playlist.toastSongNotFound)
                return
            }
            quickLikeUnified(track, legacySongId = songId, onToast = onToast)
            return
        }
        requirePrimaryLogin(onToast) ?: return
        songLikeRepository.likeSong(songId, like = true).firstOrNull()
            ?.onSuccess {
                _collectPromptEvent.emit(CollectPromptEvent(songId))
            }
            ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
    }

    // 统一曲目一键喜欢：按当前主平台分流写入云端或本机存储
    suspend fun quickLikeUnified(
        track: UnifiedTrack,
        legacySongId: Long? = null,
        onToast: suspend (String) -> Unit
    ) {
        requirePrimaryLogin(onToast) ?: return
        val promptSongId = legacySongId ?: QueueItem.fromUnified(track).songId
        songLikeRepository.likeTrack(
            trackId = track.id,
            like = true,
            title = track.name,
            kugouMeta = track.kugouMeta,
            legacyExternalId = promptSongId,
            track = track
        ).firstOrNull()
            ?.onSuccess {
                _collectPromptEvent.emit(CollectPromptEvent(promptSongId))
            }
            ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
    }

    suspend fun quickLikeExternal(track: ExternalTrack, onToast: suspend (String) -> Unit) {
        quickLikeUnified(track.toUnified(), legacySongId = track.queueSongId, onToast = onToast)
    }

    // 拉取当前的歌单并逐个判定是否已包含该歌曲；未缓存歌单异步补齐
    suspend fun prepare(songId: Long, likedSongIds: Set<Long>, onToast: suspend (String) -> Unit) {
        if (songId < 0L) {
            val track = externalSongLikes.find(songId)?.toUnified()
                ?: externalSongLikes.findUnified(legacySongId = songId)
            if (track == null) {
                // 找不到曲目也要把本次 songId 落到状态，否则收藏弹窗会一直停在 loading
                val platform = userPreferences.currentPlatform.first()
                _state.update {
                    it.copy(
                        songId = songId,
                        isLoading = false,
                        collectItems = emptyList(),
                        currentPlatform = platform
                    )
                }
                onToast(AppI18n.current.playlist.toastSongNotFound)
                return
            }
            prepareUnified(track, likedSongIds, displaySongIdOverride = songId, onToast = onToast)
            return
        }
        val currentPlatform = userPreferences.currentPlatform.first()
        if (currentPlatform == MusicPlatform.MELODY) {
            // Melody 平台下列表由 Melody 账号歌单组成，网易云正数曲目按歌曲 id 直接进统一收藏链路
            val trackId = TrackId.netease(songId)
            val unified = externalSongLikes.findUnified(trackId = trackId, legacySongId = songId)
                ?: UnifiedTrack(id = trackId, name = "")
            prepareUnified(unified, likedSongIds, displaySongIdOverride = songId, onToast = onToast)
            return
        }
        val profile = if (currentPlatform == MusicPlatform.NETEASE) userPreferences.userProfile.first() else null
        val kugouAccount = if (currentPlatform == MusicPlatform.KUGOU && isKugouActive()) {
            userPreferences.activeAccountOf(MusicPlatform.KUGOU).first()
        } else {
            null
        }
        if (profile == null && kugouAccount == null) {
            // 未登录时没有可列出的歌单，也要落到本次歌曲，避免弹窗停在 loading
            _state.update {
                it.copy(
                    songId = songId,
                    isLoading = false,
                    collectItems = emptyList(),
                    currentPlatform = currentPlatform
                )
            }
            onToast(AppI18n.current.playlist.toastLoginRequired)
            return
        }

        val neteasePlaylists = if (profile != null) {
            ownPlaylists(profile.uid, songId, onToast) ?: emptyList()
        } else {
            emptyList()
        }
        val kugouPlaylists = if (kugouAccount != null) {
            ownKugouPlaylists(kugouAccount.accountId, songId)
        } else {
            emptyList()
        }
        if (neteasePlaylists.isEmpty() && kugouPlaylists.isEmpty() && profile == null) return

        val trackId = TrackId.netease(songId)
        val likedTracks = songLikeRepository.likedTrackIds.value
        val isTrackLiked = trackId in likedTracks || songId in likedSongIds

        val legacyEntries = externalStore.all.first()
        val unifiedEntries = externalStore.allUnified.first()
        val coverMeta = externalStore.allCoverMeta.first()

        val neteaseItems = if (profile != null) {
            neteasePlaylists.map { playlist ->
                val isLikedPl = playlist.isLikedPlaylist || isLikedSongsPlaylist(playlist.name, playlist.id, profile.uid)
                val contains = if (isLikedPl) {
                    isTrackLiked
                } else {
                    playlistTrackIdsCache[playlist.id]?.contains(songId) ?: false
                }
                val resolvedCover = resolveNeteaseCollectCover(
                    playlist = playlist,
                    uid = profile.uid,
                    isLiked = isLikedPl,
                    legacyEntries = legacyEntries,
                    unifiedEntries = unifiedEntries,
                    coverMeta = coverMeta
                )
                PlaylistCollectItem(
                    playlistId = playlist.id,
                    playlistName = playlist.name,
                    coverUrl = resolvedCover.coverUrl,
                    isInitiallyContains = contains,
                    isContains = contains,
                    trackCount = playlist.trackCount,
                    entityId = PlaylistId.netease(playlist.id),
                    platform = MusicPlatform.NETEASE,
                    isLikedPlaylist = isLikedPl,
                    overlayLikedHeart = resolvedCover.overlayLikedHeart
                )
            }
        } else {
            emptyList()
        }

        val kugouItems = kugouPlaylists.map { playlist ->
            val key = kugouAccount?.let { kugouTrackCacheKey(it.accountId, playlist.id) }
            val contains = if (playlist.isLikedPlaylist) {
                isTrackLiked
            } else {
                (key != null && kugouPlaylistTrackKeysCache[key]?.contains(trackId.canonical) == true) ||
                    unifiedEntries[playlist.id].orEmpty().any { it.track.id == trackId }
            }
            val resolvedCover = resolveKugouCollectCover(playlist, unifiedEntries, coverMeta)
            PlaylistCollectItem(
                playlistId = kugouUiPlaylistId(playlist.id),
                playlistName = playlist.name,
                coverUrl = resolvedCover.coverUrl,
                isInitiallyContains = contains,
                isContains = contains,
                trackCount = playlist.trackCount,
                entityId = playlist.id,
                platform = MusicPlatform.KUGOU,
                isLikedPlaylist = playlist.isLikedPlaylist,
                overlayLikedHeart = resolvedCover.overlayLikedHeart
            )
        }

        _state.update {
            it.copy(
                songId = songId,
                isLoading = false,
                collectItems = neteaseItems + kugouItems,
                trackId = trackId,
                currentPlatform = currentPlatform
            )
        }

        val unvisitedPlaylists = if (profile != null) {
            neteasePlaylists.filter { playlist ->
                !isLikedSongsPlaylist(playlist.name, playlist.id, profile.uid) && !playlistTrackIdsCache.containsKey(playlist.id)
            }
        } else {
            emptyList()
        }
        if (unvisitedPlaylists.isEmpty()) return

        coroutineScope {
            unvisitedPlaylists.forEach { playlist ->
                launch {
                    val detailResult = playlistRepository.getPlaylistDetail(playlist.id).firstOrNull()
                    val detail = detailResult?.getOrNull()
                    if (detail != null) {
                        // 超过1000首的歌单 tracks 会被服务端截断，完整成员要以 trackIds 为准
                        val trackIds = Collections.synchronizedSet(
                            (detail.tracks.map { it.id } + detail.trackIds.map { it.id }).toMutableSet()
                        )
                        playlistTrackIdsCache[playlist.id] = trackIds
                        if (trackIds.contains(songId)) {
                            _state.update { state ->
                                if (state.songId != songId) return@update state
                                val updated = state.collectItems.map { item ->
                                    if (item.platform == MusicPlatform.NETEASE && item.playlistId == playlist.id) {
                                        item.copy(isInitiallyContains = true, isContains = true)
                                    } else {
                                        item
                                    }
                                }
                                state.copy(collectItems = updated)
                            }
                        }
                    }
                }
            }
        }
    }

    // 统一曲目收藏弹窗准备：按当前主平台加载自建歌单，喜欢状态与对勾同源
    suspend fun prepareUnified(
        track: UnifiedTrack,
        likedSongIds: Set<Long>,
        displaySongIdOverride: Long? = null,
        onToast: suspend (String) -> Unit
    ) {
        val currentPlatform = userPreferences.currentPlatform.first()
        if (currentPlatform == MusicPlatform.NETEASE && track.platform == MusicPlatform.NETEASE) {
            val id = track.id.neteaseIdOrNull()
            if (id != null) {
                prepare(id, likedSongIds, onToast)
                return
            }
        }
        val displaySongId = displaySongIdOverride ?: QueueItem.fromUnified(track).songId

        // 校验失败也必须把 songId/loading 落到本次请求，否则收藏弹窗始终处于「等待另一首歌」而一直转圈
        suspend fun abortCollect(message: String) {
            _state.update {
                it.copy(
                    songId = displaySongId,
                    isLoading = false,
                    collectItems = emptyList(),
                    trackId = track.id,
                    currentPlatform = currentPlatform
                )
            }
            onToast(message)
        }

        val profile = if (currentPlatform == MusicPlatform.NETEASE) userPreferences.userProfile.first() else null
        val kugouAccount = if (currentPlatform == MusicPlatform.KUGOU) {
            if (!(settingsPreferences?.kugouPlatformEnabled?.first() ?: true)) {
                abortCollect(AppI18n.current.playlist.toastKugouDisabled)
                return
            }
            if (isKugouActive()) userPreferences.activeAccountOf(MusicPlatform.KUGOU).first() else null
        } else {
            null
        }
        val melodyAccount = if (currentPlatform == MusicPlatform.MELODY) {
            if (!(settingsPreferences?.melodyPlatformEnabled?.first() ?: true)) {
                abortCollect(AppI18n.current.playlist.toastMelodyDisabled)
                return
            }
            val acc = userPreferences.activeAccountOf(MusicPlatform.MELODY).first()
            if (acc == null) {
                abortCollect(AppI18n.current.playlist.toastLoginMelodyFirst)
                return
            }
            acc
        } else {
            null
        }
        if (profile == null && kugouAccount == null && melodyAccount == null) {
            val s = AppI18n.current.playlist
            abortCollect(if (currentPlatform == MusicPlatform.KUGOU) s.toastLoginKugouFirst else s.toastLoginRequired)
            return
        }

        val neteasePlaylists = if (profile != null) {
            ownPlaylists(profile.uid, displaySongId, onToast) ?: emptyList()
        } else {
            emptyList()
        }
        val kugouPlaylists = if (kugouAccount != null) {
            ownKugouPlaylists(kugouAccount.accountId, displaySongId)
        } else {
            emptyList()
        }
        val melodyPlaylists: List<UnifiedUserPlaylist> = if (melodyAccount != null) {
            ownMelodyPlaylists(melodyAccount.accountId, displaySongId)
        } else {
            emptyList()
        }
        // 红心状态以服务端最新为准：打开收藏面板前刷新一次 Melody 喜欢列表
        if (currentPlatform == MusicPlatform.MELODY && melodyAccount != null) {
            runCatching { songLikeRepository.loadMelodyLikedSongIds() }
        }

        val unifiedEntries = externalStore.allUnified.first()
        val legacyEntries = externalStore.all.first()
        val coverMeta = externalStore.allCoverMeta.first()
        val legacyTrack = track.toLegacyExternalTrackOrNull()
        val likedTracks = songLikeRepository.likedTrackIds.value
        val isTrackLiked = track.id in likedTracks || displaySongId in likedSongIds

        val neteaseItems = if (profile != null) {
            neteasePlaylists.map { playlist ->
                val likedPl = playlist.isLikedPlaylist || isLikedSongsPlaylist(playlist.name, playlist.id, profile.uid)
                val contains = if (likedPl) {
                    isTrackLiked
                } else {
                    val inLegacy = legacyTrack != null &&
                        legacyEntries[playlist.id].orEmpty().any { it.track.resolveKey == legacyTrack.resolveKey }
                    val inUnified = unifiedEntries[PlaylistId.netease(playlist.id)].orEmpty().any { it.track.id == track.id }
                    inLegacy || inUnified
                }
                val resolvedCover = resolveNeteaseCollectCover(
                    playlist = playlist,
                    uid = profile.uid,
                    isLiked = likedPl,
                    legacyEntries = legacyEntries,
                    unifiedEntries = unifiedEntries,
                    coverMeta = coverMeta
                )
                PlaylistCollectItem(
                    playlistId = playlist.id,
                    playlistName = playlist.name,
                    coverUrl = resolvedCover.coverUrl,
                    isInitiallyContains = contains,
                    isContains = contains,
                    trackCount = playlist.trackCount,
                    entityId = PlaylistId.netease(playlist.id),
                    platform = MusicPlatform.NETEASE,
                    isLikedPlaylist = likedPl,
                    overlayLikedHeart = resolvedCover.overlayLikedHeart
                )
            }
        } else {
            emptyList()
        }

        val kugouAccountId = kugouAccount?.accountId
        val kugouItems = kugouPlaylists.map { playlist ->
            val key = kugouAccountId?.let { kugouTrackCacheKey(it, playlist.id) }
            val contains = if (playlist.isLikedPlaylist) {
                isTrackLiked
            } else {
                (key != null && kugouPlaylistTrackKeysCache[key]?.contains(track.id.canonical) == true) ||
                    unifiedEntries[playlist.id].orEmpty().any { it.track.id == track.id }
            }
            val resolvedCover = resolveKugouCollectCover(playlist, unifiedEntries, coverMeta)
            PlaylistCollectItem(
                playlistId = kugouUiPlaylistId(playlist.id),
                playlistName = playlist.name,
                coverUrl = resolvedCover.coverUrl,
                isInitiallyContains = contains,
                isContains = contains,
                trackCount = playlist.trackCount,
                entityId = playlist.id,
                platform = MusicPlatform.KUGOU,
                isLikedPlaylist = playlist.isLikedPlaylist,
                overlayLikedHeart = resolvedCover.overlayLikedHeart
            )
        }

        val melodyItems = melodyPlaylists.map { playlist ->
            val likedPl = playlist.isLikedPlaylist || isMelodyLikedPlaylist(playlist.id.rawId, playlist.name)
            val contains = if (likedPl) isTrackLiked else false
            PlaylistCollectItem(
                playlistId = melodyUiPlaylistId(playlist.id),
                playlistName = playlist.name,
                coverUrl = playlist.coverUrl,
                isInitiallyContains = contains,
                isContains = contains,
                trackCount = playlist.trackCount,
                entityId = playlist.id,
                platform = MusicPlatform.MELODY,
                isLikedPlaylist = likedPl
            )
        }

        _state.update {
            it.copy(
                songId = displaySongId,
                isLoading = false,
                collectItems = neteaseItems + kugouItems + melodyItems,
                trackId = track.id,
                currentPlatform = currentPlatform
            )
        }

        val router = platformPlaylistRouter
        // Melody 歌单列表先展示，再并发回查各歌单详情补齐已包含的勾选状态（含混排在 Melody 歌单里的异源曲目）
        // 喜欢歌单的勾选状态已由本地红心直接给出，无需再拉详情
        if (melodyPlaylists.isNotEmpty() && router != null) {
            coroutineScope {
                melodyPlaylists
                    .filterNot { it.isLikedPlaylist || isMelodyLikedPlaylist(it.id.rawId, it.name) }
                    .forEach { playlist ->
                        launch {
                            val detail = router.getPlaylistDetail(playlist.id).firstOrNull()?.getOrNull() ?: return@launch
                            val contains = detail.trackIds.any { it == track.id } || detail.tracks.any { it.id == track.id }
                            if (contains) {
                                _state.update { state ->
                                    if (state.trackId != track.id) return@update state
                                    state.copy(
                                        collectItems = state.collectItems.map { item ->
                                            if (item.entityId == playlist.id) {
                                                item.copy(isInitiallyContains = true, isContains = true)
                                            } else {
                                                item
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
            }
        }

        // 对未缓存的酷狗歌单后台补齐是否已包含该酷狗曲目
        val unvisitedKugou = if (track.platform == MusicPlatform.KUGOU && kugouAccountId != null) {
            kugouPlaylists.filter {
                !it.isLikedPlaylist && !kugouPlaylistTrackKeysCache.containsKey(kugouTrackCacheKey(kugouAccountId, it.id))
            }
        } else {
            emptyList()
        }
        if (unvisitedKugou.isEmpty() || router == null || kugouAccountId == null) return
        coroutineScope {
            unvisitedKugou.forEach { playlist ->
                launch {
                    val detail = router.getPlaylistDetail(playlist.id).firstOrNull()?.getOrNull() ?: return@launch
                    val trackKeys = Collections.synchronizedSet(detail.tracks.mapTo(HashSet()) { it.id.canonical })
                    kugouPlaylistTrackKeysCache[kugouTrackCacheKey(kugouAccountId, playlist.id)] = trackKeys
                    if (trackKeys.contains(track.id.canonical)) {
                        _state.update { state ->
                            if (state.trackId != track.id) return@update state
                            val updated = state.collectItems.map { item ->
                                if (item.entityId == playlist.id) {
                                    item.copy(isInitiallyContains = true, isContains = true)
                                } else {
                                    item
                                }
                            }
                            state.copy(collectItems = updated)
                        }
                    }
                }
            }
        }
    }

    private fun melodyUiPlaylistId(playlistId: PlaylistId): Long =
        -1L - playlistId.canonical.hashCode().toLong().absoluteValue

    // 1/4/5 号（All / Most Played / Weekly）是服务端自动生成的虚拟歌单，没有映射行、后端拒绝增删
    private fun isSystemMelodyPlaylist(playlist: UnifiedUserPlaylist): Boolean {
        val rawId = playlist.id.rawId.toLongOrNull()
        if (rawId != null && rawId in setOf(1L, 4L, 5L)) return true
        return playlist.name.trim() in setOf("All", "Most Played", "Weekly")
    }

    private suspend fun ownMelodyPlaylists(accountId: AccountId, songId: Long): List<UnifiedUserPlaylist> {
        val router = platformLibraryRouter ?: return emptyList()
        return router.getUserPlaylists(accountId).firstOrNull()?.getOrNull()
            ?.filter {
                !it.isCollected &&
                    it.id.platform == MusicPlatform.MELODY &&
                    !isSystemMelodyPlaylist(it)
            }
            .orEmpty()
    }

    private fun resolveNeteaseCollectCover(
        playlist: UserPlaylist,
        uid: Long,
        isLiked: Boolean,
        legacyEntries: Map<Long, List<PlaylistExternalEntry>>,
        unifiedEntries: Map<PlaylistId, List<PlaylistUnifiedEntry>>,
        coverMeta: Map<PlaylistId, PlaylistCoverMeta>
    ): ResolvedPlaylistCover = PlaylistCoverResolver.resolveNeteaseListCover(
        remoteCoverUrl = playlist.coverImgUrl,
        remoteTrackCount = playlist.trackCount,
        trackUpdateTime = playlist.trackUpdateTime,
        updateTime = playlist.updateTime,
        isLikedPlaylist = isLiked,
        externalEntries = PlaylistCoverResolver.collectNeteaseExternalCovers(
            playlistId = playlist.id,
            uid = uid,
            isLikedPlaylist = isLiked,
            legacyEntries = legacyEntries,
            unifiedEntries = unifiedEntries
        ),
        cachedMeta = coverMeta[PlaylistId.netease(playlist.id)]
    )

    private fun resolveKugouCollectCover(
        playlist: UnifiedUserPlaylist,
        unifiedEntries: Map<PlaylistId, List<PlaylistUnifiedEntry>>,
        coverMeta: Map<PlaylistId, PlaylistCoverMeta>
    ): ResolvedPlaylistCover = PlaylistCoverResolver.resolveKugouListCover(
        remoteCoverUrl = playlist.coverUrl,
        hasCustomCover = playlist.hasCustomCover,
        remoteTrackCount = playlist.trackCount,
        remoteTopTrackAt = playlist.remoteTopTrackAt,
        unifiedEntries = unifiedEntries[playlist.id].orEmpty(),
        cachedMeta = coverMeta[playlist.id]
    )

    // 优先使用已缓存的自建歌单列表，避免重复网络请求；失败返回 null 并已 toast
    private suspend fun ownPlaylists(uid: Long, songId: Long, onToast: suspend (String) -> Unit): List<UserPlaylist>? {
        if (libraryListStore != null) {
            val accountId = AccountId.netease(uid)
            val cached = libraryListStore.observeUserPlaylists(accountId).value.data
            if (cached != null) {
                return cached.filter { !it.isCollected }.map { it.toNeteaseUserPlaylist(uid) }
            }
            _state.update { it.copy(songId = songId, isLoading = true, collectItems = emptyList()) }
            val result = libraryListStore.refreshUserPlaylists(accountId, force = false)
            val fetched = result.getOrNull()?.filter { !it.isCollected }?.map { it.toNeteaseUserPlaylist(uid) }
            if (fetched == null) {
                _state.update { it.copy(isLoading = false) }
                result.exceptionOrNull()?.let { onToast(it.toUserMessage(resourceProvider)) }
                return null
            }
            return fetched
        }
        userPlaylistsCache[uid]?.let { return it }
        _state.update { it.copy(songId = songId, isLoading = true, collectItems = emptyList()) }
        val result = userPlaylistRepository.getUserPlaylists(uid).firstOrNull()
        val fetched = result?.getOrNull()?.filter { it.userId == uid }
        if (fetched == null) {
            _state.update { it.copy(isLoading = false) }
            result?.exceptionOrNull()?.let { onToast(it.toUserMessage(resourceProvider)) }
            return null
        }
        userPlaylistsCache[uid] = fetched
        return fetched
    }

    private fun UnifiedUserPlaylist.toNeteaseUserPlaylist(uid: Long): UserPlaylist = UserPlaylist(
        id = id.neteaseIdOrNull() ?: 0L,
        name = name,
        coverImgUrl = coverUrl,
        playCount = playCount,
        trackCount = trackCount,
        userId = uid,
        updateTime = updateTimeMs,
        top = isTop,
        specialType = if (isLikedPlaylist) UserPlaylist.SPECIAL_TYPE_LIKED else 0,
        trackUpdateTime = trackUpdateTimeMs
    )

    private suspend fun ownKugouPlaylists(accountId: AccountId, songId: Long): List<UnifiedUserPlaylist> {
        if (libraryListStore != null) {
            val cached = libraryListStore.observeUserPlaylists(accountId).value.data
            if (cached != null) {
                return cached.filter { !it.isCollected }
            }
            return libraryListStore.refreshUserPlaylists(accountId, force = false)
                .getOrNull()
                ?.filter { !it.isCollected }
                .orEmpty()
        }
        val router = platformLibraryRouter ?: return emptyList()
        kugouPlaylistsCache[accountId.canonical]?.let { return it }
        val fetched = router.getUserPlaylists(accountId).firstOrNull()?.getOrNull()
            ?.filter { !it.isCollected }
            ?: emptyList()
        if (fetched.isNotEmpty()) {
            kugouPlaylistsCache[accountId.canonical] = fetched
        }
        return fetched
    }

    suspend fun prepareExternal(track: ExternalTrack, onToast: suspend (String) -> Unit) {
        prepareUnified(
            track = track.toUnified(),
            likedSongIds = songLikeRepository.likedSongIds.value,
            displaySongIdOverride = track.queueSongId,
            onToast = onToast
        )
    }

    // silent 为 true 时不提示成功（Android 弹窗逐项即时保存），失败照常提示
    suspend fun saveExternal(
        track: ExternalTrack,
        items: List<PlaylistCollectItem>,
        silent: Boolean = false,
        onToast: suspend (String) -> Unit
    ) {
        val currentPlatform = userPreferences.currentPlatform.first()
        if (currentPlatform == MusicPlatform.KUGOU ||
            items.any { it.platform == MusicPlatform.KUGOU } ||
            (track.platform == MusicPlatform.KUGOU && isKugouActive())
        ) {
            saveUnified(track.toUnified(), items, songLikeRepository.likedSongIds.value, onToast, {}, silent)
            return
        }
        val profile = userPreferences.userProfile.first()
        if (profile == null) {
            onToast(AppI18n.current.playlist.toastLoginRequired)
            return
        }
        val unified = track.toUnified()
        items.forEach { item ->
            if (item.isContains == item.isInitiallyContains) return@forEach
            val isLikedPl = item.isLikedPlaylist || isLikedSongsPlaylist(item.playlistName, item.playlistId, profile.uid)
            if (isLikedPl) {
                songLikeRepository.likeTrack(
                    trackId = unified.id,
                    like = item.isContains,
                    title = track.name,
                    kugouMeta = unified.kugouMeta,
                    legacyExternalId = track.queueSongId,
                    track = unified
                ).firstOrNull()?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
            } else {
                val key = item.playlistId
                if (item.isContains) externalStore.add(key, listOf(track))
                else externalStore.remove(key, setOf(track.queueSongId))
            }
        }
        if (!silent) onToast(AppI18n.current.playlist.toastCollectionUpdated)
    }

    suspend fun createAndAddExternal(name: String, track: ExternalTrack, onToast: suspend (String) -> Unit) {
        val currentPlatform = userPreferences.currentPlatform.first()
        if (currentPlatform == MusicPlatform.KUGOU && isKugouActive() && platformPlaylistRouter != null) {
            createAndAddUnified(
                name = name,
                track = track.toUnified(),
                targetPlatform = MusicPlatform.KUGOU,
                likedSongIds = songLikeRepository.likedSongIds.value,
                onToast = onToast
            )
            return
        }
        createPlaylistAndAddSongUseCase(name, emptyList()).firstOrNull()
            ?.onSuccess { playlist ->
                externalStore.add(playlist.id, listOf(track))
                onToast(AppI18n.current.playlist.toastCreatedAndAdded)
                userPreferences.userProfile.first()?.let { userPlaylistsCache.remove(it.uid) }
                prepareExternal(track, onToast)
            }
            ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
    }

    suspend fun saveUnified(
        track: UnifiedTrack,
        items: List<PlaylistCollectItem>,
        likedSongIds: Set<Long>,
        onToast: suspend (String) -> Unit,
        onLikedChanged: (Set<Long>) -> Unit,
        silent: Boolean = false
    ) {
        val currentPlatform = userPreferences.currentPlatform.first()
        if (currentPlatform == MusicPlatform.NETEASE &&
            track.platform == MusicPlatform.NETEASE &&
            items.all { it.platform == MusicPlatform.NETEASE }
        ) {
            val id = track.id.neteaseIdOrNull()
            if (id != null) {
                save(id, items, likedSongIds, onToast, onLikedChanged, silent)
                return
            }
        }
        val profile = userPreferences.userProfile.first()
        val kugouAccountId = userPreferences.activeAccountOf(MusicPlatform.KUGOU).first()?.accountId
        val router = platformPlaylistRouter
        val legacySongId = QueueItem.fromUnified(track).songId
        var liked = likedSongIds

        items.forEach { item ->
            if (item.isContains == item.isInitiallyContains) return@forEach
            if (item.platform == MusicPlatform.MELODY) {
                val targetPlaylistId = item.entityId ?: return@forEach
                if (item.isLikedPlaylist) {
                    // 喜欢歌单走后端红心接口，与快捷红心共用同一份状态
                    songLikeRepository.likeTrack(
                        trackId = track.id,
                        like = item.isContains,
                        title = track.name,
                        kugouMeta = track.kugouMeta,
                        legacyExternalId = legacySongId,
                        track = track
                    ).firstOrNull()
                        ?.onSuccess {
                            playlistContentStore?.markPlaylistDirty(
                                PlaylistId.of(MusicPlatform.MELODY, MELODY_LIKED_PLAYLIST_ID.toString())
                            )
                        }
                        ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
                    return@forEach
                }
                if (router != null) {
                    val res = if (item.isContains) {
                        router.addTracksToPlaylist(targetPlaylistId, listOf(track)).firstOrNull()
                    } else {
                        router.removeTracksFromPlaylist(targetPlaylistId, listOf(track)).firstOrNull()
                    }
                    res?.onSuccess {
                        playlistContentStore?.markPlaylistDirty(targetPlaylistId)
                    }?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
                } else {
                    onToast(AppI18n.current.playlist.toastMelodyDisabled)
                }
                return@forEach
            }
            if (item.platform == MusicPlatform.KUGOU) {
                val targetPlaylistId = item.entityId ?: return@forEach
                if (currentPlatform == MusicPlatform.KUGOU && item.isLikedPlaylist) {
                    songLikeRepository.likeTrack(
                        trackId = track.id,
                        like = item.isContains,
                        title = track.name,
                        kugouMeta = track.kugouMeta,
                        legacyExternalId = legacySongId,
                        track = track
                    ).firstOrNull()?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
                } else if (router != null) {
                    val res = if (item.isContains) {
                        router.addTracksToPlaylist(targetPlaylistId, listOf(track)).firstOrNull()
                    } else {
                        router.removeTracksFromPlaylist(targetPlaylistId, listOf(track)).firstOrNull()
                    }
                    res?.onSuccess {
                        playlistContentStore?.markPlaylistDirty(targetPlaylistId)
                        val cached = kugouAccountId?.let { kugouPlaylistTrackKeysCache[kugouTrackCacheKey(it, targetPlaylistId)] }
                        if (cached != null) {
                            if (item.isContains) cached.add(track.id.canonical) else cached.remove(track.id.canonical)
                        }
                    }?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
                }
                return@forEach
            }

            // 网易目标歌单
            val isLikedPl = item.isLikedPlaylist ||
                (profile != null && isLikedSongsPlaylist(item.playlistName, item.playlistId, profile.uid))
            if (currentPlatform == MusicPlatform.NETEASE && isLikedPl) {
                songLikeRepository.likeTrack(
                    trackId = track.id,
                    like = item.isContains,
                    title = track.name,
                    kugouMeta = track.kugouMeta,
                    legacyExternalId = legacySongId,
                    track = track
                ).firstOrNull()
                    ?.onSuccess {
                        if (track.platform == MusicPlatform.NETEASE) {
                            val songId = track.id.neteaseIdOrNull()
                            if (songId != null) {
                                liked = if (item.isContains) liked + songId else liked - songId
                                onLikedChanged(liked)
                            }
                        } else if (!item.isContains) {
                            externalStore.remove(PlaylistId.netease(item.playlistId), setOf(track.id))
                        }
                    }
                    ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
            } else if (track.platform == MusicPlatform.NETEASE) {
                val songId = track.id.neteaseIdOrNull() ?: return@forEach
                val op = if (item.isContains) "add" else "del"
                val res = if (playlistContentStore != null) {
                    if (item.isContains) {
                        playlistContentStore.addNeteaseTracks(item.playlistId, listOf(track.toDisplayTrack())) {
                            playlistRepository.manipulatePlaylistTracks(op, item.playlistId, listOf(songId)).first()
                        }
                    } else {
                        playlistContentStore.removeNeteaseTracks(item.playlistId, setOf(songId)) {
                            playlistRepository.manipulatePlaylistTracks(op, item.playlistId, listOf(songId)).first()
                        }
                    }
                } else {
                    playlistRepository.manipulatePlaylistTracks(op, item.playlistId, listOf(songId)).firstOrNull()
                }
                res?.onSuccess {
                    val cachedIds = playlistTrackIdsCache[item.playlistId]
                    if (cachedIds != null) {
                        if (item.isContains) cachedIds.add(songId) else cachedIds.remove(songId)
                    }
                }?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
            } else {
                // 统一条目按真实歌单 id 存，与歌单页读取一致；likedExternalKey 为负数，只用于网易外部红心
                val targetId = PlaylistId.netease(item.playlistId)
                if (router != null && !isLikedPl) {
                    val res = if (item.isContains) {
                        router.addTracksToPlaylist(targetId, listOf(track)).firstOrNull()
                    } else {
                        router.removeTracksFromPlaylist(targetId, listOf(track)).firstOrNull()
                    }
                    res?.onSuccess { playlistContentStore?.markPlaylistDirty(targetId) }
                        ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
                } else {
                    if (item.isContains) externalStore.add(targetId, listOf(track))
                    else externalStore.remove(targetId, setOf(track.id))
                    playlistContentStore?.markPlaylistDirty(targetId)
                }
            }
        }
        if (!silent) onToast(AppI18n.current.playlist.toastCollectionUpdated)
    }

    // 提交勾选变更；红心歌单走红心接口并在内存回写红心集合，其余走歌单增删并同步更新内存缓存
    suspend fun save(
        songId: Long,
        items: List<PlaylistCollectItem>,
        likedSongIds: Set<Long>,
        onToast: suspend (String) -> Unit,
        onLikedChanged: (Set<Long>) -> Unit,
        silent: Boolean = false
    ) {
        if (songId < 0L) {
            val ext = externalSongLikes.find(songId)
            if (ext != null) {
                saveExternal(ext, items, silent, onToast)
                return
            }
            val unified = externalSongLikes.findUnified(legacySongId = songId)
            if (unified != null) {
                saveUnified(unified, items, likedSongIds, onToast, onLikedChanged, silent)
                return
            }
            onToast(AppI18n.current.playlist.toastSongNotFound)
            return
        }
        val currentPlatform = userPreferences.currentPlatform.first()
        if (items.any { it.platform == MusicPlatform.KUGOU } ||
            items.any { it.platform == MusicPlatform.MELODY } ||
            currentPlatform == MusicPlatform.KUGOU ||
            currentPlatform == MusicPlatform.MELODY
        ) {
            val trackId = TrackId.netease(songId)
            val resolved = externalSongLikes.findUnified(trackId, songId) ?: UnifiedTrack(id = trackId, name = "")
            saveUnified(
                track = resolved,
                items = items,
                likedSongIds = likedSongIds,
                onToast = onToast,
                onLikedChanged = onLikedChanged,
                silent = silent
            )
            return
        }
        val profile = userPreferences.userProfile.first()
        var liked = likedSongIds

        items.forEach { item ->
            if (item.isContains == item.isInitiallyContains) return@forEach

            if (profile != null && isLikedSongsPlaylist(item.playlistName, item.playlistId, profile.uid)) {
                songLikeRepository.likeSong(songId, item.isContains).firstOrNull()
                    ?.onSuccess {
                        liked = if (item.isContains) liked + songId else liked - songId
                        onLikedChanged(liked)
                    }
                    ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
            } else {
                val op = if (item.isContains) "add" else "del"
                val res = if (!item.isContains && playlistContentStore != null) {
                    playlistContentStore.removeNeteaseTracks(item.playlistId, setOf(songId)) {
                        playlistRepository.manipulatePlaylistTracks(op, item.playlistId, listOf(songId)).first()
                    }
                } else {
                    playlistRepository.manipulatePlaylistTracks(op, item.playlistId, listOf(songId)).firstOrNull()
                        ?.onSuccess {
                            if (item.isContains) playlistContentStore?.markNeteasePlaylistDirty(item.playlistId)
                        }
                }
                res?.onSuccess {
                    val cachedIds = playlistTrackIdsCache[item.playlistId]
                    if (cachedIds != null) {
                        if (item.isContains) cachedIds.add(songId) else cachedIds.remove(songId)
                    }
                }?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
            }
        }
        if (!silent) onToast(AppI18n.current.playlist.toastCollectionUpdated)
    }

    // 新建歌单并把歌曲加入，成功后清理自建歌单列表缓存并重新拉取弹窗列表以带出新歌单
    suspend fun createAndAdd(
        name: String,
        songId: Long,
        likedSongIds: Set<Long>,
        onToast: suspend (String) -> Unit
    ) {
        if (songId < 0L) {
            val ext = externalSongLikes.find(songId)
            if (ext != null) {
                createAndAddExternal(name, ext, onToast)
                return
            }
            val unified = externalSongLikes.findUnified(legacySongId = songId)
            if (unified != null) {
                createAndAddUnified(
                    name = name,
                    track = unified,
                    targetPlatform = userPreferences.currentPlatform.first()
                        .takeIf { it == MusicPlatform.KUGOU || it == MusicPlatform.MELODY }
                        ?: MusicPlatform.NETEASE,
                    likedSongIds = likedSongIds,
                    onToast = onToast
                )
                return
            }
            onToast(AppI18n.current.playlist.toastSongNotFound)
            return
        }
        val currentPlatform = userPreferences.currentPlatform.first()
        if (currentPlatform == MusicPlatform.KUGOU && isKugouActive() && platformPlaylistRouter != null) {
            val trackId = TrackId.netease(songId)
            val resolved = externalSongLikes.findUnified(trackId, songId) ?: UnifiedTrack(id = trackId, name = "")
            createAndAddUnified(
                name = name,
                track = resolved,
                targetPlatform = MusicPlatform.KUGOU,
                likedSongIds = likedSongIds,
                onToast = onToast
            )
            return
        }
        if (currentPlatform == MusicPlatform.MELODY && platformPlaylistRouter != null) {
            val trackId = TrackId.of(MusicPlatform.MELODY, songId.toString())
            val resolved = externalSongLikes.findUnified(trackId, songId) ?: UnifiedTrack(id = trackId, name = "")
            createAndAddUnified(
                name = name,
                track = resolved,
                targetPlatform = MusicPlatform.MELODY,
                likedSongIds = likedSongIds,
                onToast = onToast
            )
            return
        }
        createPlaylistAndAddSongUseCase(name, listOf(songId)).firstOrNull()
            ?.onSuccess {
                onToast(AppI18n.current.playlist.toastCreatedAndAdded)
                val profile = userPreferences.userProfile.first()
                if (profile != null) {
                    userPlaylistsCache.remove(profile.uid)
                }
                prepare(songId, likedSongIds, onToast)
            }
            ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
    }

    // 指定目标平台新建歌单并加歌，供双端带平台选择的创建弹窗使用
    suspend fun createAndAddForPlatform(
        name: String,
        songId: Long,
        platform: MusicPlatform,
        likedSongIds: Set<Long>,
        onToast: suspend (String) -> Unit
    ) {
        if (platform == MusicPlatform.NETEASE && songId > 0L) {
            createAndAdd(name, songId, likedSongIds, onToast)
            return
        }
        val resolved = if (songId < 0L) {
            externalSongLikes.find(songId)?.toUnified()
                ?: externalSongLikes.findUnified(legacySongId = songId)
        } else {
            null
        } ?: UnifiedTrack(id = TrackId.of(platform, songId.toString()), name = "")
        createAndAddUnified(
            name = name,
            track = resolved,
            targetPlatform = platform,
            likedSongIds = likedSongIds,
            onToast = onToast
        )
    }

    suspend fun createAndAddUnified(
        name: String,
        track: UnifiedTrack,
        targetPlatform: MusicPlatform = track.platform.takeIf { it == MusicPlatform.KUGOU || it == MusicPlatform.MELODY }
            ?: MusicPlatform.NETEASE,
        likedSongIds: Set<Long>,
        onToast: suspend (String) -> Unit
    ) {
        val router = platformPlaylistRouter
        if (targetPlatform == MusicPlatform.KUGOU && isKugouActive() && router != null) {
            router.createPlaylist(MusicPlatform.KUGOU, name, isPrivate = false).firstOrNull()
                ?.onSuccess { created ->
                    val addRes = router.addTracksToPlaylist(created.id, listOf(track)).firstOrNull()
                    val addedOk = addRes?.isSuccess == true
                    val kugouAcc = userPreferences.activeAccountOf(MusicPlatform.KUGOU).first()
                    if (kugouAcc != null) {
                        kugouPlaylistsCache.remove(kugouAcc.accountId.canonical)
                        libraryListStore?.onPlaylistCreated(
                            kugouAcc.accountId,
                            UnifiedUserPlaylist(
                                id = created.id,
                                name = created.name,
                                coverUrl = if (addedOk) created.coverUrl.ifBlank { track.coverUrl } else created.coverUrl,
                                playCount = created.playCount,
                                trackCount = if (addedOk) maxOf(created.trackCount, 1) else created.trackCount,
                                ownerId = kugouAcc.accountId
                            )
                        )
                    }
                    playlistMutationBus?.emit(PlaylistMutationEvent.Created(0L, entityId = created.id))
                    val addError = addRes?.exceptionOrNull()
                    if (addError != null) {
                        onToast(addError.toUserMessage(resourceProvider))
                    } else {
                        onToast(AppI18n.current.playlist.toastCreatedAndAdded)
                    }
                    prepareUnified(track, likedSongIds, onToast = onToast)
                }
                ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
            return
        }
        if (targetPlatform == MusicPlatform.MELODY && router != null) {
            router.createPlaylist(MusicPlatform.MELODY, name, isPrivate = false).firstOrNull()
                ?.onSuccess { created ->
                    // Melody 后端 addTracks 只接受 MELODY 平台曲目；网易云同源正数 id 需转为 Melody 实体
                    val melodyTrack = if (track.platform == MusicPlatform.MELODY) track
                    else if (track.platform == MusicPlatform.NETEASE &&
                        track.id.rawId.toLongOrNull()?.takeIf { it > 0L } != null
                    ) {
                        track.copy(id = TrackId.of(MusicPlatform.MELODY, track.id.rawId))
                    } else {
                        track
                    }
                    val addRes = router.addTracksToPlaylist(created.id, listOf(melodyTrack)).firstOrNull()
                    val addedOk = addRes?.isSuccess == true
                    val melodyAcc = userPreferences.activeAccountOf(MusicPlatform.MELODY).first()
                    if (melodyAcc != null) {
                        libraryListStore?.onPlaylistCreated(
                            melodyAcc.accountId,
                            UnifiedUserPlaylist(
                                id = created.id,
                                name = created.name,
                                coverUrl = if (addedOk) created.coverUrl.ifBlank { track.coverUrl } else created.coverUrl,
                                playCount = created.playCount,
                                trackCount = if (addedOk) maxOf(created.trackCount, 1) else created.trackCount,
                                ownerId = melodyAcc.accountId
                            )
                        )
                    }
                    playlistMutationBus?.emit(PlaylistMutationEvent.Created(0L, entityId = created.id))
                    playlistContentStore?.markPlaylistDirty(created.id)
                    val addError = addRes?.exceptionOrNull()
                    if (addError != null) {
                        onToast(addError.toUserMessage(resourceProvider))
                    } else {
                        onToast(AppI18n.current.playlist.toastCreatedAndAdded)
                    }
                    prepareUnified(track, likedSongIds, onToast = onToast)
                }
                ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
            return
        }
        if (track.platform == MusicPlatform.NETEASE) {
            val id = track.id.neteaseIdOrNull()
            if (id != null) {
                createAndAdd(name, id, likedSongIds, onToast)
                return
            }
        }
        createPlaylistAndAddSongUseCase(name, emptyList()).firstOrNull()
            ?.onSuccess { playlist ->
                val targetId = PlaylistId.netease(playlist.id)
                if (router != null) {
                    router.addTracksToPlaylist(targetId, listOf(track)).firstOrNull()
                } else {
                    externalStore.add(targetId, listOf(track))
                }
                onToast(AppI18n.current.playlist.toastCreatedAndAdded)
                userPreferences.userProfile.first()?.let { userPlaylistsCache.remove(it.uid) }
                prepareUnified(track, likedSongIds, onToast = onToast)
            }
            ?.onFailure { onToast(it.toUserMessage(resourceProvider)) }
    }
}
