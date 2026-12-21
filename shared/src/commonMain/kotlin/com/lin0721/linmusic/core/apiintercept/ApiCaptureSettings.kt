package com.lin0721.linmusic.core.apiintercept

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
    val script = preferences.script.asUi("")
    val backendUrl = preferences.backendUrl.asUi(ApiCapturePreferences.DEFAULT_BACKEND_URL)
    val backendPassword = preferences.backendPassword.asUi("")
    val endpointRules = preferences.endpointRules.asUi(emptyMap<String, EndpointRule>())
    val seenPaths = dispatcher.seenPaths.asUi(emptySet<String>())
    val status = dispatcher.status.asUi("未启用")

    fun setEnabled(value: Boolean) {
        scope.launch { preferences.setEnabled(value) }
    }

    fun setScript(value: String) {
        scope.launch { preferences.setScript(value) }
    }

    fun setBackendUrl(value: String) {
        scope.launch { preferences.setBackendUrl(value) }
    }

    fun setBackendPassword(value: String) {
        scope.launch { preferences.setBackendPassword(value) }
    }

    fun setEndpointRule(path: String, rule: EndpointRule) {
        scope.launch { preferences.setEndpointRule(path, rule) }
    }

    fun removeEndpointRule(path: String) {
        scope.launch { preferences.removeEndpointRule(path) }
    }
}
