package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
    var contacts by remember { mutableStateOf(false) }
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
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text("分享商家") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sources.isNotEmpty()) {
                    FilterChip(selected = source == null, onClick = { source = null }, enabled = !busy,
                        label = { Text("我的版本") })
                    sources.forEach { item ->
                        FilterChip(selected = source == item, onClick = { source = item }, enabled = !busy,
                            label = { Text("公开原版 · " + item.author + "《" + item.name + "》") })
                    }
                }
                if (source != null) {
                    Text("口令始终指向这家店的最新公开版。不会上传本机改动。")
                } else choice?.let { local ->
                    val shop = local.privateSnapshot(contacts)
                    Text(shop.name + " · 匿名暂存，持码人可转发。之后修改本机资料不会改变分享。")
                    Text("卸载今吃可能失去撤销权限。撤销后，别人已导入的资料仍会保留。")
                    Text("基本资料 · ${shop.channels.size} 个渠道 · ${shop.groupTemplates.size} 组参考规则 · ${shop.bookingWindowRules.size} 条规律")
                    if (shop.pickupPoints.isNotEmpty()) Text("取餐点 · " + shop.pickupPoints.joinToString("、"))
                    if (local.availableContacts.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(contacts, { contacts = it }, enabled = !busy)
                            Text("附上商家文字联系方式")
                        }
                        shop.contacts.forEach { Text(listOf(it.wechatId, it.phone, it.joinInstructions).filter(String::isNotBlank).joinToString(" · ")) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1, 7, 30).forEach { value ->
                            FilterChip(selected = days == value, onClick = { days = value }, enabled = !busy,
                                label = { Text(if (value == 1) "24 小时" else "$value 天") })
                        }
                    }
                    rows.forEach { row ->
                        val until = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.expires * 1000))
                        Text("有效至 $until")
                        Row {
                            TextButton(enabled = !busy, onClick = { copyCode("今吃食单【" + row.code + "】") }) { Text("再次复制") }
                            TextButton(enabled = !busy, onClick = { act { store.revoke(service, row); refresh() } }) { Text("撤销分享") }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy && choice != null, onClick = {
                val original = source
                act {
                    if (original == null) {
                        val text = store.create(service, checkNotNull(choice).privateSnapshot(contacts), days, merchantId)
                        refresh()
                        copyCode(text)
                    } else {
                        val work = service.catalog().singleOrNull { it.id == original.workId }
                            ?: throw CampusServiceError(404, "missing_work")
                        val entry = work.merchants.singleOrNull { it.id == original.entryId }
                            ?: throw CampusServiceError(404, "missing_entry")
                        val text = service.shareShop(store, work, entry)
                        store.preferOriginal(merchantId, work.id, entry.id)
                        copyCode(text)
                    }
                }
            }) { Text(if (busy) "请稍候…" else "生成并复制") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("取消") } },
    )
}
