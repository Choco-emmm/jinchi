package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class ShareDecision(val id: String, val state: String, val reason: String, val field: String)

internal suspend fun CampusListService.shareDecisions(row: PrivateShareRow): List<ShareDecision> {
    val response = post("shares/decisions", buildJsonObject {
        put("code", row.code)
        put("management", row.management)
    }, null)
    return Json.decodeFromJsonElement(response.getValue("decisions"))
}

@Composable
internal fun ReportShare(container: AppContainer, code: String, onMessage: (String) -> Unit) {
    var open by remember(code) { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("举报这条分享") }
    if (open) ShareComplaint(container, code, null, null, { open = false }, onMessage)
}

@Composable
private fun ShareComplaint(
    container: AppContainer, code: String, owner: PrivateShareRow?, decision: ShareDecision?,
    close: () -> Unit, onMessage: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val title = if (owner == null) "举报这条分享" else "申请复核"
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (owner == null) "请说明涉及的商家和问题。仅管理员可见，请勿填写私人资料。"
                    else "复核期间原处理仍生效，请说明需要重新核对的情况。")
                OutlinedTextField(text, { text = it.take(500) }, enabled = !busy, label = { Text("情况说明") })
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy && text.isNotBlank(), onClick = {
                busy = true
                scope.launch {
                    try {
                        val result = container.campusListService.post(
                            if (owner == null) "shares/report" else "shares/appeal", buildJsonObject {
                                put("code", code)
                                put("message", text.trim())
                                if (owner != null) {
                                    put("management", owner.management)
                                    put("id", requireNotNull(decision).id)
                                }
                            }, null)
                        check(result.getValue("submitted").jsonPrimitive.boolean)
                        onMessage("已提交，等待管理员核对。")
                        close()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = "未能提交，请检查分享状态后重试。" }
                    finally { busy = false }
                }
            }) { Text("提交") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun ShareState(container: AppContainer, row: PrivateShareRow, onMessage: (String) -> Unit, renew: @Composable () -> Unit) {
    var loading by remember { mutableStateOf(false) }
    var decisions by remember { mutableStateOf<List<ShareDecision>?>(null) }
    var appeal by remember { mutableStateOf<ShareDecision?>(null) }
    val scope = rememberCoroutineScope()
    fun load() {
        loading = true
        scope.launch {
            try { decisions = container.campusListService.shareDecisions(row) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { onMessage("暂时无法查询这条分享。") }
            finally { loading = false }
        }
    }
    TextButton(enabled = !loading, onClick = { load() }) { Text(if (loading) "查询中…" else "处理记录与复核") }
    decisions?.let { rows ->
        if (rows.isEmpty()) Text("暂无处理记录。")
        rows.forEach { item ->
            val subject = when (item.field) {
                "phone" -> "电话"
                "wechatId" -> "微信号"
                "joinInstructions" -> "入群说明"
                else -> "整条分享"
            }
            val state = when (item.state) {
                "restored" -> "已恢复"
                "appealed" -> "复核中，仍停用"
                "upheld" -> "维持停用"
                else -> "已停用"
            }
            Text("$subject · $state", style = MaterialTheme.typography.titleSmall)
            Text(item.reason)
            if (item.state == "blocked") TextButton(onClick = { appeal = item }) { Text("申请复核") }
        }
        if (rows.any { it.state != "restored" } && row.expires > 0) renew()
    }
    appeal?.let { item ->
        ShareComplaint(container, row.code, row, item, { appeal = null }) { onMessage(it); load() }
    }
}
