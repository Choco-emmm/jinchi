package com.campuseats.ui.pantry

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.VisionDecision
import com.campuseats.foodart.FoodArtInput
import com.campuseats.order.OrderRecognitionService
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PRIVATE_SOURCE_FALLBACK
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantrySpaceStatus
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.ReplenishmentEntry
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.expiryRelativeLabel
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.theme.LocalSemanticColors
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 「囤货」页签主体：当前现货 / 已耗尽切换，批次卡片支持 -1 消耗、再次入库，
 * 消耗后底部轻提示提供「撤销」与可选「记一笔」。
 */
@Composable
fun PantryTabContent(
    stock: List<PantryItem>,
    depleted: List<PantryItem>,
    merchants: List<MerchantProfile>,
    replenishment: List<ReplenishmentEntry>,
    todayEpochDay: Int,
    contentPadding: PaddingValues,
    onConsume: suspend (PantryItem) -> Boolean,
    onUndo: suspend (String) -> Boolean,
    onSaveDraft: (PantryItemDraft) -> Unit,
    onEditStock: suspend (PantryItem, PantryItemDraft) -> Unit,
    onDeleteStock: suspend (PantryItem) -> Unit = {},
    onOpenMerchant: (String) -> Unit,
    onOpenActivity: (String) -> Unit = {},
    onLogMeal: (PantryItem) -> Unit,
    onLaunchReplenishment: (ReplenishmentEntry) -> Unit,
    onStapleFromPantry: (PantryItem) -> Unit,
    spaceSnapshot: PantrySpaceSnapshot,
    onSetSpaceStatus: (PantryStorageType, PantrySpaceStatus) -> Unit,
    onSetSpaceCap: (PantryStorageType, Int?) -> Unit,
    onSetSpaceNote: (PantryStorageType, String?) -> Unit,
    modifier: Modifier = Modifier,
    grid: Boolean = false,
    onGridChange: (Boolean) -> Unit = {},
    onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)? = null,
    recognition: OrderRecognitionService? = null,
    photoPort: MealPhotoPort? = null,
    visionDecision: VisionDecision? = null,
    onOpenAiSettings: () -> Unit = {},
    onImportPantryItems: suspend (List<PantryItemDraft>) -> Unit = {},
) {
    var showDepleted by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    var screenshotUri by rememberSaveable { mutableStateOf<String?>(null) }
    val pickScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) screenshotUri = uri.toString()
    }
    var editorItem by remember { mutableStateOf<PantryItem?>(null) }
    var notice by remember { mutableStateOf<PantryItem?>(null) }
    val actionScope = rememberCoroutineScope()

    val merchantNames = remember(merchants) {
        merchants.associate { it.merchant.id to it.merchant.name }
    }
    val merchantSearchInfo = remember(merchants) {
        merchants.associate { profile ->
            profile.merchant.id to PantryMerchantSearchInfo(
                name = profile.merchant.name,
                aliases = profile.merchant.aliases,
            )
        }
    }
    val filteredStock = remember(stock, searchQuery, merchantSearchInfo) {
        filterPantryItems(stock, searchQuery, merchantSearchInfo)
    }
    val filteredDepleted = remember(depleted, searchQuery, merchantSearchInfo) {
        filterPantryItems(depleted, searchQuery, merchantSearchInfo)
    }
    val list = if (showDepleted) filteredDepleted else filteredStock
    val searchActive = searchQuery.isNotBlank()

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding),
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (grid) 2 else 1),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                SpaceInflightOverviewBar(
                    onOpenActivity = onOpenActivity,
                    snapshot = spaceSnapshot,
                    onSetStatus = onSetSpaceStatus,
                    onSetCap = onSetSpaceCap,
                    onSetNote = onSetSpaceNote,
                )
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                ReplenishmentSection(
                    entries = replenishment,
                    onLaunch = onLaunchReplenishment,
                )
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pantry_search_input"),
                        singleLine = true,
                        label = { Text("搜索囤货") },
                        placeholder = { Text("商品名、商家、别名或私人来源") },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.testTag("pantry_search_clear"),
                                ) {
                                    Icon(Icons.Default.Clear, contentDescription = "清除搜索")
                                }
                            }
                        },
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !showDepleted,
                            onClick = { showDepleted = false },
                            label = { Text("当前现货 ${filteredStock.size}") },
                            modifier = Modifier.testTag("pantry_toggle_stock"),
                        )
                        FilterChip(
                            selected = showDepleted,
                            onClick = { showDepleted = true },
                            label = { Text("历史批次 ${filteredDepleted.size}") },
                            modifier = Modifier.testTag("pantry_toggle_depleted"),
                        )
                        TextButton(onClick = { onGridChange(!grid) }) {
                            Text(if (grid) "列表" else "网格")
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { pickScreenshot.launch("image/*") },
                            enabled = recognition != null && photoPort != null && visionDecision !is VisionDecision.EntryDisabled,
                            modifier = Modifier.testTag("pantry_import_button"),
                        ) {
                            Text("截图识别")
                        }
                        TextButton(
                            onClick = { manual = true },
                            modifier = Modifier.testTag("pantry_add_button"),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("入库")
                        }
                    }
                    if (visionDecision is VisionDecision.EntryDisabled) {
                        PantryVisionGuidance(visionDecision, onOpenAiSettings)
                    }
                }
            }

            if (list.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pantry_empty_state"),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = when {
                                    searchActive -> "没有匹配的囤货"
                                    showDepleted -> "还没有已耗尽的批次"
                                    else -> "当前没有现货"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = when {
                                    searchActive -> "可以清除搜索后查看完整列表。"
                                    showDepleted -> "耗尽的批次会收在这里，可一键再次补货入库。"
                                    else -> "把买回来的零售食品 / 团购到货按批次入库，跟踪存放方式、生产日期与到期日。"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (searchActive) {
                                TextButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.testTag("pantry_search_clear_empty"),
                                ) {
                                    Text("清除搜索")
                                }
                            }
                        }
                    }
                }
            }

            items(list, key = { it.id }) { item ->
                PantryItemCard(
                    item = item,
                    merchantName = item.merchantId?.let { merchantNames[it] },
                    todayEpochDay = todayEpochDay,
                    depleted = showDepleted,
                    grid = grid,
                    onConsume = {
                        actionScope.launch {
                            if (onConsume(item)) notice = item
                        }
                    },
                    onOpenEditor = { editorItem = item },
                    onOpenMerchant = { item.merchantId?.let(onOpenMerchant) },
                    onLogMeal = { onLogMeal(item) },
                    onStapleFromPantry = { onStapleFromPantry(item) },
                )
            }
        }
    }

    notice?.let { current ->
        PantryConsumeResultDialog(
            item = current,
            onUndo = {
                actionScope.launch {
                    if (onUndo(current.id)) notice = null
                }
            },
            onLogMeal = {
                onLogMeal(current)
                notice = null
            },
            onDismiss = { notice = null },
        )
    }

    editorItem?.let { item ->
        PantryEditorDialog(
            existing = item.takeUnless { it.isDepleted },
            merchants = merchants,
            todayEpochDay = todayEpochDay,
            restockSource = item.takeIf { it.isDepleted },
            onDismiss = { editorItem = null },
            onSave = { draft ->
                if (item.isDepleted) {
                    onSaveDraft(draft)
                } else {
                    onEditStock(item, draft)
                    if (notice?.id == item.id) notice = null
                }
                editorItem = null
            },
            onQuickCreateMerchant = if (item.isDepleted) onQuickCreateMerchant else null,
            onDelete = if (item.isDepleted) null else {
                {
                    onDeleteStock(item)
                    if (notice?.id == item.id) notice = null
                }
            },
        )
    }

    if (manual || screenshotUri != null) {
        PantryScreenshotImportDialog(
            manual = manual,
            initialImageUri = screenshotUri,
            initialRows = if (manual) listOf(
                com.campuseats.storage.PantryImportRow(name = "", quantityText = "1", unit = "份", priceText = "", storageType = PantryStorageType.FRIDGE),
            ) else emptyList(),
            merchants = merchants,
            todayEpochDay = todayEpochDay,
            recognition = recognition,
            photoPort = photoPort,
            visionDecision = visionDecision,
            onOpenAiSettings = onOpenAiSettings,
            onDismiss = {
                manual = false
                screenshotUri = null
            },
            onConfirm = onImportPantryItems,
            onQuickCreateMerchant = onQuickCreateMerchant,
        )
    }
}

@Composable
private fun PantryItemCard(
    item: PantryItem,
    merchantName: String?,
    todayEpochDay: Int,
    depleted: Boolean,
    grid: Boolean,
    onConsume: () -> Unit,
    onOpenEditor: () -> Unit,
    onOpenMerchant: () -> Unit,
    onLogMeal: () -> Unit,
    onStapleFromPantry: () -> Unit,
) {
    val freshness = item.freshness(todayEpochDay)
    val semantic = LocalSemanticColors.current
    val affiliation = when {
        item.merchantId != null -> merchantName
        else -> item.sourceLabel?.takeIf { it.isNotBlank() } ?: PRIVATE_SOURCE_FALLBACK
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pantry_card_${item.id}")
            .then(if (depleted) Modifier else Modifier.clickable(onClickLabel = "编辑现货", onClick = onOpenEditor)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val art = FoodArtInput(item = item.itemName, merchantId = item.merchantId, pantryId = item.id)
            if (grid) {
                FoodArtImage(
                    input = art,
                    modifier = Modifier.fillMaxWidth().height(104.dp),
                )
                Text(
                    text = item.itemName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${item.quantity} ${item.unit}",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("pantry_quantity_${item.id}"),
                    )
                    Text(item.storageType.displayName, style = MaterialTheme.typography.bodyMedium)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PantryFreshnessPill(freshness = freshness, semantic = semantic)
                    Text(
                        text = expiryRelativeLabel(item.daysUntilExpiry(todayEpochDay)),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FoodArtImage(art, Modifier.padding(end = 8.dp).size(44.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = item.itemName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            PantryFreshnessPill(freshness = freshness, semantic = semantic)
                        }
                        Text(
                            text = buildString {
                                append(item.storageType.displayName)
                                affiliation?.let { append(" · $it") }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .testTag("pantry_merchant_${item.id}")
                                .let {
                                    if (item.merchantId != null && merchantName != null) {
                                        it.clickable(onClick = onOpenMerchant)
                                    } else {
                                        it
                                    }
                                },
                        )
                    }
                    Text(
                        text = "${item.quantity} ${item.unit}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("pantry_quantity_${item.id}"),
                    )
                }

                Text(
                    text = pantryDateLine(item, todayEpochDay),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (item.referencePriceCents != null) {
                    Text(
                        text = "参考价 ${item.referencePriceText}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (depleted) {
                    TextButton(
                        onClick = onOpenEditor,
                        modifier = Modifier.testTag("pantry_restock_${item.id}"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("补货入库")
                    }
                    TextButton(
                        onClick = onStapleFromPantry,
                        modifier = Modifier.testTag("pantry_staple_${item.id}"),
                    ) {
                        Icon(Icons.Default.Favorite, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("加入常回购")
                    }
                } else {
                    IconButton(
                        onClick = onConsume,
                        enabled = item.quantity > 0,
                        modifier = Modifier.testTag("pantry_consume_${item.id}"),
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "消耗一份")
                    }
                    TextButton(
                        onClick = onLogMeal,
                        modifier = Modifier.testTag("pantry_log_${item.id}"),
                    ) {
                        Text("记一笔")
                    }
                }
            }
        }
    }
}

private fun pantryDateLine(item: PantryItem, todayEpochDay: Int): String {
    val parts = mutableListOf<String>()
    item.producedOnEpochDay?.let { produced ->
        val stored = todayEpochDay - produced
        parts += "生产 ${LocalDate.ofEpochDay(produced.toLong()).format(PANTRY_DAY_FORMATTER)}（已存 ${stored} 天）"
    }
    item.expiresOnEpochDay?.let { expiry ->
        val label = expiryRelativeLabel(item.daysUntilExpiry(todayEpochDay))
        parts += "到期 ${LocalDate.ofEpochDay(expiry.toLong()).format(PANTRY_DAY_FORMATTER)} · $label"
    }
    if (parts.isEmpty()) parts += "无到期日"
    return parts.joinToString("，")
}
