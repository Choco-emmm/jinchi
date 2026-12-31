package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.campuseats.campus.AuthorAccount
import com.campuseats.campus.BatchSubmitItemResult
import com.campuseats.campus.CampusRuleSyncService
import com.campuseats.campus.StagedWorkReview
import com.campuseats.campus.SyncSelectionKey
import com.campuseats.campus.ShareableField
import com.campuseats.campus.WorkSyncDiff
import com.campuseats.storage.backup.RulePackContact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PendingRuleSyncSection(
    account: AuthorAccount,
    syncService: CampusRuleSyncService,
    refreshSignal: Int,
    onDraftsChanged: () -> Unit,
    onWorksChanged: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val author by account.author.collectAsState()
    val active = author ?: return
    val owner = active.id
    val scope = rememberCoroutineScope()

    var pendingDiffs by remember(owner) { mutableStateOf<List<WorkSyncDiff>>(emptyList()) }
    var stagedReviews by remember(owner) { mutableStateOf<List<StagedWorkReview>>(emptyList()) }
    var selected by remember(owner) { mutableStateOf<Set<SyncSelectionKey>>(emptySet()) }
    var busy by remember(owner) { mutableStateOf(false) }
    var localRefresh by remember(owner) { mutableIntStateOf(0) }
    var showBatchDialog by remember(owner) { mutableStateOf(false) }
    var lastResults by remember(owner) { mutableStateOf<List<BatchSubmitItemResult>>(emptyList()) }

    LaunchedEffect(owner, refreshSignal, localRefresh) {
        try {
            val diffs = syncService.pendingDiffs(owner)
            val staged = syncService.stagedWorkReviews(owner)
            // A late refresh after submitting other works must not discard a new selection.
            // Require a fresh review whenever the selected work or its local differences change.
            if (selected.isNotEmpty() && pendingDiffs != diffs) {
                val previous = pendingDiffs.associateBy { it.work.id }
                val unchanged = diffs.filter { it == previous[it.work.id] }.map { it.work.id }.toSet()
                selected = selected.filterTo(mutableSetOf()) { it.workId in unchanged }
            }
            pendingDiffs = diffs
            stagedReviews = staged
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            onMessage("无法读取待同步修改，请重试")
        }
    }

    Text("待同步修改", style = MaterialTheme.typography.titleMedium)

    if (pendingDiffs.isEmpty() && stagedReviews.isEmpty()) {
        Text(
            "本机资料与已提交食单一致，暂无待同步修改。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (pendingDiffs.isNotEmpty()) {
        val totalFields = pendingDiffs.sumOf { it.fieldCount }
        Text(
            "本机商家待更新 · ${pendingDiffs.size} 份食单 · $totalFields 项。仅修改勾选的草稿，不会自动发布。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        pendingDiffs.forEach { workDiff ->
            val work = workDiff.work
            val workKeys = remember(workDiff) {
                workDiff.merchants.flatMap { m ->
                    m.fields.filter { it.conflict == null && it.field != ShareableField.CONTACTS }
                        .map { f -> SyncSelectionKey(work.id, m.entryId, f.field) }
                }.toSet()
            }
            val allWorkSelected = workKeys.isNotEmpty() && selected.containsAll(workKeys)
            val statusLabel = when (work.status) {
                "published" -> "已发布 · 第 ${work.contentVersion} 版"
                "pending" -> "待审核"
                "returned" -> "已退回"
                else -> work.status
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sync_work_card_${work.id}"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("${work.content.name} · $statusLabel", style = MaterialTheme.typography.titleSmall)
                    Text(work.content.campus.ifBlank { "未指定校区" })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            enabled = !busy && workKeys.isNotEmpty(),
                            onClick = {
                                selected = if (allWorkSelected) selected - workKeys else selected + workKeys
                            },
                            modifier = Modifier.testTag("sync_work_toggle_${work.id}"),
                        ) {
                            Text(if (allWorkSelected) "取消全选" else "全选普通字段")
                        }
                        TextButton(
                            enabled = !busy && workKeys.isNotEmpty(),
                            onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        syncService.skipDiffs(owner, workKeys)
                                        selected = selected - workKeys
                                        localRefresh++
                                        onMessage("已跳过该作品的当前修改，本机资料保持不变")
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        onMessage("跳过失败，请重试")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            modifier = Modifier.testTag("sync_work_skip_${work.id}"),
                        ) { Text("跳过普通字段") }
                    }

                    workDiff.merchants.forEachIndexed { mIdx, merchantDiff ->
                        if (mIdx > 0) HorizontalDivider()
                        Text(merchantDiff.merchantName, style = MaterialTheme.typography.labelLarge)
                        merchantDiff.fields.forEach { fieldDiff ->
                            val key = SyncSelectionKey(work.id, merchantDiff.entryId, fieldDiff.field)
                            val checked = key in selected
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .toggleable(
                                        value = checked,
                                        enabled = !busy && fieldDiff.conflict == null,
                                        role = Role.Checkbox,
                                    ) { isChecked ->
                                        selected = if (isChecked) selected + key else selected - key
                                    }
                                    .padding(vertical = 6.dp)
                                    .testTag("sync_diff_${work.id}_${merchantDiff.entryId}_${fieldDiff.field.name}"),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Checkbox(checked = checked, onCheckedChange = null, enabled = !busy && fieldDiff.conflict == null)
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(fieldDiff.field.label, style = MaterialTheme.typography.bodyMedium)
                                    fieldDiff.conflict?.let {
                                        Text("$it，请到草稿核对", color = MaterialTheme.colorScheme.error)
                                    }
                                    if (fieldDiff.field == ShareableField.CONTACTS) {
                                        Text("仅在获授权后单独勾选，确认将以下联系方式加入草稿")
                                    }
                                    Text(
                                        "原值：${fieldDiff.originalValue}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        "当前值：${fieldDiff.currentValue}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !busy && selected.isNotEmpty(),
                onClick = {
                    val chosen = selected
                    busy = true
                    scope.launch {
                        try {
                            val drafts = syncService.stageIntoDrafts(owner, chosen, pendingDiffs)
                            selected = emptySet()
                            localRefresh++
                            onDraftsChanged()
                            onMessage("已将所选改动加入 ${drafts.size} 份草稿，提交前不会更新线上版本")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            localRefresh++
                            onMessage("未能加入草稿，请重新核对最新修改")
                        } finally {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.testTag("sync_stage_drafts"),
            ) { Text("加入草稿") }

            TextButton(
                enabled = !busy && selected.isNotEmpty(),
                onClick = { selected = emptySet() },
                modifier = Modifier.testTag("sync_cancel_selection"),
            ) { Text("取消选择") }

            OutlinedButton(
                enabled = !busy && selected.isNotEmpty(),
                onClick = {
                    val chosen = selected
                    busy = true
                    scope.launch {
                        try {
                            syncService.skipDiffs(owner, chosen)
                            selected = emptySet()
                            localRefresh++
                            onMessage("已跳过所选修改，本机资料保持不变")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            onMessage("跳过失败，请重试")
                        } finally {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.testTag("sync_skip_selected"),
            ) { Text("跳过所选") }
        }
    }

    if (stagedReviews.isNotEmpty()) {
        Button(
            enabled = !busy,
            onClick = { showBatchDialog = true },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sync_open_batch_submit"),
        ) {
            Text("批量核对并提交（${stagedReviews.size}）")
        }
    }

    if (lastResults.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            lastResults.forEach { item ->
                Text(
                    "${item.workName}：${item.message}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.outcome == BatchSubmitItemResult.Outcome.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }

    if (showBatchDialog && stagedReviews.isNotEmpty()) {
        BatchSyncReviewDialog(
            reviews = stagedReviews,
            busy = busy,
            onDismiss = { if (!busy) showBatchDialog = false },
            onConfirm = { draftIds, confirmedContacts ->
                busy = true
                scope.launch {
                    try {
                        val results = syncService.submitStagedWorks(
                            owner = owner,
                            nickname = active.nickname,
                            draftIds = draftIds,
                            confirmedContacts = confirmedContacts,
                        )
                        lastResults = results
                        showBatchDialog = false
                        localRefresh++
                        onDraftsChanged()
                        onWorksChanged()
                        val publishedCount = results.count { it.outcome == BatchSubmitItemResult.Outcome.PUBLISHED }
                        val pendingCount = results.count { it.outcome == BatchSubmitItemResult.Outcome.PENDING_REVIEW }
                        val failedCount = results.count { it.outcome == BatchSubmitItemResult.Outcome.FAILED }
                        val summary = buildList {
                            if (publishedCount > 0) add("自动发布 $publishedCount 份")
                            if (pendingCount > 0) add("进入审核 $pendingCount 份")
                            if (failedCount > 0) add("未提交 $failedCount 份")
                        }.joinToString("，")
                        if (summary.isNotEmpty()) onMessage("批量提交完成：$summary")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        onMessage("批量提交失败，请刷新审核进度后重试")
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}

@Composable
private fun BatchSyncReviewDialog(
    reviews: List<StagedWorkReview>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>, Map<String, Map<Int, Set<RulePackContact>>>) -> Unit,
) {
    var selectedDraftIds by remember(reviews) {
        mutableStateOf(reviews.filter { it.canSubmitNow }.map { it.draft.id }.toSet())
    }
    var confirmedContacts by remember(reviews) {
        mutableStateOf<Map<String, Map<Int, Set<RulePackContact>>>>(emptyMap())
    }
    var confirmedRemovals by remember(reviews) {
        mutableStateOf<Map<String, Set<Int>>>(emptyMap())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量核对并提交") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "仅提交勾选的作品。普通规则调整提交后自动发布；新增或修改联系方式、改动 10 家及以上或修改食单基本信息会进入审核。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                reviews.forEach { review ->
                    val draftId = review.draft.id
                    val checked = draftId in selectedDraftIds
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = checked,
                                enabled = !busy && review.canSubmitNow,
                                role = Role.Checkbox,
                            ) { next ->
                                selectedDraftIds = if (next) selectedDraftIds + draftId else selectedDraftIds - draftId
                            }
                            .padding(vertical = 4.dp)
                            .testTag("batch_work_${review.work.id}"),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            enabled = !busy && review.canSubmitNow,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(review.work.content.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${review.changeSummary} · ${review.changedFieldLabels.joinToString("、")}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            val ruleText = when {
                                !review.canSubmitNow -> review.blockedReason.orEmpty()
                                review.requiresManualReview -> "本次提交将进入人工审核"
                                else -> "本次为普通规则调整，提交后自动发布"
                            }
                            Text(
                                ruleText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (!review.canSubmitNow) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }

                    if (checked && review.changedContactsByMerchantIndex.isNotEmpty()) {
                        val merchantsList = review.draft.merchants.values.toList()
                        review.changedContactsByMerchantIndex.forEach { (merchantIndex, contacts) ->
                            val merchantName = merchantsList.getOrNull(merchantIndex)?.name.orEmpty()
                            Column(
                                modifier = Modifier.padding(start = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("核对联系方式 · $merchantName", style = MaterialTheme.typography.labelMedium)
                                if (contacts.isEmpty()) {
                                    val removalChecked = merchantIndex in confirmedRemovals[draftId].orEmpty()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .toggleable(removalChecked, enabled = !busy, role = Role.Checkbox) { next ->
                                                val prev = confirmedRemovals[draftId].orEmpty()
                                                confirmedRemovals = confirmedRemovals + (
                                                    draftId to if (next) prev + merchantIndex else prev - merchantIndex
                                                    )
                                            }
                                            .padding(vertical = 4.dp)
                                            .testTag("batch_remove_contact_${review.work.id}_$merchantIndex"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Checkbox(checked = removalChecked, onCheckedChange = null)
                                        Text("确认从本食单移除该商家原有联系方式", style = MaterialTheme.typography.bodySmall)
                                    }
                                } else {
                                    PackContactPicker(
                                        available = contacts,
                                        selected = confirmedContacts[draftId]?.get(merchantIndex).orEmpty(),
                                    ) { next ->
                                        val byMerchant = confirmedContacts[draftId].orEmpty() + (merchantIndex to next)
                                        confirmedContacts = confirmedContacts + (draftId to byMerchant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
        confirmButton = {
            Button(
                enabled = !busy && selectedDraftIds.isNotEmpty(),
                onClick = {
                    val mergedContacts = buildMap<String, Map<Int, Set<RulePackContact>>> {
                        selectedDraftIds.forEach { draftId ->
                            val map = confirmedContacts[draftId].orEmpty().toMutableMap()
                            confirmedRemovals[draftId].orEmpty().forEach { idx ->
                                map.putIfAbsent(idx, emptySet())
                            }
                            if (map.isNotEmpty()) put(draftId, map)
                        }
                    }
                    onConfirm(selectedDraftIds, mergedContacts)
                },
                modifier = Modifier.testTag("batch_confirm_submit"),
            ) {
                Text(if (busy) "提交中…" else "确认批量提交")
            }
        },
    )
}
