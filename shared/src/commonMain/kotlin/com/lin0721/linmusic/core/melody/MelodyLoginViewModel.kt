package com.lin0721.linmusic.core.melody

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lin0721.linmusic.core.apiintercept.ApiCapturePreferences
import com.lin0721.linmusic.core.auth.AccountSwitcher
import com.lin0721.linmusic.core.auth.StoredAccount
import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.network.AppError
import com.lin0721.linmusic.core.source.MusicPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "MelodyLoginViewModel"

sealed interface MelodyConnectState {
    data object Idle : MelodyConnectState
    data object Connecting : MelodyConnectState
    data class Success(val account: StoredAccount) : MelodyConnectState
    data class Error(val message: String) : MelodyConnectState
}

/**
 * Lewis Melody 连接状态机（双端共用）。地址与密码复用拦截器设置，连接成功后
 * 通过 [AccountSwitcher] 切入 Melody 平台，等同于网易云/酷狗登录后的平台切换。
 */
class MelodyLoginViewModel(
    private val authProvider: MelodyAuthProvider,
    private val gateway: MelodyGateway,
    private val preferences: ApiCapturePreferences,
    private val userPreferences: UserPreferences,
    private val accountSwitcher: AccountSwitcher
) : ViewModel() {

    private val _state = MutableStateFlow<MelodyConnectState>(MelodyConnectState.Idle)
    val state: StateFlow<MelodyConnectState> = _state.asStateFlow()

    suspend fun configuredUrl(): String = gateway.effectiveBaseUrl()

    suspend fun hasPassword(): Boolean = preferences.currentBackendPassword().isNotBlank()

    fun connect(onSuccess: (StoredAccount) -> Unit = {}) {
        if (_state.value is MelodyConnectState.Connecting) return
        _state.value = MelodyConnectState.Connecting
        viewModelScope.launch {
            val previous = userPreferences.activeAccountOf(MusicPlatform.MELODY).first()?.accountId
            val result = authProvider.connect()
            val account = result.getOrElse { err ->
                AppLogger.w(TAG, "连接 Lewis Melody 失败", err)
                val msg = when (err) {
                    is AppError.BizError -> err.rawMsg?.takeIf { it.isNotBlank() }
                    else -> err.message
                }?.takeIf { it.isNotBlank() } ?: "连接失败，请检查后端地址与密码"
                _state.value = MelodyConnectState.Error(msg)
                return@launch
            }
            accountSwitcher.onPlatformAccountLoggedIn(account, previous)
            _state.value = MelodyConnectState.Success(account)
            onSuccess(account)
        }
    }

    fun reset() {
        _state.value = MelodyConnectState.Idle
    }
}
