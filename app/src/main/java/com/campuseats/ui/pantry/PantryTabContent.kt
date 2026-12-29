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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.Role
import com.campuseats.ui.theme.ToastGold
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
        consumedItems = emptyList()
        partitionName = next.name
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
    var frozen by remember { mutableStateOf(emptyList<PantryBatchKey>()) }
    val stockGroups = remember(filteredStock, sortOption, todayEpochDay, notice, frozen) {
        sortPantryGroups(groupPantryBatches(filteredStock), sortOption, todayEpochDay)
            .let { groups ->
                if (notice == null) groups else groups.sortedBy {
                    val idx = frozen.indexOf(it.key)
                    if (idx < 0) Int.MAX_VALUE else idx
                }
            }
    }
    val searchActive = searchQuery.isNotBlank()

    var searching by rememberSaveable { mutableStateOf(false) }
    var spaceOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var addWish by remember { mutableStateOf(false) }
    PantryPaper {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background).padding(contentPadding),
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (grid) 2 else 1),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    PaperHeader({ searching = !searching; if (!searching) searchQuery = "" },
                        { moreOpen = true }, {
                            when (partition) {
                                PantryPartition.WANT -> addWish = true
                                PantryPartition.INFLIGHT -> moreOpen = true
                                else -> manual = true
                            }
                        })
                    if (searching) OutlinedTextField(searchQuery, { searchQuery = it },
                        Modifier.fillMaxWidth().testTag("pantry_search_input"), singleLine = true,
                        label = { Text("搜索囤货") }, trailingIcon = {
                            IconButton({ searchQuery = "" }, Modifier.testTag("pantry_search_clear")) {
                                Icon(Icons.Default.Clear, "清除搜索")
                            }
                        })
                PantryPartitionRow(
                    partition = partition,
                    awaiting = spaceSnapshot.receivedOrders.isNotEmpty(),
                        onSelect = ::choosePartition,
                    )
                }
            }

            when (partition) {
                PantryPartition.PANTRY -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        PantryShelfFilters(sortOption, { sortName = it.name }, zoneFilter, { zoneFilter = it }, grid, onGridChange)
                    }

                    if (filteredStock.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            if (zoneFilter != null) TextButton({ zoneFilter = null }) { Text("重置筛选") }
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
                                    if ((item.expiresOnEpochDay ?: Int.MAX_VALUE) < todayEpochDay) adjustItem = item
                                    else {
                                        if (notice == null) frozen = stockGroups.map { it.key }
                                        actionScope.launch {
                                            if (onConsume(item)) consumedItems = consumedItems + item
                                        }
                                    }
                                },
                                onConsumeGroup = { group ->
                                    if (group.batches.all { (it.expiresOnEpochDay ?: Int.MAX_VALUE) < todayEpochDay }) {
                                        adjustItem = group.batches.first()
                                    } else {
                                        if (notice == null) frozen = stockGroups.map { it.key }
                                        actionScope.launch {
                                            val snapshot = onConsumeGroup(group.batches)
                                            snapshot?.let { snap ->
                                                val touched = stockGroups
                                                    .flatMap { it.batches }
                                                    .firstOrNull { it.id == snap.itemIds.firstOrNull() }
                                                if (touched != null) consumedItems = consumedItems + touched
                                            }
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
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth().clickable { spaceOpen = true }.padding(vertical = 14.dp)) {
                            Text("${stock.sumOf { it.quantity }} 件 · ${stock.size} 批", Modifier.weight(1f))
                            Text("存放空间 ›", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                PantryPartition.INFLIGHT -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        PaperTransit(spaceSnapshot, searchQuery, onOpenActivity)
                        if (!searchActive) purchaseSection(false)
                    }
                }
                PantryPartition.WANT -> item(span = { GridItemSpan(maxLineSpan) }) {
                    PaperWishes(replenishment, priceCheckPlans, spaceSnapshot, searchQuery, onLaunchReplenishment,
                        { manualStockEntry = it }, { noteEntry = it }, onSetAvoid, onToggleLink, onLaunchPlan,
                        onOpenActivity, { addWish = true }, onOpenAiSettings, onOpenMerchant)
                }
                PantryPartition.HISTORY -> item(span = { GridItemSpan(maxLineSpan) }) {
                    PaperHistory(filteredDepleted, stock, merchantNames, spaceSnapshot, replenishment,
                        zoneFilter, { zoneFilter = it }, { editorItem = it }, onSaveTrackedDraft,
                        onStapleFromPantry, { purchaseSection(true) }, { searchQuery = ""; zoneFilter = null })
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
                    onWant = current.merchantId?.takeIf {
                        stock.none { pantryBatchKey(it) == pantryBatchKey(current) && !it.isDepleted }
                    }?.let { merchant ->
                        {
                            onSaveTrackedDraft(TrackedItemDraft(merchantId = merchant, itemName = current.itemName,
                                tag = com.campuseats.storage.TrackedItemTag.WANT_TO_TRY))
                            consumedItems = emptyList()
                        }
                    },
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
    if (spaceOpen) PaperSheet({ spaceOpen = false }) {
        SpaceInflightOverviewBar(spaceSnapshot, onOpenActivity, onSetSpaceStatus, onSetSpaceCap, onSetSpaceNote,
            initiallyExpanded = true)
    }
    if (moreOpen) PaperSheet({ moreOpen = false }) {
        TextButton({ manual = true; moreOpen = false }) { Text("手动入库") }
        if (visionDecision !is VisionDecision.EntryHidden) TextButton({
            moreOpen = false
            if (visionDecision is VisionDecision.EntryDisabled || visionDecision == null) showVisionGuide = true
            else pickScreenshot.launch("image/*")
        }, Modifier.testTag("pantry_import_button"), enabled = recognition != null && photoPort != null) {
            Text("截图识别")
        }
        purchaseSection(false)
    }
    if (addWish) AddWish(merchants, onSaveTrackedDraft) { addWish = false }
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
            batches = stock.filter { pantryBatchKey(it) == pantryBatchKey(item) },
            onSelect = { adjustItem = it },
            expired = (item.expiresOnEpochDay ?: Int.MAX_VALUE) < todayEpochDay,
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
    awaiting: Boolean,
    onSelect: (PantryPartition) -> Unit,
) {
    Row(Modifier.fillMaxWidth()) {
        PantryPartition.entries.forEach { next ->
            val active = partition == next
            Column(Modifier.weight(1f).testTag(next.tag)
                .selectable(selected = active, role = Role.Tab, onClick = { onSelect(next) })
                .padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row {
                    Text(next.label, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (next == PantryPartition.INFLIGHT && awaiting) {
                        Spacer(Modifier.size(6.dp).background(orange, androidx.compose.foundation.shape.CircleShape))
                    }
                }
                Spacer(Modifier.padding(top = 6.dp).width(42.dp).height(3.dp)
                    .then(if (active) Modifier.background(orange) else Modifier))
            }
        }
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
 * 多批合为一件商品，点击在底部面板查看每批数量、日期与价格。
 */
@OptIn(ExperimentalMaterial3Api::class)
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

    var expanded by rememberSaveable(groupTag) { mutableStateOf(false) }
    val multiple = group.batchCount > 1
    val open = { if (multiple) expanded = true else onOpenEditor(firstBatch) }
    val consume = {
        if (group.batches.all { (it.expiresOnEpochDay ?: Int.MAX_VALUE) < todayEpochDay }) onAdjust(firstBatch)
        else if (multiple) onConsumeGroup(group) else onConsume(firstBatch)
    }
    val source = groupSourceLine(group, merchantNames)
    val expiry = groupExpiryLabel(group, todayEpochDay)
    Box(Modifier.fillMaxWidth().testTag(groupTag)) {
        PantryShelfItem(
            group, source, expiry, todayEpochDay, grid,
            onOpen = open,
            onConsume = consume,
            onAdjust = { onAdjust(firstBatch) },
            onOpenMerchant = { firstBatch.merchantId?.let(onOpenMerchant) },
            onLog = { onLogMeal(firstBatch) },
        )
    }
    if (expanded && multiple) {
        ModalBottomSheet(
            onDismissRequest = { expanded = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            LazyColumn(
                Modifier.fillMaxWidth().testTag("pantry_batch_sheet"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(group.itemName, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton({ expanded = false }, Modifier.testTag("pantry_batch_close")) { Text("关闭") }
                    }
                    Text("$source · 共 ${group.totalQuantity} ${firstBatch.unit} · ${group.batchCount} 批")
                }
                items(group.batches, key = { it.id }) { item ->
                    HorizontalDivider()
                    PantryBatchRow(
                        item = item,
                        todayEpochDay = todayEpochDay,
                        depleted = depleted,
                        onConsume = { expanded = false; onConsume(item) },
                        onAdjust = { expanded = false; onAdjust(item) },
                        onOpenEditor = { expanded = false; onOpenEditor(item) },
                        onLogMeal = { expanded = false; onLogMeal(item) },
                        onStapleFromPantry = { expanded = false; onStapleFromPantry(item) },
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
        val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = if (largeText) Modifier.fillMaxWidth() else Modifier.weight(1f),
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
