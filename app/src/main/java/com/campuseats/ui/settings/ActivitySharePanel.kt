package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.storage.GroupBuyActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun displayTime(value: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(value).atZone(zone).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))

@Composable
private fun ActivityFacts(activity: SharedActivity, zone: ZoneId) {
    Text(activity.merchant, style = MaterialTheme.typography.titleLarge)
    Text(listOfNotNull(activity.mode.displayName, activity.mealDay?.let { LocalDate.ofEpochDay(it).toString() },
        activity.slot?.displayName).joinToString(" · "))
    Text(activity.cutoff?.let { "截单时间 " + displayTime(it, zone) } ?: "截单时间待核实")
    if (activity.points.isNotEmpty()) Text("本场取餐点 · " + activity.points.joinToString("、"))
    if (activity.summary.isNotBlank()) Text(activity.summary)
}

@Composable
internal fun ActivityShareButton(
    container: AppContainer, activity: GroupBuyActivity, merchant: String, points: Map<String, String>,
    onMessage: (String) -> Unit, renew: Boolean = false,
) {
    var open by remember(activity.id) { mutableStateOf(false) }
    if (renew) TextButton(onClick = { open = true }) { Text("重新生成") }
    else IconButton(onClick = { open = true }) { Icon(Icons.Default.Share, contentDescription = "分享本场开团") }
    if (!open) return
    val snapshot = activity.forActivityShare(merchant, points)
    val store = container.privateShopStore
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf("") }
    var days by remember { mutableIntStateOf(7) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf(emptyList<PrivateShareRow>()) }
    suspend fun load() {
        rows = store.list().filter { it.code.startsWith("A") && it.merchantId == activity.merchantId &&
            it.expires > container.clock.nowEpochMillis() / 1000 }
    }
    fun launchAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { error = null; action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = shareFailure(e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(Unit) {
        try { days = store.days(); load() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = "读取历史分享失败。" }
        finally { busy = false }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text("分享本场开团") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ActivityFacts(snapshot, container.clock.zoneId())
                if (snapshot.closed) Text("已截单")
                Text("匿名暂存这次快照，不同步后续群消息。持码人可转发，撤销无法收回已保存的副本。")
                OutlinedTextField(summary, { summary = it.take(240) }, enabled = !busy, singleLine = true,
                    label = { Text("公开说明（可选）") }, supportingText = { Text("请勿填写群名、聊天原文、联系人或订单信息。") })
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 7, 30).forEach { n ->
                        FilterChip(days == n, { days = n }, enabled = !busy,
                            label = { Text(if (n == 1) "24 小时" else "$n 天") })
                    }
                }
                if (rows.isNotEmpty()) Text("这家店的开团分享")
                rows.forEach { row ->
                    TextButton(enabled = !busy, onClick = { launchAction { store.revoke(container.campusListService, row); load() } }) {
                        Text("撤销 " + displayTime(row.created * 1000, container.clock.zoneId()) + " 的分享")
                    }
                }
                Text("口令可转发，卸载今吃后可能无法提前撤销。")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                launchAction {
                    val text = store.shareActivity(container.campusListService, snapshot.copy(summary = summary.trim()),
                        days, activity.merchantId, activity.id)
                    load()
                    container.copyShare(text)
                    open = false
                }
            }) { Text("生成并复制") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("取消") } },
    )
}

@Composable
internal fun ActivityPreviewPanel(
    container: AppContainer, code: String, preview: ActivityPreview, close: () -> Unit, onMessage: (String) -> Unit,
) {
    val activity = preview.activity
    val scope = rememberCoroutineScope()
    val merchants by remember { container.merchantRepository.observeAllMerchants() }.collectAsState(emptyList())
    val local by remember { container.groupBuyRepository.observeActivities() }.collectAsState(emptyList())
    val matches = merchants.filter { it.merchant.name == activity.merchant && it.merchant.supplyMode == activity.supply }
    var now by remember { mutableLongStateOf(container.clock.nowEpochMillis()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(preview) {
        while (true) {
            now = container.clock.nowEpochMillis()
            val next = listOfNotNull(activity.cutoff, preview.expires * 1000).filter { it > now }.minOrNull() ?: break
            delay((next - now).coerceIn(1000L, 60000L))
        }
    }
    androidx.activity.compose.BackHandler { if (!busy) close() }
    if (now >= preview.expires * 1000) {
        Text("分享已过期。")
    } else {
        Text("开团快照 · " + displayTime(preview.created * 1000, container.clock.zoneId()) + " 分享")
        ActivityFacts(activity, container.clock.zoneId())
        Text(preview.status(now, matches.singleOrNull()?.merchant?.id, local), color = MaterialTheme.colorScheme.primary)
        Text("仅保存商家名称和类型，不会创建开团活动或订单。")
        Button(enabled = !busy && matches.isEmpty(), onClick = {
            busy = true
            scope.launch {
                try {
                    var receipt = ""
                    check(container.campusListService.activityPreview(code, true) { receipt = it } == preview)
                    if (container.saveActivityMerchant(activity)) container.recordShareWrite(receipt)
                    onMessage("已保存商家")
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = shareFailure(e) }
                finally { busy = false }
            }
        }) { Text(if (matches.isEmpty()) "保存商家" else "本机已有同名商家") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    TextButton(enabled = !busy, onClick = close) { Text("返回目录") }
}
