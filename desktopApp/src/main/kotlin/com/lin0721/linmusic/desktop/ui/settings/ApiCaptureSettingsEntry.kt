package com.lin0721.linmusic.desktop.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lin0721.linmusic.core.apiintercept.ApiCaptureSettings
import com.lin0721.linmusic.core.apiintercept.EndpointRule
import com.lin0721.linmusic.desktop.ui.theme.DesktopColors

// 桌面端「拦截器」设置面板：总开关 + JS 脚本 + 每个接口的捕获开关。
// 默认全部关闭；所有配置均为本地偏好，脚本保存后立即热更新。
@Composable
internal fun ApiCaptureSettingsPanel(settings: ApiCaptureSettings) {
    val enabled by settings.enabled.collectAsState()
    val script by settings.script.collectAsState()
    val rules by settings.endpointRules.collectAsState()
    val seenPaths by settings.seenPaths.collectAsState()
    val status by settings.status.collectAsState()

    val paths = remember(seenPaths, rules) { (seenPaths + rules.keys).sorted() }

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        SettingRow(
            title = "启用拦截器",
            subtitle = "开启后按下面的脚本与接口开关捕获网易云接口数据",
            trailing = { SettingSwitch(enabled, onChange = settings::setEnabled) }
        )
        Text("运行状态：$status", color = DesktopColors.TextGray, fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, top = 2.dp))

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = script,
            onValueChange = settings::setScript,
            modifier = Modifier.fillMaxWidth().height(180.dp),
            label = { Text("拦截器 JS 脚本") },
            placeholder = { Text("function onCapture(event) { melodia.post('https://your.server/api', event); }") },
            maxLines = 12,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = DesktopColors.TextPrimary,
                unfocusedTextColor = DesktopColors.TextPrimary,
                focusedBorderColor = DesktopColors.Accent,
                unfocusedBorderColor = DesktopColors.TextGray,
                focusedLabelColor = DesktopColors.Accent,
                unfocusedLabelColor = DesktopColors.TextGray,
                cursorColor = DesktopColors.Accent
            )
        )
        Text(
            "脚本定义 onCapture(event)；用 melodia.post(url, data) 把数据发到你的后端。保存后立即热更新。",
            color = DesktopColors.TextGray, fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp)
        )

        if (paths.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("接口开关（${paths.size}）", color = DesktopColors.TextPrimary, fontSize = 14.sp)
            paths.forEach { path ->
                val rule = rules[path] ?: EndpointRule()
                Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    SettingRow(
                        title = path,
                        subtitle = "上报该接口的请求与响应数据",
                        trailing = {
                            SettingSwitch(rule.enabled, onChange = { settings.setEndpointRule(path, rule.copy(enabled = it)) })
                        }
                    )
                    SettingRow(
                        title = "包含响应体",
                        subtitle = "关闭则只上报请求体，节省后端带宽",
                        trailing = {
                            SettingSwitch(rule.includeResponse, onChange = { settings.setEndpointRule(path, rule.copy(includeResponse = it)) })
                        }
                    )
                    Text("最小上报间隔（毫秒）：${rule.intervalMs}", color = DesktopColors.TextGray, fontSize = 12.sp,
                        modifier = Modifier.padding(start = 16.dp, top = 2.dp))
                }
            }
        }
    }
}
