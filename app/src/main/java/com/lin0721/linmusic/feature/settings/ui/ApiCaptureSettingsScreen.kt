package com.lin0721.linmusic.feature.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin0721.linmusic.core.apiintercept.ApiCaptureSettings
import com.lin0721.linmusic.core.apiintercept.EndpointRule
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing

// 用户自定义「接口捕获拦截器」设置：总开关 + JS 脚本 + 每个接口的捕获开关。
// 全部为本地偏好，默认关闭，不影响原 App 行为。
@Composable
fun ApiCaptureSettingsSection(settings: ApiCaptureSettings?) {
    if (settings == null) return
    val enabled by settings.enabled.collectAsStateWithLifecycle()
    val script by settings.script.collectAsStateWithLifecycle()
    val rules by settings.endpointRules.collectAsStateWithLifecycle()
    val seenPaths by settings.seenPaths.collectAsStateWithLifecycle()
    val status by settings.status.collectAsStateWithLifecycle()

    // 已发现接口与已配置接口的并集，稳定排序，避免列表跳动
    val paths = remember(seenPaths, rules) { (seenPaths + rules.keys).sorted() }

    SettingsGroupCard("拦截器") {
        SettingsSwitchRow(
            title = "启用拦截器",
            subtitle = "开启后按下面的脚本与接口开关捕获网易云接口数据",
            checked = enabled,
            onCheckedChange = settings::setEnabled
        )
        Text(
            text = "运行状态：$status",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp, top = 2.dp)
        )
        SettingsSwitchRow(
            title = "捕获歌单 / 歌曲等接口",
            subtitle = "在实际使用中出现过的接口会出现在下方，逐个决定是否上报",
            checked = rules.values.any { it.enabled },
            onCheckedChange = { on ->
                paths.forEach { path ->
                    val rule = rules[path] ?: EndpointRule()
                    settings.setEndpointRule(path, rule.copy(enabled = on))
                }
            }
        )

        Spacer(Modifier.height(MelodiaSpacing.sm))
        OutlinedTextField(
            value = script,
            onValueChange = settings::setScript,
            modifier = Modifier.fillMaxWidth().height(180.dp),
            label = { Text("拦截器 JS 脚本") },
            placeholder = { Text("function onCapture(event) { melodia.post('https://your.server/api', event); }") },
            minLines = 6,
            maxLines = 12
        )
        Text(
            text = "脚本定义 onCapture(event)；用 melodia.post(url, data) 把数据发到你的后端。保存后立即热更新。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp, top = 4.dp)
        )

        if (paths.isNotEmpty()) {
            Spacer(Modifier.height(MelodiaSpacing.sm))
            Text(
                text = "接口开关（${paths.size}）",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            paths.forEach { path ->
                val rule = rules[path] ?: EndpointRule()
                HorizontalDivider(color = MelodiaColors.Divider)
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    SettingsSwitchRow(
                        title = path,
                        subtitle = "上报该接口的请求与响应数据",
                        checked = rule.enabled,
                        onCheckedChange = { settings.setEndpointRule(path, rule.copy(enabled = it)) }
                    )
                    SettingsSwitchRow(
                        title = "包含响应体",
                        subtitle = "关闭则只上报请求体，进一步节省后端带宽",
                        checked = rule.includeResponse,
                        onCheckedChange = { settings.setEndpointRule(path, rule.copy(includeResponse = it)) }
                    )
                    Text(
                        text = "最小上报间隔（毫秒）：${rule.intervalMs}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = 2.dp, top = 2.dp)
                    )
                }
            }
        }
    }
}
