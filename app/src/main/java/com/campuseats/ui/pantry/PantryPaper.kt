@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.campuseats.ui.pantry

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.foodart.FoodArtInput
import com.campuseats.storage.*
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.foodArtInput
import kotlinx.coroutines.launch

internal val orange = Color(0xFFFF6838)
internal val gold = Color(0xFFFFCE4D)
internal val edge = Color(0xFF312113)
internal val pale: Color @Composable get() =
    if (MaterialTheme.colorScheme.background.luminance() < .5f) Color(0xFF523E1E) else Color(0xFFFFEDB4)

@Composable
internal fun PantryPaper(content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val dark = base.background.luminance() < .5f
    val ink = if (dark) Color(0xFFFFF2D6) else Color(0xFF322214)
    val card = if (dark) Color(0xFF322B24) else Color(0xFFFFFDF6)
    MaterialTheme(colorScheme = base.copy(
        background = if (dark) Color(0xFF241F1A) else Color(0xFFFFF8E9),
        surface = card, surfaceContainer = card, onBackground = ink, onSurface = ink,
        outlineVariant = if (dark) Color(0xFF62503E) else Color(0xFFDECCB1),
        onSurfaceVariant = if (dark) Color(0xFFD2B99E) else Color(0xFF795F49),
        primary = if (dark) Color(0xFFACDCB5) else Color(0xFF20543C),
        error = if (dark) Color(0xFFFF936C) else Color(0xFFB5370D),
    )) { CompositionLocalProvider(LocalContentColor provides ink, content = content) }
}

@Composable
internal fun pantryContainer() =
    (LocalContext.current.applicationContext as? com.campuseats.CampusEatsApplication)?.container

@Composable
internal fun PaperSheet(close: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = body)
    }
}

@Composable
internal fun PaperCard(body: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth(), content = body)
    }
}

@Composable
internal fun Dash() {
    val color = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        drawLine(color, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
    }
}

@Composable
internal fun Primary(label: String, modifier: Modifier = Modifier, click: () -> Unit) {
    val shape = if (label == "+") CircleShape else RoundedCornerShape(10.dp)
    Box(modifier.background(edge, shape).padding(bottom = 2.dp)) {
        Box(Modifier.fillMaxWidth().background(orange, shape).border(1.5.dp, edge, shape)
            .clip(shape).clickable(onClick = click).heightIn(min = 38.dp), contentAlignment = Alignment.Center) {
            Text(label, color = edge, fontWeight = FontWeight.Bold, fontSize = if (label == "+") 24.sp else 14.sp)
        }
    }
}

@Composable
internal fun PaperHeader(search: () -> Unit, more: () -> Unit, add: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(32.dp)) {
            drawArc(orange, 0f, 180f, true)
            drawArc(edge, 0f, 180f, true, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            for (x in listOf(.33f, .5f, .67f)) {
                drawLine(edge, Offset(size.width*x, size.height*.36f), Offset(size.width*(x+.05f), 2f), 1.dp.toPx())
            }
            for (x in listOf(.34f, .66f)) drawCircle(edge, 1.5.dp.toPx(), Offset(size.width*x, size.height*.66f))
            drawArc(edge, 10f, 160f, false, Offset(size.width*.4f, size.height*.72f),
                size*.2f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        }
        Text(" 囤货", Modifier.weight(1f), fontSize = 25.sp, fontWeight = FontWeight.Black)
        IconButton(search) { Icon(Icons.Default.Search, "搜索囤货") }
        IconButton(more) { Icon(Icons.Default.MoreHoriz, "更多") }
        Primary("+", Modifier.width(40.dp).testTag("pantry_add_button"), add)
    }
}

internal val PantrySpaceSnapshot.pendingEntries get() = receivedOrders + inflightOrders + pendingShipmentOrders

@Composable
internal fun PaperTransit(snapshot: PantrySpaceSnapshot, query: String, open: (String) -> Unit) {
    val orders = snapshot.pendingEntries.filter {
        (it.merchantName.orEmpty() + it.itemNames.joinToString() + it.notes.orEmpty()).contains(query.trim(), true)
    }
    val first = orders.firstOrNull()
    if (first == null) {
        Text(if (query.isBlank()) "暂无在途订单" else "没有匹配的订单")
        return
    }
    var selected by remember { mutableStateOf<InflightOrderEntry?>(null) }
    var partial by remember { mutableStateOf(false) }
    fun show(entry: InflightOrderEntry, split: Boolean) {
        if (entry.order == null) open(entry.activityId) else {
            partial = split
            selected = entry
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (first.awaitingImport) "收到的先入柜" else "下一笔待收货", fontWeight = FontWeight.Bold)
        PaperCard {
            Canvas(Modifier.fillMaxWidth().height(5.dp).background(Color.White)) {
                var x = 0f
                while (x < size.width) {
                    drawLine(orange, Offset(x, size.height), Offset(x + size.height, 0f), 5.dp.toPx())
                    x += 15.dp.toPx()
                }
            }
            Row(Modifier.fillMaxWidth().background(pale).testTag("pantry_inflight_card_${first.orderId}")
                .clickable { open(first.activityId) }.padding(12.dp)) {
                Text(first.merchantName ?: "团购订单", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text("${first.state.shortLabel} ›", color = MaterialTheme.colorScheme.error)
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                first.lines.forEach { line ->
                    val n = if (first.awaitingImport) line.awaitingImport else line.remaining
                    if (n > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodArtImage(FoodArtInput(item = line.name, merchantId = first.merchantId), Modifier.size(52.dp))
                        Text(line.name, Modifier.weight(1f).padding(start = 8.dp))
                        Text("× $n", fontWeight = FontWeight.Bold)
                    }
                }
                Dash()
                TransitSummary(first)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({ show(first, true) }, Modifier.weight(1f)) { Text("部分收货") }
                    Primary(if (first.awaitingImport) "全部入库" else "全部收货", Modifier.weight(1f)) { show(first, false) }
                }
            }
        }
        if (orders.size > 1) Text("其他 ${orders.size - 1} 单", fontWeight = FontWeight.Bold)
        orders.drop(1).forEach { entry ->
            Row(Modifier.fillMaxWidth().testTag("pantry_inflight_card_${entry.orderId}").clickable { show(entry, true) },
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.LocalShipping, entry.state.displayName)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(entry.merchantName ?: "团购订单", fontWeight = FontWeight.Bold)
                    Text(entry.itemNames.joinToString("、"), maxLines = 1, fontSize = 12.sp)
                    TransitSummary(entry)
                }
                Text(" ›")
            }
            Dash()
        }
    }
    selected?.let { ReceiptSheet(it, partial, open) { selected = null } }
}

@Composable
private fun TransitSummary(entry: InflightOrderEntry) {
    Row(Modifier.fillMaxWidth()) {
        Text(if (entry.awaitingImport) "已收货" else listOfNotNull(entry.state.shortLabel, entry.shipLabel).joinToString(" · "),
            Modifier.weight(1f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text((if (entry.awaitingImport) "待入库 " else "剩余 ") + "${entry.totalItemCount} 件", fontSize = 12.sp)
    }
}

@Composable
private fun ReceiptSheet(entry: InflightOrderEntry, split: Boolean, open: (String) -> Unit, close: () -> Unit) {
    val app = pantryContainer()
    val scope = rememberCoroutineScope()
    val limits = entry.lines.map { if (entry.awaitingImport) it.awaitingImport else it.remaining }
    val counts = remember(entry) { limits.toMutableStateList() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    PaperSheet({ if (!busy) close() }) {
        Text(entry.merchantName.orEmpty() + if (split) " · 部分收货" else " · 确认收货入库")
        TextButton({ open(entry.activityId); close() }) { Text("查看原订单 ›") }
        entry.lines.forEachIndexed { i, line ->
            if (limits[i] > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${line.name} · 已收 ${line.received}/${line.quantity}", Modifier.weight(1f))
                IconButton({ counts[i]-- }, enabled = !busy && counts[i] > 0) { Text("−") }
                Text(counts[i].toString())
                IconButton({ counts[i]++ }, enabled = !busy && counts[i] < limits[i]) { Text("+") }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Primary("确认入库 ${counts.sum()} 件", Modifier.fillMaxWidth()) {
            if (!busy && counts.sum() > 0 && app != null) {
                busy = true
                scope.launch {
                    runCatching { app.groupBuyOrderRepository.receiveIntoPantry(entry, counts.toList(), app.pantryRepository) }
                        .onSuccess { close() }.onFailure { error = it.message ?: "入库失败，请重试" }
                    busy = false
                }
            }
        }
    }
}

