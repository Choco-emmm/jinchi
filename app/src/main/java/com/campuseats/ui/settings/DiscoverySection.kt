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

@Composable
internal fun DiscoverLists(
    container: AppContainer,
    onUpdate: () -> Unit,
    onMessage: (String) -> Unit,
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
    var review by remember { mutableStateOf<Pair<CatalogDelivery, TemplateImportPreview>?>(null) }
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
        works = container.campusListService.catalog()
    }
    LaunchedEffect(container) { refresh() }

    suspend fun preview(delivery: CatalogDelivery, entry: Entry? = null) {
        try {
            review = delivery to container.previewCatalog(delivery)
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
    review?.let { (delivery, diff) ->
        val ids = checkNotNull(diff.reviewedIds)
        Dialog(onDismissRequest = { if (!busy) { review = null; active = null } }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            RulePackImportPreviewScreen(
                preview = diff, selectedIds = ids, onToggle = {}, confirming = busy,
                onCancel = { review = null; active = null },
                onDecide = { id, decision ->
                    runAction {
                        review = delivery to container.backupService.reviewTemplate(diff, ids, diff.decisions + (id to decision))
                    }
                },
                onConfirm = {
                    runAction {
                        val result = container.commitCatalog(delivery, diff)
                        if (result.rows.isNotEmpty()) {
                            try {
                                container.campusListService.recordCatalogImport(delivery.id, container.catalogDeviceId)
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
        Text("勾选后预览规则差异，确认前不保存商家。")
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
}

@Composable
internal fun ImportedLists(container: AppContainer, onMerchant: (String) -> Unit) {
    val imports by remember { container.database.catalogImportDao().observe() }.collectAsState(emptyList())
    val names by remember { container.merchantRepository.observeMerchantNameIndex() }.collectAsState(emptyMap())
    if (imports.isEmpty()) Text("尚未从目录导入清单。")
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
