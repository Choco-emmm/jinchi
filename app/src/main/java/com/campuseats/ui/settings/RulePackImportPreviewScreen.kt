package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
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
    onConfirm: () -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = { Text("导入同校规则包") }) }) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("文件内的商家公开规则将在确认后补入。", style = MaterialTheme.typography.bodyMedium)
            preview.merchants.forEach { diff ->
                val selected = diff.sourceId in selectedIds
                Row(
                    Modifier.fillMaxWidth().toggleable(selected, enabled = diff.selectable, role = Role.Checkbox) {
                        onToggle(diff.sourceId)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = selected, onCheckedChange = null, enabled = diff.selectable)
                    Column(Modifier.weight(1f)) {
                        Text(diff.incoming.name, style = MaterialTheme.typography.titleMedium)
                        Text(when(diff.status) {
                            TemplateDiffStatus.ADD -> "新增"
                            TemplateDiffStatus.FILL -> "补缺"
                            TemplateDiffStatus.SKIP -> "跳过"
                            TemplateDiffStatus.AMBIGUOUS -> "需人工确认"
                        }, style = MaterialTheme.typography.bodySmall)
                        diff.channels.forEach { channel ->
                            Text("${channel.platform.displayName} · ${channel.label} · ${channel.rawTarget}", style = MaterialTheme.typography.bodySmall)
                        }
                        diff.groups.forEach { group -> Text("分组 $group", style = MaterialTheme.typography.bodySmall) }
                        diff.pickupPoints.forEach { point -> Text("常用取餐点 $point", style = MaterialTheme.typography.bodySmall) }
                        if (diff.incoming.contacts.isNotEmpty()) {
                            Text("附 ${diff.incoming.contacts.size} 位联系人，导入后可在商家详情查看", style = MaterialTheme.typography.bodySmall)
                        }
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConfirm, enabled = selectedIds.isNotEmpty() && !confirming) { Text(if (confirming) "正在导入" else "确认导入") }
                OutlinedButton(onClick = onCancel) { Text("取消") }
            }
        }
    }
}
