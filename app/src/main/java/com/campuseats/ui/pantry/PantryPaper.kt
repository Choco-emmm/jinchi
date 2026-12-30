@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.campuseats.ui.pantry

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.campuseats.ui.theme.WarmPaperPalette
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

internal val orange = WarmPaperPalette.ActionOrange
internal val gold = WarmPaperPalette.Gold
internal val edge = WarmPaperPalette.InkLight
internal val pale: Color @Composable get() =
    if (MaterialTheme.colorScheme.background.luminance() < .5f) WarmPaperPalette.PaleDark else WarmPaperPalette.PaleLight

@Composable
internal fun PantryPaper(content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val dark = base.background.luminance() < .5f
    val ink = if (dark) WarmPaperPalette.InkDark else WarmPaperPalette.InkLight
    val card = if (dark) WarmPaperPalette.CardDark else WarmPaperPalette.CardLight
    MaterialTheme(colorScheme = base.copy(
        background = if (dark) WarmPaperPalette.PaperDark else WarmPaperPalette.PaperLight,
        surface = card, surfaceContainer = card, onBackground = ink, onSurface = ink,
        outlineVariant = if (dark) WarmPaperPalette.LineDark else WarmPaperPalette.LineLight,
        onSurfaceVariant = if (dark) WarmPaperPalette.MutedDark else WarmPaperPalette.MutedLight,
        primary = if (dark) WarmPaperPalette.GreenDark else WarmPaperPalette.GreenLight,
        error = if (dark) WarmPaperPalette.HotDark else WarmPaperPalette.HotLight,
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.weight(1f))
        IconButton(onClick = search, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.Search, "搜索囤货", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = more, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.MoreHoriz, "更多", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        TextButton(
            onClick = add,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            modifier = Modifier.heightIn(min = 32.dp).testTag("pantry_add_button"),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(2.dp))
            Text(
                "添加",
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

internal val PantrySpaceSnapshot.pendingEntries get() = receivedOrders + pendingShipmentOrders + inflightOrders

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
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val cardBorder = if (dark) MaterialTheme.colorScheme.outlineVariant else WarmPaperPalette.InkLight
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val heading = when {
            first.awaitingImport -> "收到的先入柜"
            first.state == OrderFulfillmentState.PENDING_SHIPMENT -> "下一笔待发货"
            else -> "下一笔待收货"
        }
        Text(heading, fontWeight = FontWeight.Bold)
        Surface(
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.5.dp, cardBorder),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Canvas(Modifier.fillMaxWidth().height(5.dp).background(WarmPaperPalette.White)) {
                    var x = 0f
                    while (x < size.width) {
                        drawLine(orange, Offset(x, size.height), Offset(x + size.height, 0f), 5.dp.toPx())
                        x += 15.dp.toPx()
                    }
                }
                Row(
                    Modifier.fillMaxWidth().background(pale).testTag("pantry_inflight_card_${first.orderId}")
                        .clickable { open(first.activityId) }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(first.merchantName ?: "团购订单", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Icon(
                        Icons.Default.Inventory2,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(" ${first.state.shortLabel}", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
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
                        OutlinedButton(
                            onClick = { show(first, true) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, edge),
                            modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                        ) {
                            Text("部分收货", fontWeight = FontWeight.Bold)
                        }
                        Primary(if (first.awaitingImport) "全部入库" else "全部收货", Modifier.weight(1f).heightIn(min = 42.dp)) {
                            show(first, false)
                        }
                    }
                }
            }
        }
        if (orders.size > 1) Text("其他 ${orders.size - 1} 单", fontWeight = FontWeight.Bold)
        orders.drop(1).forEach { entry ->
            Row(
                Modifier.fillMaxWidth().testTag("pantry_inflight_card_${entry.orderId}")
                    .clickable { show(entry, true) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FoodArtImage(
                    FoodArtInput(item = entry.itemNames.firstOrNull().orEmpty(), merchantId = entry.merchantId),
                    Modifier.size(48.dp),
                )
                Column(Modifier.weight(1f).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entry.merchantName ?: "团购订单", fontWeight = FontWeight.Bold)
                    Text(
                        entry.itemNames.joinToString("、"),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val inTransit = entry.state == OrderFulfillmentState.IN_TRANSIT
                        Icon(
                            if (inTransit) Icons.AutoMirrored.Filled.ArrowForward else Icons.Default.Schedule,
                            contentDescription = null,
                            tint = if (inTransit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            entry.state.shortLabel,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (inTransit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        entry.shipLabel?.let {
                            Text("· $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text("${entry.totalItemCount} 件", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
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

