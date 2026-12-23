package com.lin0721.linmusic.core.melody

import com.lin0721.linmusic.core.player.QueueItem
import com.lin0721.linmusic.core.source.MusicPlatform

/**
 * 播放统计与回忆卡共用的「统一曲库 songId」解析。
 *
 * 非网易云平台的 QueueItem.songId 只是负数占位（见 [QueueItem.fromUnified]），
 * 真实 id 存在 [QueueItem.effectiveTrackId].rawId / legacy external.id 里；
 * 自建曲库后端只认正整数 songId，因此上报前必须先把负数占位换算回曲库 id。
 * 无法映射到自建曲库的曲目返回 null，不参与 Melody 统计。
 */
fun QueueItem.melodyStatSongId(): Long? =
    if (effectivePlatform == MusicPlatform.MELODY) {
        effectiveTrackId.rawId.toLongOrNull()?.takeIf { it > 0L }
            ?: external?.id?.toLongOrNull()?.takeIf { it > 0L }
    } else {
        songId.takeIf { it > 0L }
    }
