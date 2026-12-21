package com.campuseats.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.*
import com.campuseats.storage.backup.PendingListImports.Entry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

private const val STALE = "原版次已失效或下架，请刷新目录后重新选择。"

private data class CatalogReviewState(
    val previewDelivery: CatalogDelivery,
    val preview: TemplateImportPreview,
    val contactsDelivery: CatalogDelivery? = null,
)

private fun noticeFieldLabel(field: String): String = when (field) {
    "wechatId" -> "微信号"
    "phone" -> "电话"
    "joinInstructions" -> "入群说明"
    "qrBase64" -> "二维码"
    else -> field
}

@Composable
internal fun DiscoverLists(
    container: AppContainer,
    onUpdate: () -> Unit,
    onMessage: (String) -> Unit,
    onOpenDraft: (CampusListDraft) -> Unit = {},
    onImported: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("catalog", Context.MODE_PRIVATE) }
    var school by remember { mutableStateOf(prefs.getString("school", null)) }
    var campus by remember { mutableStateOf(if (school != null) prefs.getString("campus", null) else null) }
    var works by remember { mutableStateOf(emptyList<CatalogWork>()) }
    var current by remember { mutableStateOf<CatalogWork?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var query by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(emptyList<Entry>()) }
    var active by remember { mutableStateOf<Entry?>(null) }
    var upgrade by remember { mutableStateOf<RulePackUpgradeRequired?>(null) }
    var review by remember { mutableStateOf<CatalogReviewState?>(null) }
    var follows by remember { mutableStateOf(emptyList<FollowedList>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val imports = container.pendingListImports

    suspend fun reloadPending() {
        pending = imports.entries().filter { it.info?.catalog != null }
    }

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when {
                    e is CampusServiceError && e.status == 404 -> STALE
                    e is CampusServiceError && e.reason.startsWith("confirmation_") ->
                        "导入确认已失效，请重新预览后再确认导入。"
                    e is RulePackFileError -> e.message
                    else -> "无法完成操作，请检查网络或存储空间后重试。可先返回，稍后从商家页继续。"
                }
                if (review != null) {
                    review = null
                    active = null
                }
            } finally {
                busy = false
            }
        }
    }

    fun refresh() = runAction {
        reloadPending()
        follows = container.campusFollowStore.list()
        works = container.campusListService.catalog()
        follows = follows.mapNotNull { followed ->
            works.firstOrNull { it.id == followed.workId }?.let { work ->
                runCatching { container.campusFollowStore.refreshMetadata(work) }.getOrNull()
            } ?: followed
        }
    }
    LaunchedEffect(container) { refresh() }

    suspend fun preview(delivery: CatalogDelivery, entry: Entry? = null) {
        try {
            review = CatalogReviewState(previewDelivery = delivery, preview = container.previewCatalog(delivery))
            active = entry
        } catch (e: RulePackUpgradeRequired) {
            if (entry == null) {
                val revision = CatalogRevision(delivery.id, delivery.contentVersion, delivery.entryIds)
                imports.retain(PendingListImport(delivery.content.name, e.sender, revision))
                reloadPending()
            }
            upgrade = e
        }
    }

    upgrade?.let {
        AlertDialog(
            onDismissRequest = { upgrade = null },
            title = { Text("导入同校清单需要升级") },
            text = { Text("${it.message}已在本机保留所选版次和商家，升级后可从发现页继续。") },
            confirmButton = { TextButton(onClick = { upgrade = null; onUpdate() }) { Text("前往更新") } },
            dismissButton = { TextButton(onClick = { upgrade = null }) { Text("暂不更新") } },
        )
    }
    review?.let { current ->
        val diff = current.preview
        val ids = checkNotNull(diff.reviewedIds)
        Dialog(onDismissRequest = { if (!busy) { review = null; active = null } }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            RulePackImportPreviewScreen(
                preview = diff, selectedIds = ids, onToggle = {}, confirming = busy,
                contactsChecked = current.contactsDelivery != null,
                onCancel = { review = null; active = null },
                onDecide = { id, decision ->
                    runAction {
                        val latest = review ?: return@runAction
                        val updated = container.backupService.reviewTemplate(
                            diff, ids, diff.decisions + (id to decision),
                        )
                        review = latest.copy(preview = updated)
                    }
                },
                onConfirm = {
                    runAction {
                        val latest = review ?: return@runAction
                        var delivered = latest.contactsDelivery
                        var checked = latest.preview
                        if (delivered == null) {
                            // 联系方式只在用户确认导入后按已预览的作品版次与商家范围单独获取。
                            delivered = container.campusListService.deliverContacts(latest.previewDelivery)
                            checked = container.recheckCatalogDelivery(checked, delivered)
                            review = latest.copy(preview = checked, contactsDelivery = delivered)
                            if (checked.needsDecision) {
                                // 联系方式命中多个本机候选商家：等待用户于本对话框选择合并或保留独立商家。
                                return@runAction
                            }
                        }
                        val result = container.commitCatalog(delivered, checked)
                        if (result.rows.isNotEmpty()) {
                            try {
                                container.campusListService.recordCatalogImport(delivered.id, container.catalogDeviceId)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                // 统计失败不影响本机已完成的导入；只影响官网与作者看到的导入次数。
                            }
                        }
                        active?.let { imports.discard(it) }
                        active = null
                        reloadPending()
                        review = null
                        if (result.rows.isEmpty()) {
                            onMessage("已跳过全部商家")
                        } else {
                            onMessage(result.summary.listImportResult())
                            onImported()
                        }
                    }
                },
            )
        }
    }

    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    pending.forEach { entry ->
        val revision = checkNotNull(entry.info?.catalog)
        Row {
            TextButton(enabled = !busy, onClick = {
                runAction {
                    preview(container.campusListService.resumeCatalog(imports, entry), entry)
                }
            }) { Text("继续导入 ${entry.name} · 第${revision.contentVersion}版") }
            TextButton(enabled = !busy, onClick = { runAction { imports.discard(entry); reloadPending() } }) { Text("放弃") }
        }
    }

    current?.let { work ->
        TextButton(enabled = !busy, onClick = { current = null; error = null }) { Text("返回目录") }
        WorkSummary(work, container.clock.zoneId())
        val followed = follows.firstOrNull { it.workId == work.id }
        if (followed == null) {
            OutlinedButton(enabled = !busy, onClick = {
                runAction {
                    val delivery = container.campusListService.select(work, work.merchants.map { it.id })
                    container.campusFollowStore.follow(work, delivery, container.clock.nowEpochMillis())
                    follows = container.campusFollowStore.list()
                    onMessage("已关注《${work.name}》")
                }
            }) { Text("关注清单") }
            Text("关注后可在已导入列表查看后续版本变化；不会自动改动本机商家。")
        } else {
            Text("已关注 · 已采用第${followed.adoptedVersion}版，原版次已保留。")
            OutlinedButton(enabled = !busy, onClick = {
                runAction {
                    container.campusFollowStore.unfollow(work.id)
                    follows = container.campusFollowStore.list()
                    onMessage("已取消关注《${work.name}》")
                }
            }) { Text("取消关注") }
        }
        Text("勾选后预览规则差异，确认前不保存商家。")
        OutlinedButton(enabled = !busy, onClick = {
            runAction {
                val delivery = container.campusListService.select(work, work.merchants.map { it.id })
                val draft = buildCopiedDraft(delivery)
                container.campusListDraftStore.save(draft)
                onMessage("已复制为你的草稿，保留了原作者和出处")
                onOpenDraft(draft)
            }
        }) { Text("复制为我的清单") }
        Text("复制后由你独立署名、编辑和发布；不会自动关注、导入或发布，也不会改变原清单。")
        work.merchants.forEach { merchant ->
            val checked = merchant.id in selected
            Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                selected = if (it) selected + merchant.id else selected - merchant.id
            }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, null)
                Text(merchant.name)
            }
        }
        Button(enabled = selected.isNotEmpty() && !busy, onClick = {
            runAction { preview(container.campusListService.select(work, selected.toList())) }
        }) { Text("预览差异（${selected.size} 家）") }
        return
    }

    Text("无需登录或定位。学校和校区只保存在本机。")
    OutlinedTextField(query, { query = it }, label = { Text("搜索学校、校区、清单或商家") }, singleLine = true)
    TextButton(enabled = !busy, onClick = ::refresh) { Text("刷新目录") }
    if (school != null) {
        TextButton(onClick = { school = null; campus = null; query = "" }) { Text("切换学校 · $school ${campus.orEmpty()}") }
    }
    val matches = works.filter { w ->
        (school == null || w.school == school) && (campus == null || w.campus == campus) &&
            (listOf(w.school, w.campus, w.name, w.author).any { it.contains(query.trim(), true) } ||
                w.merchants.any { it.name.contains(query.trim(), true) })
    }
    if (!busy && matches.isEmpty() && error == null) Text("暂无匹配的清单，可切换学校或稍后重试。")
    when {
        school == null -> matches.map { it.school }.distinct().forEach { name ->
            OutlinedButton(onClick = { school = name }) { Text(name) }
        }
        campus == null -> matches.map { it.campus }.distinct().forEach { name ->
            OutlinedButton(onClick = {
                campus = name
                prefs.edit().putString("school", school).putString("campus", campus).apply()
            }) { Text(name.ifBlank { "全校" }) }
        }
        else -> matches.forEach { work ->
            WorkSummary(work, container.clock.zoneId())
            follows.firstOrNull { it.workId == work.id }?.let { followed ->
                Text(
                    if (work.contentVersion > followed.adoptedVersion) "已关注 · 发现第${work.contentVersion}版更新"
                    else "已关注 · 已采用第${followed.adoptedVersion}版",
                )
            }
            OutlinedButton(onClick = { selected = emptySet(); current = work }) { Text("选择商家 · ${work.name}") }
        }
    }
}

@Composable
private fun WorkSummary(work: CatalogWork, zoneId: ZoneId) {
    val date = Instant.ofEpochSecond(work.updated).atZone(zoneId).toLocalDate()
    Text("${work.name} · 第${work.contentVersion}版", style = MaterialTheme.typography.titleMedium)
    Text("${work.author} · ${work.school} ${work.campus} · ${work.merchants.size} 家 · ${work.importCount} 次导入 · $date 更新")
    if (work.note.isNotBlank()) Text(work.note)
    work.derivedFrom?.let {
        Text("派生自《${it.name}》· ${it.author} · 第${it.version}版")
    }
}

@Composable
internal fun ImportedLists(container: AppContainer, onMerchant: (String) -> Unit, onMessage: (String) -> Unit = {}) {
    val imports by remember { container.database.catalogImportDao().observe() }.collectAsState(emptyList())
    val names by remember { container.merchantRepository.observeMerchantNameIndex() }.collectAsState(emptyMap())
    var follows by remember { mutableStateOf(emptyList<FollowedList>()) }
    var works by remember { mutableStateOf(emptyList<CatalogWork>()) }
    var preview by remember { mutableStateOf<CatalogUpdatePreview?>(null) }
    var selection by remember { mutableStateOf(CatalogUpdateSelection()) }
    var notices by remember { mutableStateOf(emptyList<CatalogContactNotice>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun loadNotice() {
        val items = imports.map { it.workId to it.entryId }.distinct()
        if (items.isEmpty()) {
            notices = emptyList()
            return
        }
        notices = runCatching { container.campusListService.contactNotices(items) }.getOrElse { notices }
    }

    suspend fun load() {
        follows = container.campusFollowStore.list()
        works = runCatching { container.campusListService.catalog() }.getOrElse { works }
        follows = follows.mapNotNull { followed ->
            works.firstOrNull { it.id == followed.workId }?.let { work ->
                runCatching { container.campusFollowStore.refreshMetadata(work) }.getOrNull() ?: followed
            } ?: followed
        }
        loadNotice()
    }

    LaunchedEffect(container) {
        try {
            load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "无法完成操作，请检查网络或存储空间后重试。"
        }
    }

    LaunchedEffect(container, imports.map { it.workId to it.entryId }) {
        try {
            loadNotice()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 网络失败时保留上次联网检查得到的提醒，不影响本机已导入资料查看。
        }
    }

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when {
                    e is CampusServiceError && e.status == 404 -> STALE
                    e is RulePackFileError -> e.message
                    else -> "无法完成操作，请检查网络或存储空间后重试。"
                }
            } finally {
                busy = false
            }
        }
    }

    preview?.let { p ->
        Dialog(onDismissRequest = { if (!busy) preview = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth().padding(12.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("发现《${p.work.name}》第${p.baselineVersion}版 → 第${p.latest.contentVersion}版", style = MaterialTheme.typography.titleMedium)
                    Text("原版次与本机记录逐一比对；只采纳勾选的条目或字段，未勾选的不改动本机，作者移除的商家不会删除本机资料。")
                    p.added.forEach { (id, merchant) ->
                        val checked = id in selection.addedEntryIds
                        Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                            selection = selection.copy(addedEntryIds = if (it) selection.addedEntryIds + id else selection.addedEntryIds - id)
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, null)
                            Text("新增 · ${merchant.name}")
                        }
                    }
                    p.updated.forEach { entry ->
                        Text("修改 · ${entry.name}")
                        entry.changes.forEach { change ->
                            val fields = selection.updatedFields[entry.entryId].orEmpty()
                            val checked = change.field in fields
                            Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                                val next = if (it) fields + change.field else fields - change.field
                                selection = selection.copy(updatedFields = selection.updatedFields + (entry.entryId to next))
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, null)
                                Text("${change.field.label} · 本机已修改时保留本机")
                            }
                        }
                    }
                    p.removed.forEach { entry ->
                        val checked = entry.entryId in selection.removedEntryIds
                        Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                            selection = selection.copy(removedEntryIds = if (it) selection.removedEntryIds + entry.entryId else selection.removedEntryIds - entry.entryId)
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, null)
                            Text("原清单已移除 · ${entry.name}（本机商家与群绑定始终保留）")
                        }
                    }
                    if (!p.hasChanges) Text("这一版与原版次内容一致。")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy && !selection.isEmpty, onClick = {
                            runAction {
                                val current = preview ?: return@runAction
                                val outcome = container.campusCatalogUpdateService.apply(current.work, current.latest, selection)
                                if (outcome.result.alreadyApplied) {
                                    onMessage("已采纳《${current.work.name}》第${current.latest.contentVersion}版，无需重复应用")
                                } else {
                                    val r = outcome.result
                                    val skip = if (r.skippedConflicts.isNotEmpty()) "；保留本机 ${r.skippedConflicts.size} 项" else ""
                                    onMessage("已采纳《${current.work.name}》第${outcome.followed.adoptedVersion}版更新：新增 ${r.added.size} 家，修改 ${r.updated.size} 家$skip")
                                }
                                preview = null
                                selection = CatalogUpdateSelection()
                                load()
                            }
                        }) { Text("采纳所选更新") }
                        TextButton(enabled = !busy, onClick = { preview = null; selection = CatalogUpdateSelection() }) { Text("取消") }
                    }
                }
            }
        }
    }

    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let { if (preview == null) Text(it, color = MaterialTheme.colorScheme.error) }
    if (imports.isNotEmpty() || follows.isNotEmpty()) {
        TextButton(enabled = !busy, onClick = { runAction { load() } }) { Text("刷新已导入与停用提醒") }
    }
    if (notices.isNotEmpty()) {
        Text("联系方式停用提醒", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        Text("以下提醒来自联网核对；今吃不会自动修改或删除本机已保存的联系方式、来源配置或实际群绑定，请自行查看处理。")
        notices.forEach { notice ->
            val row = imports.firstOrNull { it.workId == notice.workId && it.entryId == notice.entryId }
            val workName = imports.firstOrNull { it.workId == notice.workId }?.name ?: "原清单"
            val merchantName = row?.let { names[it.merchantId] } ?: "已导入商家"
            Text(
                "《$workName》· $merchantName · ${noticeFieldLabel(notice.field)}已停止在线分发，请自行核对本机资料；独立保存的联系方式和群绑定不会被自动修改。",
                style = MaterialTheme.typography.bodySmall,
            )
            if (row != null && names[row.merchantId] != null) {
                TextButton(onClick = { onMerchant(row.merchantId) }) { Text("查看本机商家") }
            }
        }
    }
    if (follows.isNotEmpty()) {
        Text("已关注清单", style = MaterialTheme.typography.titleMedium)
        follows.forEach { followed ->
            val latest = works.firstOrNull { it.id == followed.workId }
            Text("${followed.name} · ${followed.author}", style = MaterialTheme.typography.titleMedium)
            Text("${followed.school} ${followed.campus} · 已关注 · 已采用第${followed.adoptedVersion}版")
            followed.history.lastOrNull()?.let { last ->
                val applied = (last.added + last.updated.map { "修改 $it" }).takeIf { it.isNotEmpty() }?.joinToString("、").orEmpty()
                Text("上次采纳：第${last.fromVersion}版 → 第${last.toVersion}版${if (applied.isNotBlank()) "，$applied" else ""}")
            }
            if (latest != null && latest.contentVersion > followed.adoptedVersion) {
                Text("发现更新 · 第${latest.contentVersion}版（新增 ${latest.merchants.count { m -> followed.baseline.entryIds.none { it == m.id } }} 家）")
                Button(enabled = !busy, onClick = {
                    runAction {
                        val delivery = container.campusListService.select(latest, latest.merchants.map { it.id })
                        preview = container.campusCatalogUpdateService.preview(followed, latest, delivery)
                        selection = CatalogUpdateSelection()
                    }
                }) { Text("查看更新") }
            }
            TextButton(enabled = !busy, onClick = {
                runAction {
                    container.campusFollowStore.unfollow(followed.workId)
                    follows = container.campusFollowStore.list()
                    onMessage("已取消关注《${followed.name}》")
                }
            }) { Text("取消关注") }
        }
    }
    if (imports.isEmpty() && follows.isEmpty()) Text("尚未从目录导入清单。")
    imports.groupBy { it.workId }.values.forEach { entries ->
        val work = entries.first()
        Text("${work.name} · ${work.author}", style = MaterialTheme.typography.titleMedium)
        Text("${work.school} ${work.campus}")
        entries.forEach { row ->
            val name = names[row.merchantId]
            TextButton(enabled = name != null, onClick = { onMerchant(row.merchantId) }) {
                Text("${name ?: "商家已移除"} · 第${row.contentVersion}版")
            }
        }
    }
}
