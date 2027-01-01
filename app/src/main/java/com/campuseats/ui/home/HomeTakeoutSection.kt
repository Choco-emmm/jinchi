package com.campuseats.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.ui.theme.PosterPalette
import com.campuseats.core.SystemClock
import com.campuseats.storage.MealSlot
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderRole
import com.campuseats.takeout.TakeoutOrderStatus
import java.time.Instant
import java.time.ZoneId

/**
 * 首页外卖待办区块（B32/B34）。沿用既有「待取餐」卡片层级与比例，不另起版式；
 * 仅展示进行中的外卖订单，「我拿到了」只置终态，不自动写用餐记录。
 *
 * B34：未确认归属的订单提供「本人这餐 / 他人的 / 饮料」归类；确认本人餐次后才推进默认翻牌，
 * 其余归类不推进。配送、实际取走、记一餐彼此独立。
 */
@Composable
fun HomeTakeoutSection(
    orders: List<TakeoutOrder>,
    onMarkedPickedUp: (String) -> Unit,
    onConfirmOwnMeal: (String) -> Unit = {},
    onMarkOtherPerson: (String) -> Unit = {},
    onMarkDrink: (String) -> Unit = {},
    onConfirmOwnMealSlot: ((TakeoutOrder, Long, MealSlot) -> Unit)? = null,
    todayEpochDay: Long? = null,
    nowEpochMillis: Long? = null,
    zoneId: ZoneId = ZoneId.systemDefault(),
) {
    if (orders.isEmpty()) return

    val visible = orders
    var expanded by rememberSaveable { mutableStateOf(false) }
    val rows = if (visible.size <= 1 || expanded) visible else visible.take(1)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_takeout"),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 2.dp)) {
            rows.forEach { order ->
                TakeoutOrderRow(
                    order = order,
                    onMarkedPickedUp = onMarkedPickedUp,
                    onConfirmOwnMeal = onConfirmOwnMeal,
                    onMarkOtherPerson = onMarkOtherPerson,
                    onMarkDrink = onMarkDrink,
                    onConfirmOwnMealSlot = onConfirmOwnMealSlot,
                    todayEpochDay = todayEpochDay,
                    nowEpochMillis = nowEpochMillis,
                    zoneId = zoneId,
                )
            }
            if (visible.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_takeout_expand"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(
                            text = if (expanded) "收起" else "还有 ${visible.size - 1} 单外卖 · 展开",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TakeoutOrderRow(
    order: TakeoutOrder,
    onMarkedPickedUp: (String) -> Unit,
    onConfirmOwnMeal: (String) -> Unit,
    onMarkOtherPerson: (String) -> Unit,
    onMarkDrink: (String) -> Unit,
    onConfirmOwnMealSlot: ((TakeoutOrder, Long, MealSlot) -> Unit)? = null,
    todayEpochDay: Long? = null,
    nowEpochMillis: Long? = null,
    zoneId: ZoneId = ZoneId.systemDefault(),
    inTicket: Boolean = false,
) {
    val statusLabel = when (order.status) {
        TakeoutOrderStatus.PENDING_DELIVERY -> if (order.droppedAtEpochMillis != null) "待取餐" else "待送达"
        TakeoutOrderStatus.AWAITING_PICKUP -> "待取餐"
        TakeoutOrderStatus.PICKED_UP -> "已取餐"
        TakeoutOrderStatus.CANCELLED -> "已取消"
    }
    val itemSummary = order.items.joinToString("、") { "${it.name}×${it.quantity}" }
    val classified = order.role != TakeoutOrderRole.UNCONFIRMED
    val mealLabel = order.mealSlot?.let { "${order.role.displayName} · ${it.displayName}" }
    val isActive = order.status == TakeoutOrderStatus.PENDING_DELIVERY ||
        order.status == TakeoutOrderStatus.AWAITING_PICKUP
    val stackActionBelow = inTicket || LocalDensity.current.fontScale >= 1.2f ||
        LocalConfiguration.current.screenWidthDp <= 360
    var showMealPicker by rememberSaveable(order.id) { mutableStateOf(false) }

    @Composable
    fun InfoColumn(modifier: Modifier = Modifier) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!inTicket || mealLabel != null) FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!inTicket) {
                    Text(order.platform.displayName, style = MaterialTheme.typography.labelMedium)
                    Text(statusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                mealLabel?.let { label ->
                    Text(label, style = MaterialTheme.typography.labelMedium)
                }
            }
            order.pickupPointRaw?.takeIf { !inTicket && it.isNotBlank() }?.let { point ->
                Text(
                    text = "取餐点：$point",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!inTicket || !order.pickupPointRaw.isNullOrBlank()) Text(
                order.merchantName ?: "外卖订单",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
            )
            if (itemSummary.isNotBlank()) {
                Text(
                    itemSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .testTag("home_takeout_${order.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val hasInfo = !inTicket || !order.pickupPointRaw.isNullOrBlank() || mealLabel != null || itemSummary.isNotBlank()
        if (isActive && !stackActionBelow) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InfoColumn(Modifier.weight(1f))
                Button(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    onClick = { onMarkedPickedUp(order.id) },
                    modifier = Modifier.testTag("home_takeout_picked_up_${order.id}"),
                ) {
                    Text("我拿到了")
                }
            }
        } else if (hasInfo) {
            InfoColumn(Modifier.fillMaxWidth())
        }
        if (isActive && inTicket) {
            Button(
                onClick = { onMarkedPickedUp(order.id) },
                modifier = Modifier.fillMaxWidth().testTag("home_takeout_picked_up_${order.id}"),
                shape = androidx.compose.ui.graphics.RectangleShape,
                border = androidx.compose.foundation.BorderStroke(1.dp, PosterPalette.ink),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (order.status == TakeoutOrderStatus.AWAITING_PICKUP ||
                        order.droppedAtEpochMillis != null) PosterPalette.frameOrange else PosterPalette.ticketPaper,
                    contentColor = PosterPalette.ink,
                ),
            ) { Text("我拿到了", fontWeight = FontWeight.Bold) }
        }
        if (isActive && (!classified || (stackActionBelow && !inTicket))) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (stackActionBelow && !inTicket) {
                    Button(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        onClick = { onMarkedPickedUp(order.id) },
                        modifier = Modifier.testTag("home_takeout_picked_up_${order.id}"),
                    ) {
                        Text("我拿到了")
                    }
                }
                if (!classified) {
                    TonalAction(
                        text = "本人这餐",
                        modifier = Modifier.testTag("home_takeout_own_meal_${order.id}"),
                    ) { showMealPicker = true }
                    TonalAction("他人的") { onMarkOtherPerson(order.id) }
                    TonalAction("饮料") { onMarkDrink(order.id) }
                }
            }
        }
    }
    if (showMealPicker) {
        TakeoutMealPickerDialog(
            order = order,
            todayEpochDay = todayEpochDay,
            nowEpochMillis = nowEpochMillis,
            zoneId = zoneId,
            onDismiss = { showMealPicker = false },
            onConfirm = { day, slot ->
                showMealPicker = false
                if (onConfirmOwnMealSlot != null) {
                    onConfirmOwnMealSlot(order, day, slot)
                } else {
                    onConfirmOwnMeal(order.id)
                }
            },
        )
    }
}

/**
 * 「本人这餐」餐次选择弹窗：明确让用户选今天早 / 午 / 晚餐，并按本地时间预选最可能的一餐，
 * 避免把订单静默记到翻牌卡上当前显示的明天早餐。
 */
@Composable
internal fun TakeoutMealPickerDialog(
    order: TakeoutOrder,
    todayEpochDay: Long?,
    nowEpochMillis: Long?,
    zoneId: ZoneId,
    onDismiss: () -> Unit,
    onConfirm: (epochDay: Long, slot: MealSlot) -> Unit,
) {
    val effectiveNow = nowEpochMillis ?: SystemClock(zoneId).nowEpochMillis()
    val effectiveDay = todayEpochDay
        ?: Instant.ofEpochMilli(effectiveNow).atZone(zoneId).toLocalDate().toEpochDay()
    val recommended = recommendedTakeoutMealSlot(effectiveNow, zoneId)
    var selected by remember(order.id, effectiveDay) { mutableStateOf(recommended) }
    val itemSummary = order.items.joinToString("、") { "${it.name}×${it.quantity}" }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("takeout_meal_picker_dialog"),
        title = { Text("这餐记到哪一顿？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val summary = listOfNotNull(order.merchantName?.takeIf { it.isNotBlank() }, itemSummary.takeIf { it.isNotBlank() })
                    .joinToString(" · ")
                if (summary.isNotBlank()) {
                    Text(summary, style = MaterialTheme.typography.bodySmall)
                }
                listOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER).forEach { slot ->
                    FilterChip(
                        selected = selected == slot,
                        onClick = { selected = slot },
                        label = { Text("今天${slot.displayName}") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("takeout_meal_option_${slot.name}"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(effectiveDay, selected) },
                modifier = Modifier.testTag("takeout_meal_picker_confirm"),
            ) { Text("确认") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("takeout_meal_picker_cancel"),
            ) { Text("取消") }
        },
    )
}

/** 按本地时刻预选餐次：10:30 前早餐，10:30–15:29 午餐，15:30 起晚餐。 */
internal fun recommendedTakeoutMealSlot(nowEpochMillis: Long, zoneId: ZoneId): MealSlot {
    val secondsOfDay = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalTime().toSecondOfDay()
    return when {
        secondsOfDay < 10 * 3600 + 30 * 60 -> MealSlot.BREAKFAST
        secondsOfDay < 15 * 3600 + 30 * 60 -> MealSlot.LUNCH
        else -> MealSlot.DINNER
    }
}

@Composable
private fun TonalAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        contentPadding = PaddingValues(horizontal = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        onClick = onClick,
        modifier = modifier,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}