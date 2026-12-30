package com.campuseats.ui.merchant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.capture.GroupListDecision
import com.campuseats.capture.GroupListImportService
import com.campuseats.capture.GroupListPreviewItem
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionEntryDisabledReason
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.storage.previewPublicTemplate
import com.campuseats.ui.components.MerchantSelectorField
import kotlinx.coroutines.launch

/** 预览页单行草稿：勾选、修正会话名、归属商家、是否绑定为发团来源，逐行独立确认。 */
private data class GroupListRowState(
    val selected: Boolean = true,
    val name: String,
    val merchantId: String? = null,
    val bindAsSource: Boolean = true,
    val templateChoice: GroupTemplateChoice? = null,
    val confirmTriggerExpansion: Boolean = false,
)

/**
 * 商家页「从微信群列表截图导入」：复用全局识图策略选图识别，按会话逐行预填候选名，
 * 可勾选 / 改名，逐项选已有商家或快建新商家，并独立确认是否绑定为发团来源。
 * 确认后一次性写入；未勾选、取消或校验失败都不产生商家或来源记录。
 */
@Composable
fun GroupListImportDialog(
    merchants: List<MerchantProfile>,
    recognition: GroupListImportService?,
    photoPort: MealPhotoPort?,
    visionDecision: VisionDecision?,
    onOpenAiSettings: () -> Unit,
    onDismissVisionEntry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onConfirm: (List<GroupListDecision>) -> Unit,
    onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)? = null,
    publicTemplates: Map<String, List<PublicGroupTemplateEntity>> = emptyMap(),
    /** 系统分享 / 路由带入的已选图片 URI；进入表单后直接识别，不要求再次选图。 */
    initialImageUri: String? = null,
    scopedMerchantId: String? = null,
    globalKeywords: StoredKeywordList = StoredKeywordList(),
    defaultTriggerAtAll: Boolean = false,
    existingWatchSources: List<WatchSource> = emptyList(),
    launcher: com.campuseats.core.ExternalLaunchPort? = null,
) {
    fun GroupListRowState.selectedRule(): String? = templateChoice.resolveFor(merchantId, publicTemplates[merchantId].orEmpty())

    val availableMerchants = remember(merchants, scopedMerchantId) {
        if (scopedMerchantId == null) merchants else merchants.filter { it.merchant.id == scopedMerchantId }
    }
    var previewItems by remember { mutableStateOf<List<GroupListPreviewItem>>(emptyList()) }
    var rows by remember { mutableStateOf<List<GroupListRowState>>(emptyList()) }
    var scanBusy by remember { mutableStateOf(false) }
    var imageHint by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun findExistingSource(merchantId: String?, name: String): WatchSource? {
        if (merchantId.isNullOrBlank()) return null
        val key = BoundSourceMatcher.normalizeName(name)
        if (key.isEmpty()) return null
        return existingWatchSources.firstOrNull {
            it.merchantId == merchantId && BoundSourceMatcher.normalizeName(it.sourceName) == key
        }
    }

    fun applyPreview(preview: List<GroupListPreviewItem>) {
        previewItems = preview
        rows = preview.map { item ->
            GroupListRowState(
                name = item.name,
                merchantId = scopedMerchantId ?: item.existingMerchantId,
            )
        }
        error = null
    }

    suspend fun recognizeUri(uri: String) {
        if (photoPort == null || recognition == null) return
        scanBusy = true
        val saved = runCatching { photoPort.importCompressed(uri) }.getOrNull()
        scanBusy = false
        if (saved == null) {
            imageHint = "这张截图读取失败，换一张试试"
            return
        }
        val analysis = recognition.analyze(listOf(saved)).getOrElse {
            imageHint = when (it) {
                is VisionEntryDisabledException ->
                    "AI 识图当前不可用，请去 AI 设置配置或手动添加会话"
                else -> it.message ?: "识别失败"
            }
            return
        }
        analysis.fallbackHint?.let { imageHint = it }
        val preview = recognition.buildPreview(analysis)
        applyPreview(preview)
    }

    val pickScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null || photoPort == null || recognition == null) return@rememberLauncherForActivityResult
        scope.launch { recognizeUri(uri.toString()) }
    }

    LaunchedEffect(initialImageUri) {
        val uri = initialImageUri ?: return@LaunchedEffect
        if (uri.isBlank()) return@LaunchedEffect
        recognizeUri(uri)
    }

    fun updateRow(index: Int, transform: (GroupListRowState) -> GroupListRowState) {
        rows = rows.toMutableList().also { it[index] = transform(it[index]) }
    }

    fun manualRow(): GroupListRowState = GroupListRowState(name = "", merchantId = scopedMerchantId)

    fun submit() {
        val decisions = rows.mapIndexed { index, row ->
            GroupListDecision(
                item = previewItems.getOrElse(index) {
                    GroupListPreviewItem(key = "manual|$index", name = row.name)
                },
                selected = row.selected,
                name = row.name.trim(),
                merchantId = row.merchantId,
                bindAsSource = row.bindAsSource,
                publicTemplateId = row.selectedRule().takeIf { row.bindAsSource },
                confirmTriggerExpansion = row.bindAsSource && row.confirmTriggerExpansion,
            )
        }
        val incomplete = decisions.filter { it.selected && (it.name.isEmpty() || it.merchantId == null) }
        val unconfirmedExpansion = rows.any { row ->
            if (!row.selected || !row.bindAsSource) return@any false
            val templateId = row.selectedRule() ?: return@any false
            val template = publicTemplates[row.merchantId].orEmpty().firstOrNull { it.id == templateId }
                ?: return@any false
            val existing = findExistingSource(row.merchantId, row.name)
            val preview = previewPublicTemplate(existing, template, globalKeywords, existing?.triggerAtAll ?: defaultTriggerAtAll)
            preview.expandsTriggerScope && !row.confirmTriggerExpansion
        }
        when {
            decisions.none { it.selected } -> error = "请至少勾选一个会话"
            incomplete.isNotEmpty() -> error = "请为勾选的会话填写名称并选择归属商家"
            rows.any { row -> row.selected && row.bindAsSource &&
                needsRuleChoice(row.templateChoice, row.merchantId, publicTemplates[row.merchantId].orEmpty())
            } -> error = GROUP_RULE_CHOICE_HINT
            unconfirmedExpansion -> error = "请先确认扩大触发范围后再导入"
            else -> onConfirm(decisions)
        }
    }

    val entryDisabled = visionDecision is VisionDecision.EntryDisabled
    var showVisionGuide by remember { mutableStateOf(false) }
    if (showVisionGuide) {
        val reason = (visionDecision as? VisionDecision.EntryDisabled)?.reason
            ?: VisionEntryDisabledReason.NOT_CONFIGURED
        com.campuseats.ui.components.VisionEntryGuidanceDialog(
            reason = reason,
            onOpenSettings = onOpenAiSettings,
            onDismiss = { showVisionGuide = false },
            onDontShowAgain = onDismissVisionEntry,
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从微信群列表截图导入") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (launcher != null) {
                    var status by remember { mutableStateOf("只复制提示词，不发送图片。请先遮挡头像、私聊和无关信息。") }
                    TextButton(onClick = {
                        status = runCatching {
                            launcher.copyToClipboard(
                                "群列表识别",
                                "请从我提供的截图中提取餐饮团购微信群名，每行一个，保留原文和编号。" +
                                    "不要输出聊天预览、联系人、时间、未读数或导航文字。看不清的内容不要猜测。",
                            )
                            "已复制，可自行交给 AI 处理并核对群名"
                        }.getOrDefault("复制失败，请重试")
                    }) { Text("复制群列表识别提示词") }
                    Text(status, style = MaterialTheme.typography.bodySmall)
                }
                if (recognition != null && photoPort != null && visionDecision !is VisionDecision.EntryHidden) {
                    OutlinedButton(
                        onClick = {
                            if (entryDisabled || visionDecision == null) showVisionGuide = true
                            else pickScreenshot.launch("image/*")
                        },
                        enabled = !scanBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_list_scan"),
                    ) {
                        Text(
                            when {
                                scanBusy -> "识别中…"
                                entryDisabled -> "识图暂不可用，点击查看配置"
                                else -> "从截图识别群列表"
                            }
                        )
                    }
                    when (visionDecision) {
                        is VisionDecision.EntryDisabled -> {
                            Text(
                                visionDecision.reason.disabledMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = { showVisionGuide = true },
                                modifier = Modifier.testTag("group_list_open_ai_settings"),
                            ) { Text("去 AI 设置配置") }
                        }
                        null, VisionDecision.EntryHidden, is VisionDecision.DirectUpload -> Unit
                    }
                    imageHint?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }

                if (rows.isEmpty()) {
                    Text(
                        "选图后会话名会逐行列在这里；也可以点下方 ＋ 添加会话手填。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                rows.forEachIndexed { index, row ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_list_row_$index"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = row.selected,
                                onClick = { updateRow(index) { it.copy(selected = !it.selected) } },
                                label = { Text("纳入") },
                                modifier = Modifier.testTag("group_list_check_$index"),
                            )
                            OutlinedTextField(
                                value = row.name,
                                onValueChange = {
                                    updateRow(index) { r -> r.copy(name = it, confirmTriggerExpansion = false) }
                                    error = null
                                },
                                label = { Text("会话 / 群名") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("group_list_name_$index"),
                            )
                        }
                        if (scopedMerchantId == null) {
                            MerchantSelectorField(
                                merchants = availableMerchants,
                                selectedMerchantId = row.merchantId,
                                label = "归属商家",
                                onSelect = { id ->
                                    updateRow(index) { r ->
                                        r.copy(
                                            merchantId = id,
                                            templateChoice = null,
                                            confirmTriggerExpansion = false,
                                        )
                                    }
                                },
                                quickCreate = onQuickCreateMerchant,
                                tagPrefix = "group_list_merchant_$index",
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Switch(
                                checked = row.bindAsSource,
                                onCheckedChange = { checked -> updateRow(index) { r -> r.copy(bindAsSource = checked, confirmTriggerExpansion = false) } },
                                modifier = Modifier.testTag("group_list_bind_$index"),
                            )
                            Text(
                                "绑定为发团来源",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (row.bindAsSource) {
                            val templates = publicTemplates[row.merchantId].orEmpty()
                                .filter { it.merchantId == row.merchantId }
                            val existingSource = findExistingSource(row.merchantId, row.name)
                            if (templates.isNotEmpty()) PublicTemplatePicker(
                                templates = templates,
                                selectedId = row.selectedRule(),
                                declined = row.templateChoice == GroupTemplateChoice(null),
                                onSelect = { id ->
                                    updateRow(index) { r ->
                                        r.copy(
                                            templateChoice = GroupTemplateChoice(id),
                                            confirmTriggerExpansion = false,
                                        )
                                    }
                                    error = null
                                },
                                tagPrefix = "group_list_template_$index",
                                globalKeywords = globalKeywords,
                                existingSource = existingSource,
                                defaultTriggerAtAll = existingSource?.triggerAtAll ?: defaultTriggerAtAll,
                                confirmTriggerExpansion = row.confirmTriggerExpansion,
                                onConfirmTriggerExpansionChange = { confirmed ->
                                    updateRow(index) { r -> r.copy(templateChoice = GroupTemplateChoice(row.selectedRule()), confirmTriggerExpansion = confirmed) }
                                    error = null
                                },
                            )
                        }
                    }
                }

                TextButton(
                    onClick = { rows = rows + manualRow() },
                    modifier = Modifier.testTag("group_list_add_row"),
                ) { Text("＋ 添加会话") }
            }
        },
        confirmButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                error?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("group_list_error"),
                    )
                }
                TextButton(
                    onClick = ::submit,
                    modifier = Modifier.testTag("group_list_confirm"),
                ) { Text("确认导入") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("group_list_cancel")) {
                Text("取消")
            }
        },
    )
}
