package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.campus.CatalogUpdatePreview
import com.campuseats.campus.CatalogUpdateSelection
import com.campuseats.campus.CatalogWork
import com.campuseats.campus.FollowedList
import com.campuseats.campus.FollowMode
import com.campuseats.campus.catalog
import com.campuseats.campus.select
import com.campuseats.core.AppContainer
import com.campuseats.storage.db.CatalogImport
import com.campuseats.ui.settings.CatalogUpdateDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 商家详情里的食单来源集中列表（spec 104–108、140）。
 *
 * 按作品/作者列出本机商家来自的各份食单，展示导入版本与关注状态；对仍在追更且有新版的
 * 来源，可直接打开差异预览并逐项采纳，复用设置页同一套预览/采纳对话框。
 */
@Composable
internal fun MerchantCatalogSourceSection(
    imports: List<CatalogImport>,
    container: AppContainer,
    onMessage: (String) -> Unit,
) {
    if (imports.isEmpty()) return
    var follows by remember { mutableStateOf(emptyList<FollowedList>()) }
    var works by remember { mutableStateOf(emptyList<CatalogWork>()) }
    var preview by remember { mutableStateOf<CatalogUpdatePreview?>(null) }
    var selection by remember { mutableStateOf(CatalogUpdateSelection()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(container, imports.map { it.workId }.distinct()) {
        runCatching {
            follows = container.campusFollowStore.list()
            works = container.campusListService.catalog()
        }
    }

    fun openPreview(workId: String) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val latestWork = works.firstOrNull { it.id == workId } ?: return@launch
                val followed = container.campusFollowStore.get(workId) ?: return@launch
                val delivery = container.campusListService.select(latestWork, latestWork.merchants.map { it.id })
                preview = container.campusCatalogUpdateService.preview(followed, latestWork, delivery)
                selection = CatalogUpdateSelection()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "无法读取原食单最新版本，请检查网络后重试。"
            } finally {
                busy = false
            }
        }
    }

    fun applyCurrent() {
        if (busy) return
        busy = true
        scope.launch {
            val current = preview ?: return@launch
            try {
                val outcome = container.campusCatalogUpdateService.apply(current.work, current.latest, selection)
                if (outcome.result.alreadyApplied) {
                    onMessage("已采纳《${current.work.name}》第${current.latest.contentVersion}版，无需重复应用")
                } else {
                    val r = outcome.result
                    onMessage("已采纳《${current.work.name}》第${outcome.followed.adoptedVersion}版更新：新增 ${r.added.size} 家，修改 ${r.updated.size} 家")
                }
                preview = null
                selection = CatalogUpdateSelection()
                follows = container.campusFollowStore.list()
                works = container.campusListService.catalog()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "采纳失败，已保留本机资料，请重试。"
            } finally {
                busy = false
            }
        }
    }

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("食单来源", style = MaterialTheme.typography.titleMedium)
            imports.groupBy { it.workId }.forEach { (workId, entries) ->
                val row = entries.first()
                val followed = follows.firstOrNull { it.workId == workId }
                val latest = works.firstOrNull { it.id == workId }
                val hasUpdate = followed != null && latest != null &&
                    latest.contentVersion > followed.adoptedVersion &&
                    !followed.isSkipped(latest.contentVersion)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("《${row.name}》· ${row.author.ifBlank { "匿名作者" }}")
                        val followLabel = when (followed?.mode) {
                            FollowMode.FOLLOW_ONLY -> "仅关注"
                            FollowMode.FOLLOW_AND_IMPORT -> "导入并关注"
                            FollowMode.IMPORT_ONLY -> "仅导入"
                            null -> "未关注"
                        }
                        Text(
                            "导入第 ${row.contentVersion} 版 · $followLabel" +
                                (if (followed != null) " · 已采用第 ${followed.adoptedVersion} 版" else ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (hasUpdate) {
                        OutlinedButton(onClick = { openPreview(workId) }, enabled = !busy) { Text("查看更新") }
                    }
                }
            }
        }
    }

    preview?.let { current ->
        CatalogUpdateDialog(
            preview = current,
            selection = selection,
            busy = busy,
            error = error,
            onSelectionChange = { selection = it },
            onApply = ::applyCurrent,
            onCancel = { preview = null; selection = CatalogUpdateSelection() },
        )
    }
}
