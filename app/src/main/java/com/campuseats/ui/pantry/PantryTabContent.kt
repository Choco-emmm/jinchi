package com.campuseats.ui.pantry

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.VisionDecision
import com.campuseats.order.OrderRecognitionService
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PRIVATE_SOURCE_FALLBACK
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantrySpaceStatus
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.ReplenishmentEntry
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.expiryRelativeLabel
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.FoodArtTags
import com.campuseats.ui.components.JinchiCard
import com.campuseats.ui.components.foodArtInput
import com.campuseats.ui.theme.LocalSemanticColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 「囤货」页签主体：现货 / 历史批次双列插画网格与紧凑列表可切换，
 * 批次卡片提供相邻加减数量控件；单次扣减后以非阻断浮条给出撤回与记一笔，
 * 不遮挡连续操作。历史批次保留补货入库与加入常回购。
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
    onDismissVisionEntry: (() -> Unit)? = null,
    onImportPantryItems: suspend (List<PantryItemDraft>) -> Unit = {},
) {
    var showDepleted by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var zoneFilter by rememberSaveable { mutableStateOf<PantryStorageType?>(null) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var screenshotUri by rememberSaveable { mutableStateOf<String?>(null) }
    val screenshotContract = remember { ActivityResultContracts.GetContent() }
    val pickScreenshot = rememberLauncherForActivityResult(screenshotContract) { uri ->
        if (uri != null) screenshotUri = uri.toString()
    }
    var editorItem by remember { mutableStateOf<PantryItem?>(null) }
    var notice by remember { mutableStateOf<PantryItem?>(null) }
    var showVisionGuide by remember { mutableStateOf(false) }
    val actionScope = rememberCoroutineScope()
    if (showVisionGuide) {
        val reason = (visionDecision as? VisionDecision.EntryDisabled)?.reason
            ?: com.campuseats.core.VisionEntryDisabledReason.NOT_CONFIGURED
        com.campuseats.ui.components.VisionEntryGuidanceDialog(
            reason = reason,
            onOpenSettings = onOpenAiSettings,
            onDismiss = { showVisionGuide = false },
            onDontShowAgain = onDismissVisionEntry,
        )
    }

    // 短时反馈自动收起：新的扣减会重置计时，浮条不拦截列表连续操作。
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(3_500)
            notice = null
        }
    }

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
    val filteredStock = remember(stock, searchQuery, merchantSearchInfo, zoneFilter) {
        filterPantryItems(stock, searchQuery, merchantSearchInfo)
            .filter { zoneFilter == null || it.storageType == zoneFilter }
    }
    val filteredDepleted = remember(depleted, searchQuery, merchantSearchInfo, zoneFilter) {
        filterPantryItems(depleted, searchQuery, merchantSearchInfo)
            .filter { zoneFilter == null || it.storageType == zoneFilter }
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
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    }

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
                        ZoneFilterChip(
                            label = "全部温区",
                            selected = zoneFilter == null,
                            tag = "pantry_zone_all",
                            onClick = { zoneFilter = null },
                        )
                        PantryStorageType.entries.forEach { type ->
                            ZoneFilterChip(
                                label = type.displayName,
                                selected = zoneFilter == type,
                                tag = "pantry_zone_${type.name}",
                                onClick = { zoneFilter = type },
                            )
                        }
                        TextButton(onClick = { onGridChange(!grid) }) {
                            Text(if (grid) "列表" else "网格")
                        }
                    }

                    val entryDisabled = visionDecision is VisionDecision.EntryDisabled
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (visionDecision !is VisionDecision.EntryHidden) {
                            OutlinedButton(
                                onClick = {
                                    if (entryDisabled || visionDecision == null) showVisionGuide = true
                                    else pickScreenshot.launch("image/*")
                                },
                                enabled = recognition != null && photoPort != null,
                                modifier = Modifier.testTag("pantry_import_button"),
                            ) {
                                Text(if (entryDisabled) "识图暂不可用" else "截图识别")
                            }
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
                        PantryVisionGuidance(visionDecision, onOpenAiSettings, onDismissVisionEntry)
                    }
                }
            }

            if (list.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    JinchiCard(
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
                                    searchActive -> "清除搜索可查看全部囤货。"
                                    showDepleted -> "耗尽批次会收在这里，可一键补货。"
                                    else -> "记录零售与团购到货，到期前提醒。"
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

        notice?.let { current ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                PantryConsumeResultBar(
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
        }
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
            onDismissVisionEntry = onDismissVisionEntry,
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
private fun ZoneFilterChip(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.testTag(tag),
    )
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
    val sourceLine = buildString {
        append(item.storageType.displayName)
        affiliation?.let { append(" · $it") }
    }

    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pantry_card_${item.id}"),
        onClick = if (depleted) null else onOpenEditor,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (grid) {
                FoodArtImage(
                    input = item.foodArtInput(),
                    modifier = Modifier.fillMaxWidth().height(104.dp),
                )
                Text(
                    text = item.itemName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = item.storageType.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SourceLine(
                    text = sourceLine,
                    bound = item.merchantId != null,
                    onClick = onOpenMerchant,
                    itemId = item.id,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PantryFreshnessPill(freshness = freshness, semantic = semantic)
                    Text(
                        text = expiryRelativeLabel(item.daysUntilExpiry(todayEpochDay)),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                PantryStepper(
                    item = item,
                    onConsume = onConsume,
                    onAdjust = onOpenEditor,
                )
                CardActions(
                    depleted = depleted,
                    item = item,
                    onLogMeal = onLogMeal,
                    onOpenEditor = onOpenEditor,
                    onStapleFromPantry = onStapleFromPantry,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FoodArtImage(
                        input = item.foodArtInput(),
                        modifier = Modifier.padding(end = 8.dp).size(44.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = item.itemName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            PantryFreshnessPill(freshness = freshness, semantic = semantic)
                        }
                        SourceLine(
                            text = sourceLine,
                            bound = item.merchantId != null,
                            onClick = onOpenMerchant,
                            itemId = item.id,
                        )
                    }
                    PantryStepper(
                        item = item,
                        onConsume = onConsume,
                        onAdjust = onOpenEditor,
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

                CardActions(
                    depleted = depleted,
                    item = item,
                    onLogMeal = onLogMeal,
                    onOpenEditor = onOpenEditor,
                    onStapleFromPantry = onStapleFromPantry,
                )
            }
        }
    }
}

@Composable
private fun SourceLine(
    text: String,
    bound: Boolean,
    onClick: () -> Unit,
    itemId: String,
) {
    val modifier = Modifier
        .testTag(FoodArtTags.merchant(itemId))
        .then(if (bound) Modifier.clickable(onClick = onClick) else Modifier)
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
private fun PantryStepper(
    item: PantryItem,
    onConsume: () -> Unit,
    onAdjust: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconButton(
            onClick = onConsume,
            enabled = item.quantity > 0,
            modifier = Modifier.testTag("pantry_consume_${item.id}"),
        ) {
            Icon(Icons.Default.Remove, contentDescription = "消耗一份")
        }
        Text(
            text = "${item.quantity} ${item.unit}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(FoodArtTags.quantity(item.id)),
        )
        IconButton(
            onClick = onAdjust,
            modifier = Modifier.testTag("pantry_add_${item.id}"),
        ) {
            Icon(Icons.Default.Add, contentDescription = "调整剩余数量")
        }
    }
}

@Composable
private fun CardActions(
    depleted: Boolean,
    item: PantryItem,
    onLogMeal: () -> Unit,
    onOpenEditor: () -> Unit,
    onStapleFromPantry: () -> Unit,
) {
    if (depleted) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
        }
    } else {
        TextButton(
            onClick = onLogMeal,
            modifier = Modifier.testTag("pantry_log_${item.id}"),
        ) {
            Text("记一笔")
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
