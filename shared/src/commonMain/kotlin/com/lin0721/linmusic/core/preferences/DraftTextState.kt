package com.lin0721.linmusic.core.preferences

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 文本类设置项的输入缓冲。
//
// 直接把输入框双向绑定到 DataStore 的 Flow 上时，每次按键都会触发一次异步落盘，
// 落盘期间的旧值回流会把刚输入的字符覆盖掉，表现为输入乱序/丢字，只能别处打好再粘贴。
// 这里用内存草稿立即回显，并合并连续输入的落盘（首字符立即写，连打时防抖到停顿后写终值），
// 落盘后的旧值回流不会覆盖草稿。
// 约定：同一项设置的文本写入只经过本对象（设置页），这样草稿在实例存活期间始终可信。
class DraftTextState(
    private val scope: CoroutineScope,
    stored: Flow<String>,
    private val save: suspend (String) -> Unit,
    initial: String = "",
    private val debounceMs: Long = 250L
) {
    private val draft = MutableStateFlow<String?>(null)
    private var saveJob: Job? = null
    private var burst = false

    val value: StateFlow<String> = combine(stored, draft) { persisted, editing ->
        editing ?: persisted
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), initial)

    // 恢复默认/清空时丢弃草稿，避免草稿继续盖住存储里的默认值
    fun reset() {
        saveJob?.cancel()
        draft.value = null
        burst = false
    }

    fun set(text: String) {
        draft.value = text
        val delaySave = burst
        burst = true
        saveJob?.cancel()
        saveJob = scope.launch {
            if (delaySave) delay(debounceMs)
            try {
                save(text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 落盘失败保留草稿，下次输入会再试
                return@launch
            }
            burst = false
        }
    }
}
