package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.capture.MessageTrialAnalyzer
import com.campuseats.capture.MessageTrialResult
import com.campuseats.storage.MealBookingWindow
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.WatchSource
import com.campuseats.ui.components.MerchantSelectorField
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * B16 识别试跑对话框（spec 第 126 / 127 条）。
 *
 * 粘贴开团 / 停接 / 截单 / 配送 / 闲聊消息后，用本地规则给出匹配商家、消息类型、
 * 适用日期、餐次与时刻等只读预览。试跑全程不写库、不建活动、不发提醒；摘要中的商家
 * 允许人工改选确认。样本不足时展示「等待首次消息」。
 */
@Composable
fun MessageTrialDialog(
    merchants: List<MerchantProfile>,
    source: WatchSource? = null,
    onDismiss: () -> Unit,
) {
    val analyzer = remember { MessageTrialAnalyzer() }
    var draft by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<MessageTrialResult?>(null) }
    var selectedMerchantId by remember { mutableStateOf<String?>(null) }

    fun runTrial() {
        result = analyzer.analyze(
            text = draft,
            merchants = merchants,
            sourceName = source?.sourceName,
            sourceType = source?.sourceType,
            groupKeywords = source?.keywordList,
        )
        selectedMerchantId = result?.matchedMerchantId
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("识别试跑") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("粘贴群消息") },
                    placeholder = { Text("如：明天午餐开团，12:00 截单") },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("trial_input"),
                )

                val current = result
                when {
                    current == null -> TrialWaitingHint()
                    current.insufficient -> TrialInsufficient()
                    else -> TrialResult(
                        result = current,
                        merchants = merchants,
                        selectedMerchantId = selectedMerchantId,
                        onSelectMerchant = { selectedMerchantId = it },
                    )
                }

                Text(
                    "试跑仅作本地规则预览，不会创建活动、不发送提醒；不触发 AI 外发。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("trial_note"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { runTrial() },
                modifier = Modifier.testTag("trial_run"),
            ) { Text("试跑识别") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun TrialWaitingHint() {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("trial_waiting"),
    ) {
        Text(
            "等待首次消息",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun TrialInsufficient() {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("trial_insufficient"),
    ) {
        Text(
            "样本不足：等待首次可识别消息",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun TrialResult(
    result: MessageTrialResult,
    merchants: List<MerchantProfile>,
    selectedMerchantId: String?,
    onSelectMerchant: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "类型：${result.type.displayName}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            modifier = Modifier.testTag("trial_type"),
        )

        MerchantSelectorField(
            merchants = merchants,
            selectedMerchantId = selectedMerchantId,
            label = "匹配商家（可改选确认）",
            onSelect = { onSelectMerchant(it) },
            tagPrefix = "trial_merchant",
            modifier = Modifier.testTag("trial_merchant_selector"),
        )

        if (result.matchTierLabel != null) {
            Text(
                "匹配方式：${result.matchTierLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("trial_slots")) {
            if (result.slots.isEmpty()) {
                Text(
                    "未解析到适用日期 / 餐次 / 时刻",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                result.slots.forEachIndexed { index, slot ->
                    val date = slot.dateEpochDay?.let { epochDay ->
                        LocalDate.ofEpochDay(epochDay).format(DAY_LABEL)
                    }
                    val parts = buildList {
                        if (!date.isNullOrBlank()) add(date)
                        if (!slot.mealSlotLabel.isNullOrBlank()) add(slot.mealSlotLabel)
                        MealBookingWindow.formatMinute(slot.openMinuteOfDay).takeIf { it.isNotBlank() }?.let { add("开团 $it") }
                        MealBookingWindow.formatMinute(slot.cutoffMinuteOfDay).takeIf { it.isNotBlank() }?.let { add("截单 $it") }
                        MealBookingWindow.formatMinute(slot.pickupMinuteOfDay).takeIf { it.isNotBlank() }?.let { add("取餐 $it") }
                    }
                    Text(
                        parts.joinToString(" · ").ifEmpty { "时刻待定" },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("trial_slot_$index"),
                    )
                }
            }
        }

        if (result.evidence.isNotBlank()) {
            Text(
                "线索：${result.evidence}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val DAY_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日")
