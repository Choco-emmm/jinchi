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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.CatalogCommitResult
import com.campuseats.campus.CatalogWork
import com.campuseats.campus.FollowMode
import com.campuseats.campus.ImportDiffKind
import com.campuseats.campus.ImportSourceRef
import com.campuseats.campus.MultiSourceImportPlanner
import com.campuseats.campus.MultiSourcePick
import com.campuseats.campus.MultiSourceDelivery
import com.campuseats.campus.MultiSourceImportPreview
import com.campuseats.campus.MultiSourceImportRow
import com.campuseats.campus.ProtectedImportField
import com.campuseats.campus.recordCatalogImport
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.backup.MatchDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * B12 多来源增量导入统一预览弹窗（spec 90、96–100、139–142，ADR-0024）。
 *
 * 多份公开食单的商家 / 场所 / 单品进入同一预览：逐店勾选、全选 / 全不选、仅选未导入；
 * 列出各来源作者、出处、版次与差异；默认只勾选安全新增，覆盖本机资料与歧义待核须主动选择。
 * 确认后按当前版次与精确范围获取获准联系方式、本机再次查重并事务落库；取消不写入。
 */
@Composable
internal fun MultiSourceImportDialog(
    container: AppContainer,
    works: List<CatalogWork>,
    onCancel: () -> Unit,
    onMessage: (String) -> Unit,
    onImported: () -> Unit,
    onImportSuccess: (CatalogImportSuccessState) -> Unit = { onImported() },
) {
    val scope = rememberCoroutineScope()
    var deliveries by remember { mutableStateOf<List<MultiSourceDelivery>>(emptyList()) }
    var preview by remember { mutableStateOf<MultiSourceImportPreview?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var decisions by remember { mutableStateOf<Map<String, MatchDecision>>(emptyMap()) }
    var onlyNotImported by remember { mutableStateOf(false) }
    var followUpdates by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val prefs by container.preferencesRepository.observePreferences().collectAsState(initial = UserPreferences())

    LaunchedEffect(works) {
        busy = true
        error = null
        scope.launch {
            try {
                val planner = MultiSourceImportPlanner(container)
                val picks = works.map { work ->
                    MultiSourcePick(work, work.merchants.map { it.id })
                }
                val prepared = planner.prepare(picks)
                val aggregated = planner.aggregate(prepared)
                deliveries = prepared
                preview = aggregated
                selected = aggregated.defaultSelected()
                followUpdates = prefs.catalogDefaultFollowOnImport
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "无法读取食单差异，请检查网络后重试。"
            } finally {
                busy = false
            }
        }
    }

    Dialog(onDismissRequest = { if (!busy) onCancel() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("多来源增量导入", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "汇总 ${works.size} 份食单的推荐；只采纳勾选的条目，本机备注、评价、价格、群绑定与授权始终保留。",
                    style = MaterialTheme.typography.bodyMedium,
                )

                val current = preview
                if (busy || current == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    return@Surface
                }

                val visible = current.visible(onlyNotImported)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        enabled = !busy && visible.isNotEmpty(),
                        onClick = { selected = current.selectAll(visible, selected) },
                        modifier = Modifier.testTag("multi_source_select_all"),
                    ) { Text("全选") }
                    OutlinedButton(
                        enabled = !busy && selected.isNotEmpty(),
                        onClick = { selected = current.clearAll(visible, selected) },
                        modifier = Modifier.testTag("multi_source_clear_all"),
                    ) { Text("全不选") }
                    FilterChip(
                        selected = onlyNotImported,
                        onClick = { onlyNotImported = !onlyNotImported },
                        label = { Text("仅看未导入") },
                        modifier = Modifier.testTag("multi_source_only_not_imported"),
                    )
                }

                val undecidedAmbiguous = current.rows.any {
                    it.key in selected && it.diff == ImportDiffKind.AMBIGUOUS && decisions[it.key] == null
                }
                val breakdown = current.selectedBreakdown(selected)

                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    visible.forEach { row ->
                        MultiSourceRow(
                            row = row,
                            checked = row.key in selected,
                            decision = decisions[row.key],
                            busy = busy,
                            onToggle = { selected = current.toggle(selected, row.key) },
                            onDecide = { decision -> decisions = decisions + (row.key to decision) },
                        )
                    }
                    if (visible.isEmpty()) {
                        Text(
                            if (onlyNotImported) "没有尚未导入的推荐。" else "暂无候选条目。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth().toggleable(followUpdates, !busy, Role.Checkbox) {
                        followUpdates = !followUpdates
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = followUpdates, onCheckedChange = null, enabled = !busy)
                    Text("有更新时提醒我（只关注勾选的条目；不勾选则仅导入、不追更）")
                }

                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy && selected.isNotEmpty() && !undecidedAmbiguous,
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    val planner = MultiSourceImportPlanner(container)
                                    val results: List<CatalogCommitResult> = planner.commit(
                                        deliveries, current, selected, decisions,
                                    )
                                    val selectedWorkIds = current.sourcePicks(selected)
                                        .map { it.workId }.toSet()
                                    deliveries.forEach { delivery ->
                                        if (delivery.work.id !in selectedWorkIds) return@forEach
                                        try {
                                            container.campusListService.recordCatalogImport(
                                                delivery.delivery.id, container.catalogDeviceId,
                                            )
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            // 统计失败不影响本机已完成的导入。
                                        }
                                        val followScope = current.followScopeFor(delivery.work.id, selected)
                                        if (followUpdates && followScope != null) {
                                            // 只按本次勾选的条目追更，不把未选条目或未选来源扩大进来。
                                            // 关注记录是独立于导入事务的本地落盘，失败不回滚已导入资料，
                                            // 也不阻塞导入结果提示。
                                            runCatching {
                                                container.campusFollowStore.followFromDelivery(
                                                    delivery.work, delivery.delivery,
                                                    container.clock.nowEpochMillis(),
                                                    FollowMode.FOLLOW_AND_IMPORT, followScope,
                                                )
                                            }
                                        }
                                    }
                                    val newlyAdded = results.sumOf { it.summary.merchantsAdded }
                                    val updatedExisting = results.sumOf { it.summary.merchantsFilled ?: 0 }
                                    val skippedCount = results.sumOf { it.summary.skipped }
                                    val committedDeliveries = deliveries.filter { it.work.id in selectedWorkIds }
                                    val importedItems = committedDeliveries.zip(results) { delivery, result ->
                                        buildCatalogImportSuccessState(
                                            listName = delivery.work.name,
                                            subtitle = "",
                                            preview = delivery.preview,
                                            summary = result.summary,
                                        ).items
                                    }.flatten().distinctBy { it.localId }
                                    val multiSuccess = CatalogImportSuccessState(
                                        listName = if (works.size == 1) works.first().name else "${works.size} 份食单",
                                        subtitle = "",
                                        newlyAddedCount = newlyAdded,
                                        updatedExistingCount = updatedExisting,
                                        skippedCount = skippedCount,
                                        items = importedItems,
                                    )
                                    if (multiSuccess.newlyAddedCount > 0) {
                                        onImportSuccess(multiSuccess)
                                    } else {
                                        onMessage(zeroNewImportMessage(multiSuccess))
                                        onImported()
                                    }
                                    onCancel()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    error = "导入失败，未写入本机资料；请返回后重试。"
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        modifier = Modifier.testTag("multi_source_confirm"),
                    ) { Text(if (busy) "正在导入" else "确认导入（${breakdown.safeCount} 项安全，${breakdown.overwriteCount} 项需核对）") }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = onCancel,
                        modifier = Modifier.testTag("multi_source_cancel"),
                    ) { Text("取消") }
                }
            }
        }
    }
}

@Composable
private fun MultiSourceRow(
    row: MultiSourceImportRow,
    checked: Boolean,
    decision: MatchDecision?,
    busy: Boolean,
    onToggle: () -> Unit,
    onDecide: (MatchDecision) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) { onToggle() },
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked, null, enabled = !busy)
        Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(diffLabel(row.diff), style = MaterialTheme.typography.bodySmall)
            }
            if (row.match.importedBefore) {
                Text("本机已导入过；重复条目不会覆盖本机资料。", style = MaterialTheme.typography.bodySmall)
            }
            row.sources.forEach { source -> SourceLine(source) }
            if (row.protectedFieldsLabel().isNotBlank()) {
                Text(row.protectedFieldsLabel(), style = MaterialTheme.typography.bodySmall)
            }
            if (row.diff == ImportDiffKind.OVERWRITE) {
                Text("覆盖本机资料需主动勾选；未勾选的个人字段不被改动。", style = MaterialTheme.typography.bodySmall)
            }
            if (row.diff == ImportDiffKind.AMBIGUOUS) {
                AmbiguityChoices(row = row, decision = decision, busy = busy, onDecide = onDecide)
            }
        }
    }
}

@Composable
private fun SourceLine(source: ImportSourceRef) {
    val reason = source.storeReason.ifBlank { source.dishReason }
    Text(
        buildString {
            append(source.author)
            append(" · 《${source.workName}》 · 第 ${source.contentVersion} 版")
            if (reason.isNotBlank()) append(" · $reason")
        },
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun AmbiguityChoices(
    row: MultiSourceImportRow,
    decision: MatchDecision?,
    busy: Boolean,
    onDecide: (MatchDecision) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("匹配到多个本机候选，请选择合并方式：", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = !busy && row.match.localMerchantId != null,
                onClick = { onDecide(MatchDecision.Merge(row.match.localMerchantId ?: "")) },
            ) { Text("合并到匹配商家") }
            OutlinedButton(
                enabled = !busy && decision != MatchDecision.Separate,
                onClick = { onDecide(MatchDecision.Separate) },
            ) { Text("保留独立商家") }
            OutlinedButton(
                enabled = !busy && decision != MatchDecision.Skip,
                onClick = { onDecide(MatchDecision.Skip) },
            ) { Text("跳过") }
        }
        when (decision) {
            MatchDecision.Separate -> Text("已选择：保留独立商家", style = MaterialTheme.typography.bodySmall)
            MatchDecision.Skip -> Text("已选择：跳过", style = MaterialTheme.typography.bodySmall)
            is MatchDecision.Merge -> Text("已选择：合并到匹配商家", style = MaterialTheme.typography.bodySmall)
            null -> {}
        }
    }
}

private fun diffLabel(kind: ImportDiffKind): String = when (kind) {
    ImportDiffKind.ADD -> "新增"
    ImportDiffKind.FILL -> "补缺"
    ImportDiffKind.OVERWRITE -> "覆盖候选"
    ImportDiffKind.AMBIGUOUS -> "匹配不确定"
}

private fun MultiSourceImportRow.protectedFieldsLabel(): String {
    val fields = match.protectedFields
    if (fields.isEmpty()) return ""
    val labels = fields.map { field ->
        when (field) {
            ProtectedImportField.NOTE -> "备注"
            ProtectedImportField.RATING -> "评价"
            ProtectedImportField.PRICE -> "价格"
            ProtectedImportField.GROUP_BINDING -> "群绑定"
            ProtectedImportField.AUTHORIZATION -> "授权"
        }
    }
    return "本机已保留：${labels.joinToString("、")}。"
}
