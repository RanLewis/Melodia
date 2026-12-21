// ============================================================================
// Melodia 接口捕获 → lewis-dash 后端正式上报脚本
//
// 用法：设置 → 网络 → 拦截器 → 填入后端地址与密码、把本脚本贴进「拦截器 JS 脚本」，
//       打开总开关，并按需打开下面这些接口的开关（默认全关）。
//
// 分工：
//   · Kotlin 宿主负责：拦截明文请求/响应、按接口开关与内容 hash 过滤、异步投递；
//     登录 /api/auth/login 与 token 复用由宿主完成（Bearer 头自动带上）。
//   · 本脚本只负责：按 event.path 分流到后端不同的 batch/add 端点，做字段转换，
//     调 melodia.report(path, body) 发出去。
//
// event = { path, method, request(明文JSON串), response(解密后JSON串), ts }
// 分流映射依据 lewis-dash/src/server/modules/melody/*/*.routes.ts 的 // neteasy 段。
// ============================================================================

function parseJson(text) {
	if (!text) return null;
	try { return JSON.parse(text); } catch (e) { return null; }
}

function str(v) { return v == null ? '' : String(v); }
function num(v) { var n = Number(v); return isFinite(n) ? n : 0; }
function arr(v) { return Array.isArray(v) ? v : []; }

// 播放直链 /eapi/song/enhance/player/url/v1：data[] 基本就是后端 SongUrlSchema 的形状，
// 两个字段必须改写，否则后端 400：
//   · musicId 网易云恒为 null，后端要 /^\d+$/ 的数字串（且是入库主键）→ 用 String(id) 补；
//   · url 无版权/试听受限时是 null，后端必填 string → 整条丢掉；
// type 归一成小写不带点（后端拿它当 R2 文件后缀）。其余字段原样透传。
function songUrl(item) {
	if (!item || typeof item !== 'object') return null;
	var id = num(item.id);
	var url = str(item.url);
	if (!isFinite(id) || id <= 0 || !/^https?:\/\//.test(url)) return null;
	var type = str(item.type).toLowerCase().replace(/^\./, '') || 'mp3';
	return Object.assign({}, item, { id: id, url: url, type: type, musicId: String(id) });
}

function songUrls(body) {
	if (num(body.code) !== 200) return [];
	return arr(body.data).map(songUrl).filter(Boolean);
}

// 歌词 /eapi/song/lyric/v1：响应是对象（不是数组），lrc/tlyric/yrc/romalrc 都是
// { version, lyric } 对象，必须整块透传；网易响应里没有 songId，从明文请求体取。
function lyricBlock(v) {
	if (!v || typeof v !== 'object') return undefined;
	return { version: num(v.version), lyric: str(v.lyric) };
}

function lyrics(params, body) {
	if (!body || typeof body !== 'object') return [];
	var blocks = {
		lrc: lyricBlock(body.lrc),
		yrc: lyricBlock(body.yrc),
		tlyric: lyricBlock(body.tlyric),
		romalrc: lyricBlock(body.romalrc)
	};
	// 一句歌词都没有（纯音乐/降级）就不占后端记录
	var hasAny = false;
	['lrc', 'yrc', 'tlyric', 'romalrc'].forEach(function (k) {
		if (blocks[k] && blocks[k].lyric.trim() !== '') hasAny = true;
	});
	if (!hasAny) return [];
	var songId = num(params && params.id != null ? params.id : body.songId);
	if (!isFinite(songId) || songId <= 0) return [];
	var entry = { songId: songId };
	// 布尔三态：没返回就不要造字段，避免把后端已有的 true 洗成 false
	['sgc', 'sfy', 'qfy', 'pureMusic', 'needDesc'].forEach(function (k) {
		if (typeof body[k] === 'boolean') entry[k] = body[k];
	});
	if (isFinite(Number(body.code))) entry.code = Number(body.code);
	['lrc', 'yrc', 'tlyric', 'romalrc'].forEach(function (k) {
		if (blocks[k]) entry[k] = blocks[k];
	});
	return [entry];
}

// 专辑详情 /weapi/v1/album/{id}：后端 AlbumSchema 要求 artist 与 artists 数组都存在，
// 缺任一就跳过，避免后端 map 抛错。
function albums(body) {
	var album = body && body.album;
	if (!album || !album.artist || !Array.isArray(album.artists)) return [];
	return [album];
}

// 主入口：按 path 精确分流，只上报能真正落库的数据。
function onCapture(event) {
	var path = str(event.path);
	var req = parseJson(event.request);
	var body = parseJson(event.response);
	if (!body || typeof body !== 'object') return;
	// 网易业务码非 200 一律不报（极少数无 code 字段的响应放行）
	if (typeof body.code === 'number' && body.code !== 200) return;

	var target = null;
	var payload = null;

	if (path === '/eapi/v3/song/detail') {
		if (arr(body.songs).length) {
			target = '/api/melody/song/batch/add/detail';
			payload = { songs: body.songs };
		}
	} else if (path === '/eapi/song/lyric/v1') {
		var items = lyrics(req, body);
		if (items.length) {
			target = '/api/melody/lyric/batch/add';
			payload = { lyrics: items };
		}
	} else if (path === '/eapi/song/enhance/player/url/v1') {
		var urls = songUrls(body);
		if (urls.length) {
			target = '/api/melody/song/batch/add/song/url';
			payload = { songUrls: urls };
		}
	} else if (path === '/eapi/song/like/get') {
		if (arr(body.ids).length) {
			target = '/api/melody/song/batch/add/like';
			payload = { songIds: body.ids };
		}
	} else if (path === '/eapi/user/playlist') {
		if (arr(body.playlist).length) {
			target = '/api/melody/playlist/batch/add';
			payload = { playlists: body.playlist };
		}
	} else if (path === '/eapi/v6/playlist/detail') {
		if (body.playlist && body.playlist.id) {
			target = '/api/melody/playlist/batch/add';
			payload = { playlists: [body.playlist] };
		}
	} else if (path.indexOf('/weapi/v1/album/') === 0) {
		var list = albums(body);
		if (list.length) {
			target = '/api/melody/album/batch/add/detail';
			payload = { albums: list };
		}
	} else if (path === '/weapi/artist/top/song' || path === '/eapi/v1/artist/songs') {
		if (arr(body.songs).length) {
			target = '/api/melody/song/batch/add/detail';
			payload = { songs: body.songs };
		}
	}

	if (target && payload) {
		melodia.report(target, payload);
	}
}
