package com.campuseats.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.notify.MessageConnectionState
import com.campuseats.notify.MessageHealthOverview
import com.campuseats.notify.SourceDiagnosis
import com.campuseats.notify.SourceHealthRow
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.WatchSource
import com.campuseats.ui.components.JinchiSectionCard
import com.campuseats.ui.theme.LocalSemanticColors
import com.campuseats.ui.merchant.MessageTrialDialog
import java.time.Instant
import java.time.ZoneId

/**
 * B36「消息与提醒」集中健康视图（spec 第 35、52、127、134 条）。
 *
 * 集中展示通知读取权限、后台运行、各类来源、最近收到 / 识别时间与提醒 / 保留原因；
 * 支持暂停、识别试跑与跳转到同一商家配置。分类只陈述本机可确认的事实，
 * 不读取微信关注名单，也不从消息缺失推断商家是否出发。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageHealthScreen(
    overview: MessageHealthOverview,
    watchSources: List<WatchSource>,
    merchants: List<MerchantProfile>,
    permissionGranted: Boolean,
    listenerConnected: Boolean,
    settingsUnavailable: Boolean = false,
    zoneId: ZoneId,
    onBack: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onRepairListener: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRefreshBatteryStatus: () -> Unit,
    onToggleHostingPaused: (Boolean) -> Unit,
    onToggleSourceEnabled: (String, Boolean) -> Unit,
    onOpenMerchant: (String) -> Unit,
    onOpenNotifySettings: () -> Unit,
) {
    var trialSource by remember { mutableStateOf<WatchSource?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        "消息与提醒",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConnectionCard(
                overview = overview,
                permissionGranted = permissionGranted,
                listenerConnected = listenerConnected,
                settingsUnavailable = settingsUnavailable,
                onOpenPermissionSettings = onOpenPermissionSettings,
                onRepairListener = onRepairListener,
                onRequestBatteryOptimization = onRequestBatteryOptimization,
                onOpenAppSettings = onOpenAppSettings,
                onRefreshBatteryStatus = onRefreshBatteryStatus,
                onToggleHostingPaused = onToggleHostingPaused,
            )

            GlobalSummaryCard(
                overview = overview,
                zoneId = zoneId,
                onOpenRecords = onOpenNotifySettings,
            )

            SourceListCard(
                overview = overview,
                watchSources = watchSources,
                merchants = merchants,
                zoneId = zoneId,
                onToggleSourceEnabled = onToggleSourceEnabled,
                onOpenMerchant = onOpenMerchant,
                onTrial = { trialSource = it },
            )

            FollowGuidanceCard(overview = overview)

            Text(
                "今吃不读取或修改微信的关注群成员名单；这里只依据本机保留的通知状态和识别结果排查。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "不能因为缺少通知就断定商家尚未出发或你未关注；未送达的消息，纯本地识别和 AI 都无法补回。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    trialSource?.let { source ->
        MessageTrialDialog(
            merchants = merchants,
            source = source,
            onDismiss = { trialSource = null },
        )
    }
}

@Composable
private fun ConnectionCard(
    overview: MessageHealthOverview,
    permissionGranted: Boolean,
    listenerConnected: Boolean,
    settingsUnavailable: Boolean,
    onOpenPermissionSettings: () -> Unit,
    onRepairListener: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRefreshBatteryStatus: () -> Unit,
    onToggleHostingPaused: (Boolean) -> Unit,
) {
    val semanticColors = LocalSemanticColors.current
    val issue = when (overview.connection) {
        MessageConnectionState.PERMISSION_MISSING -> "通知使用权未授予"
        MessageConnectionState.LISTENER_DISCONNECTED -> "监听服务已断连"
        MessageConnectionState.CONNECTED -> null
    }
    val dotColor = if (issue != null) semanticColors.amber else MaterialTheme.colorScheme.secondary

    JinchiSectionCard(title = "权限与后台") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(
                modifier = Modifier
                    .width(10.dp)
                    .heightIn(min = 10.dp)
                    .clip(CircleShape)
                    .background(dotColor)
                    .testTag("health_connection_dot"),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                issue ?: "通知捕获运行正常",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("health_connection_summary"),
            )
        }

        when (overview.connection) {
            MessageConnectionState.PERMISSION_MISSING -> {
                if (settingsUnavailable) {
                    Text("请在系统设置中搜索通知使用权，找到今吃", style = MaterialTheme.typography.bodySmall)
                }
                FilledTonalButton(
                    onClick = onOpenPermissionSettings,
                    modifier = Modifier.testTag("health_permission_button"),
                ) { Text("打开系统通知使用权设置") }
            }
            MessageConnectionState.LISTENER_DISCONNECTED -> {
                Text("如果一直未恢复，可在通知使用权中关闭再重新开启今吃。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = onRepairListener,
                    modifier = Modifier.testTag("health_repair_listener"),
                ) { Text("去系统修复监听") }
            }
            MessageConnectionState.CONNECTED -> Unit
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "后台保活：${if (overview.batteryOptimizationIgnored) "已完成" else "待设置"}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "避免系统清后台吞掉提醒；受限消息可能无法及时到达。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onRefreshBatteryStatus, modifier = Modifier.testTag("health_battery_refresh")) {
                Text("重新检查")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onRequestBatteryOptimization) {
                Text(if (overview.batteryOptimizationIgnored) "调整电池设置" else "去设置不限制电池")
            }
            OutlinedButton(onClick = onOpenAppSettings) { Text("应用详情") }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("暂停消息处理", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "暂停后保留原通知，不收起、不自动识别；可随时恢复。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = overview.hostingPaused,
                onCheckedChange = onToggleHostingPaused,
                modifier = Modifier.testTag("health_hosting_pause_switch"),
            )
        }
    }
}

@Composable
private fun GlobalSummaryCard(
    overview: MessageHealthOverview,
    zoneId: ZoneId,
    onOpenRecords: () -> Unit,
) {
    JinchiSectionCard(title = "最近处理") {
        Text(
            "最近收到：${overview.latestGlobalReceivedAt?.let { formatTime(it, zoneId) } ?: "暂无样本"}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("health_latest_received"),
        )
        Text(
            "最近识别：${overview.latestGlobalRecognizedAt?.let { formatTime(it, zoneId) } ?: "暂无结论"}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("health_latest_recognized"),
        )
        if (overview.failedCount > 0 || overview.processingCount > 0) {
            Text(
                buildList {
                    if (overview.processingCount > 0) add("待处理 ${overview.processingCount} 条")
                    if (overview.failedCount > 0) add("解析失败 ${overview.failedCount} 条")
                }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("health_pending_failed"),
            )
        }
        TextButton(onClick = onOpenRecords, modifier = Modifier.testTag("health_open_records")) {
            Text("查看通知健康和识别记录")
        }
    }
}

@Composable
private fun SourceListCard(
    overview: MessageHealthOverview,
    watchSources: List<WatchSource>,
    merchants: List<MerchantProfile>,
    zoneId: ZoneId,
    onToggleSourceEnabled: (String, Boolean) -> Unit,
    onOpenMerchant: (String) -> Unit,
    onTrial: (WatchSource) -> Unit,
) {
    JinchiSectionCard(title = "各来源") {
        if (overview.sources.isEmpty()) {
            Text(
                "还没有绑定发团来源；绑定后这里会按群 / 私聊列出收到与识别情况。",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("health_sources_empty"),
            )
        }
        overview.sources.forEach { row ->
            val source = watchSources.firstOrNull { it.id == row.sourceId }
            val ownerMerchant = merchants.firstOrNull { it.merchant.id == row.merchantId }?.merchant
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .testTag("health_source_${row.sourceId.hashCode()}"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.sourceName, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${ownerMerchant?.name ?: "商家已删除"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = row.enabled,
                        onCheckedChange = { onToggleSourceEnabled(row.sourceId, it) },
                        modifier = Modifier.testTag("health_source_toggle_${row.sourceId.hashCode()}"),
                    )
                    IconButton(
                        onClick = { onOpenMerchant(row.merchantId) },
                        modifier = Modifier.testTag("health_source_open_${row.sourceId.hashCode()}"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "查看商家 ${row.sourceName}")
                    }
                }

                Text(
                    row.diagnosis.label(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = diagnosisColor(row.diagnosis),
                    modifier = Modifier.testTag("health_source_diagnosis_${row.sourceId.hashCode()}"),
                )
                Text(
                    row.diagnosis.description(row),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("health_source_reason_${row.sourceId.hashCode()}"),
                )
                Text(
                    "最近收到：${row.latestReceivedAt?.let { formatTime(it, zoneId) } ?: "—"} · " +
                        "最近识别：${row.latestRecognizedAt?.let { formatTime(it, zoneId) } ?: "—"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("health_source_times_${row.sourceId.hashCode()}"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { source?.let(onTrial) },
                        enabled = source != null,
                        modifier = Modifier.testTag("health_source_trial_${row.sourceId.hashCode()}"),
                    ) { Text("试跑识别") }
                }
            }
        }
    }
}

@Composable
private fun FollowGuidanceCard(overview: MessageHealthOverview) {
    if (!overview.needsFollowGuidance) return
    JinchiSectionCard(title = "让配送消息送达今吃") {
        if (overview.hasOrdinaryMessage) {
            Text(
                "其他来源已经能收到普通消息，无需重复设置；仅对下面未收到通知的群按需要检查。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            "在对应微信群里开启 @我、@所有人、群公告通知，或把实际发送配送消息的商家 / 骑手设为「关注的群成员」。" +
                "如果你只接收 @我、@所有人 和群公告，普通配送消息可能无法送达。",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("health_follow_guidance"),
        )
        Text(
            "今吃里的商家提醒偏好不能替代微信侧设置；已能接收该群普通配送通知时，无需再重复关注设置。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun diagnosisColor(diagnosis: SourceDiagnosis) = when (diagnosis) {
    SourceDiagnosis.MATCHED -> MaterialTheme.colorScheme.secondary
    SourceDiagnosis.DISABLED -> MaterialTheme.colorScheme.onSurfaceVariant
    SourceDiagnosis.WAITING_FIRST -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> LocalSemanticColors.current.amber
}

private fun SourceDiagnosis.label(): String = when (this) {
    SourceDiagnosis.WAITING_FIRST -> "等待首次消息"
    SourceDiagnosis.NOT_RECEIVED -> "近 7 天未收到该来源通知"
    SourceDiagnosis.NO_READABLE_BODY -> "收到通知，但没有可读正文"
    SourceDiagnosis.CANNOT_MATCH_ACTIVITY -> "收到消息，但未匹配本场"
    SourceDiagnosis.MATCHED -> "已识别本场"
    SourceDiagnosis.DISABLED -> "已暂停监听"
}

private fun SourceDiagnosis.description(row: SourceHealthRow): String = when (this) {
    SourceDiagnosis.WAITING_FIRST ->
        "绑定后微信消息到达这里，才会显示最近收到与识别时间。"
    SourceDiagnosis.NOT_RECEIVED ->
        "本机保留窗口内没有该群 / 私聊的通知记录。若群里其实有开团消息，可能是微信没把通知推给今吃。"
    SourceDiagnosis.NO_READABLE_BODY ->
        "通知标题或正文为空：检查微信「新消息通知 → 通知显示消息详情」和系统锁屏通知内容设置。"
    SourceDiagnosis.CANNOT_MATCH_ACTIVITY ->
        listOfNotNull(
            "有可读正文，但未形成活动或线索。",
            row.retainReason?.let { "保留 / 忽略原因：$it" },
            row.latestOutcome?.let { "最近结果：${outcomeLabel(it)}" },
        ).joinToString(" ")
    SourceDiagnosis.MATCHED ->
        listOfNotNull(
            "最近已有可识别结论。",
            row.retainReason?.let { "原因：$it" },
        ).joinToString(" ")
    SourceDiagnosis.DISABLED ->
        "该来源已暂停；恢复后才会继续监听与识别。"
}

private fun outcomeLabel(outcome: String): String = when (outcome) {
    "AutoPromoted" -> "已生成开团活动"
    "ExistingActivity" -> "已匹配已有活动，未新增"
    "LeadCreated" -> "已捕获线索"
    "ClosedExisting" -> "已联动停接"
    "CutoffUpdated" -> "已更新截单时间"
    "DeliveryUpdated" -> "已更新配送时间"
    "Failed" -> "写入失败"
    "Ignored", "Rejected" -> "已忽略"
    else -> outcome
}

private fun formatTime(millis: Long, zone: ZoneId): String {
    val zdt = Instant.ofEpochMilli(millis).atZone(zone)
    return "%02d-%02d %02d:%02d".format(zdt.monthValue, zdt.dayOfMonth, zdt.hour, zdt.minute)
}
