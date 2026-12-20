package com.campuseats.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.campuseats.ui.home.ProfileEntryCard
import com.campuseats.ui.settings.AppUpdateScreen
import com.campuseats.update.ApkInstallerPort
import com.campuseats.update.AppUpdateService
import com.campuseats.update.InstallOutcome
import com.campuseats.update.UpdateDownloadPhase
import com.campuseats.update.UpdateInstallCoordinator
import kotlinx.coroutines.launch

/** 启动时静默检查一次：冷却、离线静默与缓存回填都由 [AppUpdateService] 负责。 */
@Composable
fun AppUpdateLaunchEffect(service: AppUpdateService) {
    LaunchedEffect(service) {
        service.checkOnLaunch()
    }
}

/** 首页轻提示横幅：同版本可忽略，出现更高版本时重新提示，从不打断当前操作。 */
@Composable
fun HomeUpdateBanner(
    service: AppUpdateService,
    onOpenUpdate: () -> Unit,
) {
    val state by service.state.collectAsState()
    if (!state.bannerVisible) return
    val latest = state.latest ?: return
    val scope = rememberCoroutineScope()

    Card(
        onClick = onOpenUpdate,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_update_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "发现新版本 v${latest.versionName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = "点按查看更新内容与下载",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            TextButton(
                onClick = { scope.launch { service.dismissBanner() } },
                modifier = Modifier.testTag("home_update_dismiss"),
            ) {
                Text("稍后")
            }
        }
    }
}

/**
 * 进入「我的」Tab 时自动检查更新；发现新版本且未忽略时弹出更新弹窗，支持弹窗内一键下载、校验并拉起安装器。
 */
@Composable
fun ProfileUpdateAutoPrompt(
    service: AppUpdateService,
    installer: ApkInstallerPort,
    onOpenBrowserDownload: (String) -> Unit,
) {
    val state by service.state.collectAsState()
    val scope = rememberCoroutineScope()
    val coordinator = remember(installer) { UpdateInstallCoordinator(installer) }
    var permissionRequired by remember { mutableStateOf(false) }
    var installError by remember { mutableStateOf<String?>(null) }
    var pausedSinceRequest by remember { mutableStateOf(false) }
    val autoInstallHandled = rememberSaveable(state.latest?.versionCode) { mutableStateOf(false) }

    LaunchedEffect(service) {
        service.checkOnProfileTab()
    }

    fun applyOutcome(outcome: InstallOutcome) {
        permissionRequired = outcome == InstallOutcome.PERMISSION_REQUIRED
        installError = if (outcome == InstallOutcome.INSTALL_FAILED) {
            "没能调起系统安装器，可改用浏览器下载同一安装包。"
        } else {
            null
        }
    }

    fun installVerifiedApk() {
        val apk = service.verifiedApkFile() ?: return
        applyOutcome(coordinator.requestInstall(apk))
    }

    LaunchedEffect(state.download.phase) {
        if (state.download.phase == UpdateDownloadPhase.VERIFIED && !autoInstallHandled.value) {
            autoInstallHandled.value = true
            installVerifiedApk()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, coordinator) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> pausedSinceRequest = true
                Lifecycle.Event.ON_RESUME -> {
                    if (pausedSinceRequest && coordinator.hasPendingInstall()) {
                        applyOutcome(coordinator.onReturnedToApp())
                        pausedSinceRequest = coordinator.hasPendingInstall()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val latest = state.latest ?: return
    val showDialog = state.updateAvailable && (state.bannerVisible || state.download.isActive ||
        state.download.phase == UpdateDownloadPhase.VERIFIED ||
        state.download.phase == UpdateDownloadPhase.FAILED)
    if (!showDialog) return

    val download = state.download
    val sizeText = formatUpdateBytes(latest.apkSizeBytes)
    AlertDialog(
        onDismissRequest = {
            if (!download.isActive) {
                scope.launch { service.dismissBanner() }
            }
        },
        modifier = Modifier.testTag("update_prompt_dialog"),
        title = {
            Text(
                text = "发现新版本 v${latest.versionName}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "当前 v${state.currentVersionName} → v${latest.versionName}（$sizeText）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (latest.notes.isNotBlank()) {
                    Text(
                        text = latest.notes,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                when (download.phase) {
                    UpdateDownloadPhase.PREPARING -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("正在准备下载…", style = MaterialTheme.typography.bodySmall)
                    }
                    UpdateDownloadPhase.DOWNLOADING -> {
                        val fraction = download.progressFraction
                        if (fraction != null) {
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "已下载 ${(fraction * 100).toInt()}%（${formatUpdateBytes(download.downloadedBytes)} / ${formatUpdateBytes(download.totalBytes)}）",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text("已下载 ${formatUpdateBytes(download.downloadedBytes)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    UpdateDownloadPhase.VERIFYING -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("正在校验安装包完整性…", style = MaterialTheme.typography.bodySmall)
                    }
                    UpdateDownloadPhase.VERIFIED -> {
                        Text(
                            text = when {
                                permissionRequired -> "已校验通过，请允许「安装未知应用」，返回后自动继续安装。"
                                installError != null -> installError.orEmpty()
                                else -> "安装包已校验通过，正在拉起系统安装器…"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (installError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                    UpdateDownloadPhase.FAILED -> {
                        Text(
                            text = download.errorMessage ?: "下载失败，请检查网络后重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    UpdateDownloadPhase.CANCELLED -> {
                        Text("已取消下载。", style = MaterialTheme.typography.bodySmall)
                    }
                    UpdateDownloadPhase.IDLE -> Unit
                }
                if (installError != null || download.phase == UpdateDownloadPhase.FAILED) {
                    TextButton(
                        onClick = { latest.apkUrl.takeIf { it.isNotBlank() }?.let(onOpenBrowserDownload) },
                    ) {
                        Text("改用浏览器下载")
                    }
                }
            }
        },
        confirmButton = {
            when {
                download.isActive -> TextButton(
                    onClick = { service.cancelDownload() },
                    modifier = Modifier.testTag("update_dialog_confirm"),
                ) {
                    Text("取消下载")
                }
                download.phase == UpdateDownloadPhase.VERIFIED && permissionRequired -> Button(
                    onClick = { installer.openInstallPermissionSettings() },
                    modifier = Modifier.testTag("update_dialog_confirm"),
                ) {
                    Text("去授权")
                }
                download.phase == UpdateDownloadPhase.VERIFIED -> Button(
                    onClick = { installVerifiedApk() },
                    modifier = Modifier.testTag("update_dialog_confirm"),
                ) {
                    Text("立即安装")
                }
                else -> Button(
                    onClick = {
                        autoInstallHandled.value = false
                        service.startDownload()
                    },
                    modifier = Modifier.testTag("update_dialog_confirm"),
                ) {
                    Text(if (download.phase == UpdateDownloadPhase.FAILED || download.phase == UpdateDownloadPhase.CANCELLED) "重试更新" else "立即更新")
                }
            }
        },
        dismissButton = {
            if (!download.isActive) {
                TextButton(
                    onClick = { scope.launch { service.dismissBanner() } },
                    modifier = Modifier.testTag("update_dialog_dismiss"),
                ) {
                    Text("稍后")
                }
            }
        },
    )
}

private fun formatUpdateBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}

/** 「我的」Tab 的「版本与更新」入口，有新版本时显示更新徽标。 */
@Composable
fun ProfileUpdateEntry(
    service: AppUpdateService,
    onOpenUpdate: () -> Unit,
) {
    val state by service.state.collectAsState()
    val latestName = state.latest?.versionName
    val description = when {
        state.updateAvailable && latestName != null ->
            "当前 v${state.currentVersionName} · 可更新到 v$latestName"
        else -> "当前 v${state.currentVersionName}，查看更新日志或手动检查"
    }

    ProfileEntryCard(
        title = "版本与更新",
        description = description,
        tag = "profile_update",
        badge = if (state.updateAvailable) "有新版本" else null,
        badgeTag = "profile_update_badge",
        onClick = onOpenUpdate,
    )
}

/** 「版本与更新」二级页：把服务状态、下载与安装引导接起来，页面本身保持纯展示。 */
@Composable
fun AppUpdateRoute(
    service: AppUpdateService,
    installer: ApkInstallerPort,
    onBack: () -> Unit,
    onOpenBrowserDownload: (String) -> Unit,
) {
    val state by service.state.collectAsState()
    val scope = rememberCoroutineScope()
    val coordinator = remember(installer) { UpdateInstallCoordinator(installer) }
    var permissionRequired by remember { mutableStateOf(false) }
    var installError by remember { mutableStateOf<String?>(null) }
    var pausedSinceRequest by remember { mutableStateOf(false) }
    // 同一版本只自动调起一次安装器，避免重组或旋转后重复弹系统安装界面。
    val autoInstallHandled = rememberSaveable(state.latest?.versionCode) { mutableStateOf(false) }

    fun applyOutcome(outcome: InstallOutcome) {
        permissionRequired = outcome == InstallOutcome.PERMISSION_REQUIRED
        installError = if (outcome == InstallOutcome.INSTALL_FAILED) {
            "没能调起系统安装器，可改用浏览器下载同一安装包。"
        } else {
            null
        }
    }

    fun installVerifiedApk() {
        val apk = service.verifiedApkFile() ?: return
        applyOutcome(coordinator.requestInstall(apk))
    }

    LaunchedEffect(state.download.phase) {
        if (state.download.phase == UpdateDownloadPhase.VERIFIED && !autoInstallHandled.value) {
            autoInstallHandled.value = true
            installVerifiedApk()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, coordinator) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> pausedSinceRequest = true
                Lifecycle.Event.ON_RESUME -> {
                    // 只有真正离开过应用（去系统设置授权）再回来才续接，首次进入不重复跳设置页。
                    if (pausedSinceRequest && coordinator.hasPendingInstall()) {
                        applyOutcome(coordinator.onReturnedToApp())
                        pausedSinceRequest = coordinator.hasPendingInstall()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    AppUpdateScreen(
        state = state,
        onBack = onBack,
        onCheck = { scope.launch { service.checkManually() } },
        onDownload = { service.startDownload() },
        onCancelDownload = { service.cancelDownload() },
        onInstallNow = { installVerifiedApk() },
        onOpenPermissionSettings = { installer.openInstallPermissionSettings() },
        permissionRequired = permissionRequired,
        installError = installError,
        onOpenBrowserDownload = {
            state.latest?.apkUrl?.takeIf { it.isNotBlank() }?.let(onOpenBrowserDownload)
        },
    )
}
