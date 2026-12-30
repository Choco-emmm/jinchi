package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.PublicTemplateMergePreview
import com.campuseats.storage.WatchSource
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.storage.effectiveOpenWords
import com.campuseats.storage.parsedTriggerAttachments
import com.campuseats.storage.previewPublicTemplate

/** null choice is untouched. A choice with a null id explicitly declines reuse. */
internal data class GroupTemplateChoice(val id: String?)

internal fun defaultGroupTemplateId(merchantId: String?, templates: List<PublicGroupTemplateEntity>): String? =
    templates.singleOrNull { it.merchantId == merchantId && formatTemplateRuleLines(it).isNotEmpty() }?.id

internal fun needsRuleChoice(
    choice: GroupTemplateChoice?,
    merchantId: String?,
    templates: List<PublicGroupTemplateEntity>,
): Boolean = choice == null && templates.count {
    it.merchantId == merchantId && formatTemplateRuleLines(it).isNotEmpty()
} > 1

internal const val GROUP_RULE_CHOICE_HINT = "有多份食单规则，请选一份或选择不套用"

internal fun GroupTemplateChoice?.resolveFor(merchantId: String?, templates: List<PublicGroupTemplateEntity>): String? =
    if (this == null) defaultGroupTemplateId(merchantId, templates)
    else id?.takeIf { key -> templates.any { it.merchantId == merchantId && it.id == key } }

internal fun formatTemplateRuleLines(template: PublicGroupTemplateEntity): List<String> = buildList {
    val open = template.effectiveOpenWords()
    if (open.isNotEmpty()) add("开团词：${open.joinToString("、")}")
    if (template.keywordList.stop.isNotEmpty()) add("停接词：${template.keywordList.stop.joinToString("、")}")
    if (template.keywordList.block.isNotEmpty()) add("屏蔽词：${template.keywordList.block.joinToString("、")}")
    if (template.triggerAtAll) add("@所有人：开启")
    val attachments = template.parsedTriggerAttachments()
    if (attachments.isNotEmpty()) add("附件条件：${attachments.joinToString("、") { it.displayName }}")
}

internal fun formatTriggerExpansionItems(preview: PublicTemplateMergePreview): List<String> = buildList {
    if (preview.openAdditions.isNotEmpty()) add("新增开团词（${preview.openAdditions.joinToString("、")}）")
    if (preview.enablesTriggerAtAll) add("开启 @所有人")
    if (preview.attachmentAdditions.isNotEmpty()) {
        add("新增附件条件（${preview.attachmentAdditions.joinToString("、") { it.displayName }}）")
    }
}

@Composable
internal fun PublicTemplatePreviewCard(
    preview: PublicTemplateMergePreview,
    isNewSource: Boolean,
    modifier: Modifier = Modifier,
) {
    val ruleLines = remember(preview.template) { formatTemplateRuleLines(preview.template) }
    val expansionItems = remember(preview) { formatTriggerExpansionItems(preview) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "参考模板：${preview.template.referenceName}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (ruleLines.isEmpty()) {
                Text(
                    text = "此参考规则没有额外词表或触发条件",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                ruleLines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (preview.preservedExcludedWords.isNotEmpty()) {
                Text(
                    text = "已保留明确排除词：${preview.preservedExcludedWords.joinToString("、")}（不会重新加入）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (preview.preservedTriggerSenders.isNotEmpty()) {
                Text(
                    text = "保留本群发送人限制：${preview.preservedTriggerSenders.joinToString("、")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (isNewSource) {
                    "新群从纯本地识别开始，不自动绑定参考群名，也不继承 AI 授权。"
                } else {
                    "保留原有识别模式（${preview.resultingParseMode.displayName}）与授权设置。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!isNewSource && !preview.hasChanges) {
                Text(
                    text = "当前群已包含此模板中的全部允许规则，重复套用不会产生重复项。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (preview.expandsTriggerScope && expansionItems.isNotEmpty()) {
                Text(
                    text = "扩大触发范围：${expansionItems.joinToString("；")}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.error,
                )
                if (!isNewSource && preview.resultingParseMode == ParseMode.AI_ENHANCED) {
                    Text(
                        text = "本群已开启智能增强，扩大触发范围后命中以上条件的消息将参与识别。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PublicTemplatePicker(
    templates: List<PublicGroupTemplateEntity>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    tagPrefix: String,
    globalKeywords: StoredKeywordList = StoredKeywordList(),
    existingSource: WatchSource? = null,
    defaultTriggerAtAll: Boolean = false,
    confirmTriggerExpansion: Boolean = false,
    onConfirmTriggerExpansionChange: ((Boolean) -> Unit)? = null,
    declined: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = templates.firstOrNull { it.id == selectedId }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.testTag("${tagPrefix}_select"),
        ) {
            Text(when {
                selected != null -> "使用规则 · ${selected.referenceName}"
                declined -> "不套用参考规则"
                templates.size > 1 -> "选择食单规则或不套用"
                else -> "选用参考规则（可选）"
            })
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("不套用参考规则") },
                onClick = {
                    onSelect(null)
                    expanded = false
                },
                modifier = Modifier.testTag("${tagPrefix}_option_none"),
            )
            templates.forEach { template ->
                DropdownMenuItem(
                    text = { Text(template.referenceName) },
                    onClick = {
                        onSelect(template.id)
                        expanded = false
                    },
                    modifier = Modifier.testTag("${tagPrefix}_option_${template.id}"),
                )
            }
        }
        selected?.let { template ->
            val preview = remember(template, existingSource, globalKeywords, defaultTriggerAtAll) {
                previewPublicTemplate(existingSource, template, globalKeywords, defaultTriggerAtAll)
            }
            if (preview.expandsTriggerScope && onConfirmTriggerExpansionChange != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Checkbox(
                        checked = confirmTriggerExpansion,
                        onCheckedChange = onConfirmTriggerExpansionChange,
                        modifier = Modifier.testTag("${tagPrefix}_confirm_expand"),
                    )
                    Text(
                        text = "确认扩大触发范围",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            PublicTemplatePreviewCard(
                preview = preview,
                isNewSource = existingSource == null,
                modifier = Modifier.testTag("${tagPrefix}_preview"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MerchantReferenceRulesCard(
    merchantId: String,
    templates: List<PublicGroupTemplateEntity>,
    watchSources: List<WatchSource>,
    onOpenNotificationWizard: (() -> Unit)?,
    onOpenGroupListImport: (() -> Unit)?,
    onOpenManualBind: () -> Unit,
    onOpenApplyToExisting: (WatchSource?) -> Unit,
) {
    if (templates.isEmpty()) return
    var skipped by remember(merchantId) { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("detail_reference_rules_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "同学分享的参考规则（${templates.size}）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (skipped && watchSources.isEmpty()) {
                Text(
                    text = "已保存规则，进群后再关联。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("detail_reference_rules_skipped_hint"),
                )
                TextButton(
                    onClick = { skipped = false },
                    modifier = Modifier.testTag("detail_resume_template_bind"),
                ) {
                    Text("继续绑定并选用")
                }
                return@Column
            }

            Text(
                text = "群名不同也能用。选择自己加入的群，多个群可以分别关联。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            templates.forEachIndexed { index, template ->
                if (index > 0) HorizontalDivider()
                val lines = remember(template) { formatTemplateRuleLines(template) }
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.testTag("detail_reference_template_$index"),
                ) {
                    Text(
                        text = template.referenceName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = lines.ifEmpty { listOf("无额外词表或触发条件") }.joinToString("；"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (watchSources.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = { onOpenApplyToExisting(null) },
                        modifier = Modifier.testTag("detail_apply_template_existing"),
                    ) {
                        Text("给已有群补套规则")
                    }
                }
                if (onOpenNotificationWizard != null) {
                    OutlinedButton(
                        onClick = onOpenNotificationWizard,
                        modifier = Modifier.testTag("detail_bind_from_notifications"),
                    ) {
                        Text("从最近通知选群")
                    }
                }
                if (onOpenGroupListImport != null) {
                    OutlinedButton(
                        onClick = onOpenGroupListImport,
                        modifier = Modifier.testTag("detail_bind_from_screenshot"),
                    ) {
                        Text("从群列表截图绑定")
                    }
                }
                OutlinedButton(
                    onClick = onOpenManualBind,
                    modifier = Modifier.testTag("detail_bind_manual_with_template"),
                ) {
                    Text(if (watchSources.isEmpty()) "手动绑定群" else "绑定新群")
                }
                if (watchSources.isEmpty()) {
                    TextButton(
                        onClick = { skipped = true },
                        modifier = Modifier.testTag("detail_skip_template_bind"),
                    ) {
                        Text("暂未进群，先跳过")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ApplyPublicTemplateDialog(
    watchSources: List<WatchSource>,
    initialSourceId: String?,
    templates: List<PublicGroupTemplateEntity>,
    globalKeywords: StoredKeywordList,
    onDismiss: () -> Unit,
    onConfirm: (sourceId: String, templateId: String, confirmTriggerExpansion: Boolean) -> Unit,
) {
    var selectedSourceId by remember(watchSources, initialSourceId) {
        mutableStateOf(
            initialSourceId?.takeIf { id -> watchSources.any { it.id == id } }
                ?: watchSources.singleOrNull()?.id,
        )
    }
    var selectedTemplateId by remember(templates) {
        mutableStateOf(defaultGroupTemplateId(templates.firstOrNull()?.merchantId, templates))
    }
    var confirmExpansion by remember(selectedSourceId, selectedTemplateId) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val selectedSource = watchSources.firstOrNull { it.id == selectedSourceId }
    val selectedTemplate = templates.firstOrNull { it.id == selectedTemplateId }
    val preview = remember(selectedSource, selectedTemplate, globalKeywords) {
        if (selectedSource != null && selectedTemplate != null) {
            previewPublicTemplate(selectedSource, selectedTemplate, globalKeywords, selectedSource.triggerAtAll)
        } else {
            null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("apply_template_dialog"),
        title = { Text("给已有群补套参考规则") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "选择目标发团来源",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        watchSources.forEach { source ->
                            FilterChip(
                                selected = source.id == selectedSourceId,
                                onClick = {
                                    selectedSourceId = source.id
                                    error = null
                                },
                                label = { Text(source.sourceName) },
                                modifier = Modifier.testTag("apply_template_source_${source.id}"),
                            )
                        }
                    }

                    Text(
                        text = "选择当前商家的参考规则",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        templates.forEach { template ->
                            FilterChip(
                                selected = template.id == selectedTemplateId,
                                onClick = {
                                    selectedTemplateId = template.id
                                    error = null
                                },
                                label = { Text(template.referenceName) },
                                modifier = Modifier.testTag("apply_template_option_${template.id}"),
                            )
                        }
                    }

                    preview?.let { currentPreview ->
                        PublicTemplatePreviewCard(
                            preview = currentPreview,
                            isNewSource = false,
                            modifier = Modifier.testTag("apply_template_preview"),
                        )
                    }
                }
                if (preview?.expandsTriggerScope == true) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = confirmExpansion,
                            onCheckedChange = {
                                confirmExpansion = it
                                error = null
                            },
                            modifier = Modifier.testTag("apply_template_confirm_expand"),
                        )
                        Text(
                            text = "确认扩大触发范围",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("apply_template_error"),
                    )
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    val source = selectedSource
                    val template = selectedTemplate
                    val currentPreview = preview
                    when {
                        source == null || template == null || currentPreview == null ->
                            error = "请选择目标群与参考规则"
                        currentPreview.expandsTriggerScope && !confirmExpansion ->
                            error = "请先确认扩大触发范围后再套用"
                        else -> onConfirm(source.id, template.id, confirmExpansion)
                    }
                },
                modifier = Modifier.testTag("apply_template_confirm"),
            ) {
                Text("确认套用")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("apply_template_cancel"),
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
internal fun ManageMerchantGroupsDialog(
    sources: List<WatchSource>,
    hasRules: Boolean,
    onEdit: (WatchSource) -> Unit,
    onApply: (WatchSource) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("维护群关联") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "原群改名了？按微信通知里的名称修改。换了群或加入多个群，可以另加关联。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                sources.forEach { source ->
                    HorizontalDivider()
                    Text(source.sourceName, fontWeight = FontWeight.Bold)
                    Row {
                        TextButton(
                            onClick = { onEdit(source) },
                            modifier = Modifier.testTag("detail_correct_source_${source.id}"),
                        ) { Text("核对名称") }
                        if (hasRules && source.sourceType == com.campuseats.parser.WatchSourceType.GROUP_CHAT) {
                            TextButton(
                                onClick = { onApply(source) },
                                modifier = Modifier.testTag("detail_reuse_rule_${source.id}"),
                            ) { Text("补充食单规则") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = onAdd, modifier = Modifier.testTag("detail_link_another_group")) {
                Text("关联新群")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
