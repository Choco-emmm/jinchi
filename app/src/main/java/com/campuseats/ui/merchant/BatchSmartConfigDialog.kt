package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.capture.SourceSmartConfigPlan
import com.campuseats.capture.SourceSmartConfigResult
import com.campuseats.core.AppContainer
import com.campuseats.storage.WatchSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 批量智能配置的单个商家待分析目标（取样本最多的已绑定群来源）。 */
internal data class BatchSmartConfigTarget(
    val merchantId: String,
    val merchantName: String,
    val source: WatchSource,
    val sampleCount: Int,
)

/**
 * 一键批量智能配置弹窗：
 * 1. 依次分析所有攒够通知样本的商家，展示进度并支持随时取消；
 * 2. 汇总所有有建议项的商家，在一个确认清单里勾选后统一应用；
 * 3. 已完成配置或判定无需调整的商家自动标记已处理，商家库提示条随之消失。
 */
@Composable
internal fun BatchSmartConfigDialog(
    container: AppContainer,
    targets: List<BatchSmartConfigTarget>,
    onDismiss: () -> Unit,
    onCompleted: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val preferences by remember(container) {
        container.preferencesRepository.observePreferences()
    }.collectAsState(initial = null)

    var analyzing by remember(targets) { mutableStateOf(true) }
    var currentIndex by remember(targets) { mutableIntStateOf(0) }
    var plans by remember(targets) { mutableStateOf<List<SourceSmartConfigPlan>>(emptyList()) }
    var optimalNames by remember(targets) { mutableStateOf<List<String>>(emptyList()) }
    var failedNames by remember(targets) { mutableStateOf<List<String>>(emptyList()) }
    var selectedByMerchant by remember(targets) { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var saving by remember { mutableStateOf(false) }
    var confirmAiConsent by remember { mutableStateOf(false) }

    LaunchedEffect(targets) {
        val collectedPlans = mutableListOf<SourceSmartConfigPlan>()
        val collectedOptimal = mutableListOf<String>()
        val collectedOptimalIds = mutableListOf<String>()
        val collectedFailed = mutableListOf<String>()

        for ((index, target) in targets.withIndex()) {
            currentIndex = index
            val result = try {
                container.sourceSmartConfigService.analyze(target.merchantId, target.source.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                SourceSmartConfigResult.Failed
            }
            when (result) {
                is SourceSmartConfigResult.Success -> {
                    if (result.plan.items.isEmpty()) {
                        collectedOptimal += target.merchantName
                        collectedOptimalIds += target.merchantId
                    } else {
                        collectedPlans += result.plan
                    }
                }
                SourceSmartConfigResult.NotConfigured,
                SourceSmartConfigResult.NoSamples,
                SourceSmartConfigResult.Failed -> {
                    collectedFailed += target.merchantName
                }
            }
        }
        if (collectedOptimalIds.isNotEmpty()) {
            container.preferencesRepository.dismissSmartConfigAll(collectedOptimalIds)
        }
        plans = collectedPlans
        optimalNames = collectedOptimal
        failedNames = collectedFailed
        selectedByMerchant = collectedPlans.associate { plan ->
            plan.merchant.id to plan.items.filter { it.defaultSelected }.map { it.id }.toSet()
        }
        analyzing = false
    }

    fun executeApply(aiConsent: Boolean) {
        if (saving) return
        saving = true
        scope.launch {
            var appliedMerchants = 0
            var appliedItems = 0
            var failedApply = 0
            val dismissedIds = mutableListOf<String>()
            try {
                for (plan in plans) {
                    val chosen = selectedByMerchant[plan.merchant.id].orEmpty()
                    if (chosen.isEmpty()) continue
                    try {
                        val needsAi = "source" in chosen && plan.sourceSuggestion?.parseMode?.usesAi == true
                        container.sourceSmartConfigApplier.apply(
                            plan = plan,
                            selectedIds = chosen,
                            aiConsent = aiConsent && needsAi,
                        )
                        appliedMerchants++
                        appliedItems += chosen.size
                        dismissedIds += plan.merchant.id
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failedApply++
                    }
                }
                if (dismissedIds.isNotEmpty()) {
                    container.preferencesRepository.dismissSmartConfigAll(dismissedIds)
                }
                val summary = buildString {
                    append("已为 $appliedMerchants 家商家应用 $appliedItems 项智能配置")
                    if (failedApply > 0) append("（$failedApply 家保存失败）")
                }
                onCompleted(summary)
            } finally {
                saving = false
            }
        }
    }

    if (analyzing) {
        val currentTarget = targets.getOrNull(currentIndex)
        val progress = if (targets.isEmpty()) 1f else (currentIndex.toFloat() / targets.size).coerceIn(0f, 1f)
        AlertDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag("batch_smart_config_progress_dialog"),
            title = { Text("一键智能配置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (currentTarget != null) {
                            "正在分析 ${currentIndex + 1}/${targets.size}：${currentTarget.merchantName}…"
                        } else {
                            "正在汇总分析结果…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "分析会将近期通知在本机脱敏后发给你的模型，确认后才会保存。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
            },
        )
        return
    }

    val totalSelected = selectedByMerchant.values.sumOf { it.size }
    val aiUpgradeSources = plans.mapNotNull { plan ->
        val chosen = selectedByMerchant[plan.merchant.id].orEmpty()
        val mode = plan.sourceSuggestion?.parseMode?.takeIf { "source" in chosen && it.usesAi }
        if (mode != null) "${plan.source.sourceName}（${mode.displayName}）" else null
    }

    if (confirmAiConsent && aiUpgradeSources.isNotEmpty()) {
        val prefs = preferences
        val service = prefs?.l2BaseUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() }
            ?: "模型设置中指定的服务"
        val privacy = if (prefs?.aiRedactBeforeSend != false) "已开启脱敏" else "已关闭脱敏，将发送原文"
        AlertDialog(
            onDismissRequest = { if (!saving) confirmAiConsent = false },
            modifier = Modifier.testTag("batch_smart_config_ai_consent"),
            title = { Text("确认开启 AI 群消息识别？") },
            text = {
                Text(
                    "以下来源将切换为 AI 识别：${aiUpgradeSources.joinToString("、")}。\n\n" +
                        "开启后，对应群聊的通知正文与关联上下文会发送至 $service（$privacy）。" +
                        "随时可在群消息识别中改回本地识别。",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmAiConsent = false
                        executeApply(aiConsent = true)
                    },
                    enabled = !saving,
                ) { Text("同意并应用") }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmAiConsent = false },
                    enabled = !saving,
                ) { Text("返回修改") }
            },
        )
        return
    }

    if (plans.isEmpty()) {
        val message = buildString {
            if (optimalNames.isNotEmpty()) {
                append("${optimalNames.size} 家商家当前配置已合适，无需调整。")
            }
            if (failedNames.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("${failedNames.size} 家分析失败或暂无可用样本：${failedNames.joinToString("、")}。")
            }
            if (isEmpty()) append("当前没有可应用的智能配置建议。")
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag("batch_smart_config_empty_dialog"),
            title = { Text("分析完成") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("知道了") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        modifier = Modifier.testTag("batch_smart_config_review_dialog"),
        title = { Text("一键配置预览（${plans.size} 家）") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (optimalNames.isNotEmpty() || failedNames.isNotEmpty()) {
                    val notes = buildList {
                        if (optimalNames.isNotEmpty()) add("${optimalNames.size} 家无需调整")
                        if (failedNames.isNotEmpty()) add("${failedNames.size} 家分析失败")
                    }.joinToString(" · ")
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                plans.forEachIndexed { idx, plan ->
                    if (idx > 0) HorizontalDivider()
                    val merchantId = plan.merchant.id
                    val chosen = selectedByMerchant[merchantId].orEmpty()
                    Text(
                        text = "${plan.merchant.name} · ${plan.source.sourceName}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    plan.items.forEach { item ->
                        val checked = item.id in chosen
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = checked,
                                    enabled = !saving,
                                    role = Role.Checkbox,
                                ) { on ->
                                    val next = if (on) chosen + item.id else chosen - item.id
                                    selectedByMerchant = selectedByMerchant + (merchantId to next)
                                }
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Column {
                                if (item.hasConflict) {
                                    Text(
                                        text = "勾选将替换原值",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    Text(
                                        text = if (item.title == "预订窗口") {
                                            "${item.title}：${item.suggestion}"
                                        } else {
                                            "${item.title}：${item.original} → ${item.suggestion}"
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                } else {
                                    Text(
                                        text = "${item.title}：${item.suggestion}",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                item.reason?.takeIf { it.isNotBlank() }?.let { reason ->
                                    Text(
                                        text = reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (aiUpgradeSources.isNotEmpty()) {
                        confirmAiConsent = true
                    } else {
                        executeApply(aiConsent = false)
                    }
                },
                enabled = !saving && totalSelected > 0,
                modifier = Modifier.testTag("batch_smart_config_apply"),
            ) {
                Text(if (saving) "保存中…" else "一键应用（$totalSelected 项）")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !saving,
            ) { Text("取消") }
        },
    )
}
