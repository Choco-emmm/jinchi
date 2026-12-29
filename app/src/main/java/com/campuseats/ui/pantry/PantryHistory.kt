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

internal fun PantryItem.historyKey() = Triple(
    merchantId to sourceLabel?.trim()?.takeIf { merchantId == null && it.isNotEmpty() },
    itemName.trim(),
    unit.trim(),
)

private val HISTORY_DATE_FORMAT = java.time.format.DateTimeFormatter.ofPattern("M月d日")

private fun PantryItem.endLabel(): String {
    val date = depletedAtEpochMillis?.let {
        java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(HISTORY_DATE_FORMAT)
    }
    return listOfNotNull(date, lastAdjustReason?.displayName ?: "用完",
        referencePriceText.takeIf { (referencePriceCents ?: 0) > 0 }).joinToString(" · ")
}

@Composable
internal fun PaperHistory(
    depleted: List<PantryItem>, stock: List<PantryItem>, merchants: Map<String, String>,
    snapshot: PantrySpaceSnapshot, wishes: List<ReplenishmentEntry>, zone: PantryStorageType?,
    filter: (PantryStorageType?) -> Unit, restock: (PantryItem) -> Unit, want: (TrackedItemDraft) -> Unit,
    staple: (PantryItem) -> Unit, purchases: @Composable () -> Unit, reset: () -> Unit,
) {
    val prefs = pantryContainer()?.preferencesRepository
    val scope = rememberCoroutineScope()
    var merchantMode by remember { mutableStateOf(false) }
    LaunchedEffect(prefs) {
        prefs?.observePantryHistoryGroupMode()?.collect { merchantMode = it == "MERCHANT" }
    }
    var menu by remember { mutableStateOf(false) }
    var orders by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf(emptyList<PantryItem>()) }
    fun source(item: PantryItem) = item.merchantId?.let { merchants[it] ?: "商家已移除" }
        ?: item.sourceLabel?.takeIf { it.isNotBlank() } ?: PRIVATE_SOURCE_FALLBACK
    @Composable
    fun row(batches: List<PantryItem>, showDivider: Boolean = true) {
        val item = batches.first()
        val n = stock.filter { it.historyKey() == item.historyKey() }.sumOf { it.quantity }
        val hint = when {
            n > 0 -> "现有 $n ${item.unit}"
            snapshot.pendingEntries.any { it.matches(item.merchantId, item.itemName) } -> "在途"
            wishes.any { it.tracked.merchantId == item.merchantId && it.tracked.itemName.trim() == item.itemName.trim() } -> "想买"
            else -> null
        }
        Row(Modifier.fillMaxWidth().testTag("pantry_card_${item.id}").clickable { detail = batches }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FoodArtImage(item.foodArtInput(), Modifier.size(48.dp))
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(item.itemName, fontWeight = FontWeight.Bold)
                Text(if (merchantMode) item.endLabel() else listOfNotNull(source(item), "${batches.size} 批",
                    item.referencePriceText.takeIf { (item.referencePriceCents ?: 0) > 0 }).joinToString(" · "),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                hint?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }
            }
            TextButton({ restock(item) }, Modifier.testTag("pantry_restock_${item.id}")) {
                Text("补货入库", color = MaterialTheme.colorScheme.error)
            }
        }
        if (showDivider) Dash()
    }

    Column {
        Row(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(10.dp)).padding(4.dp)) {
            listOf(false, true).forEach { byMerchant ->
                Row(Modifier.weight(1f).background(if (byMerchant == merchantMode) gold else Color.Transparent,
                    RoundedCornerShape(7.dp)).clickable {
                    merchantMode = byMerchant
                    scope.launch { prefs?.setPantryHistoryGroupMode(if (byMerchant) "MERCHANT" else "FOOD") }
                }.padding(vertical = 10.dp), horizontalArrangement = Arrangement.Center) {
                    CompositionLocalProvider(LocalContentColor provides if (byMerchant == merchantMode) edge else MaterialTheme.colorScheme.onSurface) {
                        Icon(if (byMerchant) Icons.Default.Storefront else Icons.Default.Inventory2, null, Modifier.size(19.dp))
                        Text(if (byMerchant) " 按商家" else " 按食品", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Box {
                TextButton({ menu = true }) { Text((zone?.displayName ?: "全部温区") + " ▾") }
                DropdownMenu(menu, { menu = false }) {
                    (listOf(null) + PantryStorageType.entries).forEach { type ->
                        DropdownMenuItem({ Text(type?.displayName ?: "全部温区") }, { filter(type); menu = false })
                    }
                }
            }
            TextButton({ orders = true }) { Text("已入库订单 ›") }
        }
        val visible = depleted.filter { !merchantMode || it.merchantId != null }
        if (visible.isEmpty()) {
            Text("没有匹配的耗尽批次", Modifier.testTag("pantry_empty_state"))
            if (zone != null) TextButton(reset) { Text("重置筛选") }
        } else if (merchantMode) {
            visible.groupBy { it.merchantId }.values.forEach { batches ->
                PaperCard {
                    Row(Modifier.fillMaxWidth().background(pale).padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Text(source(batches.first()), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        Text("${batches.size} 批")
                    }
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        batches.forEachIndexed { idx, batch ->
                            row(listOf(batch), showDivider = idx < batches.lastIndex)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        } else {
            visible.groupBy { it.historyKey() }.values.forEach { row(it) }
        }
    }
    detail.firstOrNull()?.let { item ->
        PaperSheet({ detail = emptyList() }) {
            Text("${item.itemName} · ${source(item)}", fontWeight = FontWeight.Bold)
            detail.forEach { Text(it.endLabel()); Dash() }
            item.merchantId?.let { merchant ->
                TextButton({
                    want(TrackedItemDraft(merchantId = merchant, itemName = item.itemName, tag = TrackedItemTag.WANT_TO_TRY))
                    detail = emptyList()
                }) { Text("加入想买") }
                TextButton({ staple(item); detail = emptyList() }, Modifier.testTag("pantry_staple_${item.id}")) { Text("加入常回购") }
            }
            Primary("补货入库", Modifier.fillMaxWidth()) { restock(item); detail = emptyList() }
        }
    }
    if (orders) PaperSheet({ orders = false }) {
        Text("已入库订单", fontWeight = FontWeight.Bold)
        snapshot.importedOrders.forEach { entry ->
            Text(entry.merchantName ?: "团购订单", fontWeight = FontWeight.Bold)
            entry.lines.forEach { Text("${it.name} × ${it.quantity}") }
            Dash()
        }
        purchases()
    }
}

