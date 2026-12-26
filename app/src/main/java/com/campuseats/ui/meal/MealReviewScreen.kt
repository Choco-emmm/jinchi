package com.campuseats.ui.meal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealReviewAggregator
import com.campuseats.storage.PantryItem
import com.campuseats.storage.ReviewPeriod
import com.campuseats.storage.ReviewPurchaseEntry
import com.campuseats.storage.ReviewSummary
import com.campuseats.ui.components.JinchiCard
import com.campuseats.ui.components.StatusPill
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME_LABEL = DateTimeFormatter.ofPattern("M月d日 HH:mm")

/**
 * 个人用餐复盘（B35 / 规格 131）：周 / 月 / 年三档，展示已记餐数、支出、均价、
 * 常吃商家、常吃单品与餐段来源；列表保留原始记录可点开回编辑。
 * 未知价格不计支出、不作零元均价；赠送记录不计入本人吃过。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MealReviewScreen(
    records: List<MealRecord>,
    merchantNames: Map<String, String>,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    hideAmounts: Boolean,
    onEditRecord: (MealRecord) -> Unit,
    onRepeat: ((MealRecord) -> Unit)? = null,
    onBack: () -> Unit,
    direct: List<com.campuseats.storage.Purchase> = emptyList(),
    orders: List<com.campuseats.storage.GroupBuyOrder> = emptyList(),
    pantry: List<PantryItem> = emptyList(),
    onOpenActivity: ((String) -> Unit)? = null,
    onEditPantryItem: ((PantryItem) -> Unit)? = null,
) {
    var period by remember { mutableStateOf(ReviewPeriod.WEEK) }
    val pantryById = remember(pantry) { pantry.associateBy { it.id } }
    val summary = remember(records, period, nowEpochMillis, merchantNames, orders, pantry, direct) {
        MealReviewAggregator.summarize(
            records = records,
            period = period,
            nowEpochMillis = nowEpochMillis,
            zoneId = zoneId,
            merchantNames = merchantNames,
            direct = direct,
            orders = orders,
            pantry = pantry,
        )
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = "用餐复盘",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("review_top_bar_title"),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("review_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReviewPeriod.entries.forEach { candidate ->
                        FilterChip(
                            selected = period == candidate,
                            onClick = { period = candidate },
                            label = { Text(candidate.label) },
                            modifier = Modifier.testTag("review_period_${candidate.name}"),
                        )
                    }
                }
            }

            item {
                ReviewSummaryCard(summary = summary, hideAmounts = hideAmounts)
            }

            if (!summary.hasData) {
                item {
                    Text(
                        text = "这个周期还没有用餐记录，记一餐后再来看看。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .testTag("review_empty"),
                    )
                }
                return@LazyColumn
            }

            item {
                ReviewRankCard(
                    title = "常吃商家",
                    entries = summary.merchants.map { it.name to it.count },
                    emptyText = "暂无已绑定商家",
                    tagPrefix = "review_merchant",
                )
            }
            item {
                ReviewRankCard(
                    title = "常吃单品",
                    entries = summary.dishes.map { it.name to it.count },
                    emptyText = "暂无单品记录",
                    tagPrefix = "review_dish",
                )
            }
            item {
                ReviewRankCard(
                    title = "餐段来源",
                    entries = summary.slots.map { it.label to it.count },
                    emptyText = "暂无餐段记录",
                    tagPrefix = "review_slot",
                )
            }

            if (summary.records.isNotEmpty()) {
                item {
                    Text(
                        text = "原始记录",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(summary.records, key = { it.id }) { record ->
                    ReviewRecordRow(
                        record = record,
                        merchantName = record.merchantId?.let { merchantNames[it] }
                            ?: record.merchantNameSnapshot
                            ?: "未绑定商家",
                        zoneId = zoneId,
                        hideAmounts = hideAmounts,
                        onClick = { onEditRecord(record) },
                    )
                    if (onRepeat != null) {
                        androidx.compose.material3.TextButton(onClick = { onRepeat(record) }) { Text("再吃一次") }
                    }
                }
            }

            if (summary.purchaseEntries.isNotEmpty()) {
                item {
                    Text(
                        text = "跟团与囤货支出（${summary.purchaseEntries.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("review_purchase_section"),
                    )
                }
                items(summary.purchaseEntries, key = { it.id }) { entry ->
                    val onClick: (() -> Unit)? = when {
                        entry.activityId != null && onOpenActivity != null -> {
                            { onOpenActivity(entry.activityId) }
                        }
                        entry.pantryItemId != null && onEditPantryItem != null -> {
                            pantryById[entry.pantryItemId]?.let { item ->
                                { onEditPantryItem(item) }
                            }
                        }
                        else -> null
                    }
                    ReviewPurchaseRow(
                        entry = entry,
                        zoneId = zoneId,
                        hideAmounts = hideAmounts,
                        onClick = onClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewSummaryCard(summary: ReviewSummary, hideAmounts: Boolean) {
    JinchiCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReviewStatTile(
                    value = "${summary.eatenCount}",
                    label = "已记餐数",
                    tag = "review_stat_meals",
                    modifier = Modifier.weight(1f),
                )
                ReviewStatTile(
                    value = if (hideAmounts) "—" else summary.spentCents?.let { Money.formatYuan(it) } ?: "—",
                    label = "已记支出",
                    tag = "review_stat_spent",
                    modifier = Modifier.weight(1f),
                )
                ReviewStatTile(
                    value = if (hideAmounts) "—" else summary.averageCents?.let { Money.formatYuan(it) } ?: "—",
                    label = "单餐均价",
                    tag = "review_stat_average",
                    modifier = Modifier.weight(1f),
                )
            }
            if (!hideAmounts && summary.purchaseSpentCents != null) {
                Text(
                    text = "支出构成：用餐 ${Money.formatYuan(summary.mealSpentCents ?: 0L)} · 跟团/囤货 ${Money.formatYuan(summary.purchaseSpentCents)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("review_spent_breakdown"),
                )
            }
            if (!hideAmounts) {
                Text("库存消耗参考价值 " + (summary.consumedValueCents?.let { Money.formatYuan(it) } ?: "—"))
            }
            Text(
                text = "价格未知 ${summary.unknownCount} · 赠送 ${summary.giftedCount}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReviewRankCard(
    title: String,
    entries: List<Pair<String, Int>>,
    emptyText: String,
    tagPrefix: String,
) {
    JinchiCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (entries.isEmpty()) {
                Text(
                    emptyText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                entries.take(6).forEachIndexed { index, (label, count) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${tagPrefix}_$index"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "$count 次",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewStatTile(value: String, label: String, tag: String, modifier: Modifier = Modifier) {
    JinchiCard(modifier.fillMaxWidth().testTag(tag)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReviewRecordRow(
    record: MealRecord,
    merchantName: String,
    zoneId: ZoneId,
    hideAmounts: Boolean,
    onClick: () -> Unit,
) {
    JinchiCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("review_record_${record.id}"),
    ) {
        Row(
            Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MealArtwork(record.merchantId, record.itemNames, Modifier.size(40.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(merchantName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                val itemsText = record.itemNames.joinToString("、").take(40)
                if (itemsText.isNotEmpty()) {
                    Text(itemsText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    record.eatenAtEpochMillis?.let {
                        Instant.ofEpochMilli(it).atZone(zoneId).format(TIME_LABEL)
                    } ?: "未记时间",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!hideAmounts) {
                Text(
                    record.paidPriceText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun ReviewPurchaseRow(
    entry: ReviewPurchaseEntry,
    zoneId: ZoneId,
    hideAmounts: Boolean,
    onClick: (() -> Unit)?,
) {
    JinchiCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("review_purchase_${entry.id}"),
    ) {
        Row(
            Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = entry.kind.label,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                val meta = listOfNotNull(
                    Instant.ofEpochMilli(entry.timeEpochMillis).atZone(zoneId).format(TIME_LABEL),
                    entry.detail?.takeIf(String::isNotBlank),
                ).joinToString(" · ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!hideAmounts) {
                Text(
                    text = Money.formatYuan(entry.amountCents),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
