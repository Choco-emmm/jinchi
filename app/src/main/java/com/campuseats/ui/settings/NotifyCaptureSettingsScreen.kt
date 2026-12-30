package com.campuseats.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.campuseats.CampusEatsApplication
import com.campuseats.notify.LegacyMuteMigrationPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.capture.SourceCheckupFinding
import com.campuseats.capture.SourceCheckupIssue
import com.campuseats.capture.SourceConfigCheckupEvaluator
import com.campuseats.notify.NotificationGroupMode
import com.campuseats.notify.NotificationHandlingSummary
import com.campuseats.notify.NotificationHealthStatus
import com.campuseats.notify.NotificationHostingPolicy
import com.campuseats.notify.NotificationReminderScope
import com.campuseats.parser.ParseMode
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.notify.DismissStatus
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.WatchSource
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.parseWatchKeywords
import com.campuseats.ui.components.JinchiCard
import com.campuseats.ui.components.JinchiSectionCard
import java.time.Instant
import java.time.ZoneId

/**
 * 绑定向导提交回调：归属商家、精准群名、来源类型、群词表、常用取餐点，以及触发方式、
 * 解析方式与按条件触发的条件配置。调用方只负责把这份草稿落到来源仓库。
 */
typealias WatchSourceAddCallback = (
    merchantId: String,
    sourceName: String,
    type: WatchSourceType,
    keywordList: StoredKeywordList,
    pickupPointIds: List<String>,
    triggerMode: TriggerMode,
    parseMode: ParseMode,
    triggerAtAll: Boolean,
    triggerSenders: List<String>,
    triggerAttachments: List<TriggerAttachmentKind>,
    triggerKeywords: List<String>,
) -> Unit

/** 回写既有来源的触发闸门与解析方式配置。 */
typealias WatchSourceTriggerConfigCallback = (
    id: String,
    triggerMode: TriggerMode,
    parseMode: ParseMode,
    triggerAtAll: Boolean,
    triggerSenders: List<String>,
    triggerAttachments: List<TriggerAttachmentKind>,
    triggerKeywords: List<String>,
) -> Unit

/**
 * 通知捕获设置页：权限引导、发团来源、始终忽略管理、识别词表入口、7 天捕获日志查看与一键清空。
 * 系统交互全部经端口，本页只做动作分发。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotifyCaptureSettingsScreen(
    permissionGranted: Boolean,
    listenerConnected: Boolean = true,
    batteryOptimizationIgnored: Boolean = false,
    ignoredSources: List<String>,
    watchSources: List<WatchSource> = emptyList(),
    sourcePreferences: com.campuseats.storage.UserPreferences = com.campuseats.storage.UserPreferences(),
    onNewSourceAtAll: (Boolean) -> Unit = {},
    merchants: List<MerchantProfile> = emptyList(),
    pickupPoints: List<PickupPoint> = emptyList(),
    captureAlertsEnabled: Boolean = true,
    onToggleCaptureAlerts: (Boolean) -> Unit = {},
    hosting: NotificationHostingPolicy = NotificationHostingPolicy.DEFAULT,
    mutePreferences: UserPreferences = UserPreferences(),
    onGlobalMute: (Boolean) -> Unit = {},
    onGroupMute: (Set<String>, GroupNotificationMuteOverride) -> Unit = { _, _ -> },
    onToggleHosting: (Boolean) -> Unit = {},
    onToggleHostingPaused: (Boolean) -> Unit = {},
    onGlobalGroupMode: (NotificationGroupMode) -> Unit = {},
    onReminderScope: (NotificationReminderScope) -> Unit = {},
    onGroupMode: (String, NotificationGroupMode) -> Unit = { _, _ -> },
    handlingSummary: NotificationHandlingSummary? = null,
    takeoutPlatformEnabled: Boolean = false,
    onToggleTakeoutPlatform: (Boolean) -> Unit = {},
    taobaoTakeoutEnabled: Boolean = false,
    onToggleTaobaoTakeout: (Boolean) -> Unit = {},
    /** 各外卖平台进行中待办计数（平台枚举名 → 笔数）；脱敏，不含订单正文。 */
    takeoutActiveCounts: Map<String, Int> = emptyMap(),
    /** 淘宝闪购外卖待办开关：默认已在正式版开放，仍保留参数供测试或宿主按需隐藏。 */
    showExperimentalTaobao: Boolean = true,
    diagnosticAvailable: Boolean = false,
    diagnosticEnabledPackages: Set<String> = emptySet(),
    diagnosticEntryCount: Int = 0,
    onToggleDiagnosticPackage: (String, Boolean) -> Unit = { _, _ -> },
    onExportDiagnostic: () -> String = { "" },
    onClearDiagnostic: () -> Unit = {},
    onAddWatchSource: WatchSourceAddCallback = { _, _, _, _, _, _, _, _, _, _, _ -> },
    onUpdateWatchTriggerConfig: WatchSourceTriggerConfigCallback = { _, _, _, _, _, _, _ -> },
    onUpdateDeliveryConvention: (String, com.campuseats.delivery.DeliveryMessageMode, String?) -> Unit = { _, _, _ -> },
    onRemoveWatchSource: (String) -> Unit = {},
    onToggleWatchSource: (String, Boolean) -> Unit = { _, _ -> },
    onUpdateWatchKeywords: (String, StoredKeywordList) -> Unit = { _, _ -> },
    onUpdateWatchSupportedPoints: (String, List<String>) -> Unit = { _, _ -> },
    onOpenMerchant: (String) -> Unit = {},
    smartConfig: @Composable (com.campuseats.storage.Merchant, WatchSource, () -> Unit) -> Unit = { _, _, _ -> },
    globalKeywords: StoredKeywordList = StoredKeywordList(),
    auditLogs: List<CaptureAuditLog>,
    zoneId: ZoneId,
    /** 配置体检与 24 小时零到达判断的当前时刻；由宿主传入容器时钟。 */
    nowMillis: Long = 0L,
    inboxEntries: List<DurableInboxEntry> = emptyList(),
    onResubmitInbox: (String) -> Unit = {},
    notifyGuideSeen: Boolean = false,
    onGuideDismissed: () -> Unit = {},
    keepAliveNotificationEnabled: Boolean = false,
    onToggleKeepAlive: (Boolean) -> Unit = {},
    notificationHealth: NotificationHealthStatus = NotificationHealthStatus.EMPTY,
    onClearNotificationHealth: () -> Unit = {},
    onBack: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onRepairListener: () -> Unit = onOpenPermissionSettings,
    onRequestReminder: (() -> Unit)? = null,
    settingsUnavailable: Boolean = false,
    onRequestBatteryOptimization: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onRefreshBatteryStatus: () -> Unit = {},
    onRemoveIgnoredSource: (String) -> Unit,
    /** 绑定前忽略名列表；逐行恢复监听后新消息重新可被捕获。 */
    mutedUnboundGroups: List<String> = emptyList(),
    onUnmuteUnboundGroup: (String) -> Unit = {},
    onOpenKeywordLexicon: () -> Unit = {},
    onClearAuditLogs: () -> Unit,
    onOpenSourceWizard: () -> Unit = {},
    onOpenScreenshotImport: () -> Unit = {},
    onOpenMessageHealth: () -> Unit = {},
) {
    val sourceCheckups: Map<String, List<SourceCheckupFinding>> = remember(
        watchSources, inboxEntries, globalKeywords, ignoredSources, nowMillis,
    ) {
        watchSources.associate { source ->
            source.id to SourceConfigCheckupEvaluator.fromInbox(
                source = source,
                inboxEntries = inboxEntries,
                globalKeywords = globalKeywords,
                ignoredSources = ignoredSources,
                nowMillis = nowMillis,
            )
        }
    }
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
                        "群消息识别",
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
            NotificationHealthBanner(
                onManualReturn = onBack,
                onRepairListener = onRepairListener,
                settingsUnavailable = settingsUnavailable,
                onRequestReminder = onRequestReminder,
                permissionGranted = permissionGranted,
                listenerConnected = listenerConnected,
                batteryOptimizationIgnored = batteryOptimizationIgnored,
                notifyGuideSeen = notifyGuideSeen,
                keepAliveNotificationEnabled = keepAliveNotificationEnabled,
                notificationHealth = notificationHealth,
                onOpenPermissionSettings = onOpenPermissionSettings,
                onRequestBatteryOptimization = onRequestBatteryOptimization,
                onOpenAppSettings = onOpenAppSettings,
                onRefreshBatteryStatus = onRefreshBatteryStatus,
                onGuideDismissed = onGuideDismissed,
                onToggleKeepAlive = onToggleKeepAlive,
            )

            var manual by remember { mutableStateOf(false) }
            var showGroupSetup by remember { mutableStateOf(false) }
            OutlinedButton(
                onClick = { showGroupSetup = !showGroupSetup },
                modifier = Modifier.fillMaxWidth().testTag("group_setup_entry"),
            ) { Text(if (showGroupSetup) "收起团餐通知设置" else "团餐通知设置指南") }
            if (showGroupSetup) GroupMealNotificationSetup(onClose = { showGroupSetup = false })
            OutlinedButton(
                onClick = onOpenMessageHealth,
                modifier = Modifier.fillMaxWidth().testTag("open_message_health"),
            ) { Text("消息与提醒健康排查") }
            SettingsCard(title = "绑定发团来源") {
                Text(
                    "群可开免打扰：在微信群开启 @我、@所有人、群公告通知，或把团长设为“关注的群成员”，攒够 5 条通知就能一键自动配置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(
                    onClick = onOpenSourceWizard,
                    modifier = Modifier.fillMaxWidth().testTag("source_wizard_entry"),
                ) { Text("从最近群聊选择") }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = onOpenScreenshotImport, modifier = Modifier.testTag("source_screenshot_entry")) {
                        Text("截图导入")
                    }
                    TextButton(onClick = { manual = !manual }, modifier = Modifier.testTag("source_manual_entry")) {
                        Text(if (manual) "收起手动添加" else "手动添加")
                    }
                }
            }

            run {
                var diagnosticPreview by remember { mutableStateOf<String?>(null) }
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                SettingsCard(title = "外卖待办") {
                    Text(
                        "默认关闭，按平台手动开启；纯本地规则运行、零 AI 外发，任何通知均不自动结单，始终由你手动点我拿到了确认。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TakeoutPlatformRow(
                        title = "美团外卖通知跟踪",
                        subtitle = "覆盖接单、配送中、直放取餐点送达与放柜通知；不自动记餐",
                        enabled = takeoutPlatformEnabled,
                        activeCount = takeoutActiveCounts[com.campuseats.storage.ChannelPlatform.MEITUAN.name] ?: 0,
                        switchTag = "takeout_platform_switch",
                        onToggle = onToggleTakeoutPlatform,
                    )
                    if (showExperimentalTaobao) {
                        TakeoutPlatformRow(
                            title = "淘宝闪购通知跟踪",
                            subtitle = "覆盖接单、配送中与送达通知，自动过滤普通快递包裹；不自动记餐",
                            enabled = taobaoTakeoutEnabled,
                            activeCount = takeoutActiveCounts[com.campuseats.storage.ChannelPlatform.TAOBAO_SHANGOU.name] ?: 0,
                            switchTag = "takeout_platform_switch_taobao",
                            onToggle = onToggleTaobaoTakeout,
                        )
                    }
                    if (diagnosticAvailable) {
                        HorizontalDivider()
                        Text(
                            "Debug 脱敏通知采样（仅本机 · 7 天自动清理）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "仅记录勾选包名的通知元数据与脱敏文案（自动替换手机号、取餐码、4 位以上数字与宿舍地址），不进个人备份、不进正式包。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "美团脱敏采样（com.sankuai.meituan）",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = com.campuseats.core.PlatformPackages.MEITUAN in diagnosticEnabledPackages,
                                onCheckedChange = {
                                    onToggleDiagnosticPackage(com.campuseats.core.PlatformPackages.MEITUAN, it)
                                },
                                modifier = Modifier.testTag("takeout_diag_meituan_switch"),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "淘宝脱敏采样（com.taobao.taobao）",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = com.campuseats.core.PlatformPackages.TAOBAO in diagnosticEnabledPackages,
                                onCheckedChange = {
                                    onToggleDiagnosticPackage(com.campuseats.core.PlatformPackages.TAOBAO, it)
                                },
                                modifier = Modifier.testTag("takeout_diag_taobao_switch"),
                            )
                        }
                        Text(
                            "已采集 $diagnosticEntryCount 条脱敏样本",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("takeout_diag_count"),
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { diagnosticPreview = onExportDiagnostic() },
                                enabled = diagnosticEntryCount > 0,
                                modifier = Modifier.testTag("takeout_diag_preview"),
                            ) {
                                Text("查看 / 复制脱敏样本")
                            }
                            TextButton(
                                onClick = onClearDiagnostic,
                                enabled = diagnosticEntryCount > 0,
                                modifier = Modifier.testTag("takeout_diag_clear"),
                            ) {
                                Text("清空采样日志")
                            }
                        }
                    }
                }
                diagnosticPreview?.let { content ->
                    AlertDialog(
                        onDismissRequest = { diagnosticPreview = null },
                        title = { Text("脱敏外卖通知样本（JSONL）") },
                        text = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 360.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    text = content.ifBlank { "暂无脱敏样本" },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(content))
                                    diagnosticPreview = null
                                },
                            ) { Text("复制并关闭") }
                        },
                        dismissButton = {
                            TextButton(onClick = { diagnosticPreview = null }) { Text("关闭") }
                        },
                    )
                }
            }
            WatchSourceCard(
                sourcePreferences = sourcePreferences,
                watchSources = watchSources,
                merchants = merchants,
                points = pickupPoints,
                captureAlertsEnabled = captureAlertsEnabled,
                globalKeywords = globalKeywords,
                manual = manual,
                closeManual = { manual = false },
                onToggleCaptureAlerts = onToggleCaptureAlerts,
                onAddWatchSource = onAddWatchSource,
                onUpdateWatchTriggerConfig = onUpdateWatchTriggerConfig,
                onUpdateDeliveryConvention = onUpdateDeliveryConvention,
                onRemoveWatchSource = onRemoveWatchSource,
                onToggleWatchSource = onToggleWatchSource,
                onUpdateWatchKeywords = onUpdateWatchKeywords,
                onUpdateWatchSupportedPoints = onUpdateWatchSupportedPoints,
                onOpenMerchant = onOpenMerchant,
                smartConfig = smartConfig,
                sourceCheckups = sourceCheckups,
            )

            if (LegacyMuteMigrationPolicy.shouldPrompt(sourcePreferences)) {
                LegacyMuteMigrationCard(watchSources)
            }
            GroupMuteCard(watchSources, mutePreferences, onGlobalMute, onGroupMute)
            HostingCard(
                hosting = hosting,
                watchSources = watchSources,
                handlingSummary = handlingSummary,
                onToggleHosting = onToggleHosting,
                onToggleHostingPaused = onToggleHostingPaused,
                onGlobalGroupMode = onGlobalGroupMode,
                onReminderScope = onReminderScope,
                onGroupMode = onGroupMode,
            )

            var defaultsOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { defaultsOpen = !defaultsOpen }) { Text("新来源默认设置") }
            if (defaultsOpen) {
                SettingsCard(title = "本地识别 · 按条件筛选") {
                    Text("只影响之后添加的来源。默认跟随全局词表，使用 AI 需要逐群确认。")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("把 @所有人 也作为识别条件", Modifier.weight(1f))
                        Switch(checked = sourcePreferences.newSourceAtAll, onCheckedChange = onNewSourceAtAll,
                            modifier = Modifier.testTag("new_source_at_all"))
                    }
                    SourceFilterGuidance()
                }
            }
            KeywordLexiconEntryCard(globalKeywords, onOpenKeywordLexicon)
            var blocked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            var advanced by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { blocked = !blocked }, modifier = Modifier.testTag("notify_blocked")) {
                Text(if (blocked) "收起忽略管理" else "忽略的来源 · ${ignoredSources.size + mutedUnboundGroups.size}")
            }
            if (blocked) {
                if (ignoredSources.isEmpty() && mutedUnboundGroups.isEmpty()) Text("暂无屏蔽的群聊或来源")
                if (ignoredSources.isNotEmpty()) IgnoredSourcesCard(ignoredSources, onRemoveIgnoredSource)
                if (mutedUnboundGroups.isNotEmpty()) MutedUnboundGroupsCard(mutedUnboundGroups, onUnmuteUnboundGroup)
            }
            RecognitionTroubleshootingCard(
                notificationHealth = notificationHealth,
                auditLogs = auditLogs,
                inboxEntries = inboxEntries,
                onViewRecords = { advanced = true },
            )
            if (advanced) {
                NotificationHealthCard(notificationHealth, zoneId, onClearNotificationHealth)
                AuditLogCard(
                    logs = auditLogs,
                    zoneId = zoneId,
                    inboxEntries = inboxEntries,
                    onResubmit = onResubmitInbox,
                    onClear = onClearAuditLogs,
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    JinchiSectionCard(title = title) { content() }
}

/** 单个外卖平台的独立开关行；进行中笔数一并上报，脱敏不显示订单正文。 */
@Composable
private fun TakeoutPlatformRow(
    title: String,
    subtitle: String,
    enabled: Boolean,
    activeCount: Int,
    switchTag: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                if (activeCount > 0) "$subtitle\n进行中 $activeCount 笔待办" else subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag(switchTag),
        )
    }
}

@Composable
private fun LegacyMuteMigrationCard(sources: List<WatchSource>) {
    val groups = LegacyMuteMigrationPolicy.eligibleGroups(sources)
    val app = LocalContext.current.applicationContext as? CampusEatsApplication ?: return
    val scope = rememberCoroutineScope()
    var selected by remember(groups) { mutableStateOf(emptySet<String>()) }
    SettingsCard(title = "屏蔽微信群通知") {
        Text("旧版的保留、静默、仅收起已识别通知，都会保留未识别的普通消息通知。")
        if (groups.isEmpty()) {
            TextButton(onClick = {
                scope.launch { app.container.preferencesRepository.keepLegacyMuteScope() }
            }) { Text("我知道了，保留原行为") }
            return@SettingsCard
        }
        Text("切换后，选中群的普通消息通知也会被收起。未选的群保持原设置。")
        groups.forEach { group ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = group.id in selected,
                    onCheckedChange = { checked ->
                        selected = if (checked) selected + group.id else selected - group.id
                    },
                )
                Text(group.sourceName)
            }
        }
        Row {
            TextButton(onClick = {
                scope.launch { app.container.preferencesRepository.keepLegacyMuteScope() }
            }) { Text("保留原行为") }
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = {
                    val ids = selected
                    scope.launch {
                        val current = app.container.watchSourceRepository.observeAll().first()
                        app.container.preferencesRepository.confirmLegacyMuteScopeMigration(
                            ids, current.filter { source ->
                                groups.any {
                                    it.id == source.id && it.merchantId == source.merchantId &&
                                        it.sourceName == source.sourceName
                                }
                            },
                        )
                    }
                },
            ) { Text("确认切换") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HostingCard(
    hosting: NotificationHostingPolicy,
    watchSources: List<WatchSource>,
    handlingSummary: NotificationHandlingSummary?,
    onToggleHosting: (Boolean) -> Unit,
    onToggleHostingPaused: (Boolean) -> Unit,
    onGlobalGroupMode: (NotificationGroupMode) -> Unit,
    onReminderScope: (NotificationReminderScope) -> Unit,
    onGroupMode: (String, NotificationGroupMode) -> Unit,
) {
    SettingsCard(title = "群消息托管") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "开启群消息托管",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = hosting.enabled,
                onCheckedChange = onToggleHosting,
                modifier = Modifier.testTag("hosting_enabled_switch"),
            )
        }
        Text(
            "默认关闭：只在确认绑定并成功保存后，才按档位处理通知。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!hosting.enabled) return@SettingsCard

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "暂停处理",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = hosting.paused,
                onCheckedChange = onToggleHostingPaused,
                modifier = Modifier.testTag("hosting_paused_switch"),
            )
        }
        Text("全局默认处理", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NotificationGroupMode.entries.forEach { mode ->
                FilterChip(
                    selected = hosting.globalMode == mode,
                    onClick = { onGlobalGroupMode(mode) },
                    label = { Text(mode.displayLabel()) },
                    modifier = Modifier.testTag("hosting_global_mode_${mode.name}"),
                )
            }
        }
        Text("提醒范围", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NotificationReminderScope.entries.forEach { scope ->
                FilterChip(
                    selected = hosting.reminderScope == scope,
                    onClick = { onReminderScope(scope) },
                    label = { Text(scope.displayLabel()) },
                    modifier = Modifier.testTag("hosting_scope_${scope.name}"),
                )
            }
        }
        if (watchSources.isNotEmpty()) {
            Text("逐群档位", style = MaterialTheme.typography.labelMedium)
            watchSources.forEach { source ->
                val effective = hosting.modeFor(source.sourceName)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(source.sourceName, style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        NotificationGroupMode.entries.forEach { mode ->
                            FilterChip(
                                selected = effective == mode,
                                onClick = { onGroupMode(source.sourceName, mode) },
                                label = { Text(mode.displayLabel()) },
                                modifier = Modifier.testTag("hosting_group_${source.id.hashCode()}_${mode.name}"),
                            )
                        }
                    }
                }
            }
        }
        handlingSummary?.let { summary ->
            Text(
                "近 7 天处理 ${summary.total} 条 · 已收起 ${summary.collapsed} 条",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            "· 首次响铃受限：部分通知在消息到达前已弹出，今吃只处理后续到达的系统通知。\n" +
                "· 微信未发送系统通知时无法捕获，可在群内关注团长 @所有人。\n" +
                "· 不长期保存无关聊天正文；收起仅针对确认绑定并成功保存的同一条通知。\n" +
                "· 托管不会连带授权 AI，AI 发送仍按各群既有规则。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun NotificationGroupMode.displayLabel(): String = when (this) {
    NotificationGroupMode.KEEP -> "保留"
    NotificationGroupMode.AUTO_COLLAPSE -> "自动收起"
    NotificationGroupMode.SILENT -> "静默"
}

private fun NotificationReminderScope.displayLabel(): String = when (this) {
    NotificationReminderScope.FULL -> "全面"
    NotificationReminderScope.CURATED -> "精选"
    NotificationReminderScope.MINIMAL -> "极简"
    NotificationReminderScope.CUSTOM -> "自定义"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WatchSourceCard(
    sourcePreferences: com.campuseats.storage.UserPreferences,
    watchSources: List<WatchSource>,
    merchants: List<MerchantProfile>,
    points: List<PickupPoint>,
    captureAlertsEnabled: Boolean,
    globalKeywords: StoredKeywordList,
    manual: Boolean,
    closeManual: () -> Unit,
    onToggleCaptureAlerts: (Boolean) -> Unit,
    onAddWatchSource: WatchSourceAddCallback,
    onUpdateWatchTriggerConfig: WatchSourceTriggerConfigCallback,
    onUpdateDeliveryConvention: (String, com.campuseats.delivery.DeliveryMessageMode, String?) -> Unit,
    onRemoveWatchSource: (String) -> Unit,
    onToggleWatchSource: (String, Boolean) -> Unit,
    onUpdateWatchKeywords: (String, StoredKeywordList) -> Unit,
    onUpdateWatchSupportedPoints: (String, List<String>) -> Unit,
    onOpenMerchant: (String) -> Unit,
    smartConfig: @Composable (com.campuseats.storage.Merchant, WatchSource, () -> Unit) -> Unit,
    sourceCheckups: Map<String, List<SourceCheckupFinding>> = emptyMap(),
) {
    var sourceName by remember { mutableStateOf("") }
    var merchantId by remember { mutableStateOf<String?>(null) }
    var type by remember { mutableStateOf(WatchSourceType.GROUP_CHAT) }
    var selectedPointIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var triggerMode by remember { mutableStateOf(TriggerMode.CONDITIONAL) }
    var parseMode by remember { mutableStateOf(ParseMode.LOCAL_ONLY) }
    var triggerAtAll by remember(manual) { mutableStateOf(sourcePreferences.newSourceAtAll) }
    var sendersDraft by remember { mutableStateOf("") }
    var attachmentsDraft by remember { mutableStateOf<Set<TriggerAttachmentKind>>(emptySet()) }
    var blocksDraft by remember(globalKeywords.block) { mutableStateOf(globalKeywords.block.joinToString("，")) }
    var keywordsDraft by remember(globalKeywords.open) { mutableStateOf(globalKeywords.open.joinToString("，")) }
    var editingKeywordsFor by remember { mutableStateOf<WatchSource?>(null) }
    var editingPointsFor by remember { mutableStateOf<WatchSource?>(null) }
    var editingTriggerFor by remember { mutableStateOf<WatchSource?>(null) }

    if (manual) SettingsCard(title = "手动添加") {
        OutlinedTextField(
            value = sourceName,
            onValueChange = { sourceName = it },
            label = { Text("通知里的来源名（群名 / 好友名）") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("watch_source_name"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WatchSourceType.entries.forEach { option ->
                FilterChip(
                    selected = type == option,
                    onClick = { type = option },
                    label = { Text(option.displayName) },
                    modifier = Modifier.testTag("watch_type_${option.name}"),
                )
            }
        }

        com.campuseats.ui.components.MerchantSelectorField(
            merchants = merchants,
            selectedMerchantId = merchantId,
            label = "绑定商家",
            onSelect = { merchantId = it; selectedPointIds = emptySet() },
            tagPrefix = "watch_merchant",
        )
        if (merchants.isEmpty()) Text("请先添加商家，也可以从最近群聊选择并新建商家。")
        var options by remember { mutableStateOf(false) }
        Text(
            if (parseMode == ParseMode.AI_HOSTED) "AI 托管 · 不限触发词，仍遵守屏蔽规则"
            else if (options) "可为这个群单独选择触发条件和取餐点" else
                "${triggerMode.displayName} · ${parseMode.displayName} · 默认跟随全局词表",
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { options = !options }, modifier = Modifier.testTag("watch_options")) {
            Text(if (options) "收起更多设置" else "触发条件、AI 与取餐点")
        }
        if (options) {
            Text("解析方式", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ParseMode.entries.forEach { option ->
                    FilterChip(
                        selected = parseMode == option,
                        onClick = {
                            parseMode = option
                            if (option == ParseMode.AI_ENHANCED) triggerMode = TriggerMode.CONDITIONAL
                        },
                        label = { Text(option.displayName) },
                        modifier = Modifier.testTag("watch_parse_mode_${option.name}"),
                    )
                }
            }

            SourceParseModeExplanation(parseMode)
            if (parseMode == ParseMode.LOCAL_ONLY) {
                Text("触发方式", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TriggerMode.entries.forEach { option ->
                        FilterChip(
                            selected = triggerMode == option,
                            onClick = { triggerMode = option },
                            label = { Text(option.displayName) },
                            modifier = Modifier.testTag("watch_trigger_mode_${option.name}"),
                        )
                    }
                }
            }
            if (parseMode == ParseMode.AI_HOSTED || triggerMode == TriggerMode.ANY_NOTIFICATION) {
                HostedSenderField(sendersDraft, { sendersDraft = it }, "watch_hosted_senders")
            } else if (triggerMode == TriggerMode.CONDITIONAL) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = triggerAtAll,
                        onCheckedChange = { triggerAtAll = it },
                        modifier = Modifier.testTag("watch_trigger_at_all"),
                    )
                    Text("@所有人 全员消息", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedTextField(
                    value = sendersDraft,
                    onValueChange = { sendersDraft = it },
                    label = { Text("仅处理这些发送人（可选）") },
                    supportingText = { Text("昵称用逗号分隔。设置后，其他人或身份不明的公告、提及也会被忽略。") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("watch_trigger_senders"),
                )
                Text("附件载体", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TriggerAttachmentKind.entries.forEach { option ->
                        FilterChip(
                            selected = option in attachmentsDraft,
                            onClick = {
                                attachmentsDraft = if (option in attachmentsDraft) {
                                    attachmentsDraft - option
                                } else {
                                    attachmentsDraft + option
                                }
                            },
                            label = { Text(option.displayName) },
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .testTag("watch_trigger_attachment_${option.name}"),
                        )
                    }
                }
                OutlinedTextField(
                    value = keywordsDraft,
                    onValueChange = { keywordsDraft = it },
                    label = { Text("触发词（逗号分隔）") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("watch_trigger_keywords"),
                )
            }
            OutlinedTextField(
                value = blocksDraft,
                onValueChange = { blocksDraft = it },
                label = { Text("屏蔽词（逗号分隔）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("watch_block_keywords"),
            )
            val addMerchantDefaultIds = merchants
                .firstOrNull { it.merchant.id == merchantId }
                ?.merchant?.defaultPickupPointIds
                .orEmpty()
            Text(
                "支持的取餐点（可多选，点击点位即改为本群单独指定）",
                style = MaterialTheme.typography.labelMedium,
            )
            if (selectedPointIds.isEmpty()) {
                Text(
                    "未单独指定时继承商家默认（${addMerchantDefaultIds.distinct().size} 个）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("watch_add_points_inherit_hint"),
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "当前为本群单独指定（${selectedPointIds.size} 个）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    TextButton(
                        onClick = { selectedPointIds = emptySet() },
                        modifier = Modifier.testTag("watch_add_points_restore_default"),
                    ) {
                        Text("恢复继承商家默认")
                    }
                }
            }
            if (points.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    points.forEach { point ->
                        FilterChip(
                            selected = point.id in selectedPointIds,
                            onClick = {
                                selectedPointIds = if (point.id in selectedPointIds) {
                                    selectedPointIds - point.id
                                } else {
                                    selectedPointIds + point.id
                                }
                            },
                            label = { Text(point.name) },
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .testTag("watch_add_point_${point.id.hashCode()}"),
                        )
                    }
                }
            } else {
                Text(
                    "还没有常用取餐点；可先在常用取餐点里新增。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FilledTonalButton(
            onClick = sourceSaveAction(sourceName.trim(), parseMode, sourcePreferences) {
                val name = sourceName.trim()
                val target = merchantId
                if (name.isNotEmpty() && target != null) {
                    val openWords = if (keywordsDraft == globalKeywords.open.joinToString("，")) globalKeywords.open
                        else parseWatchKeywords(keywordsDraft)
                    val blockWords = if (blocksDraft == globalKeywords.block.joinToString("，")) globalKeywords.block
                        else parseWatchKeywords(blocksDraft)
                    onAddWatchSource(
                        target,
                        name,
                        type,
                        globalKeywords.copy(open = openWords, block = blockWords).withGlobalOverrides(globalKeywords),
                        selectedPointIds.toList(),
                        triggerMode,
                        parseMode,
                        triggerAtAll,
                        parseWatchKeywords(sendersDraft),
                        attachmentsDraft.toList(),
                        openWords,
                    )
                    sourceName = ""
                    selectedPointIds = emptySet()
                    triggerAtAll = sourcePreferences.newSourceAtAll
                    sendersDraft = ""
                    attachmentsDraft = emptySet()
                    blocksDraft = globalKeywords.block.joinToString("，")
                    keywordsDraft = globalKeywords.open.joinToString("，")
                    merchantId = null
                    type = WatchSourceType.GROUP_CHAT
                    triggerMode = TriggerMode.CONDITIONAL
                    parseMode = ParseMode.LOCAL_ONLY
                    closeManual()
                }
            },
            enabled = merchantId != null && sourceName.isNotBlank(),
            modifier = Modifier.fillMaxWidth().testTag("watch_add"),
        ) {
            Text("添加发团来源")
        }
    }

    SettingsCard(title = "已绑定 · ${watchSources.size}") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "收到开团时显示横幅",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = captureAlertsEnabled,
                onCheckedChange = onToggleCaptureAlerts,
                modifier = Modifier.testTag("capture_alerts_switch"),
            )
        }

        var all by remember { mutableStateOf(false) }
        var search by remember { mutableStateOf("") }
        if (all && watchSources.size > 3) {
            OutlinedTextField(
                value = search, onValueChange = { search = it }, singleLine = true,
                label = { Text("搜索群名或商家") }, modifier = Modifier.fillMaxWidth().testTag("source_search"),
            )
        }
        val shown = if (all && watchSources.size > 3) watchSources.filter { source ->
            source.sourceName.contains(search.trim(), ignoreCase = true) ||
                merchants.any { it.merchant.id == source.merchantId && it.merchant.name.contains(search.trim(), true) }
        } else watchSources.take(3)
        if (all && shown.isEmpty() && search.isNotBlank()) Text("没有匹配的来源")
        shown.forEach { source ->
            val ownerMerchant = merchants.firstOrNull { it.merchant.id == source.merchantId }?.merchant
            val merchantDefaultIds = ownerMerchant?.defaultPickupPointIds.orEmpty()
            androidx.compose.material3.HorizontalDivider()
            var editing by androidx.compose.runtime.key(source.id) { remember { mutableStateOf(false) } }
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f).clickable { editing = !editing }
                            .padding(vertical = 8.dp).testTag("watch_manage_${source.id.hashCode()}"),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(source.sourceName, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${ownerMerchant?.name ?: "商家已删除"} · ${source.sourceType.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(source.triggerParseSummary(), style = MaterialTheme.typography.labelSmall)
                        sourceCheckups[source.id].orEmpty()
                            .filter { it.issue != SourceCheckupIssue.EMPTY_CONDITION && it.issue != SourceCheckupIssue.AI_PAUSED }
                            .forEach { finding ->
                                Text(
                                    finding.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag(
                                        "watch_checkup_${source.id.hashCode()}_${finding.issue.name.lowercase()}",
                                    ),
                                )
                            }
                        Text(if (editing) "收起规则" else "修改规则", color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium)
                    }
                    Switch(
                        checked = source.enabled,
                        onCheckedChange = { onToggleWatchSource(source.id, it) },
                        modifier = Modifier.testTag("watch_toggle_${source.id.hashCode()}"),
                    )
                    IconButton(
                        onClick = { onOpenMerchant(source.merchantId) },
                        modifier = Modifier.testTag("watch_open_${source.id.hashCode()}"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "查看商家 ${source.sourceName}")
                    }
                }
                if (source.hasEmptyCondition) {
                    Text(
                        "未设置触发条件 · 暂不解析",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.clickable { editingTriggerFor = source }
                            .testTag("watch_empty_condition_${source.id.hashCode()}"),
                    )
                }
                if (editing) {
                    var showSmartConfig by remember(source.id) { mutableStateOf(false) }
                    if (ownerMerchant != null) {
                        TextButton(onClick = { showSmartConfig = !showSmartConfig }) {
                            Text(if (showSmartConfig) "收起 AI 帮配" else "AI 帮配")
                        }
                        if (showSmartConfig) smartConfig(ownerMerchant, source) { editingTriggerFor = source }
                    }
                    val inheritedCount = source.keywordList.followsGlobal.orEmpty().size
                    Text(
                        when (inheritedCount) {
                            3 -> "跟随全局 · ${source.keywordListSummary()}"
                            0 -> source.keywordListSummary()
                            else -> "跟随全局 $inheritedCount 类别 · ${source.keywordListSummary()}"
                        },
                        style = MaterialTheme.typography.bodySmall)
                    Text(source.pickupPointSummary(points, merchantDefaultIds), style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { editingTriggerFor = source },
                            modifier = Modifier.testTag("watch_trigger_${source.id.hashCode()}"),
                        ) {
                            Text("触发")
                        }
                        TextButton(
                            onClick = { editingKeywordsFor = source },
                            modifier = Modifier.testTag("watch_keywords_${source.id.hashCode()}"),
                        ) {
                            Text("词表")
                        }
                        TextButton(
                            onClick = { editingPointsFor = source },
                            modifier = Modifier.testTag("watch_points_${source.id.hashCode()}"),
                        ) {
                            Text("取餐点")
                        }
                        TextButton(onClick = { onRemoveWatchSource(source.id) },
                            modifier = Modifier.testTag("watch_remove_${source.id.hashCode()}")) {
                            Text("解绑", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        if (watchSources.isEmpty()) {
            Text(
                "绑定后，这里会显示正在追踪的群。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (watchSources.size > 3) {
            TextButton(onClick = { all = !all; search = "" }, modifier = Modifier.testTag("watch_show_all")) {
                Text(if (all) "收起来源" else "查看全部 ${watchSources.size} 个来源")
            }
        }
    }

    editingKeywordsFor?.let { source ->
        var base by remember(source.id) { mutableStateOf(source.keywordList) }
        var inputs by remember(source.id) {
            mutableStateOf(LocalKeywordCategory.entries.associateWith { base.words(it).joinToString("，") })
        }
        val draft = LocalKeywordCategory.entries.fold(base) { list, category ->
            val input = inputs.getValue(category)
            if (input == list.words(category).joinToString("，")) list
            else list.setWords(category, parseWatchKeywords(input))
        }.withGlobalOverrides(globalKeywords)
        AlertDialog(
            onDismissRequest = { editingKeywordsFor = null },
            title = { Text("“${source.sourceName}”的群词表") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "下方是本群生效词，开团词也用作触发词。增删后仍跟随全局更新。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LocalKeywordCategory.entries.forEach { category ->
                        val tag = category.name.lowercase()
                        OutlinedTextField(
                            value = inputs.getValue(category),
                            onValueChange = { inputs = inputs + (category to it) },
                            label = { Text("${category.displayName}（逗号 / 空格分隔）") },
                            modifier = Modifier.fillMaxWidth().testTag("watch_keywords_${tag}_input"),
                        )
                        KeywordOverridesHint(draft, category)
                        TextButton(
                            onClick = {
                                base = base.resetCategoryToGlobal(category, globalKeywords)
                                inputs = inputs + (category to base.words(category).joinToString("，"))
                            },
                            modifier = Modifier.testTag("watch_keywords_reset_$tag"),
                        ) { Text("恢复全局${category.displayName}") }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            onUpdateWatchKeywords(source.id, globalKeywords.withGlobalOverrides(globalKeywords))
                            editingKeywordsFor = null
                        },
                        modifier = Modifier.testTag("watch_keywords_restore_global"),
                    ) {
                        Text("跟随全局")
                    }
                    TextButton(
                        onClick = {
                            onUpdateWatchKeywords(source.id, draft)
                            editingKeywordsFor = null
                        },
                        modifier = Modifier.testTag("watch_keywords_save"),
                    ) {
                        Text("保存")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { editingKeywordsFor = null }) { Text("取消") }
            },
        )
    }

    editingPointsFor?.let { source ->
        var draft by remember(source.id) { mutableStateOf(source.pickupPointIds.toSet()) }
        val merchantDefaultIds = merchants
            .firstOrNull { it.merchant.id == source.merchantId }
            ?.merchant?.defaultPickupPointIds
            .orEmpty()
        val defaultNames = merchantDefaultIds.distinct().mapNotNull { id ->
            points.firstOrNull { it.id == id }?.name
        }
        AlertDialog(
            onDismissRequest = { editingPointsFor = null },
            title = { Text("“${source.sourceName}”的取餐点") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (draft.isEmpty()) {
                        Text(
                            "未单独指定时继承商家默认（${merchantDefaultIds.distinct().size} 个）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("watch_points_inherit_hint"),
                        )
                        if (defaultNames.isNotEmpty()) {
                            Text(
                                "当前继承：${defaultNames.joinToString("、")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Text(
                            "当前为本群单独指定（${draft.size} 个）；点击下方点位可增减或恢复继承商家默认。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("watch_points_override_hint"),
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        points.forEach { point ->
                            FilterChip(
                                selected = point.id in draft,
                                onClick = {
                                    draft = if (point.id in draft) draft - point.id else draft + point.id
                                },
                                label = { Text(point.name) },
                                modifier = Modifier.testTag("watch_point_edit_${point.id.hashCode()}"),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (draft.isNotEmpty() || source.pickupPointIds.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                onUpdateWatchSupportedPoints(source.id, emptyList())
                                editingPointsFor = null
                            },
                            modifier = Modifier.testTag("watch_points_restore_default"),
                        ) {
                            Text("恢复继承商家默认")
                        }
                    }
                    TextButton(
                        onClick = {
                            onUpdateWatchSupportedPoints(source.id, draft.toList())
                            editingPointsFor = null
                        },
                        modifier = Modifier.testTag("watch_points_save"),
                    ) { Text("保存") }
                }
            },
            dismissButton = {
                TextButton(onClick = { editingPointsFor = null }) { Text("取消") }
            },
        )
    }

    editingTriggerFor?.let { source ->
        var draftMode by remember(source.id) {
            mutableStateOf(if (source.needsAiReview) TriggerMode.CONDITIONAL else source.triggerMode)
        }
        var draftParse by remember(source.id) { mutableStateOf(source.parseMode) }
        var draftAtAll by remember(source.id) { mutableStateOf(source.triggerAtAll) }
        var draftSenders by remember(source.id) { mutableStateOf(source.triggerSenders.joinToString("，")) }
        var draftAttachments by remember(source.id) { mutableStateOf(source.triggerAttachments.toSet()) }
        var draftKeywords by remember(source.id) {
            mutableStateOf(source.unifiedTriggerKeywords.joinToString("，"))
        }
        var draftDeliveryMode by remember(source.id) { mutableStateOf(source.deliveryMessageMode) }
        var draftCourier by remember(source.id) { mutableStateOf(source.deliveryCourier.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editingTriggerFor = null },
            title = { Text("“${source.sourceName}”的触发条件") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text("识别模式", style = MaterialTheme.typography.titleSmall)
                    SourceParseModeExplanation(draftParse)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ParseMode.entries.forEach { option ->
                            FilterChip(
                                selected = draftParse == option,
                                onClick = {
                                    draftParse = option
                                    if (option == ParseMode.AI_ENHANCED) draftMode = TriggerMode.CONDITIONAL
                                },
                                label = { Text(option.displayName) },
                                modifier = Modifier.testTag("watch_trigger_edit_parse_${option.name}"),
                            )
                        }
                    }
                    Text("什么时候触发", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (draftParse == ParseMode.AI_HOSTED || draftMode == TriggerMode.ANY_NOTIFICATION) {
                            "收到符合限制的通知就识别，仍需根据正文判断是否开团。"
                        } else {
                            "仅当消息命中下方任一条件时触发；若全部留空则暂不解析该来源。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (draftParse == ParseMode.LOCAL_ONLY) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TriggerMode.entries.forEach { option ->
                            FilterChip(
                                selected = draftMode == option,
                                onClick = { draftMode = option },
                                label = { Text(option.displayName) },
                                modifier = Modifier.testTag("watch_trigger_edit_mode_${option.name}"),
                            )
                        }
                    }
                    if (draftParse == ParseMode.AI_HOSTED || draftMode == TriggerMode.ANY_NOTIFICATION) {
                        HostedSenderField(draftSenders, { draftSenders = it }, "watch_trigger_edit_hosted_senders")
                    } else if (draftMode == TriggerMode.CONDITIONAL) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = draftAtAll,
                                onCheckedChange = { draftAtAll = it },
                                modifier = Modifier.testTag("watch_trigger_edit_at_all"),
                            )
                            Text("@所有人 全员消息", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedTextField(
                            value = draftSenders,
                            onValueChange = { draftSenders = it },
                            label = { Text("仅处理这些发送人（可选）") },
                            supportingText = { Text("昵称用逗号分隔。设置后，其他人或身份不明的公告、提及也会被忽略。") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("watch_trigger_edit_senders"),
                        )
                        Text("附件载体", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TriggerAttachmentKind.entries.forEach { option ->
                                FilterChip(
                                    selected = option in draftAttachments,
                                    onClick = {
                                        draftAttachments = if (option in draftAttachments) {
                                            draftAttachments - option
                                        } else {
                                            draftAttachments + option
                                        }
                                    },
                                    label = { Text(option.displayName) },
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .testTag("watch_trigger_edit_attachment_${option.name}"),
                                )
                            }
                        }
                        OutlinedTextField(
                            value = draftKeywords,
                            onValueChange = { draftKeywords = it },
                            label = { Text("开团触发词（复用本群开团词，逗号分隔）") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("watch_trigger_edit_keywords"),
                        )
                    }
                    androidx.compose.material3.HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("配送通知习惯", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "未约定时不凭裸地点文字判断到餐；只发图片的通知不会猜图内地点。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.campuseats.delivery.DeliveryMessageMode.entries.forEach { option ->
                            FilterChip(
                                selected = draftDeliveryMode == option,
                                onClick = { draftDeliveryMode = option },
                                label = { Text(option.displayName) },
                                modifier = Modifier.testTag("watch_trigger_edit_delivery_mode_${option.name}"),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = draftCourier,
                        onValueChange = { draftCourier = it },
                        label = { Text("指定送餐员（可选）") },
                        supportingText = { Text("设置后仅处理该昵称发送的配送通知。") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("watch_trigger_edit_delivery_courier"),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = sourceSaveAction(source.sourceName, draftParse, sourcePreferences) {
                        onUpdateWatchTriggerConfig(
                            source.id,
                            draftMode,
                            draftParse,
                            draftAtAll,
                            parseWatchKeywords(draftSenders),
                            draftAttachments.toList(),
                            parseWatchKeywords(draftKeywords),
                        )
                        onUpdateDeliveryConvention(
                            source.id,
                            draftDeliveryMode,
                            draftCourier.trim().takeIf { it.isNotEmpty() },
                        )
                        editingTriggerFor = null
                    },
                    modifier = Modifier.testTag("watch_trigger_edit_save"),
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingTriggerFor = null }) { Text("取消") }
            },
        )
    }
}

@Composable
internal fun KeywordOverridesHint(list: StoredKeywordList, category: LocalKeywordCategory) {
    val added = list.globalAdditions.words(category)
    val excluded = list.globalExclusions.words(category)
    val lines = buildList {
        if (category !in list.followsGlobal.orEmpty()) add("沿用旧版独立词表，编辑后跟随全局")
        if (added.isNotEmpty()) add("本群新增：" + added.joinToString("、"))
        if (excluded.isNotEmpty()) add("本群排除：" + excluded.joinToString("、"))
    }
    if (lines.isNotEmpty()) {
        Text(lines.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
    }
}

private fun WatchSource.pickupPointSummary(
    points: List<PickupPoint>,
    merchantDefaultPointIds: List<String> = emptyList(),
): String {
    if (pickupPointIds.isNotEmpty()) {
        val names = pickupPointIds.mapNotNull { id -> points.firstOrNull { it.id == id }?.name }
        if (names.isEmpty()) return "取餐点：未指定"
        return if (merchantDefaultPointIds.isNotEmpty()) {
            "取餐点（本群单独指定）：${names.joinToString("、")}"
        } else {
            "取餐点：${names.joinToString("、")}"
        }
    }
    val distinctDefaults = merchantDefaultPointIds.distinct()
    return if (distinctDefaults.isNotEmpty()) {
        "未单独指定时继承商家默认（${distinctDefaults.size} 个）"
    } else {
        "取餐点：未指定"
    }
}

@Composable
internal fun SourceFilterGuidance() {
    Text(
        "建议优先按开团词触发；纯开团群再选收到即识别。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun SourceParseModeExplanation(mode: ParseMode) {
    if (mode == ParseMode.LOCAL_ONLY) SourceFilterGuidance()
    val summary = when (mode) {
        ParseMode.LOCAL_ONLY -> "纯本机本地规则解析，不产生模型费用。"
        ParseMode.AI_ENHANCED -> "本机初筛后再发给 AI（可能收费）。"
        ParseMode.AI_HOSTED -> "直接发给 AI 判断开团与截单（无需触发词，可能产生更多费用）。"
    }
    Text(
        if (mode.usesAi) "$summary 已屏蔽消息不发送。" else summary,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun HostedSenderField(value: String, onChange: (String) -> Unit, tag: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("仅处理这些发送人（可选）") },
        supportingText = { Text("多个昵称用逗号隔开，留空则不限。") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

private fun WatchSource.keywordListSummary(): String {
    val list = keywordList
    if (list.totalCount() == 0) return "本群未配置识别词"
    return "群词表：开团 ${list.open.size} · 停接 ${list.stop.size} · 屏蔽 ${list.block.size}"
}

/**
 * 来源行触发 / 解析摘要：不点开弹窗也能判断该群会不会解析。
 * 空条件来源另有「未设置触发条件 · 暂不解析」红字单独标出，这里不猜命中词数。
 */
internal fun WatchSource.triggerParseSummary(): String {
    if (parseMode == ParseMode.AI_HOSTED) {
        return if (triggerSenders.isEmpty()) "AI 托管 · 不限触发词" else "AI 托管 · 限 ${triggerSenders.size} 位发送人"
    }
    if (needsAiReview) {
        return "智能增强 · 暂停外发，请复核触发条件"
    }
    val triggerLabel = when (triggerMode) {
        TriggerMode.ANY_NOTIFICATION -> "收到即触发"
        TriggerMode.CONDITIONAL -> "按条件"
    }
    val parseLabel = when (parseMode) {
        ParseMode.LOCAL_ONLY -> "纯本地"
        ParseMode.AI_ENHANCED, ParseMode.AI_HOSTED -> parseMode.displayName
    }
    val segments = mutableListOf(triggerLabel)
    if (triggerMode == TriggerMode.CONDITIONAL) {
        val openTriggers = unifiedTriggerKeywords
        val conditionParts = buildList {
            if (openTriggers.isNotEmpty()) add("命中 ${openTriggers.size} 词")
            if (triggerSenders.isNotEmpty()) add("放行 ${triggerSenders.size} 人")
            if (triggerAttachments.isNotEmpty()) add("附件 ${triggerAttachments.size} 类")
            if (triggerAtAll) add("@所有人")
        }
        segments.add(if (conditionParts.isEmpty()) "条件未配置" else conditionParts.joinToString(" · "))
    }
    segments.add(parseLabel)
    return segments.joinToString(" · ")
}

@Composable
private fun KeywordLexiconEntryCard(
    globalKeywords: StoredKeywordList,
    onOpen: () -> Unit,
) {
    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("keyword_lexicon_entry"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "本地识别词表",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    keywordLexiconSummary(globalKeywords),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("keyword_lexicon_summary"),
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "管理识别词表",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun IgnoredSourcesCard(
    sources: List<String>,
    onRemove: (String) -> Unit,
) {
    SettingsCard(title = "始终忽略") {
        Text(
            "即使绑定了商家，也不会识别这些群、客服或小程序的消息。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (sources.isEmpty()) {
            Text(
                "还没有屏蔽任何来源。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            sources.sorted().forEach { source ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "· $source",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { onRemove(source) },
                        modifier = Modifier.testTag("remove_ignored_source_${source.hashCode()}"),
                    ) {
                        Text("恢复监听")
                    }
                }
            }
        }
    }
}

@Composable
internal fun GroupMuteCard(
    sources: List<WatchSource>,
    prefs: UserPreferences,
    onGlobalMute: (Boolean) -> Unit,
    onGroupMute: (Set<String>, GroupNotificationMuteOverride) -> Unit,
) {
    val groups = sources.filter { it.sourceType == WatchSourceType.GROUP_CHAT }
    var managing by remember { mutableStateOf(false) }
    SettingsCard("微信群原通知") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("全局默认屏蔽", Modifier.weight(1f))
            Switch(prefs.globalGroupNotificationMuteDefault, onGlobalMute)
        }
        Text("适用于新绑定和跟随默认的群。开启后会收起整群原通知，停用的来源不生效。")
        if (groups.isEmpty()) Text("暂无已绑定微信群")
        else TextButton(onClick = { managing = true }) { Text("批量管理") }
        groups.forEach { group ->
            val follows = prefs.groupMuteOverrideFor(group.id) == GroupNotificationMuteOverride.FOLLOW_DEFAULT
            val state = if (prefs.effectiveGroupMute(group.id)) "屏蔽" else "保留"
            HorizontalDivider()
            Text(group.sourceName, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (follows) MaterialTheme.colorScheme.surfaceVariant
                        else MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        val label = if (follows) "跟随默认" else "单独设置"
                        Text(
                            (if (group.enabled) "" else "已停用 · ") + "$label · $state",
                            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                if (!follows) TextButton(onClick = {
                    onGroupMute(setOf(group.id), GroupNotificationMuteOverride.FOLLOW_DEFAULT)
                }) { Text("恢复跟随默认") }
            }
        }
    }
    if (managing) GroupMuteBatchDialog(groups, { managing = false }) { ids, mode ->
        managing = false
        onGroupMute(ids, mode)
    }
}

@Composable
private fun MutedUnboundGroupsCard(
    groups: List<String>,
    onRestore: (String) -> Unit,
) {
    SettingsCard(title = "绑定前忽略") {
        Text(
            "这些群暂时不提示新团。绑定商家后，今吃会自动开始识别。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (groups.isEmpty()) {
            Text(
                "还没有屏蔽任何未绑定群。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            groups.sorted().forEachIndexed { index, group ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "· $group",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { onRestore(group) },
                        modifier = Modifier.testTag("restore_muted_group_$index"),
                    ) {
                        Text("恢复监听")
                    }
                }
            }
        }
    }
}

@Composable
internal fun AuditLogCard(
    logs: List<CaptureAuditLog>,
    zoneId: ZoneId,
    inboxEntries: List<DurableInboxEntry> = emptyList(),
    onResubmit: (String) -> Unit = {},
    onClear: () -> Unit,
) {
    SettingsCard(title = "捕获日志") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "捕获日志（保留 7 天）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(
                onClick = onClear,
                modifier = Modifier.testTag("notify_clear_audit_button"),
            ) {
                Text("一键清空")
            }
        }
        Text(
            "本机保留最近 7 天的处理结果和脱敏摘要。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var confirmedOnly by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        FilterChip(
            selected = confirmedOnly,
            onClick = { confirmedOnly = !confirmedOnly },
            label = { Text("已收起的通知") },
        )
        val visibleLogs = if (confirmedOnly) logs.filter {
            it.cleaned && it.dismissStatus == DismissStatus.CONFIRMED.name
        } else logs
        if (visibleLogs.isEmpty()) {
            Text(
                if (confirmedOnly) "近 7 天暂无已收起的通知。" else "暂无捕获记录。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            visibleLogs.take(50).forEach { log ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val result = outcomeLabel(log.outcome)
                    val status = if (log.cleaned && log.dismissStatus == DismissStatus.CONFIRMED.name) {
                        "已收起 · $result"
                    } else result
                    Text(
                        "${formatTime(log.createdAtEpochMillis, zoneId)} · ${log.title ?: "未知来源"} · $status",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val refs = listOfNotNull(
                        log.leadId?.let { "线索 $it" },
                        log.activityId?.let { "活动 $it" },
                        log.rejectReason?.let { "原因 $it" },
                    )
                    if (!confirmedOnly && refs.isNotEmpty()) {
                        Text(refs.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                    }
                    log.bodyPreview?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        val activeInbox = inboxEntries.filter { it.status != InboxStatus.DONE }
        if (!confirmedOnly && activeInbox.isNotEmpty()) {
            Text(
                "待处理队列（48h 内）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            activeInbox.take(50).forEach { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            buildString {
                                append(formatTime(entry.receivedAt, zoneId))
                                append(" · ").append(entry.sourceKey)
                                append(" · ").append(inboxStatusLabel(entry.status))
                                if (entry.retryCount > 0) append(" · 重试 ${entry.retryCount}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            entry.rawBody.lineSequence().firstOrNull().orEmpty().take(60),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { onResubmit(entry.id) },
                        modifier = Modifier.testTag("inbox_resubmit_${entry.id}"),
                    ) {
                        Text("重新解析")
                    }
                }
            }
        }
    }
}

private fun inboxStatusLabel(status: InboxStatus): String = when (status) {
    InboxStatus.PENDING -> "待处理"
    InboxStatus.PROCESSING -> "处理中"
    InboxStatus.FAILED -> "重试失败"
    InboxStatus.DONE -> "已完成"
}

private fun outcomeLabel(outcome: String): String = when (outcome) {
    "AutoPromoted" -> "已生成开团活动"
    "ExistingActivity" -> "已匹配已有活动，未新增"
    "LeadCreated" -> "已捕获线索"
    "ClosedExisting" -> "已联动停接"
    "CutoffUpdated" -> "已更新截单时间"
    "DeliveryUpdated" -> "已更新配送时间"
    "Failed" -> "写入失败"
    "Notification" -> "待解析"
    "Ignored", "Rejected" -> "已忽略"
    else -> outcome
}

private fun formatTime(millis: Long, zone: ZoneId): String {
    val zdt = Instant.ofEpochMilli(millis).atZone(zone)
    return "%02d-%02d %02d:%02d".format(zdt.monthValue, zdt.dayOfMonth, zdt.hour, zdt.minute)
}
