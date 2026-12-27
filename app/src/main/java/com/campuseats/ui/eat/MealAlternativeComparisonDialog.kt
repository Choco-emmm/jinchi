package com.campuseats.ui.eat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationReason
import com.campuseats.recommend.isPantrySyntheticMerchantId
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import com.campuseats.storage.SupplyMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class ComparisonViewMode {
    SIDE_BY_SIDE,
    ROW_BY_ROW,
}

@Composable
internal fun MealAlternativeComparisonDialog(
    alternatives: List<Recommendation>,
    savedCount: Int,
    unavailableKeys: List<Pair<String, String?>>,
    merchantNames: Map<String, String>,
    pickupLocations: Map<String, String>,
    zone: ZoneId,
    aiLoading: Boolean,
    aiResult: Pair<String, String?>?,
    onAskAi: () -> Unit,
    onDismissAiResult: () -> Unit,
    onRemove: (Recommendation) -> Unit,
    onRemoveKey: (Pair<String, String?>) -> Unit,
    onOpenMerchant: (String) -> Unit,
    onReviewSession: (String) -> Unit,
    onChoose: (Recommendation) -> Unit,
    onClose: () -> Unit,
    dishAlternatives: List<DishAlternative> = emptyList(),
    onRemoveDishAlternative: (DishAlternative) -> Unit = {},
    onChooseDishAlternative: (DishAlternative) -> Unit = {},
    onSaveDishMerchant: (DishAlternative) -> Unit = {},
    onOpenDish: ((String, String?) -> Unit)? = null,
    aiConfigured: Boolean = true,
) {
    val entries = remember(alternatives, dishAlternatives, unavailableKeys, merchantNames, pickupLocations, zone) {
        buildMealComparisonEntries(
            alternatives = alternatives,
            dishAlternatives = dishAlternatives,
            unavailableKeys = unavailableKeys,
            merchantNames = merchantNames,
            pickupLocations = pickupLocations,
            zone = zone,
        )
    }
    var userSelectedMode by remember { mutableStateOf<ComparisonViewMode?>(null) }

    AlertDialog(
        modifier = Modifier.testTag("meal_alternative_comparison"),
        onDismissRequest = onClose,
        title = {
            Text(
                text = "比较本餐备选（$savedCount）",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val largeFont = LocalDensity.current.fontScale > 1.25f
                val defaultMode = if (entries.size >= 2 && maxWidth >= 340.dp && !largeFont) {
                    ComparisonViewMode.SIDE_BY_SIDE
                } else {
                    ComparisonViewMode.ROW_BY_ROW
                }
                val activeMode = userSelectedMode ?: defaultMode
                val labelWidth = 54.dp
                val columnWidth = when {
                    largeFont -> 136.dp
                    entries.size == 2 -> ((maxWidth - labelWidth - 12.dp) / 2).coerceAtLeast(110.dp)
                    else -> 118.dp
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (entries.isEmpty()) {
                        Text(
                            text = "本餐还没有备选。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("meal_alternative_empty"),
                        )
                    } else {
                        if (entries.size >= 2) {
                            ComparisonModeSwitcher(
                                mode = activeMode,
                                onSelect = { userSelectedMode = it },
                            )
                        }
                        if (activeMode == ComparisonViewMode.SIDE_BY_SIDE && entries.size >= 2) {
                            SideBySideComparisonTable(
                                entries = entries,
                                columnWidth = columnWidth,
                                onChooseEntry = { entryKey ->
                                    alternatives.firstOrNull {
                                        val k = it.pantryItem?.let { p -> "pantry:${p.id}" }
                                            ?: "${it.profile.merchant.id}:${it.activityId}"
                                        k == entryKey
                                    }?.let(onChoose)
                                        ?: dishAlternatives.firstOrNull { "dish:${it.identity}" == entryKey }
                                            ?.let(onChooseDishAlternative)
                                },
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.heightIn(max = 360.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(alternatives, key = { "${it.profile.merchant.id}:${it.activityId}" }) { item ->
                                    MealAlternativeRow(
                                        item = item,
                                        zone = zone,
                                        pickupLocation = item.activityId?.let(pickupLocations::get),
                                        onRemove = onRemove,
                                        onOpenMerchant = onOpenMerchant,
                                        onChoose = { onChoose(item) },
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                                items(dishAlternatives, key = { "dish:${it.identity}" }) { dish ->
                                    DishAlternativeRow(
                                        dish = dish,
                                        onChoose = { onChooseDishAlternative(dish) },
                                        onRemove = { onRemoveDishAlternative(dish) },
                                        onSaveMerchant = { onSaveDishMerchant(dish) },
                                        onOpenDish = onOpenDish?.let { open -> { open(dish.dishName, dish.merchantId) } },
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                                items(unavailableKeys, key = { "stale:${it.first}:${it.second}" }) { key ->
                                    val pantry = isPantrySyntheticMerchantId(key.first)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .testTag("meal_alternative_stale_row"),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = merchantNames[key.first] ?: if (pantry) "囤货条目" else "原商家",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (pantry) "已吃完或当前不在现货中，仅供回看" else "已截单或当前不可订，仅供回看",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            key.second?.let { activityId ->
                                                TextButton(onClick = { onReviewSession(activityId) }) { Text("回看场次") }
                                            }
                                            TextButton(onClick = { onRemoveKey(key) }) { Text("移除") }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (alternatives.isNotEmpty()) {
                        if (!aiConfigured) {
                            Text(
                                text = "未配置 AI，可直接比较或手动选择",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("meal_alternative_ai_unconfigured"),
                            )
                        }
                        OutlinedButton(
                            onClick = onAskAi,
                            enabled = aiConfigured && !aiLoading && alternatives.isNotEmpty(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("meal_alternative_ai"),
                        ) {
                            Text(if (aiLoading) "正在帮选…" else "今吃帮选")
                        }
                        if (aiResult != null) {
                            val winner = alternatives.firstOrNull {
                                it.profile.merchant.id == aiResult.first && it.activityId == aiResult.second
                            }
                            TextButton(
                                onClick = { winner?.let(onChoose); onDismissAiResult() },
                                enabled = winner != null,
                                modifier = Modifier.testTag("meal_alternative_ai_result"),
                            ) {
                                Text(
                                    text = winner?.let { "AI 建议：${it.merchantName} · 查看并选择" } ?: "AI 建议已失效，请重新比较",
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onClose,
                modifier = Modifier.testTag("meal_alternative_continue_button"),
            ) {
                Text("继续选择")
            }
        },
    )
}

@Composable
private fun ComparisonModeSwitcher(
    mode: ComparisonViewMode,
    onSelect: (ComparisonViewMode) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = { onSelect(ComparisonViewMode.SIDE_BY_SIDE) },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier
                .heightIn(min = 36.dp)
                .testTag("meal_alternative_mode_grid"),
        ) {
            Text(
                text = "并排",
                fontWeight = if (mode == ComparisonViewMode.SIDE_BY_SIDE) FontWeight.Bold else FontWeight.Normal,
                color = if (mode == ComparisonViewMode.SIDE_BY_SIDE) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        TextButton(
            onClick = { onSelect(ComparisonViewMode.ROW_BY_ROW) },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier
                .heightIn(min = 36.dp)
                .testTag("meal_alternative_mode_list"),
        ) {
            Text(
                text = "逐行",
                fontWeight = if (mode == ComparisonViewMode.ROW_BY_ROW) FontWeight.Bold else FontWeight.Normal,
                color = if (mode == ComparisonViewMode.ROW_BY_ROW) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun SideBySideComparisonTable(
    entries: List<MealComparisonEntry>,
    columnWidth: Dp,
    onChooseEntry: (String) -> Unit,
) {
    val labelWidth = 54.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("meal_alternative_side_by_side"),
    ) {
        Column(
            modifier = Modifier.width(labelWidth),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("", style = MaterialTheme.typography.titleSmall, modifier = Modifier.heightIn(min = 40.dp))
            ComparisonFieldLabel("来源")
            ComparisonFieldLabel("参考价")
            ComparisonFieldLabel("取餐")
            ComparisonFieldLabel("截单")
            ComparisonFieldLabel("上次评价")
            Text("", style = MaterialTheme.typography.labelSmall, modifier = Modifier.heightIn(min = 36.dp))
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            entries.forEach { entry ->
                Column(
                    modifier = Modifier
                        .width(columnWidth)
                        .testTag("meal_alternative_col_${entry.key}"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (entry.isAvailable) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.heightIn(min = 40.dp),
                    )
                    ComparisonFieldCell(entry.sourceLabel)
                    ComparisonFieldCell(entry.priceText.orEmpty())
                    ComparisonFieldCell(entry.pickupText.orEmpty())
                    ComparisonFieldCell(
                        text = entry.cutoffText.orEmpty(),
                        muted = !entry.isAvailable,
                    )
                    ComparisonFieldCell(entry.lastReviewText.orEmpty())
                    if (entry.isAvailable) {
                        TextButton(
                            onClick = { onChooseEntry(entry.key) },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text("选择", style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        Text(
                            text = "不可订",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .padding(vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparisonFieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.heightIn(min = 32.dp),
    )
}

@Composable
private fun ComparisonFieldCell(
    text: String,
    muted: Boolean = false,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.heightIn(min = 32.dp),
    )
}

@Composable
private fun MealAlternativeRow(
    item: Recommendation,
    zone: ZoneId,
    pickupLocation: String?,
    onRemove: (Recommendation) -> Unit,
    onOpenMerchant: (String) -> Unit,
    onChoose: () -> Unit,
) {
    val pantry = item.pantryItem
    if (pantry != null) {
        PantryAlternativeRow(item, pantry, onRemove, onChoose)
        return
    }
    val stamp = DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(zone)
    val menu = item.currentMenu
    val merchant = item.profile.merchant
    val sourceLabel = when (merchant.supplyMode) {
        SupplyMode.CAMPUS_GROUP_MEAL -> "校园团餐"
        SupplyMode.ONLINE_BAKERY -> "线上团购"
        SupplyMode.RETAIL_BRAND -> "零售品牌"
        SupplyMode.DELIVERY -> "外卖"
        SupplyMode.ON_SITE -> if (merchant.venueKind == OnSiteKind.CANTEEN) "食堂" else "到店"
    }
    val lastReview = extractLastReviewText(item)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RecommendationArt(item, Modifier.size(48.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.merchantName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "来源：$sourceLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (menu != null) {
            Text("本期菜单：$menu", modifier = Modifier.testTag("meal_alternative_menu"))
        } else {
            Text(
                text = "暂无菜单，按店铺印象、历史实付和吃过记录比较",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("meal_alternative_no_menu_hint"),
            )
        }
        val session = item.session
        if (session != null) {
            Text("取餐地点：${pickupLocation ?: "待补充"}")
            Text("取餐时间：${session.pickup?.let { stamp.format(Instant.ofEpochMilli(it)) } ?: "待定"}")
            Text("截单：${session.cutoff?.let { stamp.format(Instant.ofEpochMilli(it)) } ?: "未提供"}")
        } else if (merchant.supplyMode == SupplyMode.DELIVERY) {
            Text("取餐方式：配送", style = MaterialTheme.typography.bodySmall)
        }
        Text("商家印象：${merchant.stance.displayName}")
        if (lastReview != null) {
            Text("上次评价：$lastReview", style = MaterialTheme.typography.bodySmall)
        }
        Text("最近用餐：${item.lastEatenAtEpochMillis?.let { stamp.format(Instant.ofEpochMilli(it)) } ?: "暂无记录"}")
        Text("上次实付：${item.referencePriceCents?.takeIf { it > 0L }?.let(Money::formatYuan) ?: "暂无记录"}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onChoose, enabled = item.activityId == null || item.session != null) { Text("查看并选择") }
            TextButton(onClick = { onOpenMerchant(merchant.id) }) { Text("商家详情") }
            TextButton(onClick = { onRemove(item) }) { Text("移除") }
        }
    }
}

@Composable
private fun DishAlternativeRow(
    dish: DishAlternative,
    onChoose: () -> Unit,
    onRemove: () -> Unit,
    onSaveMerchant: () -> Unit,
    onOpenDish: (() -> Unit)?,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("meal_alternative_dish_row"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = dish.dishName,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val location = listOfNotNull(
            dish.canteen?.takeIf { it.isNotBlank() },
            dish.floor?.takeIf { it.isNotBlank() },
            dish.stall?.takeIf { it.isNotBlank() },
            dish.merchantName?.takeIf { it.isNotBlank() },
            dish.sourceLabel?.takeIf { it.isNotBlank() },
        ).distinct().joinToString(" · ")
        if (location.isNotBlank()) {
            Text("位置与来源：$location", style = MaterialTheme.typography.bodySmall)
        }
        dish.referencePriceCents?.takeIf { it > 0L }?.let { price ->
            Text("参考价：${Money.formatYuan(price)}", style = MaterialTheme.typography.bodySmall)
        }
        Text(
            text = "临时备选 · 未加入候选池",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onChoose, modifier = Modifier.testTag("meal_alternative_dish_log")) { Text("记一餐") }
            if (dish.merchantId == null && !dish.merchantName.isNullOrBlank()) {
                TextButton(
                    onClick = onSaveMerchant,
                    modifier = Modifier.testTag("meal_alternative_dish_save_merchant"),
                ) { Text("保存商家") }
            }
            onOpenDish?.let { open ->
                TextButton(onClick = open, modifier = Modifier.testTag("meal_alternative_dish_detail")) { Text("详情") }
            }
            TextButton(onClick = onRemove, modifier = Modifier.testTag("meal_alternative_dish_remove")) { Text("移除") }
        }
    }
}

@Composable
private fun PantryAlternativeRow(
    item: Recommendation,
    pantry: PantryItem,
    onRemove: (Recommendation) -> Unit,
    onChoose: () -> Unit,
) {
    val expiryReason = item.reasons.filterIsInstance<RecommendationReason.PantryExpiry>().firstOrNull()
    val freshness = expiryReason?.describe() ?: "保质期内"
    val source = item.profile.merchant.aliases.firstOrNull() ?: pantry.sourceLabel ?: "私人来源"
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RecommendationArt(item, Modifier.size(48.dp))
            Text(
                text = pantry.itemName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text("囤货现货 · 剩余 ${pantry.quantity}${pantry.unit} · 存放：${pantry.storageType.displayName}")
        Text("有效期：$freshness · 来源：$source")
        pantry.referencePriceCents?.takeIf { it > 0L }?.let { Text("参考单价：${Money.formatYuan(it)}") }
        val urgent = expiryReason?.freshness == PantryFreshness.EXPIRED ||
            expiryReason?.freshness == PantryFreshness.EXPIRING
        if (urgent) Text("建议优先消耗", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onChoose, modifier = Modifier.testTag("meal_alternative_eat_pantry")) { Text("吃掉一份") }
            TextButton(onClick = { onRemove(item) }) { Text("移除") }
        }
    }
}
