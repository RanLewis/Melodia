package com.lin0721.linmusic.desktop.ui.login

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin0721.linmusic.core.auth.StoredAccount
import com.lin0721.linmusic.core.melody.MelodyConnectState
import com.lin0721.linmusic.core.melody.MelodyLoginViewModel
import com.lin0721.linmusic.desktop.ui.components.DialogButton
import com.lin0721.linmusic.desktop.ui.theme.DesktopColors

/**
 * 桌面端 Lewis Melody 连接弹窗：地址与密码复用「拦截器」设置，
 * 连接成功后写入 Melody 平台账号并切入该平台。
 */
@Composable
fun MelodyConnectDialog(
    viewModel: MelodyLoginViewModel,
    onConnected: (StoredAccount) -> Unit,
    onDismiss: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var configuredUrl by remember { mutableStateOf("") }
    var hasPassword by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        configuredUrl = viewModel.configuredUrl()
        hasPassword = viewModel.hasPassword()
    }

    Dialog(
        onDismissRequest = {
            viewModel.reset()
            onDismiss()
        },
        properties = DialogProperties(dismissOnClickOutside = true)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = DesktopColors.Surface,
            modifier = Modifier.widthIn(min = 380.dp, max = 460.dp)
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(
                    text = "连接 Lewis Melody",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = DesktopColors.TextPrimary
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "后端地址：$configuredUrl",
                    fontSize = 14.sp,
                    color = DesktopColors.TextGray
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (hasPassword) "已配置后端密码（在「拦截器」设置中修改）"
                           else "尚未配置后端密码，请先在「拦截器」设置中填写",
                    fontSize = 14.sp,
                    color = if (hasPassword) DesktopColors.TextGray else DesktopColors.Error
                )
                when (val s = state) {
                    is MelodyConnectState.Error -> {
                        Spacer(Modifier.height(12.dp))
                        Text(text = s.message, fontSize = 14.sp, color = DesktopColors.Error)
                    }
                    is MelodyConnectState.Success -> {
                        LaunchedEffect(s.account) {
                            onConnected(s.account)
                            viewModel.reset()
                        }
                    }
                    else -> Unit
                }
                Spacer(Modifier.height(24.dp))
                DialogButton(
                    text = if (state is MelodyConnectState.Connecting) "连接中…" else "连接并切换",
                    onClick = { viewModel.connect() },
                    primary = true,
                    enabled = hasPassword,
                    loading = state is MelodyConnectState.Connecting
                )
            }
        }
    }
}
