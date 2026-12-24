package com.lin0721.linmusic.core.apiintercept

import com.lin0721.linmusic.core.preferences.DraftTextState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 设置页与拦截器核心之间的薄封装：把偏好读写与运行时状态收敛成一组 StateFlow，
// 两端 ViewModel 各持有一个实例，UI 无需直接依赖 Koin。
class ApiCaptureSettings(
    private val preferences: ApiCapturePreferences,
    private val dispatcher: ApiCaptureDispatcher,
    private val scope: CoroutineScope
) {
    private fun <T> Flow<T>.asUi(initial: T): StateFlow<T> = stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = initial
    )

    val enabled = preferences.enabled.asUi(false)
    val endpointRules = preferences.endpointRules.asUi(emptyMap<String, EndpointRule>())
    val seenPaths = dispatcher.seenPaths.asUi(emptySet<String>())
    val status = dispatcher.status.asUi("未启用")

    // 文本输入走草稿缓冲：立即回显、防抖落盘，避免 DataStore 异步回流覆盖正在输入的内容
    private val scriptDraft = DraftTextState(scope, preferences.script, { preferences.setScript(it) })
    private val backendUrlDraft = DraftTextState(
        scope,
        preferences.backendUrl,
        { preferences.setBackendUrl(it) },
        ApiCapturePreferences.DEFAULT_BACKEND_URL
    )
    private val backendPasswordDraft = DraftTextState(scope, preferences.backendPassword, { preferences.setBackendPassword(it) })

    val script: StateFlow<String> = scriptDraft.value
    val backendUrl: StateFlow<String> = backendUrlDraft.value
    val backendPassword: StateFlow<String> = backendPasswordDraft.value

    fun setEnabled(value: Boolean) {
        scope.launch { preferences.setEnabled(value) }
    }

    fun setScript(value: String) {
        scriptDraft.set(value)
    }

    fun setBackendUrl(value: String) {
        backendUrlDraft.set(value)
    }

    fun setBackendPassword(value: String) {
        backendPasswordDraft.set(value)
    }

    fun setEndpointRule(path: String, rule: EndpointRule) {
        scope.launch { preferences.setEndpointRule(path, rule) }
    }

    fun removeEndpointRule(path: String) {
        scope.launch { preferences.removeEndpointRule(path) }
    }
}
