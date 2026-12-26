package com.campuseats.ui.dish

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.storage.DishDetail
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealSlot
import com.campuseats.ui.home.HomeMeal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 菜品 / 商品独立详情（B06 / #476 第 117、141、144 条）：
 * 按场景汇总来源、位置、参考价、我的评价、用餐与购买历史、囤货，并可直接记一餐或加入某餐备选。
 * 仅浏览不写任何业务数据；「加入备选」只写临时备选键。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DishDetailScreen(
    detail: DishDetail,
    todayEpochDay: Long,
    initialTarget: HomeMeal,
    zoneId: ZoneId,
    onBack: () -> Unit,
    onAddAlternative: (day: Long, slot: MealSlot) -> Unit,
    onLogMeal: () -> Unit,
    onOpenMerchant: (String) -> Unit,
    shareAction: @Composable () -> Unit = {},
) {
    var showAlternativeDialog by remember { mutableStateOf(false) }
    val dateFormatter = remember(zoneId) { DateTimeFormatter.ofPattern("M月d日").withZone(zoneId) }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = detail.dishName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("dish_detail_title"),
                    )
                },
                actions = { shareAction() },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("dish_detail_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .testTag("dish_detail_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp).testTag("dish_detail_summary"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = detail.dishName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "来源：${detail.sourceText}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("dish_detail_source"),
                    )
                    detail.locationText?.takeIf { it.isNotBlank() }?.let { location ->
                        Text(
                            text = "位置：$location",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("dish_detail_location"),
                        )
                    }
                    Text(
                        text = buildString {
                            append("参考价：")
                            if (detail.referencePriceCents != null) {
                                append(Money.formatYuan(detail.referencePriceCents))
                                if (detail.pricedRecordCount > 0) append("（按 ${detail.pricedRecordCount} 条有价记录）")
                            } else {
                                append("暂无有价记录")
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("dish_detail_price"),
                    )
                    detail.targetPriceNote?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(
                            text = "目标好价：$note",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (detail.stockQuantity > 0) {
                        Text(
                            text = "囤货现货：${detail.stockQuantity}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { showAlternativeDialog = true },
                    modifier = Modifier.weight(1f).testTag("dish_add_alternative"),
                ) { Text("加入备选") }
                OutlinedButton(
                    onClick = onLogMeal,
                    modifier = Modifier.weight(1f).testTag("dish_log_meal"),
                ) { Text("记一餐") }
            }

            if (detail.merchantId != null) {
                TextButton(
                    onClick = { onOpenMerchant(detail.merchantId) },
                    modifier = Modifier.testTag("dish_open_merchant"),
                ) { Text("查看商家") }
            }

            SectionTitle("我的评价", "dish_detail_reviews")
            if (detail.tags.isEmpty() && detail.reviews.isEmpty()) {
                Text(
                    text = "还没有评价或关注标签",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                if (detail.tags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        detail.tags.forEach { tag ->
                            Text(
                                text = tag.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                detail.reviews.forEachIndexed { index, review ->
                    Column(
                        modifier = Modifier.fillMaxWidth().testTag("dish_detail_review_$index"),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        val meta = listOfNotNull(
                            review.sentiment?.displayName,
                            review.merchantName,
                            review.eatenAtEpochMillis?.let { dateFormatter.format(Instant.ofEpochMilli(it)) },
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (review.note.isNotBlank()) {
                            Text(text = review.note, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            SectionTitle("用餐历史（${detail.recordCount}）", "dish_detail_history")
            if (detail.mealHistory.isEmpty()) {
                Text(
                    text = "还没有用餐记录，记一餐后会出现在这里",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                detail.mealHistory.forEachIndexed { index, history ->
                    MealHistoryRow(index, history, dateFormatter)
                }
            }

            if (detail.pantryHistory.isNotEmpty()) {
                SectionTitle("囤货与购买", "dish_detail_pantry")
                detail.pantryHistory.forEachIndexed { index, item ->
                    Column(
                        modifier = Modifier.fillMaxWidth().testTag("dish_detail_pantry_$index"),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        val source = listOfNotNull(
                            item.merchantName ?: item.sourceLabel,
                            item.storageType.displayName,
                        ).joinToString(" · ")
                        Text(
                            text = "${item.itemName} × ${item.quantity}${item.unit}" +
                                if (item.inStock) "" else "（已用完）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        val meta = listOfNotNull(
                            source.takeIf { it.isNotBlank() },
                            item.referencePriceCents?.let { "参考单价 ${Money.formatYuan(it)}" },
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAlternativeDialog) {
        DishAlternativeTargetDialog(
            dishName = detail.dishName,
            todayEpochDay = todayEpochDay,
            initialTarget = initialTarget,
            onDismiss = { showAlternativeDialog = false },
            onConfirm = { day, slot ->
                showAlternativeDialog = false
                onAddAlternative(day, slot)
            },
        )
    }
}

@Composable
private fun SectionTitle(title: String, tag: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun MealHistoryRow(index: Int, history: com.campuseats.storage.DishMealHistory, dateFormatter: DateTimeFormatter) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("dish_detail_history_$index"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val dateText = history.eatenAtEpochMillis?.let { dateFormatter.format(Instant.ofEpochMilli(it)) }
            ?: "未记时间"
        val head = listOfNotNull(
            dateText,
            history.mealSlot?.displayName,
            history.merchantName,
            history.stall?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        Text(text = head, style = MaterialTheme.typography.bodyMedium)
        val meta = listOfNotNull(
            history.paidPriceCents?.let { Money.formatYuan(it) },
            history.sentiment?.displayName,
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        history.reviewNote?.takeIf { it.isNotBlank() }?.let { note ->
            Text(text = note, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** 选择「加入哪一餐的备选」：今天 / 明天 × 餐段，默认沿用当前翻牌目标。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DishAlternativeTargetDialog(
    dishName: String,
    todayEpochDay: Long,
    initialTarget: HomeMeal,
    onDismiss: () -> Unit,
    onConfirm: (day: Long, slot: MealSlot) -> Unit,
) {
    val initialOffset = (initialTarget.day - todayEpochDay).coerceIn(0L, 1L).toInt()
    var dayOffset by remember { mutableIntStateOf(initialOffset) }
    var slot by remember { mutableStateOf(initialTarget.slot) }
    AlertDialog(
        modifier = Modifier.testTag("dish_alternative_dialog"),
        onDismissRequest = onDismiss,
        title = { Text("把“$dishName”加入备选") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("只影响所选这一餐的备选，不会改动偏好、候选池或用餐记录。", style = MaterialTheme.typography.bodySmall)
                Text("哪一天", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "今天", 1 to "明天").forEach { (offset, label) ->
                        FilterChip(
                            selected = dayOffset == offset,
                            onClick = { dayOffset = offset },
                            label = { Text(label) },
                            modifier = Modifier.testTag("dish_alt_day_$offset"),
                        )
                    }
                }
                Text("哪一餐", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MealSlot.entries.forEach { option ->
                        FilterChip(
                            selected = slot == option,
                            onClick = { slot = option },
                            label = { Text(option.displayName) },
                            modifier = Modifier.testTag("dish_alt_slot_${option.name}"),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(todayEpochDay + dayOffset, slot) },
                modifier = Modifier.testTag("dish_alt_confirm"),
            ) { Text("加入备选") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dish_alt_cancel")) { Text("取消") }
        },
    )
}