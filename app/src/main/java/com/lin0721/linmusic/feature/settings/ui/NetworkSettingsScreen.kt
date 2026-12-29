package com.lin0721.linmusic.feature.settings.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin0721.linmusic.LocalBottomOverlayInset
import com.lin0721.linmusic.core.i18n.S
import com.lin0721.linmusic.core.i18n.strings.SettingsNetworkStorageStrings
import com.lin0721.linmusic.core.lanlink.DiscoveredLanDevice
import com.lin0721.linmusic.core.lanlink.LanLinkPlaybackMode
import com.lin0721.linmusic.core.lanlink.LanLinkSyncState
import com.lin0721.linmusic.core.network.HttpStatsLogger
import com.lin0721.linmusic.core.network.MelodyHttp3Mode
import com.lin0721.linmusic.core.ui.components.ToastManager
import com.lin0721.linmusic.core.ui.components.MelodiaButton
import com.lin0721.linmusic.core.ui.components.MelodiaOutlinedButton
import com.lin0721.linmusic.core.ui.components.MelodiaTextButton
import com.lin0721.linmusic.core.ui.components.PlaceholderTextField
import com.lin0721.linmusic.core.ui.icons.Computer
import com.lin0721.linmusic.core.ui.icons.MelodiaIcons
import com.lin0721.linmusic.core.ui.icons.Warning
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NetworkSettingsView(viewModel: SettingsViewModel) {
    val useRealIp by viewModel.useRealIp.collectAsStateWithLifecycle()
    val realIpValue by viewModel.realIpValue.collectAsStateWithLifecycle()
    val wifiOnlyPlay by viewModel.wifiOnlyPlay.collectAsStateWithLifecycle()
    val mobileAlert by viewModel.mobileAlert.collectAsStateWithLifecycle()
    val localMode by viewModel.isLocalMode.collectAsStateWithLifecycle()
    val ns = S.settingsDetail.networkStorage
    val common = S.common
    val sectionTitles = SettingsSubMenu.NETWORK.localizedSectionTitles()
    val sectionVisible = { index: Int ->
        SettingsPlatformFilter.isSectionVisible(SettingsSubMenu.NETWORK, index, localMode)
    }

    val lanLinkEnabled by viewModel.lanLinkEnabled.collectAsStateWithLifecycle()
    val lanLinkBackgroundKeepalive by viewModel.lanLinkBackgroundKeepalive.collectAsStateWithLifecycle()
    val lanLinkPlaybackMode by viewModel.lanLinkPlaybackMode.collectAsStateWithLifecycle()
    val lanLinkDiscovering by viewModel.lanLinkIsDiscovering.collectAsStateWithLifecycle()
    val discoveredDevices by viewModel.lanLinkDiscoveredDevices.collectAsStateWithLifecycle()
    val pairedDevices by viewModel.lanLinkPairedDevices.collectAsStateWithLifecycle()
    val connectedDevice by viewModel.lanLinkConnectedDevice.collectAsStateWithLifecycle()
    val syncState by viewModel.lanLinkSyncState.collectAsStateWithLifecycle()
    val syncStatusMessage by viewModel.lanLinkSyncStatusMessage.collectAsStateWithLifecycle()

    val melodyHttpStatsEnabled by viewModel.melodyHttpStatsEnabled.collectAsStateWithLifecycle()
    val melodyHttp3Mode by viewModel.melodyHttp3Mode.collectAsStateWithLifecycle()
    var statsRefreshTick by remember { mutableIntStateOf(0) }
    var confirmClearHttpStats by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val statsSize by produceState(initialValue = 0L, melodyHttpStatsEnabled, statsRefreshTick) {
        while (true) {
            value = HttpStatsLogger.sizeBytes()
            delay(3000L)
        }
    }
    val statsSummary by produceState(
        initialValue = HttpStatsLogger.summary(),
        melodyHttpStatsEnabled,
        statsRefreshTick
    ) {
        while (true) {
            value = HttpStatsLogger.summary()
            delay(3000L)
        }
    }

    var pairTarget by remember { mutableStateOf<DiscoveredLanDevice?>(null) }
    var pairingCode by remember { mutableStateOf("") }
    var pairingSubmitting by remember { mutableStateOf(false) }
    var pairingError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(MelodiaSpacing.md),
        contentPadding = PaddingValues(top = 8.dp, bottom = LocalBottomOverlayInset.current + 16.dp)
    ) {
        if (sectionVisible(0)) item {
            SettingsGroupCard(sectionTitles[0]) {
                SettingsSwitchRow(
                    title = ns.wifiOnlyTitle,
                    subtitle = ns.wifiOnlySubtitle,
                    checked = wifiOnlyPlay,
                    onCheckedChange = { viewModel.updateWifiOnlyPlay(it) }
                )
                HorizontalDivider(color = MelodiaColors.Divider)
                SettingsSwitchRow(
                    title = ns.mobileWarningTitle,
                    subtitle = ns.mobileWarningSubtitle,
                    checked = mobileAlert,
                    onCheckedChange = { viewModel.updateMobileAlert(it) }
                )
                HorizontalDivider(color = MelodiaColors.Divider)
                MelodyHttp3ModeSection(
                    current = melodyHttp3Mode,
                    onSelect = viewModel::updateMelodyHttp3Mode,
                    ns = ns
                )
                HorizontalDivider(color = MelodiaColors.Divider)
                SettingsSwitchRow(
                    title = ns.melodyHttpStatsTitle,
                    subtitle = ns.melodyHttpStatsSubtitle,
                    checked = melodyHttpStatsEnabled,
                    onCheckedChange = { viewModel.updateMelodyHttpStatsEnabled(it) }
                )
                if (melodyHttpStatsEnabled) {
                    HorizontalDivider(color = MelodiaColors.Divider)
                    val sum = statsSummary
                    val summaryText = if (sum.h2Total + sum.h3Total == 0) {
                        ns.melodyHttpStatsSummaryEmpty
                    } else {
                        ns.melodyHttpStatsSummary(
                            h2Fail = sum.h2Fail,
                            h2Total = sum.h2Total,
                            h3Ok = sum.h3Total - sum.h3Fail,
                            h3Total = sum.h3Total,
                            zeroRtt = sum.zeroRttSuspect
                        )
                    }
                    MelodyHttpStatsFileRow(
                        title = ns.melodyHttpStatsFileTitle,
                        subtitle = "${formatHttpStatsSize(statsSize)} · ${HttpStatsLogger.filePath()}",
                        summaryText = summaryText,
                        openLabel = ns.melodyHttpStatsOpenDir,
                        clearLabel = ns.melodyHttpStatsClear,
                        onOpen = {
                            val opened = openHttpStatsFolder(context)
                            ToastManager.showToast(
                                if (opened) ns.melodyHttpStatsOpenedToast else ns.melodyHttpStatsOpenFailedToast
                            )
                        },
                        onClear = { confirmClearHttpStats = true }
                    )
                }
            }
        }

        if (sectionVisible(1)) item {
            SettingsGroupCard(sectionTitles[1]) {
                SettingsSwitchRow(
                    title = ns.useRealIpTitle,
                    subtitle = ns.useRealIpSubtitle,
                    checked = useRealIp,
                    onCheckedChange = { viewModel.updateUseRealIp(it) }
                )

                if (useRealIp) {
                    HorizontalDivider(color = MelodiaColors.Divider)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = MelodiaSpacing.md)) {
                            Text(ns.realIpTitle, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(ns.realIpSubtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }

                        PlaceholderTextField(
                            value = realIpValue,
                            onValueChange = { viewModel.updateRealIpValue(it) },
                            placeholder = ns.realIpPlaceholder,
                            modifier = Modifier.width(150.dp),
                            shape = RoundedCornerShape(8.dp)
                        )
                    }
                }
            }
        }

        item {
            SettingsGroupCard(sectionTitles[2]) {
                SettingsSwitchRow(
                    title = ns.lanLinkTitle,
                    subtitle = ns.lanLinkSubtitle,
                    checked = lanLinkEnabled,
                    onCheckedChange = { viewModel.updateLanLinkEnabled(it) }
                )

                if (lanLinkEnabled) {
                    HorizontalDivider(color = MelodiaColors.Divider)
                    SettingsSwitchRow(
                        title = ns.lanKeepaliveTitle,
                        subtitle = ns.lanKeepaliveSubtitle,
                        checked = lanLinkBackgroundKeepalive,
                        onCheckedChange = viewModel::updateLanLinkBackgroundKeepalive
                    )
                    HorizontalDivider(color = MelodiaColors.Divider)
                    LanLinkPlaybackModeSection(
                        currentMode = lanLinkPlaybackMode,
                        onSelectMode = viewModel::updateLanLinkPlaybackMode,
                        ns = ns
                    )
                    HorizontalDivider(color = MelodiaColors.Divider)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isMismatch = syncState == LanLinkSyncState.ACCOUNT_MISMATCH
                        if (isMismatch) {
                            Icon(
                                imageVector = MelodiaIcons.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Column(modifier = Modifier.weight(1f).padding(end = MelodiaSpacing.sm)) {
                            Text(
                                text = connectedDevice?.deviceName ?: ns.lanStatusTitle,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 15.sp
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = syncStatusMessage,
                                color = if (isMismatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                        if (pairedDevices.isNotEmpty() && connectedDevice == null) {
                            MelodiaTextButton(onClick = viewModel::triggerLanReconnect) {
                                Text(ns.lanReconnectButton)
                            }
                        }
                    }

                    HorizontalDivider(color = MelodiaColors.Divider)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = MelodiaSpacing.sm)) {
                            Text(ns.discoverDesktopTitle, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = ns.discoverDesktopSubtitle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                        MelodiaOutlinedButton(
                            onClick = viewModel::discoverLanDesktops,
                            enabled = !lanLinkDiscovering
                        ) {
                            if (lanLinkDiscovering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(ns.searchingButton)
                            } else {
                                Text(ns.searchDevicesButton)
                            }
                        }
                    }

                    discoveredDevices.forEach { device ->
                        HorizontalDivider(color = MelodiaColors.Divider)
                        val alreadyPaired = pairedDevices.any { it.deviceId == device.deviceId }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = MelodiaIcons.Computer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f).padding(end = MelodiaSpacing.sm)) {
                                Text(device.deviceName, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                                Text(
                                    text = "${device.hostAddress}:${device.tcpPort}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp
                                )
                            }
                            MelodiaButton(
                                onClick = {
                                    pairTarget = device
                                    pairingCode = ""
                                    pairingError = null
                                }
                            ) {
                                Text(if (alreadyPaired) ns.rePairButton else ns.pairButton)
                            }
                        }
                    }
                }

                if (lanLinkEnabled || pairedDevices.isNotEmpty()) {
                    HorizontalDivider(color = MelodiaColors.Divider)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                    ) {
                        Text(
                            text = ns.pairedDevicesTitle,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (pairedDevices.isEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = ns.noPairedDevicesSubtitle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        } else {
                            pairedDevices.forEach { paired ->
                                val isConnected = connectedDevice?.deviceId == paired.deviceId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = MelodiaIcons.Computer,
                                        contentDescription = null,
                                        tint = if (isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f).padding(end = MelodiaSpacing.sm)) {
                                        Text(paired.deviceName, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                                        Text(
                                            text = if (isConnected) ns.pairedConnectedStatus(syncStatusMessage) else ns.pairedIdleStatus,
                                            color = if (isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 12.sp
                                        )
                                    }
                                    MelodiaTextButton(onClick = { viewModel.unpairLanDevice(paired.deviceId) }) {
                                        Text(ns.unpairButton, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            ApiCaptureSettingsSection(viewModel.apiCapture)
        }
    }

    pairTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!pairingSubmitting) pairTarget = null },
            title = { Text(ns.pairDialogTitle(target.deviceName)) },
            text = {
                Column {
                    Text(
                        text = ns.pairDialogPrompt,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    PlaceholderTextField(
                        value = pairingCode,
                        onValueChange = { input ->
                            pairingCode = input.filter(Char::isDigit).take(6)
                            pairingError = null
                        },
                        placeholder = ns.pairCodePlaceholder,
                        borderColor = if (pairingError != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    pairingError?.let { err ->
                        Spacer(Modifier.height(6.dp))
                        Text(err, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                MelodiaButton(
                    onClick = {
                        pairingSubmitting = true
                        pairingError = null
                        viewModel.pairLanDevice(target, pairingCode) { success, err ->
                            pairingSubmitting = false
                            if (success) {
                                pairTarget = null
                                pairingCode = ""
                            } else {
                                pairingError = err
                            }
                        }
                    },
                    enabled = pairingCode.length == 6 && !pairingSubmitting
                ) {
                    Text(if (pairingSubmitting) ns.pairingButton else ns.confirmPairButton)
                }
            },
            dismissButton = {
                MelodiaTextButton(
                    onClick = { pairTarget = null },
                    enabled = !pairingSubmitting
                ) {
                    Text(common.cancel, color = MaterialTheme.colorScheme.onSurface)
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium
        )
    }

    if (confirmClearHttpStats) {
        AlertDialog(
            onDismissRequest = { confirmClearHttpStats = false },
            title = { Text(ns.melodyHttpStatsClearTitle) },
            text = { Text(ns.melodyHttpStatsClearConfirm, fontSize = 13.sp) },
            confirmButton = {
                MelodiaButton(onClick = {
                    viewModel.clearMelodyHttpStats()
                    statsRefreshTick++
                    confirmClearHttpStats = false
                }) { Text(ns.melodyHttpStatsClear) }
            },
            dismissButton = {
                MelodiaTextButton(onClick = { confirmClearHttpStats = false }) {
                    Text(common.cancel, color = MaterialTheme.colorScheme.onSurface)
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium
        )
    }
}

@Composable
private fun MelodyHttp3ModeSection(
    current: MelodyHttp3Mode,
    onSelect: (MelodyHttp3Mode) -> Unit,
    ns: SettingsNetworkStorageStrings
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(ns.melodyHttp3ModeTitle, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
        Text(ns.melodyHttp3ModeSubtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        LanLinkPlaybackModeOptionCard(
            title = ns.melodyHttp3ModeH2,
            description = "HTTP/2",
            selected = current == MelodyHttp3Mode.H2_ONLY,
            onClick = { onSelect(MelodyHttp3Mode.H2_ONLY) }
        )
        LanLinkPlaybackModeOptionCard(
            title = ns.melodyHttp3ModeH3,
            description = "QUIC / HTTP/3",
            selected = current == MelodyHttp3Mode.H3_PREFERRED,
            onClick = { onSelect(MelodyHttp3Mode.H3_PREFERRED) }
        )
    }
}

@Composable
private fun MelodyHttpStatsFileRow(
    title: String,
    subtitle: String,
    summaryText: String,
    openLabel: String,
    clearLabel: String,
    onOpen: () -> Unit,
    onClear: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Text(summaryText, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(MelodiaSpacing.sm)) {
            MelodiaOutlinedButton(onClick = onOpen) { Text(openLabel) }
            MelodiaOutlinedButton(onClick = onClear) {
                Text(clearLabel, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private fun formatHttpStatsSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.2f MB".format(bytes / (1024.0 * 1024.0))
}

/** Android 私有目录无法由系统文件管理器直开；导出一份副本到「下载/Melodia」并交给系统查看。 */
private fun openHttpStatsFolder(context: Context): Boolean {
    val source = HttpStatsLogger.directory()?.let { File(it, HttpStatsLogger.FILE_NAME) }
        ?: return false
    if (!source.exists()) return false
    return runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val name = "melody_http_stats_$stamp.jsonl"
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Melodia")
            }
            val target = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return false
            context.contentResolver.openOutputStream(target)?.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            } ?: return false
            target
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Melodia")
            if (!dir.exists() && !dir.mkdirs()) return false
            val copy = File(dir, name)
            source.copyTo(copy, overwrite = true)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "text/plain")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, name))
        true
    }.getOrDefault(false)
}

@Composable
private fun LanLinkPlaybackModeSection(
    currentMode: LanLinkPlaybackMode,
    onSelectMode: (LanLinkPlaybackMode) -> Unit,
    ns: SettingsNetworkStorageStrings
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column {
            Text(
                text = ns.lanPlaybackModeTitle,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = ns.lanPlaybackModeSubtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        }
        LanLinkPlaybackModeOptionCard(
            title = ns.lanSingleDeviceTitle,
            description = ns.lanSingleDeviceSubtitle,
            selected = currentMode == LanLinkPlaybackMode.SINGLE_DEVICE,
            onClick = { onSelectMode(LanLinkPlaybackMode.SINGLE_DEVICE) }
        )
        LanLinkPlaybackModeOptionCard(
            title = ns.lanIndependentTitle,
            description = ns.lanIndependentSubtitle,
            selected = currentMode == LanLinkPlaybackMode.INDEPENDENT,
            onClick = { onSelectMode(LanLinkPlaybackMode.INDEPENDENT) }
        )
    }
}

@Composable
private fun LanLinkPlaybackModeOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MelodiaColors.Surface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MelodiaColors.Divider
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = selected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(
                    selectedColor = MaterialTheme.colorScheme.primary,
                    unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }
        }
    }
}
