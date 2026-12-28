package com.campuseats.ui.pantry

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryStorageType
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.FoodArtTags
import com.campuseats.ui.components.foodArtInput
import com.campuseats.ui.theme.ChalkboardBorder
import com.campuseats.ui.theme.ToastGold
import com.campuseats.ui.theme.WarmSurface

@Composable
internal fun PantryShelfFilters(
    sort: PantrySortOption, onSort: (PantrySortOption) -> Unit,
    zone: PantryStorageType?, onZone: (PantryStorageType?) -> Unit,
    grid: Boolean, onGridChange: (Boolean) -> Unit,
) {
    val compact = LocalDensity.current.fontScale > 1.15f
    val inset = PaddingValues(horizontal = if (compact) 3.dp else 10.dp)
    val arrow = Modifier.size(if (compact) 16.dp else 20.dp)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Box {
            var open by remember { mutableStateOf(false) }
            TextButton({ open = true }, Modifier.testTag("pantry_sort_menu"), contentPadding = inset) {
                Text(sort.displayName)
                Icon(Icons.Default.ExpandMore, "排序", arrow)
            }
            DropdownMenu(open, { open = false }) {
                PantrySortOption.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.displayName) },
                        onClick = { open = false; onSort(option) },
                        modifier = Modifier.testTag("pantry_sort_${option.name}"),
                    )
                }
            }
        }
        Box {
            var open by remember { mutableStateOf(false) }
            TextButton({ open = true }, Modifier.testTag("pantry_zone_menu"), contentPadding = inset) {
                Text(zone?.displayName ?: "全部温区")
                Icon(Icons.Default.ExpandMore, "温区", arrow)
            }
            DropdownMenu(open, { open = false }) {
                (listOf(null) + PantryStorageType.physicalZones + PantryStorageType.UNSET).forEach { type ->
                    DropdownMenuItem(
                        text = { Text(type?.displayName ?: "全部温区") },
                        onClick = { open = false; onZone(type) },
                        modifier = Modifier.testTag("pantry_zone_${type?.name ?: "all"}"),
                    )
                }
            }
        }
        TextButton({ onGridChange(!grid) }) { Text(if (grid) "列表" else "网格") }
    }
}

@Composable
internal fun PantryShelfItem(
    group: PantryBatchGroup, source: String, expiry: String, today: Int, grid: Boolean,
    onOpen: () -> Unit, onConsume: () -> Unit, onAdjust: () -> Unit,
    onOpenMerchant: () -> Unit, onLog: () -> Unit,
) {
    val item = group.batches.first()
    val id = item.id
    val multiple = group.batchCount > 1
    val colors = MaterialTheme.colorScheme
    val freshness = item.freshness(today)
    val quantity = "${group.totalQuantity} ${item.unit}"
    Column(
        Modifier.fillMaxWidth()
            .testTag(if (multiple) "pantry_group_expand_$id" else "pantry_card_$id")
            .clickable(onClickLabel = if (multiple) "查看批次" else "编辑批次", onClick = onOpen),
    ) {
        if (grid) {
            Box(Modifier.fillMaxWidth()) {
                FoodArtImage(item.foodArtInput(), Modifier.fillMaxWidth().height(100.dp))
                if (multiple) {
                    Text(
                        "${group.batchCount} 批 ›",
                        Modifier.align(Alignment.TopEnd).background(ToastGold, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium, color = ChalkboardBorder,
                    )
                } else {
                    IconButton(onLog, Modifier.align(Alignment.TopEnd).testTag("pantry_log_$id")) {
                        Icon(
                            Icons.Default.Restaurant, "记一笔",
                            Modifier.background(colors.surface, RoundedCornerShape(12.dp)).padding(5.dp).size(18.dp),
                            tint = colors.primary,
                        )
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().height(11.dp)) {
                val board = Size(size.width + 12.dp.toPx(), size.height)
                drawRect(ChalkboardBorder, Offset(-6.dp.toPx(), 0f), board)
                drawRect(
                    androidx.compose.ui.graphics.lerp(ToastGold, WarmSurface, .36f),
                    Offset(-6.dp.toPx(), 1.dp.toPx()), board.copy(height = size.height - 4.dp.toPx()),
                )
            }
        }
        Text(
            group.itemName, Modifier.padding(top = 7.dp), style = MaterialTheme.typography.titleMedium, color = colors.onSurface,
            fontWeight = FontWeight.Bold, maxLines = if (grid) 1 else 2, overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.storageType.displayName, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            Text(
                source.substringAfter(" · ", ""),
                Modifier.weight(1f).then(if (item.merchantId == null) Modifier.testTag(FoodArtTags.merchant(id)) else Modifier),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = colors.onSurfaceVariant,
            )
            if (item.merchantId != null) {
                Icon(
                    Icons.Default.ChevronRight, "查看商家 · ${source.substringAfter(" · ")}",
                    Modifier.testTag(FoodArtTags.merchant(id)).clickable(onClick = onOpenMerchant)
                        .padding(horizontal = 6.dp).size(20.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
        if (grid) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                val urgent = freshness == PantryFreshness.EXPIRED || freshness == PantryFreshness.EXPIRING
                if (urgent) Text(freshness.displayName, style = MaterialTheme.typography.labelMedium, color = colors.error)
                Text(expiry, style = MaterialTheme.typography.bodySmall, color = if (urgent) colors.error else colors.onSurfaceVariant)
            }
            val price = when {
                group.batches.none { it.referencePriceCents != null } -> ""
                group.batches.all { it.referencePriceCents == item.referencePriceCents } -> "参考价 ${item.referencePriceText}"
                else -> "分批查看参考价 ›"
            }
            Text(price, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        } else {
            Text("共 $quantity · ${group.batchCount} 批 · $expiry", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Canvas(Modifier.fillMaxWidth().padding(top = 6.dp).height(1.dp)) {
            drawLine(colors.outlineVariant, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
        }
        val quantityLabel: @Composable (Modifier) -> Unit = { modifier ->
            Box(
                modifier.heightIn(min = 44.dp)
                    .testTag(if (multiple) "pantry_total_$id" else "pantry_adjust_$id").clickable(onClick = onAdjust),
                contentAlignment = Alignment.Center,
            ) {
                Text(quantity, Modifier.testTag(if (multiple) "pantry_total_label_$id" else FoodArtTags.quantity(id)),
                    style = MaterialTheme.typography.titleMedium, color = colors.onSurface, fontWeight = FontWeight.Bold)
            }
        }
        val stacked = grid && (LocalDensity.current.fontScale > 1.15f || quantity.length > 4)
        if (stacked) quantityLabel(Modifier.fillMaxWidth())
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = onConsume, enabled = group.totalQuantity > 0,
                modifier = Modifier.testTag(if (multiple) "pantry_group_consume_$id" else "pantry_consume_$id"),
            ) {
                Icon(Icons.Default.Remove, if (multiple) "优先消耗最早到期的一份" else "消耗一份", tint = colors.onSurface)
            }
            if (!stacked) quantityLabel(Modifier.weight(1f))
            IconButton(onClick = onOpen, modifier = Modifier.testTag(if (multiple) "pantry_batches_$id" else "pantry_add_$id")) {
                Icon(if (multiple) Icons.Default.ExpandMore else Icons.Default.Add, if (multiple) "选择批次" else "编辑批次", tint = colors.onSurface)
            }
        }
    }
}
