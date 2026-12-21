package com.lin0721.linmusic.core.apiintercept

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val KEY_ENABLED = booleanPreferencesKey("api_capture_enabled")
private val KEY_SCRIPT = stringPreferencesKey("api_capture_script")
private val KEY_ENDPOINT_RULES = stringPreferencesKey("api_capture_endpoint_rules")
private val KEY_BACKEND_URL = stringPreferencesKey("api_capture_backend_url")
private val KEY_BACKEND_PASSWORD = stringPreferencesKey("api_capture_backend_password")
private val KEY_BACKEND_TOKEN = stringPreferencesKey("api_capture_backend_token")

// 单个接口的捕获规则：是否上报、最小间隔（毫秒）、是否包含响应体
data class EndpointRule(
    val enabled: Boolean = false,
    val intervalMs: Long = 0L,
    val includeResponse: Boolean = true
) {
    companion object {
        const val DEFAULT_INTERVAL_MS = 0L
    }
}

// 用户可配置的拦截器偏好。默认全部关闭，脚本为空，任何操作都不改动原有请求链路行为。
class ApiCapturePreferences(private val dataStore: DataStore<Preferences>) {

    val enabled: Flow<Boolean> = dataStore.data.map { it[KEY_ENABLED] ?: false }

    val script: Flow<String> = dataStore.data.map { it[KEY_SCRIPT].orEmpty() }

    // 规则以 "路径=enabled,intervalMs,includeResponse;路径=..." 形式存储，避免引入额外序列化依赖
    val endpointRules: Flow<Map<String, EndpointRule>> = dataStore.data.map { prefs ->
        decodeRules(prefs[KEY_ENDPOINT_RULES].orEmpty())
    }

    // 后端上报配置：地址、密码（仅本机保存，不进脚本）、复用中的登录 token
    val backendUrl: Flow<String> = dataStore.data.map { it[KEY_BACKEND_URL] ?: DEFAULT_BACKEND_URL }
    val backendPassword: Flow<String> = dataStore.data.map { it[KEY_BACKEND_PASSWORD].orEmpty() }

    suspend fun currentBackendUrl(): String = dataStore.data.first()[KEY_BACKEND_URL] ?: DEFAULT_BACKEND_URL
    suspend fun currentBackendPassword(): String = dataStore.data.first()[KEY_BACKEND_PASSWORD].orEmpty()
    suspend fun currentBackendToken(): String = dataStore.data.first()[KEY_BACKEND_TOKEN].orEmpty()

    suspend fun setBackendUrl(url: String) {
        dataStore.edit { it[KEY_BACKEND_URL] = url.trim() }
    }

    suspend fun setBackendPassword(password: String) {
        dataStore.edit { it[KEY_BACKEND_PASSWORD] = password }
    }

    suspend fun setBackendToken(token: String) {
        dataStore.edit { prefs ->
            if (token.isEmpty()) prefs.remove(KEY_BACKEND_TOKEN) else prefs[KEY_BACKEND_TOKEN] = token
        }
    }

    suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_ENABLED] = enabled }
    }

    suspend fun setScript(script: String) {
        dataStore.edit { it[KEY_SCRIPT] = script }
    }

    suspend fun setEndpointRule(path: String, rule: EndpointRule) {
        dataStore.edit { prefs ->
            val current = decodeRules(prefs[KEY_ENDPOINT_RULES].orEmpty()).toMutableMap()
            if (rule == EndpointRule()) current.remove(path) else current[path] = rule
            prefs[KEY_ENDPOINT_RULES] = encodeRules(current)
        }
    }

    suspend fun removeEndpointRule(path: String) {
        dataStore.edit { prefs ->
            val current = decodeRules(prefs[KEY_ENDPOINT_RULES].orEmpty()).toMutableMap()
            current.remove(path)
            prefs[KEY_ENDPOINT_RULES] = encodeRules(current)
        }
    }

    private fun decodeRules(raw: String): Map<String, EndpointRule> {
        if (raw.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, EndpointRule>()
        raw.split(';').forEach { entry ->
            if (entry.isBlank()) return@forEach
            val eq = entry.indexOf('=')
            if (eq <= 0) return@forEach
            val path = entry.substring(0, eq)
            val parts = entry.substring(eq + 1).split(',')
            val enabled = parts.getOrNull(0)?.toBooleanStrictOrNull() ?: false
            val interval = parts.getOrNull(1)?.toLongOrNull()?.coerceAtLeast(0L) ?: EndpointRule.DEFAULT_INTERVAL_MS
            val includeResponse = parts.getOrNull(2)?.toBooleanStrictOrNull() ?: true
            result[path] = EndpointRule(enabled, interval, includeResponse)
        }
        return result
    }

    private fun encodeRules(rules: Map<String, EndpointRule>): String = buildString {
        rules.forEach { (path, rule) ->
            if (isNotEmpty()) append(';')
            append(path).append('=')
                .append(rule.enabled).append(',')
                .append(rule.intervalMs).append(',')
                .append(rule.includeResponse)
        }
    }

    companion object {
        const val DEFAULT_BACKEND_URL = "https://dash.ranlewis.us.ci"
    }
}
