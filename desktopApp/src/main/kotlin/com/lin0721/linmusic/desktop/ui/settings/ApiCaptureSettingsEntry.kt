package com.lin0721.linmusic.desktop.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lin0721.linmusic.core.apiintercept.ApiCaptureSettings
import com.lin0721.linmusic.core.apiintercept.EndpointRule
import com.lin0721.linmusic.core.apiintercept.describeApiPath
import com.lin0721.linmusic.desktop.ui.theme.DesktopColors

// 桌面端「拦截器」设置面板：总开关 + JS 脚本 +（折叠的）每个接口捕获开关。
// 默认全部关闭；所有配置均为本地偏好，脚本保存后立即热更新。
@Composable
internal fun ApiCaptureSettingsPanel(settings: ApiCaptureSettings) {
    val enabled by settings.enabled.collectAsState()
    val script by settings.script.collectAsState()
    val backendUrl by settings.backendUrl.collectAsState()
    val backendPassword by settings.backendPassword.collectAsState()
    val rules by settings.endpointRules.collectAsState()
    val seenPaths by settings.seenPaths.collectAsState()
    val status by settings.status.collectAsState()

    // 接口列表不常调整，默认收起，避免几十个开关撑爆设置页
    var endpointsExpanded by remember { mutableStateOf(false) }

    val paths = remember(seenPaths, rules) { (seenPaths + rules.keys).sorted() }
    val enabledCount = remember(rules) { rules.values.count { it.enabled } }

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        SettingRow(
            title = "启用拦截器",
            subtitle = "开启后按下面的脚本与接口开关捕获网易云接口数据",
            trailing = { SettingSwitch(enabled, onChange = settings::setEnabled) }
        )
        Text("运行状态：$status", color = DesktopColors.TextGray, fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, top = 2.dp))

        Spacer(Modifier.height(12.dp))
        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = DesktopColors.TextPrimary,
            unfocusedTextColor = DesktopColors.TextPrimary,
            focusedBorderColor = DesktopColors.Accent,
            unfocusedBorderColor = DesktopColors.TextGray,
            focusedLabelColor = DesktopColors.Accent,
            unfocusedLabelColor = DesktopColors.TextGray,
            cursorColor = DesktopColors.Accent
        )
        OutlinedTextField(
            value = backendUrl,
            onValueChange = settings::setBackendUrl,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("后端地址") },
            singleLine = true,
            colors = fieldColors
        )
        OutlinedTextField(
            value = backendPassword,
            onValueChange = settings::setBackendPassword,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("后端密码") },
            placeholder = { Text("POST /api/auth/login 的 password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            colors = fieldColors
        )
        Text(
            "密码仅保存在本机，不写入脚本；登录 token 自动复用，避免重复签发。",
            color = DesktopColors.TextGray, fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp)
        )

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = script,
            onValueChange = settings::setScript,
            modifier = Modifier.fillMaxWidth().height(180.dp),
            label = { Text("拦截器 JS 脚本") },
            placeholder = { Text("function onCapture(event) { melodia.report('/api/melody/...', {...}); }") },
            maxLines = 12,
            colors = fieldColors
        )
        Text(
            "脚本定义 onCapture(event)；用 melodia.report(path, data) 按 path 上报到已配置的后端（带鉴权），保存后立即热更新。",
            color = DesktopColors.TextGray, fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp)
        )

        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = { endpointsExpanded = !endpointsExpanded }) {
            Text(if (endpointsExpanded) "收起接口开关" else "接口开关（已开启 $enabledCount / 发现 ${paths.size}）")
        }
        Text(
            "点开后逐个决定哪些接口上报；接口在你实际用过之后才会出现在这里。",
            color = DesktopColors.TextGray, fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp)
        )

        if (endpointsExpanded) {
            if (paths.isEmpty()) {
                Text("还没有发现接口，先用一会儿 App 再回来看看。", color = DesktopColors.TextGray, fontSize = 12.sp,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp))
            }
            paths.forEach { path ->
                val rule = rules[path] ?: EndpointRule()
                Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    SettingRow(
                        title = describeApiPath(path),
                        subtitle = path,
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
