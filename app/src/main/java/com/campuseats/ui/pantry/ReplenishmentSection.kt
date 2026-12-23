package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ShoppingBasket
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.storage.PriceCheckPlan
import com.campuseats.storage.ReplenishmentEntry
import com.campuseats.storage.ReplenishmentReason
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.theme.LocalSemanticColors

/**
 * 囤货视图内的「想买 / 采购清单」分区：汇集待补货的常回购、想买种草单品与已开启的查价计划。
 * 每条可直达渠道、手动入库、设置目标好价、标记避雷或确认关联本地订单；
 * 打开渠道不会生成订单，仅已确认关联的订单才计入在途。
 */
@Composable
fun ReplenishmentSection(
    entries: List<ReplenishmentEntry>,
    plans: List<PriceCheckPlan>,
    onLaunch: (ReplenishmentEntry) -> Unit,
    onManualStock: (ReplenishmentEntry) -> Unit,
    onEditNote: (ReplenishmentEntry) -> Unit,
    onSetAvoid: (ReplenishmentEntry) -> Unit,
    onToggleLink: (ReplenishmentEntry) -> Unit,
    onLaunchPlan: (PriceCheckPlan) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (entries.isEmpty() && plans.isEmpty()) {
            Text(
                text = "还没有待买的单品。把种草的零售品牌、常回购的菜品或想跟的团购记到这里，到货后可一键入库。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        if (entries.isNotEmpty()) {
            Text(
                text = "待补货 / 想买（${entries.size}）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("replenishment_header"),
            )

            entries.forEach { entry ->
                ReplenishmentCard(
                    entry = entry,
                    onLaunch = onLaunch,
                    onManualStock = onManualStock,
                    onEditNote = onEditNote,
                    onSetAvoid = onSetAvoid,
                    onToggleLink = onToggleLink,
                )
            }
        }

        if (plans.isNotEmpty()) {
            Text(
                text = "查价计划（${plans.size}）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("price_check_want_header"),
            )
            plans.forEach { plan ->
                PriceCheckPlanCard(
                    plan = plan,
                    onLaunch = { onLaunchPlan(plan) },
                )
            }
        }
    }
}

@Composable
private fun ReplenishmentCard(
    entry: ReplenishmentEntry,
    onLaunch: (ReplenishmentEntry) -> Unit,
    onManualStock: (ReplenishmentEntry) -> Unit,
    onEditNote: (ReplenishmentEntry) -> Unit,
    onSetAvoid: (ReplenishmentEntry) -> Unit,
    onToggleLink: (ReplenishmentEntry) -> Unit,
) {
    val tracked = entry.tracked
    val merchantName = entry.profile?.merchant?.name
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("replenishment_card_${tracked.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = tracked.itemName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        ReasonPill(reason = entry.reason)
                    }
                    Text(
                        text = buildString {
                            merchantName?.let { append(it) }
                            tracked.targetPriceNote?.takeIf { it.isNotBlank() }?.let {
                                if (isNotEmpty()) append(" · ")
                                append("目标好价：$it")
                            }
                            if (tracked.linkedOrderId != null) {
                                if (isNotEmpty()) append(" · ")
                                append("已关联订单")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = { onLaunch(entry) },
                    modifier = Modifier.testTag("replenishment_launch_${tracked.id}"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("去购买")
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WishlistActionButton(
                    tag = "replenishment_stock_${tracked.id}",
                    label = "手动入库",
                    icon = Icons.Default.ShoppingBasket,
                    onClick = { onManualStock(entry) },
                )
                WishlistActionButton(
                    tag = "replenishment_note_${tracked.id}",
                    label = "好价",
                    icon = Icons.Default.Edit,
                    onClick = { onEditNote(entry) },
                )
                WishlistActionButton(
                    tag = "replenishment_avoid_${tracked.id}",
                    label = "避雷",
                    icon = Icons.Default.Favorite,
                    onClick = { onSetAvoid(entry) },
                )
                WishlistActionButton(
                    tag = "replenishment_link_${tracked.id}",
                    label = if (tracked.linkedOrderId != null) "取消关联" else "关联订单",
                    icon = Icons.Default.BookmarkAdd,
                    onClick = { onToggleLink(entry) },
                )
            }
        }
    }
}

@Composable
private fun PriceCheckPlanCard(
    plan: PriceCheckPlan,
    onLaunch: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("price_check_want_card_${plan.id}"),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Icon(
                    Icons.Default.Schedule,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = plan.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${plan.triggerText} · ${plan.repeatLabel} · ${plan.scopeLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FilledTonalButton(
                onClick = onLaunch,
                modifier = Modifier.testTag("price_check_want_open_${plan.id}"),
            ) {
                Text("去比价")
            }
        }
    }
}

@Composable
private fun WishlistActionButton(
    tag: String,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label)
    }
}

@Composable
private fun ReasonPill(reason: ReplenishmentReason) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalSemanticColors.current
    val (bg, fg) = when (reason) {
        ReplenishmentReason.STAPLE_OUT_OF_STOCK ->
            colors.secondaryContainer to colors.onSecondaryContainer
        ReplenishmentReason.WANT_TO_TRY ->
            colors.primaryContainer to colors.onPrimaryContainer
    }
    StatusPill(text = reason.displayName, containerColor = bg, contentColor = fg)
}
