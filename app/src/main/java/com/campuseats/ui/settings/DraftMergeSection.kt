package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.DraftMergeSelection
import com.campuseats.campus.DraftUpdatePreview
import com.campuseats.campus.ShareableField

/** 原清单更新与“我的草稿”合并对话框。只回传明确勾选的选择，取消不会写入任何内容。 */
@Composable
internal fun DraftMergeDialog(
    preview: DraftUpdatePreview,
    busy: Boolean,
    onCancel: () -> Unit,
    onSkip: () -> Unit,
    onConfirm: (DraftMergeSelection) -> Unit,
) {
    var selectedAdded by remember(preview) { mutableStateOf(preview.added.map { it.key }.toSet()) }
    var selectedFields by remember(preview) {
        mutableStateOf(
            preview.updated.associate { entry ->
                entry.key to entry.fields.filter { !it.conflict }.map { it.field }.toSet()
            }.filterValues { it.isNotEmpty() },
        )
    }
    var selectedRemoved by remember(preview) { mutableStateOf(emptySet<String>()) }
    val selection = DraftMergeSelection(selectedAdded, selectedFields, selectedRemoved)

    Dialog(
        onDismissRequest = { if (!busy) onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxWidth().padding(16.dp)) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)
                    .testTag("draft_merge_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("原清单更新", style = MaterialTheme.typography.titleLarge)
                Text("《${preview.sourceName}》· ${preview.sourceAuthor} · 第${preview.baselineVersion}版 → 第${preview.latestVersion}版")

                Text("原清单变化了什么", style = MaterialTheme.typography.titleMedium)
                if (!preview.hasOriginChanges) {
                    Text("这一版没有新增、变更或移除可合并的公开资料。")
                }
                preview.added.forEach { entry ->
                    val checked = entry.key in selectedAdded
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(checked, !busy, Role.Checkbox) {
                                selectedAdded = if (it) selectedAdded + entry.key else selectedAdded - entry.key
                            }
                            .testTag("merge_added_${entry.sourceEntryId}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, null)
                        Column {
                            Text("新增商家：${entry.merchant.name}")
                            Text("取餐点：${entry.merchant.pickupPoints.joinToString("、").ifEmpty { "无" }}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                preview.updated.forEach { entry ->
                    Text("商家变更：${entry.name}", style = MaterialTheme.typography.labelLarge)
                    entry.fields.forEach { diff ->
                        if (diff.conflict) {
                            Column(Modifier.fillMaxWidth().padding(start = 8.dp)) {
                                Text("${diff.field.label} · 冲突：保留我的修改", color = MaterialTheme.colorScheme.error)
                                Text("原第${preview.baselineVersion}版：${diff.originText}", style = MaterialTheme.typography.bodySmall)
                                Text("原清单最新第${preview.latestVersion}版：${diff.latestText}", style = MaterialTheme.typography.bodySmall)
                                Text("我的草稿：${diff.myText}", style = MaterialTheme.typography.bodySmall)
                            }
                        } else {
                            val checked = diff.field in selectedFields[entry.key].orEmpty()
                            Row(
                                Modifier.fillMaxWidth()
                                    .toggleable(checked, !busy, Role.Checkbox) { on ->
                                        val next = if (on) selectedFields[entry.key].orEmpty() + diff.field
                                        else selectedFields[entry.key].orEmpty() - diff.field
                                        selectedFields = if (next.isEmpty()) selectedFields - entry.key
                                        else selectedFields + (entry.key to next)
                                    }
                                    .testTag("merge_field_${entry.sourceEntryId}_${diff.field.name}"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked, null)
                                Column {
                                    Text("${diff.field.label}（我未改过，可合并）")
                                    Text("原版：${diff.originText}", style = MaterialTheme.typography.bodySmall)
                                    Text("新版：${diff.latestText}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                preview.removed.forEach { entry ->
                    val checked = entry.key in selectedRemoved
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(checked, !busy, Role.Checkbox) {
                                selectedRemoved = if (it) selectedRemoved + entry.key else selectedRemoved - entry.key
                            }
                            .testTag("merge_removed_${entry.sourceEntryId}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, null)
                        Text("原清单移除了商家：${entry.name}（勾选才从我的草稿移除，默认保留）")
                    }
                }

                Text("我的清单变化了什么", style = MaterialTheme.typography.titleMedium)
                if (!preview.hasMyChanges) {
                    Text("相对第${preview.baselineVersion}版原清单，我的草稿没有独立改动。")
                }
                if (preview.myAdded.isNotEmpty()) Text("我新增的商家：${preview.myAdded.joinToString("、")}")
                if (preview.myRemoved.isNotEmpty()) Text("我已移除的商家：${preview.myRemoved.joinToString("、")}")
                preview.myFieldEdits.forEach { edit ->
                    Text(
                        "我修改了 ${edit.entryName} · ${edit.fieldLabel}${if (edit.alsoChangedByOrigin) "（原清单也改了，冲突保留我的）" else ""}：" +
                            "原版「${edit.originText}」→ 我的「${edit.myText}」",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Text(
                    "合并只写入本机草稿，不会改变原清单、已发布作品或关注者的本机资料。明确投稿或修订后仍按已有发布与审核规则处理；联系方式等变化仍需审核。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !busy, onClick = onCancel, modifier = Modifier.testTag("merge_cancel")) {
                        Text("取消")
                    }
                    OutlinedButton(enabled = !busy, onClick = onSkip, modifier = Modifier.testTag("merge_skip")) {
                        Text("跳过此版")
                    }
                    Button(
                        enabled = !busy && !selection.isEmpty,
                        onClick = { onConfirm(selection) },
                        modifier = Modifier.testTag("merge_confirm"),
                    ) { Text("合并到草稿") }
                }
            }
        }
    }
}