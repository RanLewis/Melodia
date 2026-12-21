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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin0721.linmusic.core.apiintercept.ApiCaptureSettings
import com.lin0721.linmusic.core.apiintercept.EndpointRule
import com.lin0721.linmusic.core.apiintercept.describeApiPath
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing

// 用户自定义「接口捕获拦截器」设置：总开关 + JS 脚本 +（折叠的）每个接口捕获开关。
// 全部为本地偏好，默认关闭，不影响原 App 行为。
@Composable
fun ApiCaptureSettingsSection(settings: ApiCaptureSettings?) {
    if (settings == null) return
    val enabled by settings.enabled.collectAsStateWithLifecycle()
    val script by settings.script.collectAsStateWithLifecycle()
    val backendUrl by settings.backendUrl.collectAsStateWithLifecycle()
    val backendPassword by settings.backendPassword.collectAsStateWithLifecycle()
    val rules by settings.endpointRules.collectAsStateWithLifecycle()
    val seenPaths by settings.seenPaths.collectAsStateWithLifecycle()
    val status by settings.status.collectAsStateWithLifecycle()

    // 接口列表不常调整，默认收起，避免几十个开关撑爆设置页
    var endpointsExpanded by remember { mutableStateOf(false) }

    // 已发现接口与已配置接口的并集，稳定排序，避免列表跳动
    val paths = remember(seenPaths, rules) { (seenPaths + rules.keys).sorted() }
    val enabledCount = remember(rules) { rules.values.count { it.enabled } }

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

        Spacer(Modifier.height(MelodiaSpacing.sm))
        OutlinedTextField(
            value = backendUrl,
            onValueChange = settings::setBackendUrl,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("后端地址") },
            singleLine = true
        )
        OutlinedTextField(
            value = backendPassword,
            onValueChange = settings::setBackendPassword,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("后端密码") },
            placeholder = { Text("POST /api/auth/login 的 password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation()
        )
        Text(
            text = "密码仅保存在本机，不写入脚本；登录 token 自动复用，避免重复签发。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp, top = 4.dp)
        )

        Spacer(Modifier.height(MelodiaSpacing.sm))
        OutlinedTextField(
            value = script,
            onValueChange = settings::setScript,
            modifier = Modifier.fillMaxWidth().height(180.dp),
            label = { Text("拦截器 JS 脚本") },
            placeholder = { Text("function onCapture(event) { melodia.report('/api/melody/...', {...}); }") },
            minLines = 6,
            maxLines = 12
        )
        Text(
            text = "脚本定义 onCapture(event)；用 melodia.report(path, data) 按 path 上报到已配置的后端（带鉴权），保存后立即热更新。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp, top = 4.dp)
        )

        Spacer(Modifier.height(MelodiaSpacing.sm))
        HorizontalDivider(color = MelodiaColors.Divider)
        TextButton(onClick = { endpointsExpanded = !endpointsExpanded }) {
            Text(
                text = if (endpointsExpanded) "收起接口开关" else "接口开关（已开启 $enabledCount / 发现 ${paths.size}）",
                fontSize = 14.sp
            )
        }
        Text(
            text = "点开后逐个决定哪些接口上报；接口在你实际用过之后才会出现在这里。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp, top = 2.dp)
        )

        if (endpointsExpanded) {
            if (paths.isEmpty()) {
                Text(
                    text = "还没有发现接口，先用一会儿 App 再回来看看。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 2.dp, top = 8.dp)
                )
            }
            paths.forEach { path ->
                val rule = rules[path] ?: EndpointRule()
                HorizontalDivider(color = MelodiaColors.Divider)
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    SettingsSwitchRow(
                        title = describeApiPath(path),
                        subtitle = path,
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
