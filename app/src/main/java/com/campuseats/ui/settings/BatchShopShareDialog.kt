package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.db.CatalogImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

@Composable
internal fun BatchShopShareDialog(
    container: AppContainer, ids: List<String>, close: () -> Unit, onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = container.privateShopStore
    val service = container.campusListService
    var shops by remember { mutableStateOf(emptyList<RulePackChoice>()) }
    var sources by remember { mutableStateOf(emptyMap<String, List<CatalogImport>>()) }
    var originals by remember { mutableStateOf(emptyMap<String, CatalogImport>()) }
    var days by remember { mutableIntStateOf(7) }
    var contacts by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var previous by remember { mutableStateOf(emptyList<PrivateShareRow>()) }
    suspend fun refresh() {
        previous = store.list().filter { it.code.startsWith("B") && it.expires > container.clock.nowEpochMillis() / 1000 }
    }
    LaunchedEffect(ids) {
        try {
            val choices = container.backupService.rulePackCatalog().choices.associateBy { it.id }
            sources = container.database.catalogImportDao().all().groupBy { it.merchantId }
            days = store.days()
            refresh()
            shops = ids.map { choices.getValue(it) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = "无法读取所选商家，请重新选择。" }
    }
    val publicWork = if (originals.size == ids.size) originals.values.map { it.workId }.distinct().singleOrNull() else null
    fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = shareFailure(e) }
            finally { busy = false }
        }
    }
    fun copy(text: String) {
        container.externalLaunchPort.copyToClipboard("今吃食单", text)
        close()
        onMessage("已复制食单口令")
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("分享所选 ${ids.size} 家") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (publicWork == null) {
                    Text("匿名暂存，持码人可转发。我的配置包含基本资料、渠道、参考规则、规律和取餐点名称。")
                    Text("公开原版随原作者更新。卸载可能失去撤销权限，撤销不会收回已导入的副本。")
                    if (ids.size > 50) Text("私人分享一次最多 50 家，请减少勾选。")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 7, 30).forEach { value ->
                            FilterChip(days == value, { days = value }, enabled = !busy,
                                label = { Text(if (value == 1) "24 小时" else "$value 天") })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(contacts, { contacts = it }, enabled = !busy)
                        Text("附上所选商家的文字联系方式")
                    }
                } else Text("引用同一份公开食单的最新原版，保留署名。对方确认导入后可获取允许分享的联系方式。")
                shops.forEach { shop ->
                    HorizontalDivider()
                    Text(shop.merchant.name, style = MaterialTheme.typography.titleMedium)
                    val options = sources[shop.id].orEmpty()
                    if (options.isNotEmpty()) {
                        FilterChip(shop.id !in originals, { originals = originals - shop.id },
                            label = { Text("我的配置") }, enabled = !busy)
                        options.forEach { ref ->
                            FilterChip(originals[shop.id] == ref, { originals = originals + (shop.id to ref) },
                                label = { Text("公开原版 · ${ref.author}《${ref.name}》") }, enabled = !busy)
                        }
                    }
                    if (shop.id !in originals) {
                        if (shop.availablePoints.isNotEmpty()) Text(shop.availablePoints.joinToString("、"))
                        if (contacts) shop.privateSnapshot(true).contacts.forEach {
                            Text(listOf(it.wechatId, it.phone, it.joinInstructions).filter(String::isNotBlank).joinToString(" · "))
                        }
                    }
                }
                previous.forEach { row ->
                    HorizontalDivider()
                    Text(row.name + " · 有效至 " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.expires * 1000)))
                    Row {
                        TextButton(enabled = !busy, onClick = { act { copy("今吃食单【" + row.code + "】") } }) { Text("再次复制") }
                        TextButton(enabled = !busy, onClick = { act { store.revoke(service, row); refresh() } }) { Text("撤销分享") }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy && shops.isNotEmpty() && (ids.size <= 50 || publicWork != null), onClick = {
                act {
                    if (publicWork != null) {
                        val work = service.catalog().singleOrNull { it.id == publicWork }
                            ?: throw CampusServiceError(404, "share_unavailable")
                        val keys = originals.values.map { it.entryId }.toSet()
                        if (!work.merchants.map { it.id }.containsAll(keys)) throw CampusServiceError(404, "share_unavailable")
                        copy(service.shareSelection(work, keys, false))
                    } else {
                        val entries = buildJsonArray {
                            shops.forEach { local ->
                                addJsonObject {
                                    val ref = originals[local.id]
                                    if (ref == null) put("merchant", Json.encodeToJsonElement(local.privateSnapshot(contacts)))
                                    else {
                                        putJsonObject("original") {
                                            put("workId", ref.workId)
                                            put("entryId", ref.entryId)
                                        }
                                        put("includeContacts", contacts)
                                    }
                                }
                            }
                        }
                        val name = shops.first().merchant.name + "等 ${shops.size} 家"
                        val text = store.createBatch(service, entries, days, name)
                        refresh()
                        copy(text)
                    }
                }
            }) { Text("生成并复制") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("取消") } },
    )
}
