package com.campuseats.ui.pantry

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import com.campuseats.storage.InflightOrderEntry
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PRIVATE_SOURCE_FALLBACK
import com.campuseats.storage.PantryConsumeGroupSnapshot
import com.campuseats.storage.PantryConsumeReason
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantrySpaceStatus
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PriceCheckPlan
import com.campuseats.storage.ReplenishmentEntry
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TrackedItemDraft
import com.campuseats.storage.expiryRelativeLabel
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.FoodArtTags
import com.campuseats.ui.components.JinchiCard
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.components.foodArtInput
import com.campuseats.ui.theme.LocalSemanticColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 囤货页一级分区：食品柜 / 在途 / 想买 / 历史。 */
private enum class PantryPartition(val label: String, val tag: String) {
    PANTRY("食品柜", "pantry_partition_pantry"),
    INFLIGHT("在途", "pantry_partition_inflight"),
    WANT("想买", "pantry_partition_want"),
    HISTORY("历史", "pantry_partition_history"),
    ;

    companion object {
        fun fromName(name: String): PantryPartition = entries.firstOrNull { it.name == name } ?: PANTRY
    }
}

/**
 * 「囤货」页签主体：食品柜 / 在途 / 想买 / 历史四个一级分区可切换；食品柜内双列插画网格
 * 与紧凑列表可切换并记住选择，同来源 / 温区 / 单位的批次聚合展示总量、批次数与最近到期日，
 * 每批数量、日期与价格可下钻查看。批次卡片保留相邻加减数量控件；单次扣减后以非阻断浮条
 * 给出撤回与记一笔，不遮挡连续操作。历史批次保留补货入库与加入常回购。
 */
@Composable
fun PantryTabContent(
    purchaseSection: @Composable (Boolean) -> Unit = {},
    stock: List<PantryItem>,
    depleted: List<PantryItem>,
    merchants: List<MerchantProfile>,
    replenishment: List<ReplenishmentEntry>,
    todayEpochDay: Int,
    contentPadding: PaddingValues,
    onConsume: suspend (PantryItem) -> Boolean,
    /** 组内默认扣减：按最早到期且未过期批次落库，返回被扣减批次所在整组快照。 */
    onConsumeGroup: suspend (List<PantryItem>) -> PantryConsumeGroupSnapshot?,
    onUndo: suspend (String) -> Boolean,
    onUndoConsumed: suspend (List<PantryItem>) -> Boolean = { onUndo(it.last().id) },
    onSaveDraft: (PantryItemDraft) -> Unit,
    onEditStock: suspend (PantryItem, PantryItemDraft) -> Unit,
    /** 批次余量校正并记录原因；送人 / 丢弃不写用餐记录与偏好。 */
    onAdjustStock: suspend (PantryItem, Int, PantryConsumeReason) -> Unit,
    onDeleteStock: suspend (PantryItem) -> Unit = {},
    onOpenMerchant: (String) -> Unit,
    onOpenActivity: (String) -> Unit = {},
    onLogMeal: (PantryItem) -> Unit,
    onLogConsumed: (List<PantryItem>) -> Unit = { onLogMeal(it.last()) },
    onLaunchReplenishment: (ReplenishmentEntry) -> Unit,
    onStapleFromPantry: (PantryItem) -> Unit,
    priceCheckPlans: List<PriceCheckPlan> = emptyList(),
    onSetAvoid: (ReplenishmentEntry) -> Unit = {},
    onToggleLink: (ReplenishmentEntry) -> Unit = {},
    onLaunchPlan: (PriceCheckPlan) -> Unit = {},
    onSaveTrackedDraft: (TrackedItemDraft) -> Unit = {},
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
    var adjustItem by remember { mutableStateOf<PantryItem?>(null) }
    var consumedItems by remember { mutableStateOf(emptyList<PantryItem>()) }
    val notice = consumedItems.lastOrNull()
    var manualStockEntry by remember { mutableStateOf<ReplenishmentEntry?>(null) }
    var noteEntry by remember { mutableStateOf<ReplenishmentEntry?>(null) }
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

    var partitionName by rememberSaveable { mutableStateOf(PantryPartition.PANTRY.name) }
    val partition = PantryPartition.fromName(partitionName)
    var sortName by rememberSaveable { mutableStateOf(PantrySortOption.DEFAULT.name) }
    val sortOption = PantrySortOption.entries.firstOrNull { it.name == sortName } ?: PantrySortOption.DEFAULT

    fun choosePartition(next: PantryPartition) {
        partitionName = next.name
        showDepleted = next == PantryPartition.HISTORY
    }

    // 短时反馈自动收起：新的扣减会重置计时，浮条不拦截列表连续操作。
    LaunchedEffect(consumedItems) {
        if (notice != null) {
            delay(3_500)
            consumedItems = emptyList()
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
    val stockGroups = remember(filteredStock, sortOption, todayEpochDay) {
        sortPantryGroups(groupPantryBatches(filteredStock), sortOption, todayEpochDay)
    }
    val searchActive = searchQuery.isNotBlank()

    val inflightCount = spaceSnapshot.pendingShipmentOrders.size +
        spaceSnapshot.inflightOrders.size +
        spaceSnapshot.receivedOrders.size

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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                PantryPartitionRow(
                    partition = partition,
                    stockCount = filteredStock.size,
                    inflightCount = inflightCount,
                    wantCount = replenishment.size,
                    depletedCount = filteredDepleted.size,
                    onSelect = ::choosePartition,
                )
            }

            when (partition) {
                PantryPartition.PANTRY -> {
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
                        PantryControls(
                            searchQuery = searchQuery,
                            onSearchChange = { searchQuery = it },
                            zoneFilter = zoneFilter,
                            onZoneChange = { zoneFilter = it },
                            grid = grid,
                            onGridChange = onGridChange,
                            sortOption = sortOption,
                            onSortChange = { sortName = it.name },
                            recognition = recognition,
                            photoPort = photoPort,
                            visionDecision = visionDecision,
                            onImportClick = {
                                if (visionDecision is VisionDecision.EntryDisabled || visionDecision == null) {
                                    showVisionGuide = true
                                } else {
                                    pickScreenshot.launch("image/*")
                                }
                            },
                            onManualClick = { manual = true },
                            visionGuidance = {
                                if (visionDecision is VisionDecision.EntryDisabled) {
                                    PantryVisionGuidance(visionDecision, onOpenAiSettings, onDismissVisionEntry)
                                }
                            },
                        )
                    }

                    if (filteredStock.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            PantryEmptyState(
                                searchActive = searchActive,
                                depleted = false,
                                onClearSearch = { searchQuery = "" },
                            )
                        }
                    } else {
                        items(stockGroups, key = { group -> group.batches.first().id }) { group ->
                            PantryGroupCard(
                                group = group,
                                merchantNames = merchantNames,
                                todayEpochDay = todayEpochDay,
                                depleted = false,
                                grid = grid,
                                onConsume = { item ->
                                    actionScope.launch {
                                        if (onConsume(item)) consumedItems = consumedItems + item
                                    }
                                },
                                onConsumeGroup = { group ->
                                    actionScope.launch {
                                        val snapshot = onConsumeGroup(group.batches)
                                        snapshot?.let { snap ->
                                            val touched = stockGroups
                                                .flatMap { it.batches }
                                                .firstOrNull { it.id == snap.itemIds.firstOrNull() }
                                            if (touched != null) consumedItems = consumedItems + touched
                                        }
                                    }
                                },
                                onAdjust = { adjustItem = it },
                                onOpenEditor = { editorItem = it },
                                onOpenMerchant = onOpenMerchant,
                                onLogMeal = onLogMeal,
                                onStapleFromPantry = onStapleFromPantry,
                            )
                        }
                    }
                }

                PantryPartition.INFLIGHT -> {
                    item(span = { GridItemSpan(maxLineSpan) }) { purchaseSection(false) }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        PantryInflightList(
                            snapshot = spaceSnapshot,
                            onOpenActivity = onOpenActivity,
                        )
                    }
                }

                PantryPartition.WANT -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        ReplenishmentSection(
                            entries = replenishment,
                            plans = priceCheckPlans,
                            onLaunch = onLaunchReplenishment,
                            onManualStock = { manualStockEntry = it },
                            onEditNote = { noteEntry = it },
                            onSetAvoid = onSetAvoid,
                            onToggleLink = onToggleLink,
                            onLaunchPlan = onLaunchPlan,
                        )
                    }
                }

                PantryPartition.HISTORY -> {
                    item(span = { GridItemSpan(maxLineSpan) }) { purchaseSection(true) }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        PantryControls(
                            searchQuery = searchQuery,
                            onSearchChange = { searchQuery = it },
                            zoneFilter = zoneFilter,
                            onZoneChange = { zoneFilter = it },
                            grid = grid,
                            onGridChange = onGridChange,
                            sortOption = sortOption,
                            onSortChange = { sortName = it.name },
                            recognition = recognition,
                            photoPort = photoPort,
                            visionDecision = visionDecision,
                            onImportClick = {
                                if (visionDecision is VisionDecision.EntryDisabled || visionDecision == null) {
                                    showVisionGuide = true
                                } else {
                                    pickScreenshot.launch("image/*")
                                }
                            },
                            onManualClick = { manual = true },
                            visionGuidance = null,
                        )
                    }
                    if (filteredDepleted.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            PantryEmptyState(
                                searchActive = searchActive,
                                depleted = true,
                                onClearSearch = { searchQuery = "" },
                            )
                        }
                    } else {
                        items(filteredDepleted, key = { it.id }) { item ->
                            PantryItemCard(
                                item = item,
                                merchantName = item.merchantId?.let { merchantNames[it] },
                                todayEpochDay = todayEpochDay,
                                depleted = true,
                                grid = grid,
                                onConsume = {
                                    actionScope.launch {
                                        if (onConsume(item)) consumedItems = consumedItems + item
                                    }
                                },
                                onAdjust = {},
                                onOpenEditor = { editorItem = item },
                                onOpenMerchant = { item.merchantId?.let(onOpenMerchant) },
                                onLogMeal = { onLogMeal(item) },
                                onStapleFromPantry = { onStapleFromPantry(item) },
                            )
                        }
                    }
                }
            }
        }

        notice?.let { current ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                PantryConsumeResultBar(
                    count = consumedItems.size,
                    item = current,
                    onUndo = {
                        actionScope.launch {
                            if (onUndoConsumed(consumedItems)) consumedItems = emptyList()
                        }
                    },
                    onLogMeal = {
                        onLogConsumed(consumedItems)
                        consumedItems = emptyList()
                    },
                    onDismiss = { consumedItems = emptyList() },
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
                    if (notice?.id == item.id) consumedItems = emptyList()
                }
                editorItem = null
            },
            onQuickCreateMerchant = if (item.isDepleted) onQuickCreateMerchant else null,
            onDelete = if (item.isDepleted) null else {
                {
                    onDeleteStock(item)
                    if (notice?.id == item.id) consumedItems = emptyList()
                }
            },
        )
    }

    adjustItem?.let { item ->
        PantryAdjustDialog(
            item = item,
            onDismiss = { adjustItem = null },
            onSave = { newQuantity, reason ->
                onAdjustStock(item, newQuantity, reason)
                if (notice?.id == item.id) consumedItems = emptyList()
                adjustItem = null
            },
        )
    }

    manualStockEntry?.let { entry ->
        PantryEditorDialog(
            existing = null,
            merchants = merchants,
            todayEpochDay = todayEpochDay,
            initialMerchantId = entry.tracked.merchantId,
            initialItemName = entry.tracked.itemName,
            onDismiss = { manualStockEntry = null },
            onSave = { draft ->
                onSaveDraft(draft)
                manualStockEntry = null
            },
        )
    }

    noteEntry?.let { entry ->
        TrackedItemEditorDialog(
            existing = entry.tracked,
            onDismiss = { noteEntry = null },
            onSave = { draft ->
                onSaveTrackedDraft(draft)
                noteEntry = null
            },
        )
    }

    if (manual || screenshotUri != null) {
        PantryScreenshotImportDialog(
            manual = manual,
            initialImageUri = screenshotUri,
            initialRows = if (manual) listOf(
                com.campuseats.storage.PantryImportRow(
                    name = "",
                    quantityText = "1",
                    unit = "份",
                    priceText = "",
                    storageType = PantryStorageType.FRIDGE,
                ),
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
private fun PantryPartitionRow(
    partition: PantryPartition,
    stockCount: Int,
    inflightCount: Int,
    wantCount: Int,
    depletedCount: Int,
    onSelect: (PantryPartition) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PantryPartition.entries.forEach { next ->
            val label = when (next) {
                PantryPartition.PANTRY -> "${next.label} $stockCount"
                PantryPartition.INFLIGHT -> if (inflightCount > 0) "${next.label} $inflightCount" else next.label
                PantryPartition.WANT -> if (wantCount > 0) "${next.label} $wantCount" else next.label
                PantryPartition.HISTORY -> "${next.label} $depletedCount"
            }
            FilterChip(
                selected = partition == next,
                onClick = { onSelect(next) },
                label = { Text(label) },
                modifier = Modifier.testTag(next.tag),
            )
        }
    }
}

@Composable
private fun PantryControls(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    zoneFilter: PantryStorageType?,
    onZoneChange: (PantryStorageType?) -> Unit,
    grid: Boolean,
    onGridChange: (Boolean) -> Unit,
    sortOption: PantrySortOption,
    onSortChange: (PantrySortOption) -> Unit,
    recognition: OrderRecognitionService?,
    photoPort: MealPhotoPort?,
    visionDecision: VisionDecision?,
    onImportClick: () -> Unit,
    onManualClick: () -> Unit,
    visionGuidance: (@Composable () -> Unit)?,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("pantry_search_input"),
            singleLine = true,
            label = { Text("搜索囤货") },
            placeholder = { Text("商品名、商家、别名或私人来源") },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { onSearchChange("") },
                        modifier = Modifier.testTag("pantry_search_clear"),
                    ) {
                        Icon(Icons.Default.Clear, contentDescription = "清除搜索")
                    }
                }
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ZoneFilterChip(
                label = "全部温区",
                selected = zoneFilter == null,
                tag = "pantry_zone_all",
                onClick = { onZoneChange(null) },
            )
            PantryStorageType.physicalZones.forEach { type ->
                ZoneFilterChip(
                    label = type.displayName,
                    selected = zoneFilter == type,
                    tag = "pantry_zone_${type.name}",
                    onClick = { onZoneChange(type) },
                )
            }
            ZoneFilterChip(
                label = PantryStorageType.UNSET.displayName,
                selected = zoneFilter == PantryStorageType.UNSET,
                tag = "pantry_zone_UNSET",
                onClick = { onZoneChange(PantryStorageType.UNSET) },
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PantrySortOption.entries.forEach { option ->
                FilterChip(
                    selected = sortOption == option,
                    onClick = { onSortChange(option) },
                    label = { Text(option.displayName) },
                    modifier = Modifier.testTag("pantry_sort_${option.name}"),
                )
            }
        }

        val entryDisabled = visionDecision is VisionDecision.EntryDisabled
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onManualClick,
                    modifier = Modifier.testTag("pantry_add_button"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("入库")
                }
                if (visionDecision !is VisionDecision.EntryHidden) {
                    OutlinedButton(
                        onClick = onImportClick,
                        enabled = recognition != null && photoPort != null,
                        modifier = Modifier.testTag("pantry_import_button"),
                    ) {
                        Text(if (entryDisabled) "识图暂不可用" else "截图识别")
                    }
                }
            }
            TextButton(onClick = { onGridChange(!grid) }) {
                Text(if (grid) "列表" else "网格")
            }
        }

        visionGuidance?.invoke()
    }
}

@Composable
private fun PantryEmptyState(
    searchActive: Boolean,
    depleted: Boolean,
    onClearSearch: () -> Unit,
) {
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
                    depleted -> "还没有已耗尽的批次"
                    else -> "当前没有现货"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = when {
                    searchActive -> "清除搜索可查看全部囤货。"
                    depleted -> "耗尽批次会收在这里，可一键补货。"
                    else -> "记录零售与团购到货，到期前提醒。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (searchActive) {
                TextButton(
                    onClick = onClearSearch,
                    modifier = Modifier.testTag("pantry_search_clear_empty"),
                ) {
                    Text("清除搜索")
                }
            }
        }
    }
}

/**
 * 现货条目呈现：单批直接渲染单层扁平卡片（不套组壳、不重复品名与按钮）；
 * 多批合为单张分组卡片，展开后以分割线与紧凑批次行展示每批数量、日期与价格，避免卡片套卡片。
 */
@Composable
private fun PantryGroupCard(
    group: PantryBatchGroup,
    merchantNames: Map<String, String>,
    todayEpochDay: Int,
    depleted: Boolean,
    grid: Boolean,
    onConsume: (PantryItem) -> Unit,
    onConsumeGroup: (PantryBatchGroup) -> Unit,
    onAdjust: (PantryItem) -> Unit,
    onOpenEditor: (PantryItem) -> Unit,
    onOpenMerchant: (String) -> Unit,
    onLogMeal: (PantryItem) -> Unit,
    onLogConsumed: (List<PantryItem>) -> Unit = { onLogMeal(it.last()) },
    onStapleFromPantry: (PantryItem) -> Unit,
) {
    val firstBatch = group.batches.first()
    val groupTag = "pantry_group_${firstBatch.id}"

    if (group.batches.size == 1) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(groupTag),
        ) {
            PantryItemCard(
                item = firstBatch,
                merchantName = firstBatch.merchantId?.let { merchantNames[it] },
                todayEpochDay = todayEpochDay,
                depleted = depleted,
                grid = grid,
                onConsume = { onConsume(firstBatch) },
                onAdjust = { onAdjust(firstBatch) },
                onOpenEditor = { onOpenEditor(firstBatch) },
                onOpenMerchant = { firstBatch.merchantId?.let(onOpenMerchant) },
                onLogMeal = { onLogMeal(firstBatch) },
                onStapleFromPantry = { onStapleFromPantry(firstBatch) },
            )
        }
        return
    }

    var expanded by rememberSaveable(groupTag) { mutableStateOf(true) }
    val freshness = group.freshness(todayEpochDay)
    val semantic = LocalSemanticColors.current

    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(groupTag),
    ) {
        Column(
            modifier = Modifier.padding(if (grid) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val groupSummary = buildString {
                append("共 ${group.totalQuantity} ${firstBatch.unit}")
                append(" · ${group.batchCount} 批")
                append(" · ${groupExpiryLabel(group, todayEpochDay)}")
            }
            val titleColumn: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = group.itemName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!grid) {
                            PantryFreshnessPill(freshness = freshness, semantic = semantic)
                        }
                    }
                    SourceLine(
                        text = groupSourceLine(group, merchantNames),
                        bound = firstBatch.merchantId != null,
                        onClick = { firstBatch.merchantId?.let(onOpenMerchant) },
                        itemId = firstBatch.id,
                    )
                    Text(
                        text = groupSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val consumeGroup = { onConsumeGroup(group) }
            val toggleExpanded = { expanded = !expanded }

            if (grid) {
                FoodArtImage(
                    input = firstBatch.foodArtInput(),
                    modifier = Modifier.fillMaxWidth().height(84.dp),
                )
                titleColumn(Modifier.fillMaxWidth())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PantryFreshnessPill(freshness = freshness, semantic = semantic)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PantryCompactIconButton(
                            enabled = group.totalQuantity > 0,
                            tag = "pantry_group_consume_${firstBatch.id}",
                            description = "扣减一份",
                            icon = Icons.Default.Remove,
                            onClick = consumeGroup,
                        )
                        PantryCompactIconButton(
                            enabled = true,
                            tag = "pantry_group_expand_${firstBatch.id}",
                            description = if (expanded) "收起批次" else "展开批次",
                            icon = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            onClick = toggleExpanded,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FoodArtImage(
                        input = firstBatch.foodArtInput(),
                        modifier = Modifier.padding(end = 10.dp).size(44.dp),
                    )
                    titleColumn(Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = consumeGroup,
                            enabled = group.totalQuantity > 0,
                            modifier = Modifier.testTag("pantry_group_consume_${firstBatch.id}"),
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "扣减一份")
                        }
                        IconButton(
                            onClick = toggleExpanded,
                            modifier = Modifier.testTag("pantry_group_expand_${firstBatch.id}"),
                        ) {
                            Icon(
                                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (expanded) "收起批次" else "展开批次",
                            )
                        }
                    }
                }
            }

            if (expanded) {
                group.batches.forEach { item ->
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    PantryBatchRow(
                        item = item,
                        todayEpochDay = todayEpochDay,
                        depleted = depleted,
                        grid = grid,
                        onConsume = { onConsume(item) },
                        onAdjust = { onAdjust(item) },
                        onOpenEditor = { onOpenEditor(item) },
                        onLogMeal = { onLogMeal(item) },
                        onStapleFromPantry = { onStapleFromPantry(item) },
                    )
                }
            }
        }
    }
}

/** 多批分组卡片内部的轻量批次行：不套外框、不重复商品名和来源，只展示本批日期、余量与操作。 */
@Composable
private fun PantryBatchRow(
    item: PantryItem,
    todayEpochDay: Int,
    depleted: Boolean,
    grid: Boolean,
    onConsume: () -> Unit,
    onAdjust: () -> Unit,
    onOpenEditor: () -> Unit,
    onLogMeal: () -> Unit,
    onStapleFromPantry: () -> Unit,
) {
    val freshness = item.freshness(todayEpochDay)
    val semantic = LocalSemanticColors.current
    val dateLine = pantryDateLine(item, todayEpochDay)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (depleted) Modifier else Modifier.clickable(onClick = onOpenEditor))
            .padding(vertical = 4.dp)
            .testTag("pantry_card_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (grid) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                PantryFreshnessPill(freshness = freshness, semantic = semantic)
                Text(
                    text = expiryRelativeLabel(item.daysUntilExpiry(todayEpochDay)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PantryStepper(
                item = item,
                onConsume = onConsume,
                onAdjust = onAdjust,
                onOpenEditor = onOpenEditor,
                compact = true,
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
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        PantryFreshnessPill(freshness = freshness, semantic = semantic)
                        Text(
                            text = dateLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (item.referencePriceCents != null) {
                        Text(
                            text = "参考价 ${item.referencePriceText}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                PantryStepper(
                    item = item,
                    onConsume = onConsume,
                    onAdjust = onAdjust,
                    onOpenEditor = onOpenEditor,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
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

private fun groupSourceLine(group: PantryBatchGroup, merchantNames: Map<String, String>): String {
    val first = group.batches.first()
    val affiliation = when {
        first.merchantId != null -> merchantNames[first.merchantId]
        else -> first.sourceLabel?.takeIf { it.isNotBlank() } ?: PRIVATE_SOURCE_FALLBACK
    }
    return buildString {
        append(first.storageType.displayName)
        affiliation?.let { append(" · $it") }
    }
}

private fun groupExpiryLabel(group: PantryBatchGroup, todayEpochDay: Int): String {
    val nearest = group.nearestExpiryEpochDay ?: return "无到期日"
    return expiryRelativeLabel(nearest - todayEpochDay)
}

@Composable
private fun PantryInflightList(
    snapshot: PantrySpaceSnapshot,
    onOpenActivity: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!snapshot.hasPendingOrders) {
            JinchiCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "暂无在途订单",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "跟团下单后的排单会在这里跟踪，到货后可一键入库。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (snapshot.pendingShipmentOrders.isNotEmpty()) {
            Text(
                "待发货（${snapshot.pendingShipmentOrders.size}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            snapshot.pendingShipmentOrders.forEach { entry ->
                InflightEntryRow(entry, onClick = { onOpenActivity(entry.activityId) })
            }
        }
        if (snapshot.inflightOrders.isNotEmpty()) {
            Text(
                "运输中（${snapshot.inflightOrders.size}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            snapshot.inflightOrders.forEach { entry ->
                InflightEntryRow(entry, onClick = { onOpenActivity(entry.activityId) })
            }
        }
        if (snapshot.receivedOrders.isNotEmpty()) {
            Text(
                "待入库（${snapshot.receivedOrders.size}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            snapshot.receivedOrders.forEach { entry ->
                InflightEntryRow(entry, onClick = { onOpenActivity(entry.activityId) })
            }
        }
    }
}

@Composable
private fun InflightEntryRow(entry: InflightOrderEntry, onClick: () -> Unit) {
    Card(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("pantry_inflight_card_${entry.orderId}"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    entry.merchantName ?: "未知商家",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(
                        text = entry.state.shortLabel,
                        containerColor = if (entry.awaitingImport) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        contentColor = if (entry.awaitingImport) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Text(
                        "${entry.totalItemCount} 件",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(
                entry.itemNames.joinToString("、"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            entry.shipLabel?.let { label ->
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!entry.notes.isNullOrBlank()) {
                Text(
                    "备注：${entry.notes}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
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
    onAdjust: () -> Unit,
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
            modifier = Modifier.padding(if (grid) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (grid) 6.dp else 8.dp),
        ) {
            if (grid) {
                FoodArtImage(
                    input = item.foodArtInput(),
                    modifier = Modifier.fillMaxWidth().height(88.dp),
                )
                Text(
                    text = item.itemName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.storageType.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (affiliation != null) {
                        val affiliationModifier = Modifier
                            .testTag(FoodArtTags.merchant(item.id))
                            .then(if (item.merchantId != null) Modifier.clickable(onClick = onOpenMerchant) else Modifier)
                        Text(
                            text = "· $affiliation",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = affiliationModifier,
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    PantryFreshnessPill(freshness = freshness, semantic = semantic)
                    Text(
                        text = expiryRelativeLabel(item.daysUntilExpiry(todayEpochDay)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PantryStepper(
                    item = item,
                    onConsume = onConsume,
                    onAdjust = onAdjust,
                    onOpenEditor = onOpenEditor,
                    compact = true,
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
                        modifier = Modifier.padding(end = 10.dp).size(44.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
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
                        onAdjust = onAdjust,
                        onOpenEditor = onOpenEditor,
                    )
                }

                Text(
                    text = pantryDateLine(item, todayEpochDay),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.referencePriceCents != null) {
                        Text(
                            text = "参考价 ${item.referencePriceText}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Spacer(Modifier.width(1.dp))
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
    onOpenEditor: () -> Unit,
    compact: Boolean = false,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 2.dp),
    ) {
        if (compact) {
            PantryCompactIconButton(
                enabled = item.quantity > 0,
                tag = "pantry_consume_${item.id}",
                description = "消耗一份",
                icon = Icons.Default.Remove,
                onClick = onConsume,
            )
        } else {
            IconButton(
                onClick = onConsume,
                enabled = item.quantity > 0,
                modifier = Modifier.testTag("pantry_consume_${item.id}"),
            ) {
                Icon(Icons.Default.Remove, contentDescription = "消耗一份")
            }
        }
        Box(
            modifier = Modifier
                .clickable(onClick = onAdjust)
                .testTag("pantry_adjust_${item.id}"),
        ) {
            Text(
                text = "${item.quantity} ${item.unit}",
                style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag(FoodArtTags.quantity(item.id)),
            )
        }
        if (compact) {
            PantryCompactIconButton(
                enabled = true,
                tag = "pantry_add_${item.id}",
                description = "编辑批次",
                icon = Icons.Default.Add,
                onClick = onOpenEditor,
            )
        } else {
            IconButton(
                onClick = onOpenEditor,
                modifier = Modifier.testTag("pantry_add_${item.id}"),
            ) {
                Icon(Icons.Default.Add, contentDescription = "编辑批次")
            }
        }
    }
}

@Composable
private fun PantryCompactIconButton(
    enabled: Boolean,
    tag: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            modifier = Modifier.size(20.dp),
        )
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
        parts += "生产 ${LocalDate.ofEpochDay(produced.toLong()).format(PANTRY_DAY_FORMATTER)}"
    }
    item.expiresOnEpochDay?.let { expiry ->
        val label = expiryRelativeLabel(item.daysUntilExpiry(todayEpochDay))
        parts += "到期 ${LocalDate.ofEpochDay(expiry.toLong()).format(PANTRY_DAY_FORMATTER)} · $label"
    }
    if (parts.isEmpty()) parts += "无到期日"
    return parts.joinToString(" · ")
}
