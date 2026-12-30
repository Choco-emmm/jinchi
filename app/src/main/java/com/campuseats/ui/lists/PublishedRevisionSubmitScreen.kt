package com.campuseats.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.PartialEntryChange
import com.campuseats.campus.PartialEntryType
import com.campuseats.campus.PartialMetadataField
import com.campuseats.campus.PartialRevisionDiff
import com.campuseats.campus.PartialSubmissionSelection
import com.campuseats.campus.PartialSubmitOutcome
import com.campuseats.campus.computePartialRevisionDiff
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackContact
import kotlinx.coroutines.launch

const val REVISION_ACTION_PUBLISH = "确认发布更新"
data class RevisionActionPlan(
    val reasons: List<String>,
    val merchantCount: Int,
) {
    val actionLabel: String get() = REVISION_ACTION_PUBLISH
    val reasonText: String get() = reasons.joinToString("；")
}

fun selectedMerchantChanges(diff: PartialRevisionDiff, selection: PartialSubmissionSelection): List<PartialEntryChange> =
    diff.added.filter { it.changeKey in selection.addedKeys && it.entryType == PartialEntryType.MERCHANT } +
        diff.modified.filter { it.changeKey in selection.modifiedKeys && it.entryType == PartialEntryType.MERCHANT } +
        diff.removed.filter { it.changeKey in selection.removedKeys && it.entryType == PartialEntryType.MERCHANT }

fun selectedRecommendationChanges(diff: PartialRevisionDiff, selection: PartialSubmissionSelection): List<PartialEntryChange> =
    diff.added.filter { it.changeKey in selection.addedKeys && it.entryType == PartialEntryType.RECOMMENDATION } +
        diff.modified.filter { it.changeKey in selection.modifiedKeys && it.entryType == PartialEntryType.RECOMMENDATION } +
        diff.removed.filter { it.changeKey in selection.removedKeys && it.entryType == PartialEntryType.RECOMMENDATION }

fun planRevisionAction(diff: PartialRevisionDiff, selection: PartialSubmissionSelection): RevisionActionPlan {
    val merchants = selectedMerchantChanges(diff, selection)
    val recommendations = selectedRecommendationChanges(diff, selection)
    val reasons = mutableListOf<String>()
    if (merchants.isNotEmpty()) reasons += "涉及 ${merchants.size} 家商家"
    if (recommendations.isNotEmpty()) reasons += "涉及 ${recommendations.size} 项单品推荐"
    val contactChanged = (diff.added + diff.modified).any {
        it.entryType == PartialEntryType.MERCHANT && it.contactsChanged &&
            (it.changeKey in selection.addedKeys || it.changeKey in selection.modifiedKeys)
    }
    if (contactChanged) reasons += "新增或修改了联系方式"
    val selectedMeta = selection.metadataFields
    if (PartialMetadataField.NAME in selectedMeta || PartialMetadataField.NOTE in selectedMeta) {
        reasons += "修改了食单名称或说明"
    }
    if (PartialMetadataField.SCOPE in selectedMeta) reasons += "修改了适用范围"
    if (PartialMetadataField.THEMES in selectedMeta) reasons += "修改了主题"
    if (PartialMetadataField.COVER in selectedMeta) reasons += "修改了封面"
    if (PartialMetadataField.ORGANIZATION in selectedMeta) reasons += "调整了章节与推荐排序"
    return RevisionActionPlan(reasons.ifEmpty { listOf("未选择改动") }, merchants.size)
}

/** 根据勾选的改动生成可编辑的更新说明。 */
fun buildRevisionUpdateNote(diff: PartialRevisionDiff, selection: PartialSubmissionSelection): String {
    val a = diff.added.count { it.changeKey in selection.addedKeys }
    val m = diff.modified.count { it.changeKey in selection.modifiedKeys }
    val r = diff.removed.count { it.changeKey in selection.removedKeys }
    val parts = buildList {
        if (a > 0) add("新增 $a 项")
        if (m > 0) add("修改 $m 项")
        if (r > 0) add("移除 $r 项")
        diff.metadataChanges.filter { it.field in selection.metadataFields }.takeIf { it.isNotEmpty() }
            ?.let { add("调整" + it.joinToString("、") { c -> c.field.label }) }
    }
    return parts.joinToString("，")
}

private fun contactText(contacts: List<RulePackContact>): String =
    contacts.map { listOf(it.wechatId, it.phone).filter { s -> s.isNotBlank() }.joinToString("/") }
        .filter { it.isNotBlank() }
        .ifEmpty { listOf("无") }
        .joinToString("、")

/**
 * 修改已发布食单后的「部分提交」页：区分线上版本与本机草稿，逐项勾选后提交。
 * 提交失败、冲突或被退回时始终保留本机草稿。
 */
@Composable
fun PublishedRevisionSubmitScreen(
    baseWork: AuthorWork,
    draft: CampusListDraft,
    onSubmit: suspend (PartialSubmissionSelection, String) -> PartialSubmitOutcome,
    onBack: () -> Unit,
    onResumeEdit: () -> Unit,
    onViewStatus: () -> Unit,
    /** 基线过期时，用户确认放弃旧草稿后以线上最新版重新编辑。为空时不提供该入口。 */
    onAbandonStaleDraft: (() -> Unit)? = null,
    onRecover: (suspend (PartialSubmissionSelection) -> Unit)? = null,
    modifier: Modifier = Modifier,
    nickname: String = draft.author,
) {
    val staleBaseline = draft.workId != baseWork.id || draft.baseVersion != baseWork.contentVersion
    val diff = remember(baseWork, draft) { computePartialRevisionDiff(baseWork, draft, nickname) }
    val canRecover = onRecover != null && draft.baseVersion in 1 until baseWork.contentVersion &&
        draft.workId == baseWork.id && baseWork.removedBy == null
    var recovering by remember(baseWork, draft) { mutableStateOf(false) }
    var selection by remember(baseWork, draft) {
        mutableStateOf(if (staleBaseline) PartialSubmissionSelection() else diff.allSelection())
    }
    var note by remember(diff) { mutableStateOf(buildRevisionUpdateNote(diff, diff.allSelection())) }
    var noteEdited by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var banner by remember(staleBaseline) { mutableStateOf<String?>(null) }
    var bannerIsError by remember { mutableStateOf(false) }
    var showAbandonConfirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun update(next: PartialSubmissionSelection) {
        selection = next
        if (!noteEdited) note = buildRevisionUpdateNote(diff, next)
    }

    fun toggle(set: Set<String>, key: String) = if (key in set) set - key else set + key

    val plan = planRevisionAction(diff, selection)
    val content = baseWork.content
    val campusText = buildList {
        add("${content.school} ${content.campus}".trim())
        content.scopeTargets.orEmpty().forEach { add("${it.school} ${it.campus}".trim()) }
    }.distinct().joinToString("、")

    val listState = rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(banner) {
        if (banner != null) listState.scrollToItem(if (recovering) 4 else 3)
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().testTag("revision_submit_screen"),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = onBack, modifier = Modifier.testTag("revision_back")) { Text("返回") }
                Text("发布食单更新", style = MaterialTheme.typography.titleLarge)
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(12.dp).testTag("revision_live_card"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val liveTitle = if (baseWork.removedBy == "admin_takedown") {
                        "已下架 · 第 ${baseWork.contentVersion} 版"
                    } else if (baseWork.status == "returned") {
                        "线上已发布版本 · 第 ${baseWork.contentVersion} 版（上次提交已退回）"
                    } else {
                        "线上已发布版本 · 第 ${baseWork.contentVersion} 版"
                    }
                    Text(liveTitle, style = MaterialTheme.typography.titleSmall)
                    Text("《${content.name}》共 ${baseWork.entryIds.size} 家商家。", style = MaterialTheme.typography.bodySmall)
                    if (baseWork.removedBy == "admin_takedown") {
                        Text("管理员已下架：${baseWork.removalReason.ifBlank { baseWork.reason }}")
                    }
                    if (baseWork.status == "returned" && baseWork.reason.isNotBlank()) {
                        Text(
                            "退回原因：${baseWork.reason}",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("revision_return_reason"),
                        )
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                Column(Modifier.padding(12.dp).testTag("revision_local_card"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (staleBaseline && !recovering) {
                        Text("本机草稿 · 基于第 ${draft.baseVersion} 版的旧草稿", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "线上已更新到第 ${baseWork.contentVersion} 版，旧基线草稿不能直接发布，也没有自动合并。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else if (recovering) {
                        Text("已选 ${selectedCount(diff, selection)} 项 · 共 ${diff.totalChangeCount} 项差异")
                    } else {
                        Text(if (diff.isEmpty) "本机草稿与线上版本一致" else "本机草稿改动 · 尚未发布", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "共 ${diff.totalChangeCount} 项改动（新增 ${diff.addedCount}、修改 ${diff.modifiedCount}、移除 ${diff.removedCount}）。" +
                                "已勾选 ${selectedCount(diff, selection)} 项；未勾选的改动会继续保留在草稿里。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text("涉及商家 ${plan.merchantCount} 家 · 校区：$campusText", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (staleBaseline && !recovering) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(12.dp).testTag("revision_stale_card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("线上版本已变化", style = MaterialTheme.typography.titleSmall)
                        if (canRecover && !diff.isEmpty) {
                            Text("选出要带到新版的修改，旧稿会另存为本机备份。")
                            Button(
                                onClick = { recovering = true; banner = null },
                                modifier = Modifier.fillMaxWidth().testTag("revision_recover"),
                            ) { Text("对照新版，保留修改") }
                        } else if (diff.isEmpty) {
                            Text("内容与线上版一致，无需重复发布。")
                        }
                        if (onAbandonStaleDraft != null) {
                            TextButton(
                                onClick = { showAbandonConfirm = true },
                                modifier = Modifier.fillMaxWidth().testTag("revision_abandon_stale"),
                            ) { Text("放弃旧草稿，从第 ${baseWork.contentVersion} 版重新编辑") }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = onResumeEdit, modifier = Modifier.testTag("revision_resume_edit")) { Text("继续编辑草稿") }
                    OutlinedButton(onClick = onViewStatus, modifier = Modifier.testTag("revision_view_status")) { Text("查看发布状态") }
                }
            }
        } else {
            if (recovering) {
                item {
                    Text("勾选要沿用的旧稿内容。未选项保留线上第 ${baseWork.contentVersion} 版，勾选移除会从新草稿中删去该项。")
                }
            }
            banner?.let { text ->
                item {
                    Text(
                        text,
                        color = if (bannerIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("revision_banner"),
                    )
                }
            }
            if (diff.isEmpty) {
                item { Text("草稿与线上版本一致，没有可提交的改动。", modifier = Modifier.testTag("revision_empty")) }
            }
            changeSection("新增", "added", diff.added, selection.addedKeys, draft, baseWork,
                onToggle = { update(selection.copy(addedKeys = toggle(selection.addedKeys, it))) })
            changeSection("修改", "modified", diff.modified, selection.modifiedKeys, draft, baseWork,
                onToggle = { update(selection.copy(modifiedKeys = toggle(selection.modifiedKeys, it))) })
            changeSection("移除", "removed", diff.removed, selection.removedKeys, draft, baseWork,
                onToggle = { update(selection.copy(removedKeys = toggle(selection.removedKeys, it))) })
            if (diff.metadataChanges.isNotEmpty()) {
                item { Text("食单信息修改", style = MaterialTheme.typography.titleSmall) }
                items(diff.metadataChanges, key = { "meta:" + it.field.code }) { change ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = change.field in selection.metadataFields,
                            onCheckedChange = {
                                val next = if (change.field in selection.metadataFields) {
                                    selection.metadataFields - change.field
                                } else {
                                    selection.metadataFields + change.field
                                }
                                update(selection.copy(metadataFields = next))
                            },
                            modifier = Modifier.testTag("revision_check_meta_${change.field.code}"),
                        )
                        Column {
                            Text(change.field.label)
                            Text(change.summary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (recovering) {
                item {
                    Button(
                        enabled = !busy && !selection.isEmpty,
                        modifier = Modifier.fillMaxWidth().testTag("revision_save_recovered"),
                        onClick = {
                            busy = true
                            val chosen = selection
                            scope.launch {
                                try {
                                    requireNotNull(onRecover)(chosen)
                                } catch (cancel: kotlinx.coroutines.CancellationException) {
                                    throw cancel
                                } catch (failure: Exception) {
                                    bannerIsError = true
                                    banner = when (failure) {
                                        is IllegalArgumentException -> "无法合并，请检查选择，至少保留一条推荐"
                                        is IllegalStateException -> "草稿已变化或新版已有草稿，请返回我的食单核对"
                                        else -> "保存失败，请检查存储空间后重试"
                                    }
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text("保存为新版草稿") }
                    TextButton(enabled = !busy, onClick = { recovering = false; banner = null }) { Text("取消核对") }
                }
            } else {
                item {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it; noteEdited = true },
                        label = { Text("更新说明（可选）") },
                        modifier = Modifier.fillMaxWidth().testTag("revision_note"),
                    )
                    Row {
                        TextButton(
                            onClick = { note = ""; noteEdited = true },
                            modifier = Modifier.testTag("revision_note_clear"),
                        ) { Text("清空") }
                        TextButton(
                            onClick = { note = buildRevisionUpdateNote(diff, selection); noteEdited = false },
                            modifier = Modifier.testTag("revision_note_regen"),
                        ) { Text("重新生成") }
                    }
                }
                item {
                    Card {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("提交方式：${plan.actionLabel}", style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.testTag("revision_plan_label"))
                            Text("改动：${plan.reasonText}", style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.testTag("revision_plan_reason"))
                            Text("确认后立即发布所选改动。", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                item {
                    Button(
                        onClick = {
                            busy = true
                            banner = null
                            val chosen = selection
                            val text = note.trim()
                            scope.launch {
                                val outcome = try {
                                    onSubmit(chosen, text)
                                } catch (failure: com.campuseats.campus.CampusServiceError) {
                                    PartialSubmitOutcome.Failed(failure.publishMessage ?: "发布失败，请稍后重试", draft)
                                } finally {
                                    busy = false
                                }
                                when (outcome) {
                                    is PartialSubmitOutcome.Published -> {
                                        bannerIsError = false
                                        banner = if (outcome.rebase.draftCleared) {
                                            "已发布更新，草稿已清理。"
                                        } else {
                                            "已发布更新；其余 ${outcome.rebase.remainingDiff.totalChangeCount} 项改动保留在草稿中。"
                                        }
                                    }
                                    is PartialSubmitOutcome.PendingReview -> {
                                        bannerIsError = true
                                        banner = "暂未确认发布结果，本机草稿已保留。"
                                    }
                                    is PartialSubmitOutcome.Conflict -> {
                                        bannerIsError = true
                                        banner = outcome.message
                                    }
                                    is PartialSubmitOutcome.Failed -> {
                                        bannerIsError = true
                                        banner = outcome.message
                                    }
                                }
                            }
                        },
                        enabled = !busy && baseWork.removedBy != "admin_takedown" && !selection.isEmpty,
                        modifier = Modifier.fillMaxWidth().testTag("revision_submit"),
                    ) { Text(if (busy) "发布中…" else plan.actionLabel) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        OutlinedButton(onClick = onResumeEdit, modifier = Modifier.testTag("revision_resume_edit")) { Text("继续编辑草稿") }
                        OutlinedButton(onClick = onViewStatus, modifier = Modifier.testTag("revision_view_status")) { Text("查看发布状态") }
                    }
                }
            }
        }
    }
    if (showAbandonConfirm && onAbandonStaleDraft != null) {
        AlertDialog(
            onDismissRequest = { showAbandonConfirm = false },
            title = { Text("放弃旧草稿？") },
            text = {
                Text(
                    "旧草稿基于第 ${draft.baseVersion} 版，里面的未发布改动会被丢弃，无法恢复。" +
                        "确认后编辑页会换成线上第 ${baseWork.contentVersion} 版重新开始。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAbandonConfirm = false
                        onAbandonStaleDraft()
                    },
                    modifier = Modifier.testTag("revision_abandon_confirm"),
                ) { Text("放弃并重新编辑") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAbandonConfirm = false },
                    modifier = Modifier.testTag("revision_abandon_cancel"),
                ) { Text("取消") }
            },
        )
    }
}

private fun selectedCount(diff: PartialRevisionDiff, s: PartialSubmissionSelection): Int =
    diff.added.count { it.changeKey in s.addedKeys } +
        diff.modified.count { it.changeKey in s.modifiedKeys } +
        diff.removed.count { it.changeKey in s.removedKeys } +
        diff.metadataChanges.count { it.field in s.metadataFields }

private fun androidx.compose.foundation.lazy.LazyListScope.changeSection(
    title: String,
    tag: String,
    changes: List<PartialEntryChange>,
    selectedKeys: Set<String>,
    draft: CampusListDraft,
    baseWork: AuthorWork,
    onToggle: (String) -> Unit,
) {
    if (changes.isEmpty()) return
    item(key = "hdr:$tag") { Text("$title（${changes.size}）", style = MaterialTheme.typography.titleSmall) }
    items(changes, key = { it.changeKey }) { change ->
        val oldMerchant = change.entryId?.let { id -> baseWork.entryIds.indexOf(id).takeIf { it >= 0 }?.let { baseWork.content.merchants[it] } }
        val newMerchant = change.localKey?.let { draft.merchants[it] }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Checkbox(
                checked = change.changeKey in selectedKeys,
                onCheckedChange = { onToggle(change.changeKey) },
                modifier = Modifier.testTag("revision_check_${change.changeKey}"),
            )
            Column(Modifier.padding(top = 12.dp)) {
                val kind = if (change.entryType == PartialEntryType.RECOMMENDATION) "单品推荐" else "商家"
                Text("${change.name} · $kind", style = MaterialTheme.typography.bodyMedium)
                Text(change.changedFieldLabels.joinToString("、"), style = MaterialTheme.typography.bodySmall)
                if (tag == "removed") {
                    Text(
                        "将从已发布食单中移除",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("revision_removed_${change.changeKey}"),
                    )
                }
                if (change.contactsChanged || (tag == "removed" && oldMerchant?.contacts?.isNotEmpty() == true)) {
                    val old = contactText(oldMerchant?.contacts.orEmpty())
                    val new = if (tag == "removed") "已删除" else contactText(newMerchant?.contacts.orEmpty())
                    Text(
                        "联系方式：$old → $new",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("revision_contact_${change.changeKey}"),
                    )
                }
                if (tag == "modified" && oldMerchant != null && newMerchant != null) {
                    if (oldMerchant.ruleNote != newMerchant.ruleNote) {
                        Text(
                            "规则：${oldMerchant.ruleNote.orEmpty().ifBlank { "无" }} → ${newMerchant.ruleNote.orEmpty().ifBlank { "无" }}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (oldMerchant.pickupPoints != newMerchant.pickupPoints) {
                        Text(
                            "取餐点：${oldMerchant.pickupPoints.joinToString("、").ifBlank { "无" }} → ${newMerchant.pickupPoints.joinToString("、").ifBlank { "无" }}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
