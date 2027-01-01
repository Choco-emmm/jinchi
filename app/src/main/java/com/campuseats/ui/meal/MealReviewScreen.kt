package com.campuseats.ui.meal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.notify.WeeklyNotificationStats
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
    weeklyStats: WeeklyNotificationStats? = null,
) {
    var period by remember { mutableStateOf(ReviewPeriod.WEEK) }
    val pantryById = remember(pantry) { pantry.associateBy { it.id } }
    val summary = remember(records, period, nowEpochMillis, zoneId, merchantNames, orders, pantry, direct) {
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

    var previewOpen by remember(period) { mutableStateOf(false) }
    val canShare = period != ReviewPeriod.YEAR && summary.hasData
    if (previewOpen && canShare) {
        JournalLongPosterDialog(summary, hideAmounts, onDismiss = { previewOpen = false })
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
                ReviewSummaryCard(summary, hideAmounts, weeklyStats)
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
                ReviewJournalHighlightCard(summary, if (canShare) ({ previewOpen = true }) else null)
            }

            item {
                ReviewRankCard(
                    title = "常吃商家",
                    entries = summary.merchants.map { it.name to it.count },
                    tagPrefix = "review_merchant",
                )
            }
            item {
                ReviewRankCard(
                    title = "常吃单品",
                    entries = summary.dishes.map { it.name to it.count },
                    tagPrefix = "review_dish",
                )
            }
            item {
                ReviewRankCard(
                    title = "餐段来源",
                    entries = summary.slots.map { it.label to it.count },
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
                        merchantName = record.sourceText(merchantNames)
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
private fun ReviewSummaryCard(summary: ReviewSummary, hideAmounts: Boolean, weeklyStats: WeeklyNotificationStats?) {
    JinchiCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (summary.periodLabel.isNotBlank()) {
                Text(
                    text = summary.periodLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("review_period_label"),
                )
            }
            if (summary.period == ReviewPeriod.WEEK && weeklyStats != null) {
                Text(
                    text = if (weeklyStats.hasReliableData) {
                        "已收起 ${weeklyStats.confirmedCollapsedCount} 条通知 · 整理了 ${weeklyStats.organizedGroupBuyCount} 场开团"
                    } else {
                        "本周暂无可确认的通知收起或开团记录"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
            if (!hideAmounts) {
                summary.merchants.filter { it.knownLineTotalCents != null }.forEach { shop ->
                    Text("${shop.name} · 单品小计 ${Money.formatYuan(shop.knownLineTotalCents)}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!hideAmounts && summary.spentCents != null) {
                val parts = buildList {
                    summary.mealSpentCents?.let { add("用餐 ${Money.formatYuan(it)}") }
                    summary.purchaseSpentCents?.let { add("采购 ${Money.formatYuan(it)}") }
                }
                Text(
                    text = "支出构成：" + parts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("review_spent_breakdown"),
                )
            }
            if (!hideAmounts && summary.consumedValueCents != null) {
                Text(
                    text = "库存消耗参考价值 ${Money.formatYuan(summary.consumedValueCents)}（不计入总支出）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
private fun ReviewJournalHighlightCard(summary: ReviewSummary, onPreview: (() -> Unit)?) {
    if (onPreview == null && summary.newMerchants.isEmpty() &&
        summary.depletedPantryCount == 0 && summary.factComment == null
    ) return

    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("review_journal_highlight"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onPreview != null) {
                    Canvas(Modifier.size(40.dp)) {
                        scale(size.width / 180f, pivot = Offset.Zero) {
                            drawIntoCanvas { JournalLongPosterRenderer.drawBowl(it.nativeCanvas) }
                        }
                    }
                }
                Text(summary.journalTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            if (onPreview != null) {
                androidx.compose.material3.OutlinedButton(
                    onClick = onPreview,
                    modifier = Modifier.fillMaxWidth().testTag("journal_open"),
                ) { Text("预览分享长图") }
            }
            if (summary.newMerchants.isNotEmpty()) {
                ReviewHighlightRow(
                    label = "新发现的店",
                    value = summary.newMerchants.take(3).joinToString("、") { it.name },
                    tag = "review_new_merchants",
                )
            }
            if (summary.depletedPantryCount > 0) {
                ReviewHighlightRow(
                    label = "清空囤货",
                    value = "${summary.depletedPantryCount} 件",
                    tag = "review_depleted_pantry",
                )
            }
            summary.factComment?.let { comment ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("review_fact_comment"),
                ) {
                    Text(
                        text = comment,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewHighlightRow(label: String, value: String, tag: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ReviewRankCard(
    title: String,
    entries: List<Pair<String, Int>>,
    tagPrefix: String,
) {
    if (entries.isEmpty()) return
    JinchiCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            entries.take(6).forEachIndexed { index, (label, count) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("${tagPrefix}_$index"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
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

@Composable
private fun ReviewStatTile(value: String, label: String, tag: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = modifier
            .fillMaxWidth()
            .testTag(tag),
    ) {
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
                if (!hideAmounts) record.lineDifferenceCents?.takeIf { it != 0L }?.let { difference ->
                    Text(if (difference < 0) "整餐优惠 ${Money.formatYuan(-difference)}"
                        else "另付差额 ${Money.formatYuan(difference)}", style = MaterialTheme.typography.bodySmall)
                }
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
