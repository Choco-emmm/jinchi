package com.campuseats.ui.lists

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.CampusScopeTarget
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.MessageAccessAdviceOptions

private data class PendingBatch(val op: BatchOperation, val ids: Set<String>, val diff: BatchDiff, val hidden: Int)

private enum class BatchEditor { SECTION, DELIVERY }

/**
 * 长食单批量整理（C08 · #650）：搜索/筛选 + 多选 + 移章节 / 移出本食单 / 分校区配送资料，
 * 写入前必须经过前后对照确认；取消不写任何内容，确认只写入选中字段到本机草稿。
 */
@Composable
fun BatchOrganizeScreen(
    draft: CampusListDraft,
    onApply: ((CampusListDraft) -> CampusListDraft) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var state by remember { mutableStateOf(BatchOrganizeState(draft)) }
    LaunchedEffect(draft) { state = state.withDraft(draft) }
    var editor by remember { mutableStateOf<BatchEditor?>(null) }
    var pending by remember { mutableStateOf<PendingBatch?>(null) }

    fun preview(op: BatchOperation) {
        val ids = state.selected
        pending = PendingBatch(op, ids, BatchOrganizeEngine.diff(state.draft, ids, op), state.hiddenSelectedCount)
        editor = null
    }

    BackHandler(onBack = onDismiss)

    Surface(
        modifier = modifier.fillMaxSize().testTag("batch_organize_screen"),
        color = MaterialTheme.colorScheme.background,
    ) {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("批量整理", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("batch_organize_close")) { Text("关闭") }
                }
                Text(
                    "先勾选商家，再移入章节或修改配送资料；只改本机草稿，不会发布，也不会改动微信群绑定或权限。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = state.query,
                    onValueChange = { state = state.withQuery(it) },
                    label = { Text("搜索商家 / 章节 / 取餐点") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("batch_organize_search"),
                )
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BatchFilter.values().forEach { f ->
                        FilterChip(
                            selected = f in state.filters,
                            onClick = { state = state.toggleFilter(f) },
                            label = { Text(f.label) },
                            modifier = Modifier.testTag("batch_organize_filter_${f.code}"),
                        )
                    }
                }
                Text(
                    state.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("batch_organize_summary"),
                )
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { state = state.selectAllVisible() },
                        enabled = state.visibleRows.isNotEmpty() && !state.allVisibleSelected,
                        modifier = Modifier.testTag("batch_organize_select_visible"),
                    ) { Text(if (state.filterActive) "全选当前显示" else "全选") }
                    OutlinedButton(
                        onClick = { state = state.clearVisible() },
                        enabled = state.visibleSelectedCount > 0,
                        modifier = Modifier.testTag("batch_organize_clear_visible"),
                    ) { Text("取消当前显示的选择") }
                    OutlinedButton(
                        onClick = { state = state.clearAll() },
                        enabled = state.selectedCount > 0,
                        modifier = Modifier.testTag("batch_organize_clear_all"),
                    ) { Text("清空全部选择") }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("batch_organize_list")) {
                    if (state.visibleRows.isEmpty()) {
                        item { Text("没有符合条件的商家。", modifier = Modifier.padding(16.dp)) }
                    }
                    items(state.visibleRows, key = { it.id }) { row ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { state = state.toggle(row.id) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = row.id in state.selected,
                                onCheckedChange = { state = state.toggle(row.id) },
                                modifier = Modifier.testTag("batch_organize_row_${row.id}"),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(row.name, style = MaterialTheme.typography.bodyLarge)
                                val tags = buildList {
                                    add(row.section ?: BatchOrganizeEngine.UNSECTIONED)
                                    if (row.allPickupPoints.isNotEmpty()) add("取餐点：" + row.allPickupPoints.joinToString("、"))
                                    if (row.missingContact) add("缺联系方式")
                                    if (row.pendingUpdate) add("待更新资料")
                                }
                                Text(
                                    tags.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { editor = BatchEditor.SECTION },
                        enabled = state.selectedCount > 0,
                        modifier = Modifier.testTag("batch_organize_action_move"),
                    ) { Text("移入章节") }
                    FilledTonalButton(
                        onClick = { editor = BatchEditor.DELIVERY },
                        enabled = state.selectedCount > 0,
                        modifier = Modifier.testTag("batch_organize_action_delivery"),
                    ) { Text("修改配送资料") }
                    OutlinedButton(
                        onClick = { preview(BatchOperation.RemoveFromList) },
                        enabled = state.selectedCount > 0,
                        modifier = Modifier.testTag("batch_organize_action_remove"),
                    ) { Text("从本食单移除") }
                }
            }
        }

    when (editor) {
        BatchEditor.SECTION -> SectionTargetDialog(
            sections = FoodListSections.normalizedSections(state.draft.sections),
            onPick = { preview(BatchOperation.MoveToSection(it)) },
            onCancel = { editor = null },
        )
        BatchEditor.DELIVERY -> DeliveryEditDialog(
            campuses = BatchOrganizeEngine.knownCampuses(state.draft),
            onPreview = { preview(it) },
            onCancel = { editor = null },
        )
        null -> Unit
    }

    pending?.let { p ->
        DiffConfirmDialog(
            pending = p,
            onCancel = { pending = null },
            onConfirm = {
                onApply { latest -> BatchOrganizeEngine.apply(latest, p.ids, p.op) }
                state = state.clearAll()
                pending = null
            },
        )
    }
}

@Composable
private fun SectionTargetDialog(sections: List<String>, onPick: (String?) -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("batch_organize_section_dialog"),
        title = { Text("移入章节") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick = { onPick(null) }, modifier = Modifier.testTag("batch_organize_move_target_unsectioned")) {
                    Text(BatchOrganizeEngine.UNSECTIONED)
                }
                sections.forEach { s ->
                    TextButton(onClick = { onPick(s) }, modifier = Modifier.testTag("batch_organize_move_target_$s")) { Text(s) }
                }
                if (sections.isEmpty()) Text("还没有章节，可先在「管理章节」中创建。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text("取消") } },
    )
}

@Composable
private fun DeliveryEditDialog(
    campuses: List<CampusScopeTarget>,
    onPreview: (BatchOperation.EditDelivery) -> Unit,
    onCancel: () -> Unit,
) {
    val allCampuses = remember(campuses) { mutableStateListOf<CampusScopeTarget>().apply { addAll(campuses) } }
    val chosen = remember { mutableStateListOf<CampusScopeTarget>() }
    var customCampus by remember { mutableStateOf("") }
    var editCutoff by remember { mutableStateOf(false) }
    var cutoff by remember { mutableStateOf("") }
    var editPickup by remember { mutableStateOf(false) }
    var pickup by remember { mutableStateOf("") }
    var editAccess by remember { mutableStateOf(false) }
    val accessOptions = remember { mutableStateListOf<String>() }
    var accessNote by remember { mutableStateOf("") }

    val op = BatchOperation.EditDelivery(
        campuses = chosen.toList(),
        cutoffText = if (editCutoff) cutoff else null,
        pickupPoints = if (editPickup) pickup.split('、', ',', '，', '\n') else null,
        messageAccess = if (editAccess) MessageAccessAdvice(accessOptions.toList(), accessNote) else null,
    )
    val error = when {
        op.isEmpty && !editAccess -> "请勾选要修改的项目"
        op.touchesCampusRules && chosen.isEmpty() -> "请选择要修改的校区"
        editCutoff && cutoff.trim().length > com.campuseats.campus.CampusDeliveryRule.MAX_CUTOFF_TEXT_LEN -> "截单说明过长"
        else -> null
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onCancel,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("batch_organize_delivery_dialog"),
        title = { Text("批量修改配送资料") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("目标校区（不同校区可有不同规则，只改所选校区）", style = MaterialTheme.typography.labelLarge)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    allCampuses.forEachIndexed { i, c ->
                        FilterChip(
                            selected = c in chosen,
                            onClick = { if (c in chosen) chosen.remove(c) else chosen.add(c) },
                            label = { Text(BatchOrganizeEngine.campusLabel(c)) },
                            modifier = Modifier.testTag("batch_organize_campus_$i"),
                        )
                    }
                }
                OutlinedTextField(
                    value = customCampus,
                    onValueChange = { customCampus = it },
                    label = { Text("新增校区名称") },
                    singleLine = true,
                    trailingIcon = {
                        TextButton(
                            onClick = {
                                val t = CampusScopeTarget("", customCampus.trim())
                                if (t.campus.isNotEmpty() && t !in allCampuses) allCampuses.add(t)
                                if (t.campus.isNotEmpty() && t !in chosen) chosen.add(t)
                                customCampus = ""
                            },
                            modifier = Modifier.testTag("batch_organize_campus_add"),
                        ) { Text("添加") }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("batch_organize_campus_custom"),
                )
                CheckRow("修改截单说明", editCutoff, "batch_organize_edit_cutoff") { editCutoff = it }
                if (editCutoff) OutlinedTextField(
                    value = cutoff, onValueChange = { cutoff = it }, label = { Text("截单说明") },
                    modifier = Modifier.fillMaxWidth().testTag("batch_organize_cutoff"),
                )
                CheckRow("修改取餐点", editPickup, "batch_organize_edit_pickup") { editPickup = it }
                if (editPickup) OutlinedTextField(
                    value = pickup, onValueChange = { pickup = it }, label = { Text("取餐点（用顿号或逗号分隔）") },
                    modifier = Modifier.fillMaxWidth().testTag("batch_organize_pickup"),
                )
                CheckRow("修改微信消息建议（仅文字建议）", editAccess, "batch_organize_edit_access") { editAccess = it }
                if (editAccess) {
                    MessageAccessAdviceOptions.all.forEach { o ->
                        CheckRow(o.label, o.code in accessOptions, "batch_organize_access_${o.code}") {
                            if (it) accessOptions.add(o.code) else accessOptions.remove(o.code)
                        }
                    }
                    OutlinedTextField(
                        value = accessNote, onValueChange = { accessNote = it }, label = { Text("补充说明") },
                        modifier = Modifier.fillMaxWidth().testTag("batch_organize_access_note"),
                    )
                    Text("留空并不勾选任何项会清除所选商家的消息建议。", style = MaterialTheme.typography.bodySmall)
                }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(
                onClick = { onPreview(op) },
                enabled = error == null,
                modifier = Modifier.testTag("batch_organize_delivery_preview"),
            ) { Text("预览变更") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("取消") } },
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
        Text(label)
    }
}

@Composable
private fun DiffConfirmDialog(pending: PendingBatch, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val diff = pending.diff
    val remove = pending.op == BatchOperation.RemoveFromList
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.fillMaxWidth(0.95f).testTag("batch_organize_diff_dialog"),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("确认变更") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val hiddenNote = if (pending.hidden > 0) "（含 ${pending.hidden} 家当前被筛选隐藏）" else ""
                Text(
                    "已选 ${diff.selectedCount} 家$hiddenNote；将变更 ${diff.affectedMerchantIds.size} 家" +
                        (if (diff.affectedCampuses.isNotEmpty()) "，涉及校区：" + diff.affectedCampuses.joinToString("、") else ""),
                    modifier = Modifier.testTag("batch_organize_diff_header"),
                )
                if (remove) Text("仅从本食单移除，真实的本机商家会保留。", style = MaterialTheme.typography.bodySmall)
                if (diff.isEmpty) Text("没有任何字段会变化。")
                Column(
                    Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag("batch_organize_diff_list"),
                ) {
                    diff.lines.forEach { l ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text("${l.merchantName} · ${l.scope} · ${l.field}", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${l.before}  →  ${l.after}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !diff.isEmpty,
                modifier = Modifier.testTag("batch_organize_diff_confirm"),
            ) { Text(if (remove) "确认移除" else "确认写入草稿") }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("batch_organize_diff_cancel")) { Text("取消") }
        },
    )
}
