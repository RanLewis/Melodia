package com.lin0721.linmusic.core.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Melody 自建后端专用 HTTP 统计日志。
 *
 * 与 AppLogger 完全独立：不受日志级别影响、不混入诊断日志、不进 logcat。
 * 仅记录本次统计开关开启期间、目标 host 命中后端地址的 HTTP 事务，
 * 固定写入 filesDir/diagnostics/http_stats.jsonl（512KB / 4000 行上限）。
 */
object HttpStatsLogger {
    const val DIRECTORY_NAME = "diagnostics"
    const val FILE_NAME = "http_stats.jsonl"
    private const val MAX_BYTES = 512L * 1024L
    private const val MAX_LINES = 4000
    private const val RECENT_LIMIT = 200

    data class Entry(
        val ts: Long,
        val mode: String,
        val proto: String,
        val ok: Boolean,
        val stage: String,
        val err: String,
        val connMs: Long,
        val ttfbMs: Long,
        val zeroRtt: Boolean,
        val host: String
    )

    data class Summary(
        val h2Total: Int,
        val h2Fail: Int,
        val h3Total: Int,
        val h3Fail: Int,
        val zeroRttSuspect: Int,
        val topErrors: List<Pair<String, Int>>,
        val ttfbMedianMs: Long?
    )

    private val lock = Any()
    private val recent = ArrayDeque<Entry>(RECENT_LIMIT)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val channel = Channel<Entry>(capacity = 1000)

    @Volatile
    private var enabled = false
    @Volatile
    private var targetFile: File? = null
    @Volatile
    private var allowedHost: String? = null

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    init {
        scope.launch {
            for (entry in channel) {
                writeEntry(entry)
            }
        }
    }

    fun init(baseDir: File, enabled: Boolean, allowedHost: String?) {
        val dir = File(baseDir, DIRECTORY_NAME)
        runCatching { if (!dir.exists()) dir.mkdirs() }
        synchronized(lock) {
            targetFile = File(dir, FILE_NAME)
            this.enabled = enabled
            this.allowedHost = allowedHost?.lowercase(Locale.ROOT)
            recent.clear()
        }
    }

    fun setEnabled(value: Boolean) {
        synchronized(lock) { enabled = value }
    }

    fun isEnabled(): Boolean = synchronized(lock) { enabled }

    fun setAllowedHost(host: String?) {
        synchronized(lock) { allowedHost = host?.lowercase(Locale.ROOT) }
    }

    fun acceptsHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val allowed = synchronized(lock) { allowedHost } ?: return false
        return host.lowercase(Locale.ROOT) == allowed
    }

    fun record(entry: Entry) {
        if (!isEnabled() || !acceptsHost(entry.host)) return
        synchronized(lock) {
            if (recent.size >= RECENT_LIMIT) recent.removeFirst()
            recent.addLast(entry)
        }
        channel.trySend(entry)
    }

    fun sizeBytes(): Long = synchronized(lock) { targetFile?.takeIf { it.exists() }?.length() ?: 0L }

    fun filePath(): String = synchronized(lock) { targetFile?.absolutePath.orEmpty() }

    fun directory(): File? = synchronized(lock) { targetFile?.parentFile }

    fun clear(): Boolean = synchronized(lock) {
        recent.clear()
        targetFile?.takeIf { it.exists() }?.delete() ?: true
    }

    fun summary(): Summary = synchronized(lock) {
        val snapshot = recent.toList()
        var h2Total = 0
        var h2Fail = 0
        var h3Total = 0
        var h3Fail = 0
        var zeroRtt = 0
        val errors = HashMap<String, Int>()
        val ttfb = ArrayList<Long>()
        for (e in snapshot) {
            val isH3 = e.proto == "h3" || (e.proto.isBlank() && e.mode == "cronet")
            if (isH3) {
                h3Total++
                if (!e.ok) h3Fail++
            } else {
                h2Total++
                if (!e.ok) h2Fail++
            }
            if (e.zeroRtt) zeroRtt++
            if (!e.ok && e.err.isNotBlank()) errors[e.err] = (errors[e.err] ?: 0) + 1
            if (e.ok && e.ttfbMs > 0L) ttfb.add(e.ttfbMs)
        }
        ttfb.sort()
        val median = if (ttfb.isEmpty()) null else ttfb[ttfb.size / 2]
        val top = errors.entries.sortedByDescending { it.value }.take(3).map { it.key to it.value }
        Summary(h2Total, h2Fail, h3Total, h3Fail, zeroRtt, top, median)
    }

    private fun writeEntry(entry: Entry) {
        val file = synchronized(lock) { targetFile } ?: return
        if (!isEnabled()) return
        val time = dateFormat.format(Date(entry.ts))
        val line = buildString {
            append('{')
            append("\"ts\":\"").append(time).append("\",")
            append("\"mode\":\"").append(entry.mode).append("\",")
            append("\"proto\":\"").append(entry.proto).append("\",")
            append("\"ok\":").append(if (entry.ok) 1 else 0).append(',')
            append("\"stage\":\"").append(entry.stage).append("\",")
            append("\"err\":\"").append(escape(entry.err)).append("\",")
            append("\"conn_ms\":").append(entry.connMs).append(',')
            append("\"ttfb_ms\":").append(entry.ttfbMs).append(',')
            append("\"zero_rtt\":").append(if (entry.zeroRtt) 1 else 0).append(',')
            append("\"host\":\"").append(escape(entry.host)).append('"')
            append('}')
            append('\n')
        }
        synchronized(lock) {
            runCatching {
                if (!file.parentFile.exists()) file.parentFile.mkdirs()
                file.appendText(line)
                trimIfNeeded(file)
            }
        }
    }

    private fun trimIfNeeded(file: File) {
        if (file.length() <= MAX_BYTES) return
        val lines = file.readLines().takeLast(MAX_LINES * 3 / 4)
        file.writeText(lines.joinToString("\n", postfix = "\n"))
    }

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ")

    /** 单请求计时上下文，供 OkHttp EventListener 在回调间传递状态。 */
    class CallState {
        @Volatile var connectStartMs: Long = 0L
        @Volatile var connectEndMs: Long = 0L
        @Volatile var tlsStartMs: Long = 0L
        @Volatile var requestStartMs: Long = 0L
        @Volatile var responseStartMs: Long = 0L
        @Volatile var stage: String = "connect"
        @Volatile var err: String = ""
        @Volatile var proto: String = ""
    }

    private val states = ConcurrentHashMap<Any, CallState>()

    fun beginCall(key: Any, nowMs: Long = System.currentTimeMillis()): CallState {
        val state = CallState().apply { requestStartMs = nowMs }
        states[key] = state
        return state
    }

    fun stateOf(key: Any): CallState? = states[key]

    fun endCall(key: Any) {
        states.remove(key)
    }
}
