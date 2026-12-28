package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
    key(ids.toList()) {
        BatchPostcard(container, ids.toList(), close)
    }
}

@Composable
private fun BatchPostcard(container: AppContainer, ids: List<String>, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val store = container.privateShopStore
    val service = container.campusListService
    var shops by remember { mutableStateOf(emptyList<RulePackChoice>()) }
    var sources by remember { mutableStateOf(emptyMap<String, List<CatalogImport>>()) }
    var originals by remember { mutableStateOf(emptyMap<String, CatalogImport>()) }
    var days by remember { mutableIntStateOf(7) }
    var contacts by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var previous by remember { mutableStateOf(emptyList<PrivateShareRow>()) }
    suspend fun refresh() {
        previous = store.list().filter { it.code.startsWith("B") && it.expires > container.clock.nowEpochMillis() / 1000 }
    }
    var loadAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(ids, loadAttempt) {
        error = null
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
    val refs = originals
    val optedIn = contacts
    val duration = days
    SharePostcardDialog(
        selection = listOf(shops, refs, optedIn, duration), busy = busy, setBusy = { busy = it },
        close = close, copy = { container.copyShare(it) },
        ready = shops.isNotEmpty() && (ids.size <= 50 || publicWork != null),
        generate = {
            if (publicWork != null) {
                val work = service.catalog().singleOrNull { it.id == publicWork }
                    ?: throw CampusServiceError(404, "share_unavailable")
                val keys = refs.values.map { it.entryId }.toSet()
                if (!work.merchants.map { it.id }.containsAll(keys)) throw CampusServiceError(404, "share_unavailable")
                service.shareSelection(store, work, keys, false)
            } else {
                val name = shops.first().merchant.name + if (shops.size > 1) "等 ${shops.size} 家" else ""
                store.createBatch(service, batchPostcardEntries(shops, refs, optedIn), duration, name, ids)
            }
        },
    ) {
        if (shops.isEmpty() && error != null) {
            TextButton(onClick = { loadAttempt++ }) { Text("重新读取") }
        }
        if (shops.isNotEmpty()) {
            val scopeLabel = when {
                publicWork != null -> "最新公开原版"
                refs.isEmpty() -> "我的配置"
                refs.size == shops.size -> "多份公开原版"
                else -> "我的配置与公开原版"
            }
            SharePostcardPreviewCard(
                shops.singleOrNull()?.merchant?.name ?: "所选商家", scopeLabel,
                count = shops.size, days = days.takeIf { publicWork == null },
            )
            if (publicWork == null) {
                ShareDuration(days, !busy) { days = it }
                if (ids.size > 50) Text("私人分享一次最多 50 家，请减少勾选。")
                if (refs.size < shops.size) {
                    val local = shops.filter { it.id !in refs }.map { it.privateSnapshot(false) }
                    Text(listOfNotNull(
                        "基本资料",
                        "渠道".takeIf { local.any { it.channels.isNotEmpty() } },
                        "参考规则".takeIf { local.any { it.groupTemplates.isNotEmpty() } },
                        "规律".takeIf { local.any { it.bookingWindowRules.isNotEmpty() } },
                        "取餐点".takeIf { local.any { it.pickupPoints.isNotEmpty() } },
                    ).joinToString(" · "))
                }
                if (refs.isNotEmpty()) Text("公开原版随作者更新，不附联系方式。")
            } else Text("导入后仅可获取原作者授权的联系方式。")
        }
        shops.forEach { shop ->
            val options = sources[shop.id].orEmpty()
            if (shops.size > 1) {
                HorizontalDivider()
                Text(shop.merchant.name, style = MaterialTheme.typography.titleMedium)
            }
            if (options.isNotEmpty()) {
                TextButton(enabled = !busy, onClick = { originals = originals - shop.id }) {
                    Text(if (shop.id in refs) "我的配置" else "已选 · 我的配置")
                }
                options.forEach { ref ->
                    TextButton(enabled = !busy, onClick = {
                        contacts = contacts - shop.id
                        originals = originals + (shop.id to ref)
                    }) {
                        val prefix = if (refs[shop.id] == ref) "已选 · " else ""
                        Text(prefix + "公开原版 · ${ref.author}《${ref.name}》")
                    }
                }
            }
            if (shop.id !in refs) {
                if (shop.availablePoints.isNotEmpty()) Text(shop.availablePoints.joinToString("、"))
                ShopContactChoice(shop, shop.id in contacts, !busy) { checked ->
                    contacts = if (checked) contacts + shop.id else contacts - shop.id
                }
            }
        }
        if (previous.isNotEmpty()) Text("历史分享 · 与本次选择无关")
        previous.forEach { row ->
            HorizontalDivider()
            Text(row.name + " · 有效至 " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.expires * 1000)))
            TextButton(enabled = !busy, onClick = {
                act {
                    container.copyShare("今吃食单【" + row.code + "】")
                    close()
                }
            }) { Text("再次复制旧口令") }
            TextButton(enabled = !busy, onClick = { act { store.revoke(service, row); refresh() } }) { Text("撤销分享") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun ShopContactChoice(shop: RulePackChoice, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    val lines = shop.privateSnapshot(true).contacts.map {
        listOf(it.wechatId, it.phone, it.joinInstructions).filter(String::isNotBlank).joinToString(" · ")
    }.filter(String::isNotBlank)
    if (lines.isEmpty()) return
    ShareCheck("附上${shop.merchant.name}的文字联系方式", checked, enabled, change)
    if (checked) lines.forEach { Text(it) }
}

internal fun batchPostcardEntries(
    shops: List<RulePackChoice>, originals: Map<String, CatalogImport>, contacts: Set<String>,
) = buildJsonArray {
    shops.forEach { shop ->
        addJsonObject {
            val ref = originals[shop.id]
            if (ref == null) put("merchant", Json.encodeToJsonElement(shop.privateSnapshot(shop.id in contacts)))
            else {
                putJsonObject("original") {
                    put("workId", ref.workId)
                    put("entryId", ref.entryId)
                }
                put("includeContacts", false)
            }
        }
    }
}
