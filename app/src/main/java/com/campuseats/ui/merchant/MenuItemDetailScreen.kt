package com.campuseats.ui.merchant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.storage.MealItemReviewCopy
import com.campuseats.storage.MenuItemDraft
import com.campuseats.storage.MenuItemEntry
import com.campuseats.storage.MenuItemMealHistoryEntry
import com.campuseats.storage.MenuItemPriceHistory
import com.campuseats.storage.MenuItemVariantDraft
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HISTORY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-M-d HH:mm")

/**
 * 单品档案详情（#560 / ADR-0031）：基础资料（名称、别名、所属商家 / 档口位置、规格与当前参考价）
 * 与参考价历史。支持直接编辑名称、别名、参考价与可选规格；后续 #561 实付明细、#564 单品短评在本页预留扩展位；
 * 不替代按菜名聚合的 DishDetailScreen。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuItemDetailScreen(
    entry: MenuItemEntry,
    history: List<MenuItemPriceHistory>,
    merchantName: String?,
    placeName: String?,
    zoneId: ZoneId,
    onBack: () -> Unit,
    onSaveEdit: (MenuItemDraft) -> Unit = {},
    mealHistory: List<MenuItemMealHistoryEntry> = emptyList(),
    launcher: com.campuseats.core.ExternalLaunchPort? = null,
    favoriteEntry: @Composable () -> Unit = {},
    shareAction: @Composable () -> Unit = {},
    availableDrafts: List<Pair<String, String>> = emptyList(),
    onWriteReasonToDraft: ((draftId: String, reason: String) -> Unit)? = null,
    onLogMeal: (() -> Unit)? = null,
) {
    var showEdit by remember(entry.item.id) { mutableStateOf(false) }
    var copyingReason by remember { mutableStateOf<String?>(null) }
    val canWriteToDraft = availableDrafts.isNotEmpty() && onWriteReasonToDraft != null
    Scaffold(
        containerColor = Paper.page,
        bottomBar = {
            if (onLogMeal != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(Paper.page)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    PaperAction(
                        label = "记一餐",
                        onClick = onLogMeal,
                        modifier = Modifier.testTag("menu_item_detail_log_meal"),
                    )
                }
            }
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Paper.page,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("menu_item_detail_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(entry.item.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                },
                actions = {
                    shareAction()
                    TextButton(
                        onClick = { showEdit = true },
                        modifier = Modifier.testTag("menu_item_detail_edit"),
                    ) {
                        Text("编辑")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            favoriteEntry()
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (entry.item.aliases.isNotEmpty()) {
                        Text("别名：${entry.item.aliases.joinToString("、")}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!merchantName.isNullOrBlank()) {
                        Text("所属商家：$merchantName", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!placeName.isNullOrBlank()) {
                        Text("档口位置：$placeName", style = MaterialTheme.typography.bodyMedium)
                    }
                    val currentPrice = entry.item.referencePriceCents
                    Text(
                        text = if (currentPrice != null) "当前参考价：${Money.formatYuan(currentPrice)}" else "参考价未填",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (entry.variants.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("规格", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        entry.variants.forEach { variant ->
                            Text(
                                text = buildList {
                                    add(variant.name)
                                    variant.referencePriceCents?.let { add(Money.formatYuan(it)) }
                                }.joinToString("："),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("参考价历史", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (history.isEmpty()) {
                        Text("还没有调价记录。", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        history.forEach { record ->
                            val time = Instant.ofEpochMilli(record.recordedAtEpochMillis)
                                .atZone(zoneId).format(HISTORY_FORMATTER)
                            val variantName = record.variantId
                                ?.let { id -> entry.variants.firstOrNull { it.id == id }?.name }
                            Text(
                                text = buildString {
                                    if (!variantName.isNullOrBlank()) append("规格 $variantName：")
                                    append("${Money.formatYuan(record.priceCents)} · $time")
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("实际支付与用餐历史", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    val knownPrices = mealHistory.mapNotNull { it.line.paidPriceCents }
                    val lastPriced = mealHistory.firstOrNull { it.line.paidPriceCents != null }
                    Text(
                        text = "共关联 ${mealHistory.size} 条用餐明细（只统计明确关联到当前单品的明细，不靠菜名匹配，也不分摊整餐实付）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (lastPriced != null) {
                            "上次实际支付：${lastPriced.line.paidPriceText}"
                        } else {
                            "上次实际支付：暂无（未填单品实付时保持未知，不用 0 或整餐实付代替）"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = if (knownPrices.isEmpty()) {
                            "历史实际支付：暂无记录"
                        } else {
                            "历史实际支付：${knownPrices.joinToString("、") { Money.formatYuan(it) }}（${knownPrices.size} 次有价记录）"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (mealHistory.isEmpty()) {
                        Text(
                            text = "还没有关联到这道单品的用餐明细。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        mealHistory.forEach { item ->
                            val time = item.eatenAtEpochMillis?.let {
                                Instant.ofEpochMilli(it).atZone(zoneId).format(HISTORY_FORMATTER)
                            } ?: "时间未记"
                            val merchantLabel = item.line.merchantNameSnapshot
                                ?: item.recordMerchantNameSnapshot
                                ?: item.line.stall
                                ?: item.recordStall
                            Text(
                                text = buildString {
                                    append("$time · ${item.line.name}")
                                    if (!item.line.variantName.isNullOrBlank()) append("（${item.line.variantName}）")
                                    if (item.line.quantity > 1) append(" ×${item.line.quantity}")
                                    append(" · ")
                                    append(item.line.paidPriceCents?.let { Money.formatYuan(it) } ?: "实付未知")
                                    if (!merchantLabel.isNullOrBlank()) append(" · $merchantLabel")
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth().testTag("menu_item_review_section"),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("单品短评", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("我的评价", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    val ownReviews = mealHistory.filter {
                        it.line.sentiment != null || !it.line.reviewNote.isNullOrBlank()
                    }
                    if (ownReviews.isEmpty()) {
                        Text(
                            text = "还没有我的单品短评；整餐体感和整餐短评只属于那一餐，不会计入这里。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        ownReviews.forEachIndexed { index, item ->
                            val time = item.eatenAtEpochMillis?.let {
                                Instant.ofEpochMilli(it).atZone(zoneId).format(HISTORY_FORMATTER)
                            } ?: "时间未记"
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = buildString {
                                        append("$time")
                                        item.line.sentiment?.let { append(" · ${it.displayName}") }
                                        item.line.reviewNote?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                val candidate = MealItemReviewCopy.candidates(listOf(item)).firstOrNull()
                                if (candidate != null) {
                                    TextButton(
                                        onClick = { copyingReason = candidate },
                                        modifier = Modifier.testTag("menu_item_review_copy_$index"),
                                    ) { Text(if (canWriteToDraft) "用作推荐理由" else "复制推荐语") }
                                }
                            }
                        }
                    }
                    Text("同学推荐", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    Text(
                        text = "还没有同学推荐。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("menu_item_peer_reviews_empty"),
                    )
                }
            }
        }
    }

    if (copyingReason != null) {
        RecommendReasonCopyDialog(
            external = launcher,
            initialText = MealItemReviewCopy.copyAsReason(copyingReason.orEmpty()),
            availableDrafts = availableDrafts,
            onWriteToDraft = onWriteReasonToDraft?.takeIf { availableDrafts.isNotEmpty() },
            onDismiss = { copyingReason = null },
        )
    }

    if (showEdit) {
        MenuItemEditDialog(
            entry = entry,
            onDismiss = { showEdit = false },
            onSave = { draft ->
                showEdit = false
                onSaveEdit(draft)
            },
        )
    }
}

@Composable
private fun RecommendReasonCopyDialog(
    external: com.campuseats.core.ExternalLaunchPort?,
    initialText: String,
    availableDrafts: List<Pair<String, String>>,
    onWriteToDraft: ((draftId: String, reason: String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val launcher = external ?: remember(context) { com.campuseats.core.AndroidExternalLaunchPort(context) }
    val writeMode = onWriteToDraft != null && availableDrafts.isNotEmpty()
    var selectedDraftId by remember(initialText) { mutableStateOf(availableDrafts.firstOrNull()?.first) }
    var failed by remember { mutableStateOf(false) }
    var text by remember(initialText) { mutableStateOf(initialText) }
    var copied by remember(initialText) { mutableStateOf(false) }
    val effectiveDraftId = selectedDraftId
        ?.takeIf { id -> availableDrafts.any { it.first == id } }
        ?: availableDrafts.firstOrNull()?.first
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (writeMode) "用作推荐理由" else "复制推荐语") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (writeMode) {
                        "选择一份食单草稿，把这段推荐语写进去；之后修改或删除原用餐记录不会影响它。"
                    } else {
                        "复制后可粘贴到任意位置；之后修改或删除原用餐记录不会影响它。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (writeMode) {
                    Text("目标食单草稿", style = MaterialTheme.typography.labelMedium)
                    availableDrafts.forEachIndexed { index, (draftId, title) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedDraftId = draftId }
                                .testTag("menu_item_reason_draft_$index"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = effectiveDraftId == draftId,
                                onClick = { selectedDraftId = draftId },
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(title, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        copied = false
                    },
                    label = { Text("可继续编辑") },
                    modifier = Modifier.fillMaxWidth().testTag("menu_item_reason_edit"),
                )
            }
        },
        confirmButton = {
            if (writeMode) {
                TextButton(
                    onClick = {
                        val draftId = effectiveDraftId ?: return@TextButton
                        onWriteToDraft?.invoke(draftId, text.trim())
                        onDismiss()
                    },
                    modifier = Modifier.testTag(MENU_ITEM_REASON_WRITE_TAG),
                ) { Text("写入食单草稿") }
            } else {
                TextButton(
                    onClick = {
                        val ok = runCatching { launcher.copyToClipboard("推荐理由", text.trim()) }.isSuccess
                        copied = ok
                        failed = !ok
                    },
                    modifier = Modifier.testTag(MENU_ITEM_REASON_COPY_TAG),
                ) { Text(if (copied) "已复制" else if (failed) "复制失败，重试" else "复制") }
            }
        },
        dismissButton = {
            if (writeMode) {
                TextButton(
                    onClick = {
                        val ok = runCatching { launcher.copyToClipboard("推荐理由", text.trim()) }.isSuccess
                        copied = ok
                        failed = !ok
                        if (ok) onDismiss()
                    },
                    modifier = Modifier.testTag(MENU_ITEM_REASON_ONLY_COPY_TAG),
                ) { Text(if (copied) "已复制" else if (failed) "复制失败，重试" else "仅复制文案") }
            } else {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("menu_item_reason_close"),
                ) { Text("关闭") }
            }
        },
    )
}

private data class EditableVariantRow(
    val id: String?,
    val name: String,
    val priceText: String,
)

private fun centsToInput(cents: Long?): String {
    if (cents == null) return ""
    return BigDecimal.valueOf(cents).movePointLeft(2).stripTrailingZeros().toPlainString()
}

private fun parsePriceCents(raw: String): Long? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val value = text.toBigDecimalOrNull() ?: return null
    if (value < BigDecimal.ZERO) return null
    return runCatching {
        value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
    }.getOrNull()
}

@Composable
private fun MenuItemEditDialog(
    entry: MenuItemEntry,
    onDismiss: () -> Unit,
    onSave: (MenuItemDraft) -> Unit,
) {
    var name by remember(entry.item.id) { mutableStateOf(entry.item.name) }
    var aliasInput by remember(entry.item.id) { mutableStateOf(entry.item.aliases.joinToString("、")) }
    var priceText by remember(entry.item.id) { mutableStateOf(centsToInput(entry.item.referencePriceCents)) }
    var variantRows by remember(entry.item.id) {
        mutableStateOf(
            entry.variants.map {
                EditableVariantRow(it.id, it.name, centsToInput(it.referencePriceCents))
            },
        )
    }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑${entry.item.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称 *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("menu_item_edit_name"),
                )
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = { aliasInput = it },
                    label = { Text("别名（顿号分隔，选填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("menu_item_edit_alias"),
                )
                OutlinedTextField(
                    value = priceText,
                    onValueChange = { priceText = it },
                    label = { Text("参考价（元，选填；留空清除）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("menu_item_edit_price"),
                )
                Text("可选规格", style = MaterialTheme.typography.labelMedium)
                variantRows.forEachIndexed { index, row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = row.name,
                            onValueChange = { updated ->
                                variantRows = variantRows.toMutableList().also { it[index] = row.copy(name = updated) }
                            },
                            label = { Text("规格名") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("menu_item_variant_name_$index"),
                        )
                        OutlinedTextField(
                            value = row.priceText,
                            onValueChange = { updated ->
                                variantRows = variantRows.toMutableList().also { it[index] = row.copy(priceText = updated) }
                            },
                            label = { Text("价格") },
                            singleLine = true,
                            modifier = Modifier.weight(0.7f).testTag("menu_item_variant_price_$index"),
                        )
                        IconButton(
                            onClick = { variantRows = variantRows.filterIndexed { i, _ -> i != index } },
                            modifier = Modifier.testTag("menu_item_variant_remove_$index"),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "删除规格")
                        }
                    }
                }
                TextButton(
                    onClick = {
                        variantRows = variantRows + EditableVariantRow(null, "", "")
                    },
                    modifier = Modifier.testTag("menu_item_variant_add"),
                ) {
                    Text("＋ 添加规格")
                }
                if (errorText != null) {
                    Text(errorText.orEmpty(), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmedName = name.trim()
                    val itemPriceInvalid = priceText.isNotBlank() && parsePriceCents(priceText) == null
                    val variantsInvalid = variantRows.any {
                        it.name.isBlank() || (it.priceText.isNotBlank() && parsePriceCents(it.priceText) == null)
                    }
                    errorText = when {
                        trimmedName.isEmpty() -> "请输入名称"
                        itemPriceInvalid -> "参考价格式不正确"
                        variantsInvalid -> "规格名不能为空，规格价格式需正确"
                        else -> null
                    }
                    if (errorText != null) return@TextButton
                    onSave(
                        MenuItemDraft(
                            id = entry.item.id,
                            merchantId = entry.item.merchantId,
                            placeId = entry.item.placeId,
                            name = trimmedName,
                            aliases = aliasInput.split("、", ",", "，")
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .distinct(),
                            referencePriceCents = parsePriceCents(priceText),
                            variants = variantRows.mapIndexed { index, row ->
                                MenuItemVariantDraft(
                                    id = row.id,
                                    name = row.name.trim(),
                                    referencePriceCents = parsePriceCents(row.priceText),
                                    sortOrder = index,
                                )
                            },
                        ),
                    )
                },
                modifier = Modifier.testTag("menu_item_edit_save"),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
internal const val MENU_ITEM_REASON_COPY_TAG = "menu_item_reason_copy"
internal const val MENU_ITEM_REASON_WRITE_TAG = "menu_item_reason_write"
internal const val MENU_ITEM_REASON_ONLY_COPY_TAG = "menu_item_reason_only_copy"
