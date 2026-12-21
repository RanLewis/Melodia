package com.lin0721.linmusic.core.apiintercept

// 把网易云接口路径翻译成人话，供设置页的接口开关列表展示。
// 只做展示，不参与任何拦截逻辑；未知路径回退到「其他接口」，保证新接口出现时不会空着。
fun describeApiPath(path: String): String {
    val p = path.lowercase()
    return when {
        "playlist/detail" in p -> "歌单详情（歌单里的歌曲列表）"
        "playlist/track" in p -> "歌单歌曲（新版分页接口）"
        "user/playlist" in p -> "当前用户的歌单列表"
        "playlist/create" in p -> "创建歌单"
        "playlist/subscribe" in p -> "收藏 / 取消收藏歌单"
        "song/detail" in p -> "歌曲详情（标题、歌手、专辑）"
        "song/lyric" in p -> "歌词（原文、翻译、罗马音）"
        "player/url" in p || "/song/url" in p -> "歌曲播放链接"
        "song/like/get" in p -> "我喜欢的歌曲 ID 列表（红心歌曲）"
        "song/like" in p -> "喜欢 / 取消喜欢歌曲"
        "cloud/disk" in p || "cloud" in p -> "我的云盘"
        "album/detail" in p -> "专辑详情"
        "artist/detail" in p -> "歌手详情"
        "artist/songs" in p || "artist/top" in p -> "歌手热门歌曲"
        "artist/sub" in p -> "关注 / 取关歌手"
        "search" in p -> "搜索（歌曲、歌手、歌单等）"
        "recommend" in p -> "每日推荐"
        "personalized" in p -> "个性化推荐（歌单、歌曲）"
        "banner" in p -> "首页轮播图 /  Banner"
        "top/artist" in p -> "歌手榜"
        "toplist" in p || "/top/list" in p -> "排行榜"
        "comment" in p -> "评论（获取、发送、点赞）"
        "user/detail" in p || "user/sub" in p -> "用户资料 / 关注"
        "login" in p -> "登录 / 刷新登录态"
        "logout" in p -> "退出登录"
        "album/sub" in p -> "收藏 / 取消收藏专辑"
        "fm" in p -> "私人 FM"
        "video" in p || "mv/" in p -> "视频 / MV"
        "simi/" in p || "similar" in p -> "相似歌曲 / 相似歌手"
        "daily" in p -> "每日签到 / 日常任务"
        "scrobble" in p || "listen" in p -> "听歌记录上报"
        else -> "其他接口"
    }
}
