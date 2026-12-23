package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationReason
import com.campuseats.recommend.isPantrySyntheticMerchantId
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
) {
    AlertDialog(
        modifier = Modifier.testTag("meal_alternative_comparison"),
        onDismissRequest = onClose,
        title = { Text("比较本餐备选（$savedCount）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (alternatives.isEmpty() && unavailableKeys.isEmpty() && dishAlternatives.isEmpty()) {
                    Text("本餐还没有备选。")
                }
                if (alternatives.isNotEmpty() || unavailableKeys.isNotEmpty() || dishAlternatives.isNotEmpty()) {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(alternatives, key = { "${it.profile.merchant.id}:${it.activityId}" }) { item ->
                            MealAlternativeRow(item, zone, item.activityId?.let(pickupLocations::get), onRemove, onOpenMerchant) { onChoose(item) }
                        }
                        items(dishAlternatives, key = { "dish:${it.identity}" }) { dish ->
                            DishAlternativeRow(
                                dish = dish,
                                onChoose = { onChooseDishAlternative(dish) },
                                onRemove = { onRemoveDishAlternative(dish) },
                                onSaveMerchant = { onSaveDishMerchant(dish) },
                                onOpenDish = onOpenDish?.let { open -> { open(dish.dishName, dish.merchantId) } },
                            )
                        }
                        items(unavailableKeys, key = { "stale:${it.first}:${it.second}" }) { key ->
                            val pantry = isPantrySyntheticMerchantId(key.first)
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(merchantNames[key.first] ?: if (pantry) "囤货条目" else "原商家", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(if (pantry) "已吃完或当前不在现货中，仅供回看" else "已截单或当前不可订，仅供回看", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                if (alternatives.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onAskAi,
                        enabled = !aiLoading && alternatives.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().testTag("meal_alternative_ai"),
                    ) { Text(if (aiLoading) "AI 正在比较…" else "请 AI 从有效备选中帮选") }
                    if (aiResult != null) {
                        val winner = alternatives.firstOrNull {
                            it.profile.merchant.id == aiResult.first && it.activityId == aiResult.second
                        }
                        TextButton(
                            onClick = { winner?.let(onChoose); onDismissAiResult() },
                            enabled = winner != null,
                            modifier = Modifier.testTag("meal_alternative_ai_result"),
                        ) { Text(winner?.let { "AI 建议：${it.merchantName} · 查看并选择" } ?: "AI 建议已失效，请重新比较") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("完成") } },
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
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RecommendationArt(item, Modifier.size(48.dp))
            Text(item.merchantName, style = MaterialTheme.typography.titleSmall)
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
        }
        Text("商家印象：${item.profile.merchant.stance.displayName}")
        Text("最近用餐：${item.lastEatenAtEpochMillis?.let { stamp.format(Instant.ofEpochMilli(it)) } ?: "暂无记录"}")
        Text("上次实付：${item.referencePriceCents?.let(Money::formatYuan) ?: "暂无记录"}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onChoose, enabled = item.activityId == null || item.session != null) { Text("查看并选择") }
            TextButton(onClick = { onOpenMerchant(item.profile.merchant.id) }) { Text("商家详情") }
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
        Text(dish.dishName, style = MaterialTheme.typography.titleSmall)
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
        dish.referencePriceCents?.let { price ->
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RecommendationArt(item, Modifier.size(48.dp))
            Text(pantry.itemName, style = MaterialTheme.typography.titleSmall)
        }
        Text("囤货现货 · 剩余 ${pantry.quantity}${pantry.unit} · 存放：${pantry.storageType.displayName}")
        Text("有效期：$freshness · 来源：$source")
        pantry.referencePriceCents?.let { Text("参考单价：${Money.formatYuan(it)}") }
        val urgent = expiryReason?.freshness == PantryFreshness.EXPIRED ||
            expiryReason?.freshness == PantryFreshness.EXPIRING
        if (urgent) Text("建议优先消耗", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onChoose, modifier = Modifier.testTag("meal_alternative_eat_pantry")) { Text("吃掉一份") }
            TextButton(onClick = { onRemove(item) }) { Text("移除") }
        }
    }
}
