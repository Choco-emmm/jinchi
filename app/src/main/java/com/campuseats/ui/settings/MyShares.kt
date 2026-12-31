package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.storage.db.CatalogImport
import kotlinx.coroutines.*

internal fun PrivateShareRow.remaining(now: Long): String {
    if (expires == 0L) return "公开引用 · 随原作品更新"
    val left = expires - now
    return when {
        left <= 0 -> "已过期"
        left < 3600 -> "剩余 ${(left + 59) / 60} 分钟"
        else -> "剩余 ${left / 3600} 小时 ${left % 3600 / 60} 分钟"
    }
}

@Composable
internal fun MyShares(
    container: AppContainer, names: Map<String, String>, imports: List<CatalogImport>, message: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("my_shares")) {
        Text(if (expanded) "收起我的分享" else "我的分享")
    }
    if (!expanded) return
    val store = container.privateShopStore
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<PrivateShareRow>?>(null) }
    var now by remember { mutableLongStateOf(container.clock.nowEpochMillis() / 1000) }
    var revoking by remember { mutableStateOf<PrivateShareRow?>(null) }
    var show by remember { mutableStateOf<PrivateShareRow?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(store, refresh) {
        try { rows = store.list() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "无法读取本机分享记录。" }
    }
    LaunchedEffect(rows) {
        while (true) {
            now = container.clock.nowEpochMillis() / 1000
            val left = rows.orEmpty().map { it.expires - now }.filter { it > 0 }.minOrNull() ?: break
            delay(minOf(60L, left) * 1000)
        }
    }
    Text("仅本机可管理。转发沿用原有效期，卸载今吃后可能无法撤销。", style = MaterialTheme.typography.bodySmall)
    if (rows?.isEmpty() == true) Text("本机还没有创建过分享。")
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    rows.orEmpty().forEach { row ->
        key(row.code) {
            HorizontalDivider()
            Text(row.name.ifBlank { "今吃分享" }, style = MaterialTheme.typography.titleSmall)
            Text(row.remaining(now) + " · …" + row.code.takeLast(4), style = MaterialTheme.typography.bodySmall)
            if (row.expires > 0 && row.expires <= now) {
                RenewShare(container, row, names, imports, message)
            } else {
                var count by remember { mutableStateOf<Int?>(null) }
                var querying by remember { mutableStateOf(false) }
                TextButton(enabled = !querying, onClick = {
                    querying = true
                    scope.launch {
                        try { count = container.campusListService.shareCount(row) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { message("暂时无法获取导入设备数。") }
                        finally { querying = false }
                    }
                }) { Text(count?.let { "已成功导入 · $it 台设备" } ?: "查看成功导入设备数") }
                ShareState(container, row, message) { RenewShare(container, row, names, imports, message) }
                TextButton(onClick = { show = row }) { Text("海报与二维码") }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        try { container.copySharePart(row.code, row.code); message("已复制口令") }
                        catch (_: IllegalStateException) { message("无法复制，请出示二维码。") }
                    }) { Text("复制口令") }
                    TextButton(onClick = { revoking = row }) { Text("撤销") }
                }
            }
        }
    }
    LaunchedEffect(store) { container.shareInbox.copiedEvents.collect { refresh++ } }
    show?.let { ShareSuccessDialog(container, it.code, it.expires) { show = null } }
    revoking?.let { row ->
        AlertDialog(
            onDismissRequest = { if (!busy) revoking = null },
            title = { Text("撤销这次分享？") },
            text = { Text("《${row.name}》的这条口令、链接和二维码都会失效。原作品和已导入的资料会保留，已发图片和文字无法收回。") },
            dismissButton = { TextButton(enabled = !busy, onClick = { revoking = null }) { Text("取消") } },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            store.revoke(container.campusListService, row)
                            refresh++
                            message("已撤销分享")
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = shareFailure(e) }
                        finally { busy = false; revoking = null }
                    }
                }) { Text("确认撤销") }
            },
        )
    }
}

@Composable
private fun RenewShare(
    container: AppContainer, row: PrivateShareRow, names: Map<String, String>,
    imports: List<CatalogImport>, message: (String) -> Unit,
) {
    val merchant = names[row.merchantId]
    when {
        row.code.startsWith("S") && merchant != null ->
            LocalShopShareButton(container, row.merchantId, imports.filter { it.merchantId == row.merchantId }, message, renew = true)
        row.code.startsWith("B") && row.sourceIds.any { it in names } -> {
            var open by remember { mutableStateOf(false) }
            TextButton(onClick = { open = true }) { Text("重新生成") }
            if (open) BatchShopShareDialog(container, row.sourceIds.filter { it in names }, { open = false }, message)
        }
        row.code.startsWith("I") && row.foodDraft.isNotEmpty() ->
            FoodShareButton(container, row.foodDraft, message, renew = true)
        row.code.startsWith("A") && merchant != null && row.sourceIds.singleOrNull()?.isNotBlank() == true -> {
            val activities by remember { container.groupBuyRepository.observeActivities() }.collectAsState(emptyList())
            val points by remember { container.pickupPointRepository.observeAll() }.collectAsState(emptyList())
            val activity = activities.firstOrNull { it.id == row.sourceIds.single() && it.merchantId == row.merchantId }
            if (activity == null) Text("原开团已不可用")
            else ActivityShareButton(container, activity, merchant, points.associate { it.id to it.name }, message, renew = true)
        }
        else -> Text("原资料不可用，请重新选择分享内容。", style = MaterialTheme.typography.bodySmall)
    }
}
