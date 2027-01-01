package com.campuseats.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.ui.theme.PosterPalette
import java.time.Instant
import java.time.ZoneId

internal class PickupTicketState(
    val receipts: List<PickupReceipt>,
    private val toggled: MutableState<List<String>>,
) {
    // Each row owns its override. A changed stage or crossing the 30-minute
    // boundary invalidates that row only, including after configuration changes.
    private fun version(row: PickupReceipt) =
        "${row.key}:${row.compact}:${row.stage}:${row.changes.firstOrNull()?.id}"

    fun isOpen(row: PickupReceipt) = (!row.compact) xor (version(row) in toggled.value)
    fun toggle(row: PickupReceipt) {
        val active = receipts.map(::version)
        val keys = toggled.value.filter { it in active }
        val key = version(row)
        toggled.value = if (key in keys) keys - key else keys + key
    }
}

@Composable
internal fun rememberPickupTicketState(receipts: List<PickupReceipt>): PickupTicketState =
    PickupTicketState(receipts, rememberSaveable { mutableStateOf(emptyList<String>()) })

@Composable
internal fun PickupTicket(
    receipt: PickupReceipt,
    zoneId: ZoneId,
    today: Long,
    onDetails: (GroupBuyActivity) -> Unit,
    onComplete: (String) -> Unit,
    onCollapse: () -> Unit,
    otherStub: @Composable () -> Unit,
) {
    val entry = receipt.entry as? PendingPickupEntry.CampusActivityEntry
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val ink = if (dark) PosterPalette.cream else PosterPalette.ink
    val accent = if (dark) PosterPalette.ticketDarkLink else PosterPalette.ticketLink
    val orange = PosterPalette.frameOrange
    val green = PosterPalette.ticketGreen
    val cancelled = receipt.stage == DeliveryStage.CANCELLED
    val moved = receipt.changes.any { it.kind == ActivityChangeKind.PICKUP_POINT_CHANGED }
    val delayed = receipt.stage == DeliveryStage.DELAYED || receipt.changes.any { it.kind == ActivityChangeKind.DELIVERY_DELAYED }
    val status = when {
        cancelled -> "取消或退款待核对"
        receipt.order != null -> if (receipt.arrived) "待取餐" else "待送达"
        receipt.arrived -> "已送达"
        moved -> "取餐点有变"
        delayed -> "配送延迟"
        receipt.stage == DeliveryStage.NEAR -> "即将送达"
        receipt.stage == DeliveryStage.EN_ROUTE || receipt.timeline.any { it.stage == DeliveryStage.ARRIVED && !it.ownPoint } -> "配送中"
        entry == null -> "取餐安排"
        else -> "已跟团"
    }
    val bar = when {
        cancelled -> PosterPalette.ticketWarning
        receipt.arrived -> orange
        moved || delayed -> PosterPalette.ticketChange
        else -> green
    }
    fun clock(time: Long): String {
        val full = GroupBuyTimes.instantText(time, zoneId)
        return if (Instant.ofEpochMilli(time).atZone(zoneId).toLocalDate().toEpochDay() == today) full.substringAfter(' ') else full
    }
    val update = listOfNotNull(
        receipt.timeline.firstOrNull()?.time, receipt.changes.firstOrNull()?.recordedAtEpochMillis,
        receipt.order?.droppedAtEpochMillis ?: receipt.order?.acceptedAtEpochMillis,
    ).maxOrNull()
    val header = Modifier.fillMaxWidth().background(bar).then(
        if (receipt.compact) Modifier.testTag("pickup_toggle_${receipt.key}")
            .clickable(onClickLabel = "收起", onClick = onCollapse).heightIn(min = 48.dp)
        else Modifier.heightIn(min = 38.dp),
    )
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("ticket_${receipt.key}").padding(bottom = 3.dp)
            .drawBehind { drawRect(ink.copy(alpha = 0.2f), Offset(0f, 3.dp.toPx()), size) },
        color = if (dark) PosterPalette.darkPaper else PosterPalette.ticketPaper,
        contentColor = ink,
        border = BorderStroke(1.dp, ink.copy(alpha = 0.15f)),
    ) {
        Column {
            CompositionLocalProvider(LocalContentColor provides if (bar == green || cancelled) PosterPalette.onAction else PosterPalette.ink) {
                Row(header.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.LocationOn, null, Modifier.size(18.dp))
                    val source = receipt.order?.platform?.displayName ?: receipt.entry?.activity?.mealSlot?.displayName
                    val drink = receipt.order?.role == com.campuseats.takeout.TakeoutOrderRole.DRINK
                    Text(listOfNotNull(source, "饮料".takeIf { drink }, status).joinToString(" · "),
                        Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    if (update != null) Text("${clock(update)} 更新", style = MaterialTheme.typography.labelSmall)
                    if (receipt.compact) Icon(Icons.Default.KeyboardArrowUp, null, Modifier.size(20.dp))
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val title = if (receipt.order != null && receipt.pointName == null) receipt.merchant
                        else "取餐点：${receipt.pointName ?: "待确认"}"
                    Text(title, Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                    if (!cancelled && !receipt.arrived && receipt.eta != null) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(if (delayed && receipt.previousEta == null) "原预计取餐" else "预计取餐",
                                style = MaterialTheme.typography.labelSmall)
                            Text(clock(receipt.eta), style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Black, color = if (delayed) accent else ink)
                        }
                    }
                    if (entry != null && !cancelled && !receipt.arrived && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.15f) {
                        val art = com.campuseats.foodart.FoodArtInput(
                            merchantId = entry.activity.merchantId, dish = entry.activity.summary,
                        )
                        if (com.campuseats.ui.components.LocalFoodArt.current.resolve(art).source !=
                            com.campuseats.foodart.FoodArtSource.FALLBACK) {
                            com.campuseats.ui.components.FoodArtImage(art, Modifier.padding(start = 8.dp).size(52.dp))
                        }
                    }
                }
                if (cancelled) Text("请进群核对退款，订单已保留", color = accent)
                else if (!receipt.arrived && receipt.eta == null) Text("取餐时间待确认")
                if (receipt.previousEta != null && !receipt.arrived && !cancelled) {
                    Text("原预计 ${clock(receipt.previousEta)}", textDecoration = TextDecoration.LineThrough)
                }
                if (moved) Text("原取餐点：${receipt.previousPoint ?: "未记录"}", style = MaterialTheme.typography.bodySmall)
                receipt.changes.forEach { change ->
                    Text("${clock(change.recordedAtEpochMillis)} · ${change.kind.displayName}", color = accent,
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text(listOfNotNull(change.evidenceSource.displayName, change.detail).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (receipt.timeline.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = ink.copy(alpha = 0.14f))
                    DeliveryProgressRows(receipt, accent, ::clock)
                }
            }
            val cut = ink.copy(alpha = 0.3f)
            val background = MaterialTheme.colorScheme.background
            Canvas(Modifier.fillMaxWidth().height(2.dp)) {
                drawLine(cut, Offset.Zero, Offset(size.width, 0f), 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                for (x in listOf(0f, size.width)) {
                    drawCircle(cut, 8.dp.toPx(), Offset(x, 0f))
                    drawCircle(background, 7.dp.toPx(), Offset(x, 0f))
                }
            }
            if (entry == null) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 13.dp)) { otherStub() }
            } else Column(Modifier.padding(horizontal = 13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("home_pending_pickup_${entry.activity.id}")
                        .clickable(onClickLabel = "查看活动") { onDetails(entry.activity) }, verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.merchantName, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        Text("活动详情 ›", color = accent, style = MaterialTheme.typography.labelLarge)
                    }
                    if (!receipt.arrived && !cancelled) {
                        TextButton(onClick = { onComplete(entry.activity.id) }, modifier = Modifier.testTag("home_pending_complete_${entry.activity.id}")) {
                            Text("我拿到了")
                        }
                    }
                }
                entry.activity.pickupNote?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                entry.legacyOrders.filter { it.items.isNotEmpty() }.forEach { order ->
                    Text(order.items.joinToString("、") { "${it.name}×${it.quantity}" }, style = MaterialTheme.typography.bodySmall)
                }
                if (receipt.arrived || cancelled) {
                    Button(
                        onClick = { if (cancelled) onCollapse() else onComplete(entry.activity.id) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).heightIn(min = 48.dp)
                            .testTag(if (cancelled) "pickup_cancel_collapse" else "home_pending_complete_${entry.activity.id}"),
                        shape = RectangleShape, border = BorderStroke(1.dp, PosterPalette.ink),
                        colors = ButtonDefaults.buttonColors(containerColor = orange, contentColor = PosterPalette.ink),
                    ) { Text(if (cancelled) "已核对，收起" else "我拿到了", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun DeliveryProgressRows(receipt: PickupReceipt, accent: Color, clock: (Long) -> String) {
    var all by rememberSaveable(receipt.key) { mutableStateOf(false) }
    val rows = receipt.timeline
    Column(Modifier.testTag("pickup_timeline_${receipt.key}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val current = rows.firstOrNull { it.ownPoint && it.stage == DeliveryStage.ARRIVED && receipt.arrived }
        val preview = if (current == null || current in rows.take(3)) rows.take(3) else rows.take(2) + current
        (if (all) rows else preview).forEachIndexed { index, event ->
            val active = event == current || (current == null && index == 0)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.Top) {
                Text(clock(event.time), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Box(Modifier.padding(top = 5.dp).size(7.dp).background(
                    if (active && (event.ownPoint || event.stage == DeliveryStage.CANCELLED || event.stage == DeliveryStage.DELAYED)) accent
                    else MaterialTheme.colorScheme.secondary, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(event.label, style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    if (event.detail != null && (all || active || event.stage == DeliveryStage.PENDING) &&
                        !(receipt.arrived && !event.ownPoint && event.stage == DeliveryStage.ARRIVED)) {
                        Text(event.detail, Modifier.padding(top = 3.dp).fillMaxWidth()
                            .background(accent.copy(alpha = 0.07f)).padding(6.dp),
                            style = MaterialTheme.typography.bodySmall, maxLines = if (all) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (rows.size > 3 || rows.any { (it.detail?.length ?: 0) > 28 }) TextButton(onClick = { all = !all }) {
            Text(if (all) "收起进展" else "查看全部 ${rows.size} 条进展")
        }
    }
}
