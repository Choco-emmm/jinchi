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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.foodart.FoodArtInput
import com.campuseats.storage.*
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.foodArtInput
import kotlinx.coroutines.launch

internal fun InflightOrderEntry.matches(merchant: String?, name: String) =
    merchantId == merchant && if (lines.isEmpty()) itemNames.any { it.trim() == name.trim() }
    else lines.any { it.name.trim() == name.trim() && (it.remaining > 0 || it.awaitingImport > 0) }

@Composable
internal fun AddWish(merchants: List<MerchantProfile>, save: (TrackedItemDraft) -> Unit, close: () -> Unit) {
    var merchant by remember { mutableStateOf<MerchantProfile?>(null) }
    var name by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    PaperSheet(close) {
        Text("添加想买", fontWeight = FontWeight.Bold)
        OutlinedTextField(name, { name = it }, label = { Text("品名") }, singleLine = true)
        Box {
            TextButton({ menu = true }) { Text((merchant?.merchant?.name ?: "选择商家") + " ▾") }
            DropdownMenu(menu, { menu = false }) {
                merchants.filterNot { it.merchant.isArchived }.forEach { profile ->
                    DropdownMenuItem({ Text(profile.merchant.name) }, { merchant = profile; menu = false })
                }
            }
        }
        if (merchants.isEmpty()) Text("请先添加商家")
        Button({
            merchant?.let { save(TrackedItemDraft(merchantId = it.merchant.id, itemName = name.trim(),
                tag = TrackedItemTag.WANT_TO_TRY)) }
            close()
        }, enabled = merchant != null && name.isNotBlank()) { Text("保存") }
    }
}

private enum class WishPage { DETAIL, BUY, LINK, NEW }

@Composable
internal fun PaperWishes(
    entries: List<ReplenishmentEntry>, plans: List<PriceCheckPlan>, snapshot: PantrySpaceSnapshot, query: String,
    launch: (ReplenishmentEntry) -> Unit, stock: (ReplenishmentEntry) -> Unit, edit: (ReplenishmentEntry) -> Unit,
    avoid: (ReplenishmentEntry) -> Unit, unlink: (ReplenishmentEntry) -> Unit, plan: (PriceCheckPlan) -> Unit,
    open: (String) -> Unit, add: () -> Unit, settings: () -> Unit, merchant: (String) -> Unit,
) {
    val app = pantryContainer()
    var selected by remember { mutableStateOf<ReplenishmentEntry?>(null) }
    var page by remember { mutableStateOf(WishPage.DETAIL) }
    var showPlans by remember { mutableStateOf(false) }
    var advice by remember { mutableStateOf(false) }
    val visible = entries.filter {
        (it.tracked.itemName + it.profile?.merchant?.name.orEmpty()).contains(query.trim(), true)
    }
    fun candidates(item: TrackedItem) = snapshot.pendingEntries.filter { it.matches(item.merchantId, item.itemName) }
    fun linked(item: TrackedItem) = candidates(item).find { it.orderId == item.linkedOrderId }
    val groups = visible.groupBy {
        when {
            linked(it.tracked) != null -> "已关联订单"
            it.tracked.tag == TrackedItemTag.WANT_TO_TRY -> "想尝试"
            it.stockQuantity == 0 -> "待补货"
            else -> "常回购"
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.clickable { showPlans = true }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
                Text(" 查价计划", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            Row(
                Modifier.clickable { advice = true }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(" 采购建议", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        listOf("待补货", "想尝试", "常回购", "已关联订单").forEach { title ->
            val rows = groups[title] ?: return@forEach
            val markerColor = pale
            PaperCard {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.drawBehind {
                                val h = 8.dp.toPx()
                                drawRect(
                                    color = markerColor,
                                    topLeft = Offset(-2.dp.toPx(), size.height - h),
                                    size = androidx.compose.ui.geometry.Size(size.width + 4.dp.toPx(), h),
                                )
                            },
                        )
                        Text(
                            "  ${rows.size} 样",
                            Modifier.weight(1f),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        repeat(4) {
                            Spacer(Modifier.padding(start = 5.dp).size(7.dp).background(MaterialTheme.colorScheme.background,
                                CircleShape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                        }
                    }
                    rows.forEach { entry ->
                        val item = entry.tracked
                        val order = linked(item)
                        val candidate = candidates(item).isNotEmpty()
                        Dash()
                        Row(Modifier.fillMaxWidth().clickable { selected = entry; page = WishPage.DETAIL }
                            .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            FoodArtImage(FoodArtInput(item = item.itemName, merchantId = item.merchantId), Modifier.size(48.dp))
                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                Text(item.itemName, fontWeight = FontWeight.Bold)
                                val baseParts = listOfNotNull(
                                    entry.profile?.merchant?.name,
                                    if (entry.stockQuantity > 0) "现有 ${entry.stockQuantity} 件" else null,
                                    if (!candidate) item.targetPriceNote else null,
                                )
                                val subColor = MaterialTheme.colorScheme.onSurfaceVariant
                                val alertColor = MaterialTheme.colorScheme.error
                                Text(
                                    buildAnnotatedString {
                                        if (baseParts.isNotEmpty()) {
                                            withStyle(SpanStyle(color = subColor)) { append(baseParts.joinToString(" · ")) }
                                        }
                                        if (candidate) {
                                            if (baseParts.isNotEmpty()) withStyle(SpanStyle(color = subColor)) { append(" · ") }
                                            withStyle(SpanStyle(color = alertColor)) { append("有同款在途") }
                                        }
                                    },
                                    fontSize = 12.sp,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable {
                                        if (order != null) open(order.activityId)
                                        else {
                                            selected = entry
                                            page = if (candidate) WishPage.LINK else WishPage.BUY
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    when {
                                        order != null -> "看订单"
                                        candidate -> "关联订单"
                                        else -> "去购买"
                                    },
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        val dashColor = MaterialTheme.colorScheme.outlineVariant
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRoundRect(
                        dashColor,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f)),
                        ),
                    )
                }
                .clickable(onClick = add)
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("添加想买", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (showPlans) PaperSheet({ showPlans = false }) {
        Text("查价计划")
        if (plans.isEmpty()) Text("暂无查价计划")
        plans.forEach { p -> TextButton({ plan(p); showPlans = false }) { Text("${p.name} ›") } }
    }
    if (advice && app != null) {
        val host = com.campuseats.ui.purchase.rememberPurchaseAdviceHost(app, settings, merchant) { profile ->
            entries.find { it.tracked.merchantId == profile.merchant.id }?.let(launch) ?: merchant(profile.merchant.id)
        }
        LaunchedEffect(host) { host.open() }
        com.campuseats.ui.purchase.PurchaseAdviceSheet(host, open) { host.dismiss(); advice = false }
    }
    selected?.let { entry ->
        val item = entry.tracked
        val scope = rememberCoroutineScope()
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        fun commit(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            scope.launch {
                runCatching { block() }.onSuccess { selected = null }.onFailure { error = it.message ?: "保存失败" }
                busy = false
            }
        }
        PaperSheet({ if (!busy) selected = null }) {
            Text(item.itemName, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(entry.profile?.merchant?.name.orEmpty() + " · 现有 ${entry.stockQuantity} 件")
            when (page) {
                WishPage.DETAIL -> {
                    item.targetPriceNote?.let { Text(it) }
                    TextButton({ page = WishPage.BUY }) { Text("去购买 ›") }
                    TextButton({ edit(entry); selected = null }) { Text("编辑目标价") }
                    if (item.linkedOrderId != null) TextButton({ unlink(entry); selected = null }) { Text("取消关联") }
                    TextButton({ avoid(entry); selected = null }) { Text("设为避雷") }
                }
                WishPage.BUY -> {
                    TextButton({ launch(entry); selected = null }) { Text("打开渠道 ›") }
                    TextButton({ page = WishPage.LINK }) { Text("已下单，关联订单 ›") }
                    TextButton({ stock(entry); selected = null }) { Text("已拿到，手动入库 ›") }
                }
                WishPage.LINK -> {
                    Text("请选择要关联的订单")
                    candidates(item).forEach { order ->
                        TextButton({ commit {
                            val container = requireNotNull(app)
                            container.groupBuyOrderRepository.linkWish(item, order, container.trackedItemRepository)
                        } }) {
                            Text("${order.itemNames.joinToString()} · ${order.shipLabel ?: order.state.displayName} · ${order.orderId.takeLast(6)}")
                        }
                    }
                    TextButton({ page = WishPage.NEW }) { Text("手动记订单 ›") }
                }
                WishPage.NEW -> if (app != null) {
                    val activities by remember(app) { app.groupBuyRepository.observeActivities() }.collectAsState(emptyList())
                    var qty by remember { mutableStateOf("1") }
                    var chosen by remember { mutableStateOf<String?>(null) }
                    val options = activities.filter { it.merchantId == item.merchantId &&
                        it.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY }
                    Text("选择所属开团")
                    if (options.isEmpty()) Text("该商家暂无线上开团，请先记录开团")
                    options.forEach { activity ->
                        FilterChip(chosen == activity.id, { chosen = activity.id }, { Text(activity.summary) })
                    }
                    OutlinedTextField(qty, { qty = it }, label = { Text("购买数量") }, singleLine = true)
                    Button({ commit {
                        app.groupBuyOrderRepository.saveWishOrder(item, requireNotNull(chosen), qty.toInt(), app.trackedItemRepository)
                    } }, enabled = !busy && chosen != null && (qty.toIntOrNull() ?: 0) > 0) { Text("保存并关联订单") }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

