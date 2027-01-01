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

internal fun displayTime(value: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(value).atZone(zone).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))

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
    val draft = snapshot.copy(summary = summary.trim())
    SharePostcardDialog(
        selection = listOf(activity.id, draft, days), busy = busy, setBusy = { busy = it },
        close = { open = false }, copy = { container.copyShare(it) },
        generate = {
            store.shareActivity(container.campusListService, draft, days, activity.merchantId, activity.id)
        },
    ) {
        val facts = listOfNotNull(
            snapshot.mealDay?.let { LocalDate.ofEpochDay(it).toString() },
            snapshot.slot?.displayName,
            if (snapshot.closed) "已截单" else snapshot.cutoff?.let { displayTime(it, container.clock.zoneId()) + " 截单" } ?: "截单时间待核实",
        )
        SharePostcardPreviewCard(
            snapshot.merchant, "本场开团快照 · ${snapshot.mode.displayName}", days = days,
            credit = facts.joinToString(" · "),
        )
        ShareDuration(days, !busy) { days = it }
        if (snapshot.points.isNotEmpty()) Text("取餐点 · " + snapshot.points.joinToString("、"))
        OutlinedTextField(summary, { summary = it.take(240) }, enabled = !busy, maxLines = 4,
            label = { Text("公开说明（可选）") },
            supportingText = { Text("请勿填写群名、聊天原文、联系人或订单信息。") })
        if (rows.isNotEmpty()) Text("这家店的开团分享")
        rows.forEach { row ->
            TextButton(enabled = !busy, onClick = { launchAction { store.revoke(container.campusListService, row); load() } }) {
                Text("撤销 " + displayTime(row.created * 1000, container.clock.zoneId()) + " 的分享")
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun ActivityPreviewPanel(
    container: AppContainer, code: String, preview: ActivityPreview, close: () -> Unit, onMessage: (String) -> Unit,
    onMerchant: (String) -> Unit,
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
    val zone = container.clock.zoneId()
    val match = matches.singleOrNull()?.merchant?.id
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (now >= preview.expires * 1000) {
            Text("分享已过期。")
        } else {
            ActivityShareTicket(activity, zone, displayTime(preview.created * 1000, zone),
                preview.status(now, match, local))
            when {
                matches.size > 1 -> Text("有多家同名商家，请到商家页核对。")
                match != null -> Button(onClick = { onMerchant(match) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth()) { Text("查看商家") }
                else -> Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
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
                }) { Text("保存商家") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(enabled = !busy, onClick = close) { Text("返回目录") }
            ReportShare(container, code, onMessage)
        }
    }
}
