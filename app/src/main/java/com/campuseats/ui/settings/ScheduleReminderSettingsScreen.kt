package com.campuseats.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Badge
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.DeliveryReminderKind
import com.campuseats.storage.DeliveryReminderOverride
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.MerchantReminderScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.storage.PriceCheckPlan
import com.campuseats.ui.components.JinchiSectionCard
import com.campuseats.ui.pricecheck.PriceCheckPlanListContent

/**
 * 「定时与提醒」统一管理团餐提醒、临期汇总、采购建议与查价计划。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleReminderSettingsScreen(
    groupBuyRemindersMasterEnabled: Boolean,
    onToggleGroupBuyReminders: (Boolean) -> Unit,
    needsReminderPermission: Boolean,
    expirySummaryEnabled: Boolean,
    expirySummaryHour: Int,
    expirySummaryMinute: Int,
    onToggleExpirySummary: (Boolean) -> Unit,
    onSetExpirySummaryTime: (hour: Int, minute: Int) -> Unit,
    adviceAutoGenerateEnabled: Boolean,
    adviceDailyHour: Int,
    adviceDailyMinute: Int,
    adviceNotifyEnabled: Boolean,
    onToggleAdviceAutoGenerate: (Boolean) -> Unit,
    onSetAdviceTime: (hour: Int, minute: Int) -> Unit,
    onToggleAdviceNotify: (Boolean) -> Unit,
    plans: List<PriceCheckPlan>,
    onCreatePlan: () -> Unit,
    onOpenPlan: (PriceCheckPlan) -> Unit,
    onTogglePlan: (PriceCheckPlan, Boolean) -> Unit,
    onBack: () -> Unit,
    merchants: List<MerchantProfile> = emptyList(),
    deliveryPreferences: UserPreferences = UserPreferences(),
    onTogglePersonalMention: (Boolean) -> Unit = {},
    onDeliveryToggle: (DeliveryReminderKind, Boolean) -> Unit = { _, _ -> },
    onDeliveryOverride: (String, DeliveryReminderKind, DeliveryReminderOverride) -> Unit = { _, _, _ -> },
    openScope: String = "OFF",
    openIds: Set<String> = emptySet(),
    cutoffScope: String = "OFF",
    cutoffIds: Set<String> = emptySet(),
    onOpenScope: (MerchantReminderScope, Set<String>) -> Unit = { _, _ -> },
    onCutoffScope: (MerchantReminderScope, Set<String>) -> Unit = { _, _ -> },
    channelWarning: String? = null,
    onTestOpenReminder: () -> Unit = {},
    onOpenReminderSettings: () -> Unit = {},
    captureAlertsEnabled: Boolean = true,
    onToggleCaptureAlerts: (Boolean) -> Unit = {},
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("schedule_reminder_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text("定时与提醒", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsCard(title = "团餐提醒总开关") {
                PreferenceToggleRow(
                    description = "关闭后仍会识别消息，不再发团餐通知。",
                    checked = groupBuyRemindersMasterEnabled,
                    onToggle = onToggleGroupBuyReminders,
                    switchTag = "group_buy_reminders_master_switch",
                )
                PreferenceToggleRow(
                    description = "待核实消息和截单更新提醒",
                    checked = captureAlertsEnabled,
                    onToggle = onToggleCaptureAlerts,
                    switchTag = "capture_alerts_switch",
                )
                PreferenceToggleRow(
                    description = "有人单独 @ 我时提醒",
                    checked = deliveryPreferences.personalMentionReminderEnabled,
                    onToggle = onTogglePersonalMention,
                    switchTag = "personal_mention_reminder_switch",
                )
                if (needsReminderPermission) {
                    Text(
                        "系统通知权限未开启，今吃无法发送提醒。可在系统设置中允许通知。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            MerchantReminderCard("新开团提醒", merchants, openScope, openIds, onOpenScope) {
                val status = when {
                    !groupBuyRemindersMasterEnabled -> "团餐提醒总开关已关"
                    openScope == MerchantReminderScope.OFF.name -> "未开启新开团提醒"
                    openScope == MerchantReminderScope.SELECTED_MERCHANTS.name && openIds.isEmpty() -> null
                    needsReminderPermission -> "请先允许今吃发送通知"
                    channelWarning != null -> channelWarning
                    else -> "新开团会发通知，横幅由系统控制"
                }
                if (status != null) Text(status, style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = onTestOpenReminder) { Text("试发开团提醒") }
                    TextButton(onClick = onOpenReminderSettings) { Text("系统通知设置") }
                }
            }
            MerchantReminderCard("即将截单提醒", merchants, cutoffScope, cutoffIds, onCutoffScope)
            SettingsCard(title = "团餐配送提醒") {
                DeliveryReminderKind.entries.forEach { kind ->
                    PreferenceToggleRow(
                        description = kind.label,
                        checked = deliveryPreferences.deliveryEnabled(kind),
                        onToggle = { onDeliveryToggle(kind, it) },
                        switchTag = "delivery_${kind.name.lowercase()}_switch",
                    )
                }
                if (merchants.isNotEmpty()) {
                    DeliveryMerchantSettings(merchants, deliveryPreferences::deliveryOverride, onDeliveryOverride)
                }
            }
            ExpirySummaryCard(
                enabled = expirySummaryEnabled,
                hour = expirySummaryHour,
                minute = expirySummaryMinute,
                onToggle = onToggleExpirySummary,
                onSetTime = onSetExpirySummaryTime,
            )

            AdviceAutoGenerateCard(
                enabled = adviceAutoGenerateEnabled,
                hour = adviceDailyHour,
                minute = adviceDailyMinute,
                notifyEnabled = adviceNotifyEnabled,
                onToggle = onToggleAdviceAutoGenerate,
                onSetTime = onSetAdviceTime,
                onToggleNotify = onToggleAdviceNotify,
            )

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "查价计划",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    PriceCheckPlanListContent(
                        plans = plans,
                        onCreatePlan = onCreatePlan,
                        onOpenPlan = onOpenPlan,
                        onTogglePlan = onTogglePlan,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    JinchiSectionCard(title = title) { content() }
}

@Composable
private fun PreferenceToggleRow(
    description: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    switchTag: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag(switchTag),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreferenceTimeRow(
    hour: Int,
    minute: Int,
    onSetTime: (hour: Int, minute: Int) -> Unit,
    buttonTag: String,
    confirmTag: String,
    dialogTitle: String,
) {
    var showTimePicker by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "触发时刻",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(
            onClick = { showTimePicker = true },
            modifier = Modifier.testTag(buttonTag),
        ) {
            Text("%02d:%02d".format(hour, minute))
        }
    }

    if (showTimePicker) {
        val pickerState = rememberTimePickerState(
            initialHour = hour,
            initialMinute = minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text(dialogTitle) },
            text = { TimePicker(state = pickerState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSetTime(pickerState.hour, pickerState.minute)
                        showTimePicker = false
                    },
                    modifier = Modifier.testTag(confirmTag),
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) { Text("取消") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpirySummaryCard(
    enabled: Boolean,
    hour: Int,
    minute: Int,
    onToggle: (Boolean) -> Unit,
    onSetTime: (hour: Int, minute: Int) -> Unit,
) {
    SettingsCard(title = "每日临期汇总通知") {
        PreferenceToggleRow(
            description = "每天固定时刻汇总当天临期 / 已过期的囤货条目，只发一条；仅记生产日期、没有到期日的条目不会误报。",
            checked = enabled,
            onToggle = onToggle,
            switchTag = "expiry_summary_switch",
        )
        if (enabled) {
            PreferenceTimeRow(
                hour = hour,
                minute = minute,
                onSetTime = onSetTime,
                buttonTag = "expiry_summary_time_button",
                confirmTag = "expiry_summary_time_confirm",
                dialogTitle = "选择每日提醒时刻",
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdviceAutoGenerateCard(
    enabled: Boolean,
    hour: Int,
    minute: Int,
    notifyEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onSetTime: (hour: Int, minute: Int) -> Unit,
    onToggleNotify: (Boolean) -> Unit,
) {
    SettingsCard(title = "每日定时自动生成 AI 采购建议") {
        PreferenceToggleRow(
            description = "每天固定时刻比对本地囤货、关注单品与团购活动，确有新变化才生成一次采购建议；没有实质变化不会打扰你。",
            checked = enabled,
            onToggle = onToggle,
            switchTag = "advice_auto_switch",
        )
        if (enabled) {
            PreferenceTimeRow(
                hour = hour,
                minute = minute,
                onSetTime = onSetTime,
                buttonTag = "advice_time_button",
                confirmTag = "advice_time_confirm",
                dialogTitle = "选择每日生成时刻",
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "生成后发送通知",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = notifyEnabled,
                    onCheckedChange = onToggleNotify,
                    modifier = Modifier.testTag("advice_notify_switch"),
                )
            }
        }
    }
}

@Composable
private fun MerchantReminderCard(
    title: String,
    merchants: List<MerchantProfile>,
    scope: String,
    ids: Set<String>,
    onChange: (MerchantReminderScope, Set<String>) -> Unit,
    footer: @Composable () -> Unit = {},
) {
    var picking by remember { mutableStateOf(false) }
    SettingsCard(title) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MerchantReminderScope.entries.forEach { option ->
                val label = when (option) {
                    MerchantReminderScope.OFF -> "不提醒"
                    MerchantReminderScope.ALL_MERCHANTS -> "全部商家"
                    MerchantReminderScope.SELECTED_MERCHANTS -> "指定商家"
                }
                FilterChip(
                    selected = scope == option.name,
                    onClick = {
                        if (option == MerchantReminderScope.SELECTED_MERCHANTS) picking = true
                        else onChange(option, ids)
                    },
                    label = { Text(label) },
                    modifier = Modifier.testTag("$title-$label"),
                )
            }
        }
        if (scope == MerchantReminderScope.SELECTED_MERCHANTS.name) {
            TextButton(onClick = { picking = true }) {
                Text(if (ids.isEmpty()) "未选择商家，暂不提醒" else "已选 ${ids.size} 家，点击修改")
            }
        }
        footer()
    }
    if (!picking) return
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(ids) }
    val visible = merchants.map { it.merchant }.filter { it.name.contains(query.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = { picking = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索商家") },
                    singleLine = true,
                    modifier = Modifier.testTag("reminder_search"),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge { Text("已选 ${selected.size} 家") }
                    TextButton(onClick = { selected = selected + visible.map { it.id } }) { Text("全选") }
                    TextButton(onClick = { selected = emptySet() }) { Text("清空") }
                }
                if (visible.isEmpty()) Text("没有匹配的商家")
                visible.forEach { merchant ->
                    val checked = merchant.id in selected
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked) {
                            selected = if (it) selected + merchant.id else selected - merchant.id
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, onCheckedChange = null)
                        Text(merchant.name, Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onChange(MerchantReminderScope.SELECTED_MERCHANTS, selected)
                picking = false
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = { picking = false }) { Text("取消") } },
    )
}

@Composable
internal fun DeliveryMerchantSettings(
    merchants: List<MerchantProfile>,
    deliveryOverride: (DeliveryReminderKind, String) -> DeliveryReminderOverride,
    onChange: (String, DeliveryReminderKind, DeliveryReminderOverride) -> Unit,
) {
    fun hasOverride(id: String) = DeliveryReminderKind.entries.any { kind ->
        deliveryOverride(kind, id) != DeliveryReminderOverride.FOLLOW_DEFAULT
    }

    val title = "按商家设置配送提醒"
    val overriddenCount = merchants.count { hasOverride(it.merchant.id) }
    var showDialog by remember { mutableStateOf(false) }
    TextButton(
        onClick = { showDialog = true },
        modifier = Modifier.testTag("delivery_merchant_settings_button"),
    ) {
        Text(if (overriddenCount > 0) "$title（已单独配置 $overriddenCount 家）" else title)
    }
    if (!showDialog) return

    var query by remember { mutableStateOf("") }
    var expandedMerchantId by remember { mutableStateOf<String?>(null) }
    val matches = merchants.filter { it.merchant.name.contains(query.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = { showDialog = false },
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().testTag("delivery_merchant_search"),
                    label = { Text("搜索商家") },
                    singleLine = true,
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (matches.isEmpty()) item { Text("没有匹配的商家") }
                    items(matches, key = { it.merchant.id }) { profile ->
                        val merchant = profile.merchant
                        val expanded = expandedMerchantId == merchant.id
                        val overridden = hasOverride(merchant.id)
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                expandedMerchantId = if (expanded) null else merchant.id
                            }.padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(merchant.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Text(if (overridden) "已单独设置" else "跟随默认", style = MaterialTheme.typography.bodySmall)
                        }
                        if (expanded) {
                            DeliveryMerchantOptions(profile, overridden, deliveryOverride, onChange)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showDialog = false }) { Text("完成") } },
    )
}

@Composable
private fun DeliveryMerchantOptions(
    profile: MerchantProfile,
    overridden: Boolean,
    deliveryOverride: (DeliveryReminderKind, String) -> DeliveryReminderOverride,
    onChange: (String, DeliveryReminderKind, DeliveryReminderOverride) -> Unit,
) {
    val merchant = profile.merchant
    Column {
        if (overridden) {
            TextButton(onClick = {
                DeliveryReminderKind.entries.forEach { kind ->
                    onChange(merchant.id, kind, DeliveryReminderOverride.FOLLOW_DEFAULT)
                }
            }) { Text("恢复默认") }
        }
        DeliveryReminderKind.entries.forEach { kind ->
            Text(kind.label, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                DeliveryReminderOverride.entries.forEach { mode ->
                    val label = when (mode) {
                        DeliveryReminderOverride.FOLLOW_DEFAULT -> "跟随默认"
                        DeliveryReminderOverride.ON -> "提醒"
                        DeliveryReminderOverride.OFF -> "不提醒"
                    }
                    FilterChip(
                        selected = deliveryOverride(kind, merchant.id) == mode,
                        onClick = { onChange(merchant.id, kind, mode) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("delivery_${merchant.id}_${kind.name}_${mode.name}"),
                    )
                }
            }
        }
    }
}
