package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.db.CatalogImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LocalShopShareButton(
    container: AppContainer, merchantId: String, sources: List<CatalogImport>, onMessage: (String) -> Unit, renew: Boolean = false,
) {
    var open by remember(merchantId) { mutableStateOf(false) }
    if (renew) TextButton(onClick = { open = true }) { Text("重新生成") }
    else IconButton(onClick = { open = true }, modifier = Modifier.testTag("share_local_shop")) {
        Icon(Icons.Default.Share, contentDescription = "分享商家")
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    val store = container.privateShopStore
    val service = container.campusListService
    var choice by remember { mutableStateOf<RulePackChoice?>(null) }
    var days by remember { mutableIntStateOf(7) }
    var contacts by remember { mutableStateOf(emptySet<PostcardContact>()) }
    var source by remember { mutableStateOf<CatalogImport?>(null) }
    var rows by remember { mutableStateOf(emptyList<PrivateShareRow>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    suspend fun refresh() {
        rows = store.list().filter { it.code.startsWith("S") && it.merchantId == merchantId && it.expires > container.clock.nowEpochMillis() / 1000 }
    }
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
    LaunchedEffect(merchantId) {
        busy = true
        try {
            days = store.days()
            val preferred = store.preferredSource(merchantId)
            source = sources.firstOrNull { preferred == (it.workId to it.entryId) }
            refresh()
            choice = container.backupService.rulePackCatalog().choices.single { it.id == merchantId }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "暂时读不到这家店的资料，请关闭后重试。"
        } finally {
            busy = false
        }
    }
    fun copyCode(text: String) {
        try {
            container.copyShare(text)
            open = false
        } catch (e: Exception) {
            error = "复制失败，请重新复制。"
        }
    }
    val local = choice
    val original = source
    SharePostcardDialog(
        selection = listOf(merchantId, local, original, contacts, days),
        busy = busy, setBusy = { busy = it }, close = { open = false },
        title = { Text("分享商家") }, ready = local != null, copy = { container.copyShare(it) },
        generate = {
            if (original == null) {
                store.create(service, checkNotNull(local).postcardSnapshot(contacts), days, merchantId)
            } else {
                val work = service.catalog().singleOrNull { it.id == original.workId }
                    ?: throw CampusServiceError(404, "missing_work")
                val entry = work.merchants.singleOrNull { it.id == original.entryId }
                    ?: throw CampusServiceError(404, "missing_entry")
                val text = service.shareShop(store, work, entry)
                store.preferOriginal(merchantId, work.id, entry.id)
                text
            }
        },
    ) {
        if (local != null) {
            val shop = local.postcardSnapshot(contacts)
            val details = listOfNotNull(
                "${shop.channels.size} 个渠道".takeIf { shop.channels.isNotEmpty() },
                "${shop.groupTemplates.size} 组参考规则".takeIf { shop.groupTemplates.isNotEmpty() },
                "${shop.bookingWindowRules.size} 条规律".takeIf { shop.bookingWindowRules.isNotEmpty() },
            )
            SharePostcardPreviewCard(
                target = shop.name,
                scope = if (original == null) details.joinToString(" · ") else null,
                days = days.takeIf { original == null },
                publicValidity = "商家移除、食单下架或撤销后失效",
            )
            ShopShareSource(sources, original, !busy) {
                if (it != null) contacts = emptySet()
                source = it
            }
            if (original == null) {
                ShareDuration(days, !busy) { days = it }
                if (shop.pickupPoints.isNotEmpty()) Text("取餐点 · " + shop.pickupPoints.joinToString("、"))
                ShopContactChoice(local, contacts, !busy, showShopName = false) { contacts = it }
                if (rows.isNotEmpty()) HorizontalDivider()
                rows.forEach { row ->
                    val until = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.expires * 1000))
                    Text("有效至 $until")
                    Row {
                        TextButton(enabled = !busy, onClick = { copyCode("今吃食单【" + row.code + "】") }) { Text("再次复制") }
                        TextButton(enabled = !busy, onClick = { act { store.revoke(service, row); refresh() } }) { Text("撤销分享") }
                    }
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun ShopShareSource(
    sources: List<CatalogImport>,
    selected: CatalogImport?,
    enabled: Boolean,
    select: (CatalogImport?) -> Unit,
) {
    if (sources.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("分享来源", style = MaterialTheme.typography.titleSmall)
        FilterChip(selected = selected == null, onClick = { select(null) }, enabled = enabled,
            label = { Text("本机资料") })
        sources.forEach { item ->
            FilterChip(selected = selected == item, onClick = { select(item) }, enabled = enabled,
                label = { Text("公开原版 · ${item.author}《${item.name}》") })
        }
    }
}
