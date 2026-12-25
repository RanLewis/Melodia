package com.lin0721.linmusic.core.melody

import com.lin0721.linmusic.core.platform.AccountId
import com.lin0721.linmusic.core.platform.AlbumId
import com.lin0721.linmusic.core.platform.ArtistId
import com.lin0721.linmusic.core.platform.PlaylistId
import com.lin0721.linmusic.core.platform.TrackId
import com.lin0721.linmusic.core.platform.UnifiedAlbum
import com.lin0721.linmusic.core.platform.UnifiedArtist
import com.lin0721.linmusic.core.platform.UnifiedCreator
import com.lin0721.linmusic.core.platform.UnifiedPlaylist
import com.lin0721.linmusic.core.platform.UnifiedTrack
import com.lin0721.linmusic.core.platform.repository.PlatformAlbumRepository
import com.lin0721.linmusic.core.platform.repository.PlatformArtistRepository
import com.lin0721.linmusic.core.platform.repository.PlatformLibraryRepository
import com.lin0721.linmusic.core.platform.repository.PlatformPlaylistRepository
import com.lin0721.linmusic.core.platform.repository.PlatformSearchRepository
import com.lin0721.linmusic.core.platform.repository.UnifiedCollectedAlbum
import com.lin0721.linmusic.core.platform.repository.UnifiedUserPlaylist
import com.lin0721.linmusic.core.platform.repository.UnifiedUserRecordTrack
import com.lin0721.linmusic.core.platform.repository.UnifiedUserSubcount
import com.lin0721.linmusic.core.platform.repository.UnifiedAlbumDetail
import com.lin0721.linmusic.core.platform.repository.UnifiedArtistAlbumsPage
import com.lin0721.linmusic.core.platform.repository.UnifiedArtistDetail
import com.lin0721.linmusic.core.platform.repository.UnifiedArtistSongsPage
import com.lin0721.linmusic.core.platform.repository.UnifiedHotSearch
import com.lin0721.linmusic.core.platform.repository.UnifiedSearchPageResult
import com.lin0721.linmusic.core.platform.repository.UnifiedSearchResultItem
import com.lin0721.linmusic.core.platform.repository.UnifiedSearchSuggestion
import com.lin0721.linmusic.core.platform.repository.UnifiedSearchType
import com.lin0721.linmusic.core.source.MusicPlatform
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val MELODY_TYPE_SONG = 1
private const val MELODY_TYPE_ARTIST = 10
private const val MELODY_TYPE_ALBUM = 100
private const val MELODY_TYPE_PLAYLIST = 1000

private fun unsupported(op: String): Flow<Result<Nothing>> =
    flowOf(Result.failure(UnsupportedOperationException("Lewis Melody 暂不支持$op")))

/**
 * Lewis Melody 搜索仓储：所有搜索类型走后端 /api/melody/search。
 * 后端 type：1=歌曲 10=歌手 100=专辑 1000=歌单（以 search.repo.ts 为准）。
 */
class MelodyPlatformSearchRepository(
    private val gateway: MelodyGateway
) : PlatformSearchRepository {

    private fun searchParams(keyword: String, backendType: Int, offset: Int, limit: Int): Map<String, Any?> = mapOf(
        "keyword" to keyword,
        "type" to backendType,
        "offset" to offset.coerceAtLeast(0),
        "limit" to limit.coerceIn(1, 100)
    )

    private suspend fun fetchSearch(keyword: String, backendType: Int, offset: Int, limit: Int): MelodySearchDto =
        gateway.get(
            "/api/melody/search",
            searchParams(keyword, backendType, offset, limit),
            MelodySearchDto.serializer()
        )

    override fun search(
        platform: MusicPlatform,
        keyword: String,
        type: UnifiedSearchType,
        offset: Int,
        limit: Int
    ): Flow<Result<UnifiedSearchPageResult>> = flow {
        if (type == UnifiedSearchType.RADIO || type == UnifiedSearchType.PROGRAM) {
            emit(Result.failure(UnsupportedOperationException("Lewis Melody 不支持播客/电台搜索")))
            return@flow
        }
        if (type == UnifiedSearchType.COMPLEX) {
            // 自建后端只有分类型搜索，综合页合并四类结果，对齐网易云 eapi 的综合同页展示
            runCatching {
                val artists = fetchSearch(keyword, MELODY_TYPE_ARTIST, offset, limit)
                val albums = fetchSearch(keyword, MELODY_TYPE_ALBUM, offset, limit)
                val playlists = fetchSearch(keyword, MELODY_TYPE_PLAYLIST, offset, limit)
                val songs = fetchSearch(keyword, MELODY_TYPE_SONG, offset, limit)
                val items = buildList<UnifiedSearchResultItem> {
                    artists.artists.orEmpty().forEach {
                        add(UnifiedSearchResultItem.ArtistItem(it.toUnifiedArtist(), MusicPlatform.MELODY))
                    }
                    albums.albums.orEmpty().forEach {
                        add(UnifiedSearchResultItem.AlbumItem(it.toUnifiedAlbum(), MusicPlatform.MELODY))
                    }
                    playlists.playlists.orEmpty().forEach {
                        add(UnifiedSearchResultItem.PlaylistItem(it.toUnifiedPlaylist()))
                    }
                    songs.songs.orEmpty().forEach {
                        add(UnifiedSearchResultItem.SongItem(it.toUnifiedTrack()))
                    }
                }
                val fetched = items.size
                val nextOffset = offset.coerceAtLeast(0) + limit.coerceIn(1, 100)
                UnifiedSearchPageResult(
                    platform = MusicPlatform.MELODY,
                    items = items,
                    totalCount = songs.total.toInt().takeIf { it > 0 } ?: fetched,
                    hasMore = fetched > 0 && (
                        nextOffset < songs.total || nextOffset < artists.total ||
                            nextOffset < albums.total || nextOffset < playlists.total
                        ),
                    rawFetchedCount = fetched
                )
            }.onSuccess { emit(Result.success(it)) }.onFailure { emit(Result.failure(it)) }
            return@flow
        }
        val backendType = when (type) {
            UnifiedSearchType.SONG, UnifiedSearchType.LYRIC -> MELODY_TYPE_SONG
            UnifiedSearchType.ARTIST -> MELODY_TYPE_ARTIST
            UnifiedSearchType.ALBUM -> MELODY_TYPE_ALBUM
            UnifiedSearchType.PLAYLIST -> MELODY_TYPE_PLAYLIST
            UnifiedSearchType.COMPLEX, UnifiedSearchType.RADIO, UnifiedSearchType.PROGRAM -> error("unreachable")
        }
        runCatching {
            fetchSearch(keyword, backendType, offset, limit)
        }.onSuccess { dto ->
            val items = buildList<UnifiedSearchResultItem> {
                when (backendType) {
                    MELODY_TYPE_SONG -> dto.songs.orEmpty().forEach { song ->
                        val track = song.toUnifiedTrack()
                        add(
                            if (type == UnifiedSearchType.LYRIC) {
                                // 后端未提供歌词片段，退化为可点播的歌词结果行，避免歌词页报错
                                UnifiedSearchResultItem.LyricItem(
                                    track = track,
                                    matchedLyric = "",
                                    highlightText = keyword
                                )
                            } else {
                                UnifiedSearchResultItem.SongItem(track)
                            }
                        )
                    }
                    MELODY_TYPE_ARTIST -> dto.artists.orEmpty().forEach {
                        add(UnifiedSearchResultItem.ArtistItem(it.toUnifiedArtist(), MusicPlatform.MELODY))
                    }
                    MELODY_TYPE_ALBUM -> dto.albums.orEmpty().forEach {
                        add(UnifiedSearchResultItem.AlbumItem(it.toUnifiedAlbum(), MusicPlatform.MELODY))
                    }
                    MELODY_TYPE_PLAYLIST -> dto.playlists.orEmpty().forEach {
                        add(UnifiedSearchResultItem.PlaylistItem(it.toUnifiedPlaylist()))
                    }
                }
            }
            val fetched = items.size
            emit(
                Result.success(
                    UnifiedSearchPageResult(
                        platform = MusicPlatform.MELODY,
                        items = items,
                        totalCount = dto.total.toInt().takeIf { it > 0 } ?: fetched,
                        hasMore = fetched > 0 && offset + fetched < dto.total,
                        rawFetchedCount = fetched
                    )
                )
            )
        }.onFailure { emit(Result.failure(it)) }
    }

    override fun getHotSearches(platform: MusicPlatform): Flow<Result<List<UnifiedHotSearch>>> =
        flowOf(Result.success(emptyList()))

    override fun getSuggestions(platform: MusicPlatform, keyword: String): Flow<Result<List<UnifiedSearchSuggestion>>> =
        flowOf(Result.success(emptyList()))

    override fun getDefaultSearchKeyword(platform: MusicPlatform): Flow<Result<String>> =
        flowOf(Result.success(""))

    private fun MelodyPlaylistDto.toUnifiedPlaylist(): UnifiedPlaylist = UnifiedPlaylist(
        id = PlaylistId.of(MusicPlatform.MELODY, id.toString()),
        name = name,
        coverUrl = coverImgUrl.orEmpty(),
        description = description,
        creator = creator?.takeIf { it.isNotBlank() }?.let { UnifiedCreator(nickname = it) },
        subscribed = subscribed,
        trackCount = trackCount
    )
}

/** Lewis Melody 歌单仓储：详情/我的歌单为只读；写操作后端未对客户端开放，明确拒绝。 */
class MelodyPlatformPlaylistRepository(
    private val gateway: MelodyGateway
) : PlatformPlaylistRepository {

    override fun getPlaylistDetail(playlistId: PlaylistId): Flow<Result<UnifiedPlaylist>> = flow {
        val id = playlistId.neteaseCompatibleId()
        if (id == null) {
            emit(Result.failure(IllegalArgumentException("无效 Melody 歌单 ID: ${playlistId.canonical}")))
            return@flow
        }
        runCatching {
            gateway.get(
                "/api/melody/playlist/detail",
                mapOf("playlistId" to id),
                MelodyPlaylistDetailDto.serializer()
            )
        }.onSuccess { dto ->
            val tracks = dto.tracks.map { it.toUnifiedTrack() }
            emit(
                Result.success(
                    UnifiedPlaylist(
                        id = playlistId,
                        name = dto.name,
                        coverUrl = dto.coverImgUrl.orEmpty(),
                        description = dto.description,
                        creator = dto.creator?.takeIf { it.isNotBlank() }?.let { UnifiedCreator(nickname = it) },
                        subscribed = dto.subscribed,
                        tracks = tracks,
                        trackCount = dto.trackIds.size.takeIf { it > 0 } ?: tracks.size,
                        trackIds = dto.trackIds.map { TrackId.of(MusicPlatform.MELODY, it.toString()) },
                        hasCustomCover = !dto.coverImgUrl.isNullOrBlank()
                    )
                )
            )
        }.onFailure { emit(Result.failure(it)) }
    }

    override fun loadMoreTracks(trackIds: List<TrackId>): Flow<Result<List<UnifiedTrack>>> = flow {
        if (trackIds.isEmpty()) {
            emit(Result.success(emptyList()))
            return@flow
        }
        val ids = trackIds.mapNotNull { it.rawId.toLongOrNull() }
        if (ids.isEmpty()) {
            emit(Result.success(emptyList()))
            return@flow
        }
        val body = Json {}.encodeToString(
            com.lin0721.linmusic.core.melody.MelodyBatchIds.serializer(),
            com.lin0721.linmusic.core.melody.MelodyBatchIds(ids)
        )
        runCatching {
            gateway.post("/api/melody/song/batch/detail", body, kotlinx.serialization.builtins.ListSerializer(MelodySongDto.serializer()))
        }.onSuccess { list -> emit(Result.success(list.map { it.toUnifiedTrack() })) }
            .onFailure { emit(Result.failure(it)) }
    }

    override fun loadAllTracks(detail: UnifiedPlaylist): Flow<Result<List<UnifiedTrack>>> =
        flowOf(Result.success(detail.tracks))

    override fun createPlaylist(platform: MusicPlatform, name: String, isPrivate: Boolean): Flow<Result<UnifiedPlaylist>> = flow {
        runCatching {
            val id = gateway.createPlaylist(name)
            UnifiedPlaylist(
                id = PlaylistId.of(MusicPlatform.MELODY, id.toString()),
                name = name.trim(),
                isPublic = !isPrivate
            )
        }.onSuccess { emit(Result.success(it)) }
            .onFailure { emit(Result.failure(it)) }
    }

    override fun subscribePlaylist(playlistId: PlaylistId, subscribe: Boolean): Flow<Result<Unit>> =
        unsupported("收藏歌单")

    override fun addTracksToPlaylist(playlistId: PlaylistId, tracks: List<UnifiedTrack>): Flow<Result<Unit>> =
        manipulatePlaylistTracksFlow(playlistId, tracks, op = "add")

    override fun removeTracksFromPlaylist(playlistId: PlaylistId, tracks: List<UnifiedTrack>): Flow<Result<Unit>> =
        manipulatePlaylistTracksFlow(playlistId, tracks, op = "del")

    // 后端 /api/melody/playlist/manipulate/tracks：op=add/del，pid 为歌单数字 id，trackIds 为曲库歌曲 id
    private fun manipulatePlaylistTracksFlow(
        playlistId: PlaylistId,
        tracks: List<UnifiedTrack>,
        op: String
    ): Flow<Result<Unit>> = flow {
        if (playlistId.platform != MusicPlatform.MELODY) {
            emit(Result.failure(IllegalArgumentException("不是 Melody 歌单: ${playlistId.canonical}")))
            return@flow
        }
        val pid = playlistId.neteaseCompatibleId()
        if (pid == null) {
            emit(Result.failure(IllegalArgumentException("无效 Melody 歌单 ID: ${playlistId.canonical}")))
            return@flow
        }
        val songIds = tracks
            .filter { it.platform == MusicPlatform.MELODY }
            .mapNotNull { it.id.rawId.toLongOrNull()?.takeIf { id -> id > 0L } }
            .distinct()
        if (songIds.isEmpty()) {
            emit(Result.success(Unit))
            return@flow
        }
        runCatching {
            val body = Json { encodeDefaults = true }.encodeToString(
                MelodyPlaylistTracksRequest.serializer(),
                MelodyPlaylistTracksRequest(op = op, pid = pid, trackIds = songIds, addTimes = null)
            )
            gateway.postAck("/api/melody/playlist/manipulate/tracks", body)
        }.onSuccess { emit(Result.success(Unit)) }
            .onFailure { emit(Result.failure(it)) }
    }

    override fun renamePlaylist(playlistId: PlaylistId, name: String): Flow<Result<Unit>> =
        unsupported("重命名歌单")

    override fun updateDescription(playlistId: PlaylistId, description: String): Flow<Result<Unit>> =
        unsupported("修改歌单简介")

    override fun deletePlaylist(playlistId: PlaylistId): Flow<Result<Unit>> =
        unsupported("删除歌单")

    override fun updatePlaylistCover(playlistId: PlaylistId, imageBytes: ByteArray): Flow<Result<String>> =
        unsupported("更新歌单封面")

    override fun sortPlaylistTracks(playlistId: PlaylistId, orderedTracks: List<UnifiedTrack>, listVer: Long): Flow<Result<Unit>> =
        unsupported("歌单排序")
}

/** Lewis Melody 用户曲库（只读），供音乐库入口使用。当前后端仅提供用户歌单，其余返回空集。 */
class MelodyUserPlaylistRepository(
    private val gateway: MelodyGateway
) : PlatformLibraryRepository {

    /** 首页货架用的便捷方法：返回 UnifiedPlaylist 列表。 */
    suspend fun userPlaylists(): Result<List<UnifiedPlaylist>> = runCatching {
        gateway.get(
            "/api/melody/playlist/user",
            emptyMap(),
            kotlinx.serialization.builtins.ListSerializer(MelodyPlaylistDto.serializer())
        ).map { dto ->
            UnifiedPlaylist(
                id = PlaylistId.of(MusicPlatform.MELODY, dto.id.toString()),
                name = dto.name.ifBlank { "(无标题歌单)" },
                coverUrl = dto.coverImgUrl.orEmpty(),
                creator = dto.creator?.takeIf { it.isNotBlank() }?.let { UnifiedCreator(nickname = it) },
                subscribed = dto.subscribed,
                trackCount = dto.trackCount
            )
        }
    }

    /** 我喜欢的歌曲 id 列表（首页「Picked for you」随机抽样用）。 */
    suspend fun likedSongIds(): Result<List<Long>> = runCatching {
        gateway.fetchLikedSongIds()
    }

    /** 按 id 批量取曲目详情，返回顺序与入参一致（缺失的 id 自动跳过）。 */
    suspend fun songsByIds(ids: List<Long>): Result<List<UnifiedTrack>> = runCatching {
        if (ids.isEmpty()) return@runCatching emptyList()
        val body = Json { encodeDefaults = true }.encodeToString(
            MelodyBatchIds.serializer(),
            MelodyBatchIds(ids)
        )
        val fetched = gateway.post(
            "/api/melody/song/batch/detail",
            body,
            kotlinx.serialization.builtins.ListSerializer(MelodySongDto.serializer())
        )
        val byId = fetched.associateBy { it.id }
        ids.mapNotNull { byId[it]?.toUnifiedTrack() }
    }

    override fun getUserPlaylists(accountId: AccountId, limit: Int): Flow<Result<List<UnifiedUserPlaylist>>> = flow {
        runCatching {
            gateway.get(
                "/api/melody/playlist/user",
                emptyMap(),
                kotlinx.serialization.builtins.ListSerializer(MelodyPlaylistDto.serializer())
            )
        }.onSuccess { dtoList ->
            val items = dtoList.take(limit.coerceAtLeast(1)).map { dto ->
                UnifiedUserPlaylist(
                    id = PlaylistId.of(MusicPlatform.MELODY, dto.id.toString()),
                    name = dto.name.ifBlank { "(无标题歌单)" },
                    coverUrl = dto.coverImgUrl.orEmpty(),
                    playCount = 0L,
                    trackCount = dto.trackCount,
                    ownerId = accountId,
                    creator = dto.creator?.takeIf { it.isNotBlank() }?.let { UnifiedCreator(nickname = it) },
                    isLikedPlaylist = isMelodyLikedPlaylist(dto.id.toString(), dto.name)
                )
            }
            emit(Result.success(items))
        }.onFailure { emit(Result.failure(it)) }
    }

    override fun getFavoriteArtists(platform: MusicPlatform): Flow<Result<List<UnifiedArtist>>> =
        flowOf(Result.success(emptyList()))

    override fun getCollectedAlbums(platform: MusicPlatform, limit: Int): Flow<Result<List<UnifiedCollectedAlbum>>> =
        flowOf(Result.success(emptyList()))

    override fun getUserRecord(accountId: AccountId, type: Int): Flow<Result<List<UnifiedUserRecordTrack>>> =
        flowOf(Result.success(emptyList()))

    override fun getUserSubcount(platform: MusicPlatform): Flow<Result<UnifiedUserSubcount>> = flow {
        runCatching {
            gateway.get(
                "/api/melody/playlist/user",
                emptyMap(),
                kotlinx.serialization.builtins.ListSerializer(MelodyPlaylistDto.serializer())
            )
        }.onSuccess { list ->
            emit(Result.success(UnifiedUserSubcount(createdPlaylistCount = list.size)))
        }.onFailure { emit(Result.success(UnifiedUserSubcount())) }
    }

    override fun updatePlaylistOrder(platform: MusicPlatform, playlistIds: List<PlaylistId>): Flow<Result<Unit>> =
        unsupported("歌单排序")

    override fun setPlaylistTop(playlistId: PlaylistId, top: Boolean): Flow<Result<Unit>> =
        unsupported("歌单置顶")
}

/** Lewis Melody 专辑仓储：详情/曲目只读，订阅不支持。 */
class MelodyPlatformAlbumRepository(
    private val gateway: MelodyGateway
) : PlatformAlbumRepository {

    override fun getAlbumDetail(albumId: AlbumId): Flow<Result<UnifiedAlbumDetail>> = flow {
        val id = albumId.rawId.toLongOrNull()
        if (id == null) {
            emit(Result.failure(IllegalArgumentException("无效 Melody 专辑 ID: ${albumId.canonical}")))
            return@flow
        }
        runCatching {
            gateway.get("/api/melody/album/$id", emptyMap(), MelodyAlbumDetailDto.serializer())
        }.onSuccess { dto ->
            val tracks = dto.songs.map { it.toUnifiedTrack() }
            emit(
                Result.success(
                    UnifiedAlbumDetail(
                        id = albumId,
                        name = dto.album.name,
                        coverUrl = dto.album.picUrl.orEmpty(),
                        description = dto.album.description.orEmpty(),
                        publishTimeMs = dto.album.publishTime,
                        artists = (dto.album.artists.ifEmpty { listOfNotNull(dto.album.artist.takeIf { it.id > 0L }) })
                            .map { it.toUnifiedArtist() },
                        tracks = tracks,
                        trackCount = tracks.size
                    )
                )
            )
        }.onFailure { emit(Result.failure(it)) }
    }

    override fun getAlbumSongs(albumId: AlbumId, offset: Int, limit: Int): Flow<Result<List<UnifiedTrack>>> =
        getAlbumDetail(albumId).mapDetailToList(offset, limit)

    override fun subscribeAlbum(albumId: AlbumId, subscribe: Boolean): Flow<Result<Unit>> =
        unsupported("专辑收藏")
}

/** Lewis Melody 歌手仓储：详情/热门歌曲/全部歌曲/专辑只读，关注类操作不支持。 */
class MelodyPlatformArtistRepository(
    private val gateway: MelodyGateway
) : PlatformArtistRepository {

    override fun getArtistDetail(artistId: ArtistId): Flow<Result<UnifiedArtistDetail>> = flow {
        val id = artistId.rawId.toLongOrNull()
        if (id == null) {
            emit(Result.failure(IllegalArgumentException("无效 Melody 歌手 ID: ${artistId.canonical}")))
            return@flow
        }
        runCatching {
            gateway.get("/api/melody/artist/v1/$id", emptyMap(), MelodyArtistDetailDto.serializer())
        }.onSuccess { dto ->
            val info = dto.artist
            emit(
                Result.success(
                    UnifiedArtistDetail(
                        id = artistId,
                        name = info.name,
                        coverUrl = info.picUrl.ifBlank { info.img1v1Url },
                        avatarUrl = info.img1v1Url.ifBlank { info.picUrl },
                        briefDesc = info.briefDesc,
                        albumSize = info.albumSize,
                        musicSize = info.musicSize,
                        isFollowed = info.followed,
                        alias = info.alias
                    )
                )
            )
        }.onFailure { emit(Result.failure(it)) }
    }

    override fun getArtistTopSongs(artistId: ArtistId): Flow<Result<List<UnifiedTrack>>> = flow {
        val id = artistId.rawId.toLongOrNull()
        if (id == null) {
            emit(Result.success(emptyList()))
            return@flow
        }
        runCatching {
            gateway.get("/api/melody/artist/v1/$id", emptyMap(), MelodyArtistDetailDto.serializer())
        }.onSuccess { emit(Result.success(it.hotSongs.map { s -> s.toUnifiedTrack() })) }
            .onFailure { emit(Result.failure(it)) }
    }

    override fun getArtistAllSongs(
        artistId: ArtistId,
        offset: Int,
        limit: Int,
        order: String
    ): Flow<Result<UnifiedArtistSongsPage>> = flow {
        val id = artistId.rawId.toLongOrNull()
        if (id == null) {
            emit(Result.success(UnifiedArtistSongsPage(emptyList(), false)))
            return@flow
        }
        val body = Json {}.encodeToString(
            MelodyArtistSongsRequest.serializer(),
            MelodyArtistSongsRequest(artistId = id, limit = limit.coerceIn(1, 100), offset = offset.coerceAtLeast(0))
        )
        runCatching {
            gateway.post("/api/melody/song/v1/artist", body, MelodyArtistSongsDto.serializer())
        }.onSuccess { dto ->
            emit(Result.success(UnifiedArtistSongsPage(dto.songs.map { it.toUnifiedTrack() }, dto.more)))
        }.onFailure { emit(Result.failure(it)) }
    }

    override fun getArtistAlbums(
        artistId: ArtistId,
        offset: Int,
        limit: Int,
        order: String
    ): Flow<Result<UnifiedArtistAlbumsPage>> = flow {
        val id = artistId.rawId.toLongOrNull()
        if (id == null) {
            emit(Result.success(UnifiedArtistAlbumsPage(emptyList(), false)))
            return@flow
        }
        val start = offset.coerceAtLeast(0)
        val pageSize = limit.coerceIn(1, 100)
        runCatching {
            gateway.get(
                "/api/melody/album/artist/$id",
                mapOf("limit" to pageSize, "offset" to start),
                MelodyArtistAlbumDto.serializer()
            )
        }.onSuccess { dto ->
            val albums = dto.hotAlbums.map { it.toUnifiedAlbum() }
            emit(Result.success(UnifiedArtistAlbumsPage(albums, dto.more)))
        }.onFailure { emit(Result.failure(it)) }
    }

    override fun subscribeArtist(artistId: ArtistId, subscribe: Boolean): Flow<Result<Unit>> =
        unsupported("关注歌手")

    override fun checkArtistFollowed(artistId: ArtistId): Flow<Result<Boolean>> =
        flowOf(Result.success(false))

    override fun getArtistFansCount(artistId: ArtistId): Flow<Result<Long>> =
        flowOf(Result.success(0L))

    override fun getSimilarArtists(artistId: ArtistId): Flow<Result<List<UnifiedArtist>>> =
        flowOf(Result.success(emptyList()))
}

@kotlinx.serialization.Serializable
data class MelodyPlaylistTracksRequest(
    val op: String,
    val pid: Long,
    val trackIds: List<Long>,
    val addTimes: List<Long>? = null
)

@kotlinx.serialization.Serializable
data class MelodyBatchIds(val songIds: List<Long>)

@kotlinx.serialization.Serializable
data class MelodyArtistSongsRequest(val artistId: Long, val limit: Int, val offset: Int)

private fun PlaylistId.neteaseCompatibleId(): Long? = rawId.toLongOrNull()?.takeIf { it > 0L }

private fun Flow<Result<UnifiedAlbumDetail>>.mapDetailToList(offset: Int, limit: Int): Flow<Result<List<UnifiedTrack>>> =
    map { result ->
        result.map { detail ->
            val tracks = detail.tracks
            val start = offset.coerceAtLeast(0)
            if (start >= tracks.size) emptyList<UnifiedTrack>()
            else tracks.subList(start, minOf(start + limit.coerceAtLeast(1), tracks.size))
        }
    }
