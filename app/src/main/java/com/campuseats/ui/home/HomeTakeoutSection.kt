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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderRole
import com.campuseats.takeout.TakeoutOrderStatus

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
    val stackActionBelow = LocalDensity.current.fontScale >= 1.2f ||
        LocalConfiguration.current.screenWidthDp <= 360

    @Composable
    fun InfoColumn(modifier: Modifier = Modifier) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(order.platform.displayName, style = MaterialTheme.typography.labelMedium)
                Text(statusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                mealLabel?.let { label ->
                    Text(label, style = MaterialTheme.typography.labelMedium)
                }
            }
            order.pickupPointRaw?.takeIf { it.isNotBlank() }?.let { point ->
                Text(
                    text = "取餐点：$point",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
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
        } else {
            InfoColumn(Modifier.fillMaxWidth())
        }
        if (isActive && (!classified || stackActionBelow)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (stackActionBelow) {
                    Button(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        onClick = { onMarkedPickedUp(order.id) },
                        modifier = Modifier.testTag("home_takeout_picked_up_${order.id}"),
                    ) {
                        Text("我拿到了")
                    }
                }
                if (!classified) {
                    TonalAction("本人这餐") { onConfirmOwnMeal(order.id) }
                    TonalAction("他人的") { onMarkOtherPerson(order.id) }
                    TonalAction("饮料") { onMarkDrink(order.id) }
                }
            }
        }
    }
}

@Composable
private fun TonalAction(text: String, onClick: () -> Unit) {
    Button(
        contentPadding = PaddingValues(horizontal = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        onClick = onClick,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}
