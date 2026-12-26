package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun shareFailure(error: Exception): String = when {
    error is CampusServiceError && error.status == 410 -> "分享已到期或撤销。"
    error is CampusServiceError && error.status == 429 -> "生成次数或有效分享数已达上限，请稍后再试或先撤销旧分享。"
    error is CampusServiceError && error.status == 404 -> "暂时找不到这条分享，可能已下架或移除。"
    error is CampusServiceError && error.status == 409 -> "食单已换版，请刷新后重新核对。"
    else -> "暂时无法完成，请检查网络后重试。"
}

@Composable
internal fun ShareShopButton(container: AppContainer, work: CatalogWork, entry: CatalogMerchant, onMessage: (String) -> Unit) {
    var open by remember(work.id, entry.id) { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("share_entry_${entry.id}")) {
        Icon(Icons.Default.Share, contentDescription = "分享${entry.name}")
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("分享「${entry.name}」") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${work.author} · ${work.name} · 第 ${work.contentVersion} 版")
                Text("只分享这一家。口令可转发，始终指向最新公开版，商家移除或食单下架后失效。")
                Text("口令不含联系方式，对方确认导入后才可获取允许分享的字段。")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy, modifier = Modifier.testTag("copy_public_code"), onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    try {
                        val text = container.campusListService.shareShop(work, entry)
                        try {
                            container.externalLaunchPort.copyToClipboard("今吃食单", text)
                        } catch (e: IllegalStateException) {
                            error = "复制失败，请重试。"
                            return@launch
                        }
                        open = false
                        onMessage("已复制食单口令")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = shareFailure(e)
                    } finally { busy = false }
                }
            }) { Text(if (busy) "正在生成…" else "复制口令") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
    )
}

@Composable
internal fun OpenShopCode(service: CampusListService, onPrivate: (String, PrivatePreview) -> Unit, onResolved: (PublicShop) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("open_shop_code")) { Text("输入分享码") }
    if (!open) return
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val code = parseShopCode(text)
    androidx.activity.compose.BackHandler { open = false }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(256); error = null },
            enabled = !busy, label = { Text("粘贴今吃食单口令") },
            modifier = Modifier.fillMaxWidth().testTag("shop_code_input"),
        )
        if (text.isNotBlank() && code == null) Text("请粘贴完整的食单口令。")
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = code != null && !busy, modifier = Modifier.testTag("resolve_shop_code"), onClick = {
                if (code == null || busy) return@Button
                busy = true
                scope.launch {
                    try {
                        if (privateCode.matches(code)) onPrivate(code, service.previewPrivate(code))
                        else onResolved(service.resolveShop(code))
                        open = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = shareFailure(e)
                    } finally { busy = false }
                }
            }) { Text(if (busy) "正在打开…" else "查看分享") }
            TextButton(onClick = { open = false }) { Text("取消") }
        }
    }
}
