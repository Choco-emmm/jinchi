package com.campuseats.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.GroupListSourceDraft
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.ui.theme.ToastCocoa
import com.campuseats.ui.theme.ToastOrange
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 批量/单店推荐关联微信群对话框（U04 · Q51–Q52）。
 *
 * - 高匹配项可批量勾选确认（显式点击确认前绝不绑定）；
 * - 同名、多候选或相近群名逐条手选，绝不预选；
 * - 权限失效或无候选时清晰提示原因，并始终保留手动填群名入口；
 * - 文案严禁使用日式角括号。
 */
@Composable
internal fun GroupLinkRecommendationDialog(
    unlinkedMerchants: List<ImportedMerchantItem>,
    recommendations: List<MerchantGroupLinkRecommendation>,
    allAuthorizedCandidates: List<RecommendedGroupCandidate>,
    hasNotificationAccess: Boolean,
    zoneId: ZoneId,
    scopedMerchantId: String? = null,
    submitting: Boolean = false,
    publicTemplates: Map<String, List<PublicGroupTemplateEntity>>? = emptyMap(),
    globalKeywords: StoredKeywordList = StoredKeywordList(),
    defaultTriggerAtAll: Boolean = false,
    onConfirm: (recommendedDrafts: List<GroupListSourceDraft>, manualDrafts: List<GroupListSourceDraft>) -> Unit,
    onOpenScreenshotImport: ((String?) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val scopedMerchant = remember(unlinkedMerchants, scopedMerchantId) {
        scopedMerchantId?.let { id -> unlinkedMerchants.firstOrNull { it.localId == id } }
    }
    val visibleRecommendations = remember(recommendations, scopedMerchantId) {
        if (scopedMerchantId == null) recommendations
        else recommendations.filter { it.merchant.localId == scopedMerchantId }
    }
    val highItems = remember(visibleRecommendations) {
        visibleRecommendations.filter { it.confidence == GroupMatchConfidence.HIGH }
    }
    val ambiguousItems = remember(visibleRecommendations) {
        visibleRecommendations.filter { it.confidence == GroupMatchConfidence.AMBIGUOUS }
    }

    // 高匹配默认勾选，用户可随时取消；歧义项绝不预选。
    var selectedHighIds by remember(highItems) {
        mutableStateOf(highItems.map { it.merchant.localId }.toSet())
    }
    var selectedAmbiguous by remember(ambiguousItems) {
        mutableStateOf(emptyMap<String, String>())
    }
    // 单店模式且无推荐命中时，允许直接从全部已授权群里手选。
    var selectedFallbackGroup by remember(scopedMerchantId) { mutableStateOf<String?>(null) }

    var manualExpanded by remember(hasNotificationAccess, visibleRecommendations, scopedMerchantId) {
        mutableStateOf(!hasNotificationAccess || visibleRecommendations.isEmpty() || scopedMerchantId != null && allAuthorizedCandidates.isEmpty())
    }
    var manualMerchantId by remember(unlinkedMerchants, scopedMerchantId) {
        mutableStateOf(scopedMerchantId ?: unlinkedMerchants.firstOrNull()?.localId)
    }
    var manualGroupName by remember { mutableStateOf("") }

    // A typed group replaces the suggested group for this merchant, even when preselected.
    val manualTrimmed = manualGroupName.trim()
    val manualTarget = manualMerchantId?.takeIf { id ->
        manualTrimmed.isNotEmpty() && unlinkedMerchants.any { it.localId == id }
    }
    val recommendedDrafts = buildList<GroupListSourceDraft> {
        if (!hasNotificationAccess) return@buildList
        highItems.forEach { rec ->
            if (rec.merchant.localId in selectedHighIds) {
                rec.candidates.firstOrNull()?.let { candidate ->
                    add(GroupListSourceDraft(merchantId = rec.merchant.localId, sourceName = candidate.groupName))
                }
            }
        }
        ambiguousItems.forEach { rec ->
            val picked = selectedAmbiguous[rec.merchant.localId]
            if (!picked.isNullOrBlank()) {
                add(GroupListSourceDraft(merchantId = rec.merchant.localId, sourceName = picked))
            }
        }
        if (scopedMerchant != null && visibleRecommendations.isEmpty() && !selectedFallbackGroup.isNullOrBlank()) {
            add(GroupListSourceDraft(merchantId = scopedMerchant.localId, sourceName = selectedFallbackGroup!!))
        }
    }.filterNot { it.merchantId == manualTarget }
    val manualDraft = manualTarget?.let { GroupListSourceDraft(it, manualTrimmed) }
    val targets = recommendedDrafts + listOfNotNull(manualDraft)
    var choices by remember(publicTemplates, globalKeywords, defaultTriggerAtAll, scopedMerchantId) {
        mutableStateOf(emptyMap<String, GroupRuleChoice>())
    }
    val bindings = remember(targets, publicTemplates, choices, globalKeywords, defaultTriggerAtAll) {
        targets.map { draft ->
            draft.withGroupRule(
                publicTemplates?.get(draft.merchantId).orEmpty(),
                choices[draft.merchantId], globalKeywords, defaultTriggerAtAll,
            )
        }
    }
    val totalSelectedCount = bindings.size
    val pendingRules = bindings.count { it.needsChoice || it.needsExpansionConsent }
    val ruleCount = bindings.count { it.draft.publicTemplateId != null }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("group_link_recommendation_dialog"),
        title = {
            Text(
                if (scopedMerchant != null) "关联 ${scopedMerchant.name} 的群" else "确认关联微信群",
                fontWeight = FontWeight.Black,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "仅使用本机已授权的活跃通知与收件箱群名，不会读取聊天记录，确认前不会绑定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (!hasNotificationAccess) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .testTag("group_link_no_permission_banner"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.NotificationsOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "通知权限未开启或已失效，暂不显示自动推荐候选。你仍可手动填写群名。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    if (highItems.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().testTag("group_link_high_section"),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "高匹配 · ${highItems.size} 家",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                val allSelected = selectedHighIds.size == highItems.size
                                TextButton(
                                    onClick = {
                                        selectedHighIds = if (allSelected) emptySet()
                                        else highItems.map { it.merchant.localId }.toSet()
                                    },
                                    modifier = Modifier.testTag("group_link_toggle_all_high"),
                                ) {
                                    Text(if (allSelected) "取消全选" else "全选高匹配")
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            highItems.forEach { rec ->
                                val candidate = rec.candidates.firstOrNull() ?: return@forEach
                                val checked = rec.merchant.localId in selectedHighIds && rec.merchant.localId != manualTarget
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = rec.merchant.localId != manualTarget) {
                                            selectedHighIds = if (checked) selectedHighIds - rec.merchant.localId
                                            else selectedHighIds + rec.merchant.localId
                                        }
                                        .padding(vertical = 8.dp)
                                        .testTag("group_link_high_row_${rec.merchant.localId}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        enabled = rec.merchant.localId != manualTarget,
                                        onCheckedChange = { next ->
                                            selectedHighIds = if (next) selectedHighIds + rec.merchant.localId
                                            else selectedHighIds - rec.merchant.localId
                                        },
                                        modifier = Modifier.testTag("group_link_high_check_${rec.merchant.localId}"),
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            "${rec.merchant.name} → ${candidate.groupName}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${candidate.sourceApp} · ${formatRecommendationTime(candidate.lastActiveEpochMillis, zoneId)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }
                        }
                    }

                    if (ambiguousItems.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().testTag("group_link_ambiguous_section"),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "需要你逐条选择 · ${ambiguousItems.size} 家",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            ambiguousItems.forEach { rec ->
                                val picked = selectedAmbiguous[rec.merchant.localId]
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp)
                                        .testTag("group_link_ambiguous_group_${rec.merchant.localId}"),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        rec.merchant.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    rec.reason?.let { reason ->
                                        Text(
                                            reason.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    rec.candidates.forEachIndexed { idx, candidate ->
                                        val isSelected = manualTarget != rec.merchant.localId && picked == candidate.groupName
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = manualTarget != rec.merchant.localId) {
                                                    selectedAmbiguous = if (isSelected) {
                                                        selectedAmbiguous - rec.merchant.localId
                                                    } else {
                                                        selectedAmbiguous + (rec.merchant.localId to candidate.groupName)
                                                    }
                                                }
                                                .padding(vertical = 4.dp)
                                                .testTag("group_link_ambiguous_option_${rec.merchant.localId}_$idx"),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            RadioButton(
                                                selected = isSelected,
                                                enabled = manualTarget != rec.merchant.localId,
                                                onClick = {
                                                    selectedAmbiguous = if (isSelected) {
                                                        selectedAmbiguous - rec.merchant.localId
                                                    } else {
                                                        selectedAmbiguous + (rec.merchant.localId to candidate.groupName)
                                                    }
                                                },
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    "${rec.merchant.name} → ${candidate.groupName}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    "${candidate.sourceApp} · ${formatRecommendationTime(candidate.lastActiveEpochMillis, zoneId)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                }
                            }
                        }
                    }

                    // 单店模式且无自动匹配时，列出最近收到的群供用户挑一个
                    if (scopedMerchant != null && visibleRecommendations.isEmpty() && allAuthorizedCandidates.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().testTag("group_link_fallback_section"),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                "最近收到通知的群",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "没找到明显匹配的群名，你可以直接从最近通知里挑一个。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            allAuthorizedCandidates.forEachIndexed { idx, candidate ->
                                val isSelected = manualTarget == null && selectedFallbackGroup == candidate.groupName
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = manualTarget == null) {
                                            selectedFallbackGroup = if (isSelected) null else candidate.groupName
                                        }
                                        .padding(vertical = 4.dp)
                                        .testTag("group_link_fallback_option_$idx"),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        enabled = manualTarget == null,
                                        onClick = {
                                            selectedFallbackGroup = if (isSelected) null else candidate.groupName
                                        },
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            candidate.groupName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${candidate.sourceApp} · ${formatRecommendationTime(candidate.lastActiveEpochMillis, zoneId)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (visibleRecommendations.isEmpty() && (scopedMerchant == null || allAuthorizedCandidates.isEmpty())) {
                        Text(
                            "暂无可推荐的群聊候选。有群通知后会自动出现在这里，也可以直接手动填写群名。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("group_link_empty_candidates"),
                        )
                    }
                }

                // 手动填群名：始终可用
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                if (!manualExpanded) {
                    TextButton(
                        onClick = { manualExpanded = true },
                        modifier = Modifier.testTag("group_link_expand_manual"),
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("手动填群名")
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().testTag("group_link_manual_section"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "手动填群名",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        if (scopedMerchant == null && unlinkedMerchants.size > 1) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                var showAll by remember { mutableStateOf(false) }
                                val rows = if (showAll) unlinkedMerchants else unlinkedMerchants.take(4)
                                rows.forEach { m ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { manualMerchantId = m.localId },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = manualMerchantId == m.localId,
                                            onClick = { manualMerchantId = m.localId },
                                        )
                                        Text(
                                            m.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (!showAll && rows.size < unlinkedMerchants.size) {
                                    TextButton(onClick = { showAll = true }) {
                                        Text("查看全部 ${unlinkedMerchants.size} 家")
                                    }
                                }
                            }
                        } else if (scopedMerchant != null || unlinkedMerchants.size == 1) {
                            val labelName = scopedMerchant?.name ?: unlinkedMerchants.first().name
                            Text(
                                "将关联商家：$labelName",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedTextField(
                            value = manualGroupName,
                            onValueChange = { manualGroupName = it },
                            singleLine = true,
                            label = { Text("微信群名称") },
                            placeholder = { Text("例如：三饭老王黄焖鸡②群") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("group_link_manual_input"),
                        )
                    }
                }

                if (manualTarget != null && (manualTarget in selectedHighIds ||
                        manualTarget in selectedAmbiguous || selectedFallbackGroup != null)) {
                    Text("这家店将使用手填群名", style = MaterialTheme.typography.bodySmall)
                }
                bindings.filter { it.templates.isNotEmpty() }.forEach { binding ->
                    val id = binding.draft.merchantId
                    key(id) {
                        HorizontalDivider()
                        GroupLinkRulePicker(
                            binding = binding,
                            merchantName = unlinkedMerchants.firstOrNull { it.localId == id }?.name.orEmpty(),
                            globalKeywords = globalKeywords,
                            defaultTriggerAtAll = defaultTriggerAtAll,
                            onChange = { choices = choices + (id to it) },
                        )
                    }
                }

                onOpenScreenshotImport?.let { openScreenshot ->
                    OutlinedButton(
                        onClick = { openScreenshot(scopedMerchantId) },
                        modifier = Modifier.fillMaxWidth().testTag("group_link_screenshot_import"),
                    ) {
                        Text("从群列表截图选择")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val (manual, recommended) = bindings.map { it.draft }.partition { it.merchantId == manualTarget }
                    onConfirm(recommended, manual)
                },
                enabled = totalSelectedCount > 0 && !submitting && publicTemplates != null && pendingRules == 0,
                modifier = Modifier.heightIn(min = 44.dp).testTag("group_link_confirm"),
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ToastOrange,
                    contentColor = ToastCocoa,
                ),
                border = BorderStroke(1.dp, ToastCocoa),
            ) {
                Text(
                    when {
                        publicTemplates == null -> "读取规则中"
                        pendingRules > 0 -> "还有 $pendingRules 份规则待确认"
                        ruleCount == totalSelectedCount && ruleCount > 0 -> "关联并套用规则 ($ruleCount)"
                        ruleCount > 0 -> "关联 $totalSelectedCount 个群，套用 $ruleCount 份规则"
                        totalSelectedCount > 0 -> "确认关联 ($totalSelectedCount)"
                        else -> "确认关联"
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !submitting,
                modifier = Modifier.heightIn(min = 44.dp).testTag("group_link_cancel"),
            ) {
                Text("取消")
            }
        },
    )
}

private fun formatRecommendationTime(epochMillis: Long, zoneId: ZoneId): String {
    if (epochMillis <= 0L) return "最近活跃"
    return Instant.ofEpochMilli(epochMillis)
        .atZone(zoneId)
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
}
