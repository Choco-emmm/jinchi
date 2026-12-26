package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.storage.backup.MatchDecision
import com.campuseats.storage.backup.TemplateDiffStatus
import com.campuseats.storage.backup.TemplateImportPreview

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulePackImportPreviewScreen(
    preview: TemplateImportPreview,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
    onCancel: () -> Unit,
    confirming: Boolean = false,
    contactsChecked: Boolean = false,
    privateNotice: String? = null,
    reportAction: (@Composable () -> Unit)? = null,
    onDecide: ((String, MatchDecision) -> Unit)? = null,
    onConfirm: () -> Unit,
    followUpdates: Boolean = false,
    onFollowUpdatesChange: ((Boolean) -> Unit)? = null,
) {
    Scaffold(topBar = { TopAppBar(title = { Text("食单增量导入") }) }) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            privateNotice?.let { Text(it) }
            reportAction?.invoke()
            SourceHeader(preview)

            Text(when {
                preview.reviewedIds == null -> "仅补充缺少的资料，保留本机设置。选定后在本机核对联系方式。"
                preview.needsDecision || preview.decisions.isNotEmpty() -> "共享联系人可能对应不同配送范围，请核对后确认。"
                contactsChecked -> "已在本机完成联系方式核对，确认后写入所选变化。"
                privateNotice != null -> "只补充缺少的资料，确认前不会写入。"
                else -> "已按食单规则核对本机资料；点击确认导入后才会获取所选商家的联系方式，并在本机再次核对重复。确认前不会写入。"
            })

            preview.merchants.sortedBy { it.status }.forEach { diff ->
                val selected = diff.sourceId in selectedIds
                val enabled = preview.reviewedIds == null && !confirming &&
                    (diff.selectable || (onDecide != null && diff.status == TemplateDiffStatus.AMBIGUOUS))
                if (preview.reviewedIds != null && !selected) return@forEach
                Row(
                    Modifier.fillMaxWidth().toggleable(selected, enabled = enabled, role = Role.Checkbox) {
                        onToggle(diff.sourceId)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
                    Column(Modifier.weight(1f)) {
                        Text(diff.incoming.name, style = MaterialTheme.typography.titleMedium)
                        Text(when(diff.status) {
                            TemplateDiffStatus.ADD -> "新增"
                            TemplateDiffStatus.FILL -> "补缺"
                            TemplateDiffStatus.SKIP -> "无需变更"
                            TemplateDiffStatus.AMBIGUOUS -> "匹配不确定"
                        }, style = MaterialTheme.typography.bodySmall)
                        if (preview.decisions[diff.sourceId] == MatchDecision.Skip) Text("已跳过")
                        if (preview.reviewedIds != null && onDecide != null &&
                            (diff.status == TemplateDiffStatus.AMBIGUOUS || diff.sourceId in preview.decisions)
                        ) {
                            diff.candidates.forEachIndexed { index, candidate ->
                                val choice = MatchDecision.Merge(candidate.id)
                                val detail = (candidate.campuses.map { it.displayLabel() } + candidate.pickupPoints)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                val label = listOf("合并到 ${index + 1}. ${candidate.name}", detail)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                if (candidate.sharesContact) Text("联系方式相同")
                                OutlinedButton(
                                    enabled = !confirming && preview.decisions[diff.sourceId] != choice,
                                    onClick = { onDecide(diff.sourceId, choice) },
                                ) { Text(label) }
                            }
                            OutlinedButton(
                                enabled = !confirming && preview.decisions[diff.sourceId] != MatchDecision.Separate,
                                onClick = { onDecide(diff.sourceId, MatchDecision.Separate) },
                            ) { Text("保留独立商家") }
                            OutlinedButton(
                                enabled = !confirming && preview.decisions[diff.sourceId] != MatchDecision.Skip,
                                onClick = { onDecide(diff.sourceId, MatchDecision.Skip) },
                            ) { Text("跳过") }
                        }
                        diff.channels.forEach { channel ->
                            Text("${channel.platform.displayName} · ${channel.label} · ${channel.rawTarget}", style = MaterialTheme.typography.bodySmall)
                        }
                        diff.groups.forEach { group -> Text("分组 $group", style = MaterialTheme.typography.bodySmall) }
                        diff.pickupPoints.forEach { point -> Text("常用取餐点 $point", style = MaterialTheme.typography.bodySmall) }
                        diff.missingGroupTemplates.forEach { template ->
                            val ruleCount = template.open.size + template.stop.size + template.block.size +
                                template.triggerAttachments.size + if (template.triggerAtAll) 1 else 0
                            Text(
                                "可选参考群规则 ${template.referenceName} · $ruleCount 项，绑定新群时再选择套用",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (diff.status != TemplateDiffStatus.AMBIGUOUS) {
                            val style = MaterialTheme.typography.bodySmall
                            diff.missingWindows.forEach { rule ->
                                val slot = rule.slot.displayName
                                val times = rule.describeRule().removePrefix(slot).trimStart(' ', '·')
                                Text("新增$slot · ${rule.repeatLabel()} · $times", style = style)
                            }
                            diff.incoming.bookingWindowRules.filter { it.isConfigured && it !in diff.missingWindows }
                                .map { it.slot }.distinct().forEach { slot ->
                                    Text("${slot.displayName}已配置，保留本机设置", style = style)
                                }
                            if (diff.missingRuleNote != null) {
                                Text("补充发团规律 · ${diff.missingRuleNote}", style = style)
                            } else if (!diff.incoming.ruleNote.isNullOrBlank()) {
                                Text("发团规律已填写，保留本机说明", style = style)
                            }
                        }
                    }
                }
            }
            if (onFollowUpdatesChange != null) {
                Row(
                    Modifier.fillMaxWidth().toggleable(
                        followUpdates, !confirming, Role.Checkbox,
                    ) { onFollowUpdatesChange(!followUpdates) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = followUpdates, onCheckedChange = null, enabled = !confirming)
                    Text("有更新时提醒我（关注后续版本；不勾选则仅导入、不追更）")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConfirm, enabled = selectedIds.isNotEmpty() && !confirming && !preview.needsDecision) { Text(if (confirming) "正在导入" else "确认导入") }
                OutlinedButton(onClick = onCancel, enabled = !confirming) { Text("取消") }
            }
        }
    }
}

@Composable
private fun SourceHeader(preview: TemplateImportPreview) {
    val pack = preview.pack
    val title = pack.name?.trim().takeIf { !it.isNullOrBlank() } ?: "食单"
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val meta = buildList {
                pack.author?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
                pack.contentVersion?.let { add("第 $it 版") }
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            pack.note?.trim()?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}
