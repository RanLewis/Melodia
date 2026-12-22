package com.lin0721.linmusic.core.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.core.melody.MelodyConnectState
import com.lin0721.linmusic.core.melody.MelodyLoginViewModel
import com.lin0721.linmusic.core.ui.theme.BottomSheetShape
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing
import org.koin.compose.koinInject

/**
 * Lewis Melody 连接弹窗：地址与密码复用「拦截器」设置里的配置，
 * 点「连接」即用后端密码换取会话并切入 Melody 平台，等价于酷狗登录弹窗。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MelodyConnectSheet(
    onDismiss: () -> Unit,
    onConnected: (String) -> Unit,
    viewModel: MelodyLoginViewModel = koinInject()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var configuredUrl by remember { mutableStateOf("") }
    var hasPassword by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        configuredUrl = viewModel.configuredUrl()
        hasPassword = viewModel.hasPassword()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = {
            viewModel.reset()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = BottomSheetShape,
        dragHandle = { MelodiaDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = MelodiaSpacing.lg, vertical = MelodiaSpacing.sm)
        ) {
            Text(
                text = "连接 Lewis Melody",
                color = MelodiaColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(vertical = MelodiaSpacing.sm)
            )
            Text(
                text = "后端地址：$configuredUrl",
                color = MelodiaColors.TextSecondary,
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = MelodiaSpacing.sm)
            )
            Text(
                text = if (hasPassword) "已配置后端密码（在「拦截器」设置中修改）"
                       else "尚未配置后端密码，请先在「拦截器」设置中填写",
                color = if (hasPassword) MelodiaColors.TextSecondary else MelodiaColors.Error,
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = MelodiaSpacing.md)
            )
            when (val s = state) {
                is MelodyConnectState.Error -> Text(
                    text = s.message,
                    color = MelodiaColors.Error,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(bottom = MelodiaSpacing.sm)
                )
                is MelodyConnectState.Success -> {
                    LaunchedEffect(s.account) {
                        onConnected(s.account.nickname.ifBlank { s.account.effectivePlatformUid })
                        viewModel.reset()
                    }
                }
                else -> Unit
            }
            Button(
                onClick = { viewModel.connect() },
                enabled = hasPassword && state !is MelodyConnectState.Connecting,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (state is MelodyConnectState.Connecting) "连接中…" else "连接并切换"
                )
            }
        }
    }
}
