package com.campuseats.ui.merchant

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.R
import com.campuseats.core.AppContainer
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.GroupAssignMode
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantMatchReason
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantSearchContext
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.MerchantUsageStats
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.components.StancePill
import com.campuseats.ui.place.DirectoryHeader
import com.campuseats.ui.place.DirectorySearch
import com.campuseats.ui.place.DirectoryTab
import java.util.Locale
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 「商家」一级 Tab：商家库搜索、筛选、分组、收藏截图批量导入与新建商家。
 * 筛选状态留在商家 feature 包内，不回流到根部壳层。
 */
@Composable
fun MerchantManagementTab(
    container: AppContainer,
    groups: List<CustomGroup>,
    onOpenDetail: (String) -> Unit,
    onLaunchPreferred: (MerchantProfile) -> Unit,
    onEditMerchant: (String) -> Unit,
    onCreateMerchant: () -> Unit,
    onOpenPlaces: () -> Unit = {},
    onCreateGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onRestoreMerchant: (String) -> Unit = {},
    onBatchDeleteMerchants: ((List<String>) -> Unit)? = null,
    onImportFavorites: () -> Unit,
    onImportGroupList: () -> Unit = {},
    onOpenCampusLists: () -> Unit = {},
    onBringToListEditor: (List<String>) -> Unit = {},
    onImportRulePack: () -> Unit = {},
    visionDecision: com.campuseats.core.VisionDecision? = null,
    onBack: (() -> Unit)? = null,
    onOpenSmart: (String) -> Unit = onOpenDetail,
    onMessage: (String) -> Unit = {},
    placesContent: (@Composable (onMerchants: () -> Unit, onLists: () -> Unit) -> Unit)? = null,
    squareContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    onWriteList: (() -> Unit)? = null,
) {
    // 筛选控件与列表内容都从同一份 filter 派生。
    // 列表不再靠「换 Flow 实例」驱动，而是在同一帧内由 allMerchants + filter 同步推导，
    // 避免控件 已变、列表仍停在上一次筛选结果的时序差（#165 / #178）。
    var query by rememberSaveable { mutableStateOf("") }
    var supplyModeName by rememberSaveable { mutableStateOf<String?>(null) }
    var venueCode by rememberSaveable { mutableStateOf<String?>(null) }
    var stanceName by rememberSaveable { mutableStateOf<String?>(null) }
    var groupId by rememberSaveable { mutableStateOf<String?>(null) }
    var includeArchived by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(MerchantSort.FAVORITE_FIRST) }
    val persistedSortName by remember(container) {
        container.preferencesRepository.observeMerchantSortName()
    }.collectAsState(initial = "")
    LaunchedEffect(persistedSortName) {
        MerchantSort.entries.firstOrNull { it.name == persistedSortName }?.let { sort = it }
    }
    val filter = MerchantFilter(
        query = query,
        supplyMode = supplyModeName?.let { name -> com.campuseats.storage.SupplyMode.all.firstOrNull { it.code == name } },
        venueKind = OnSiteKind.entries.firstOrNull { it.code == venueCode },
        stance = stanceName?.let { name -> com.campuseats.storage.MerchantStance.entries.firstOrNull { it.name == name } },
        groupId = groupId,
        includeArchived = includeArchived,
    )
    val allMerchants by remember {
        container.merchantRepository.observeAllMerchants()
    }.collectAsState(initial = null)
    val loaded = allMerchants ?: return
    val scope = rememberCoroutineScope()
    val prefs by remember(container) { container.preferencesRepository.observePreferences() }.collectAsState(initial = null)
    val configured = remember(prefs) { prefs?.let { it.l2BaseUrl.isNotBlank() && it.l2ModelName.isNotBlank() &&
        !container.l2SecretStore.read().isNullOrBlank() } == true }
    val sources by remember(container) { container.watchSourceRepository.observeAll() }.collectAsState(initial = emptyList())
    val readyTargets by remember(loaded, sources, configured) {
        val bound = sources.groupBy { it.merchantId }
        val flows = loaded.mapNotNull { profile ->
            val shop = profile.merchant
            if (!configured || shop.isArchived || shop.bookingWindowRules.isNotEmpty()) return@mapNotNull null
            val groupsForShop = bound[shop.id] ?: return@mapNotNull null
            combine(container.preferencesRepository.observeSmartConfigDismissed(shop.id),
                container.sourceSmartConfigService.sampleCounts(shop.id, groupsForShop)) { dismissed, counts ->
                val total = counts.values.sum()
                if (!guideEligible(shop, dismissed, total)) return@combine null
                val bestSource = groupsForShop.maxByOrNull { src ->
                    counts[com.campuseats.storage.BoundSourceMatcher.normalizeName(src.sourceName)] ?: 0
                } ?: return@combine null
                val bestCount = counts[com.campuseats.storage.BoundSourceMatcher.normalizeName(bestSource.sourceName)] ?: 0
                if (bestCount <= 0) return@combine null
                BatchSmartConfigTarget(
                    merchantId = shop.id,
                    merchantName = shop.name,
                    source = bestSource,
                    sampleCount = bestCount,
                )
            }
        }
        if (flows.isEmpty()) flowOf(emptyList<BatchSmartConfigTarget>())
        else combine(flows) { it.filterNotNull() }
    }.collectAsState(initial = emptyList())
    val eligible = remember(readyTargets) { readyTargets.mapTo(mutableSetOf()) { it.merchantId } }
    var activeBatchTargets by remember { mutableStateOf<List<BatchSmartConfigTarget>?>(null) }
    val activities by remember(container) {
        container.groupBuyRepository.observeActivities()
    }.collectAsState(initial = emptyList())
    val activeMerchantIds = remember(activities) {
        val now = container.clock.nowEpochMillis()
        activities.mapNotNull { activity ->
            val cutoffOk = activity.cutoffAtEpochMillis == null || activity.cutoffAtEpochMillis >= now
            val pickupOk = activity.pickupAtEpochMillis == null || activity.pickupAtEpochMillis >= now
            if (!activity.isClosed && cutoffOk && pickupOk) activity.merchantId else null
        }.toSet()
    }
    val mealRecords by remember(container) {
        container.mealRecordRepository.observeAllRecords()
    }.collectAsState(initial = emptyList())
    val trackedItems by remember(container) {
        container.trackedItemRepository.observeAll()
    }.collectAsState(initial = emptyList())
    val pantryItems by remember(container) {
        container.pantryRepository.observeAll()
    }.collectAsState(initial = emptyList())
    val orders by remember(container) {
        container.groupBuyOrderRepository.observeOrders()
    }.collectAsState(initial = emptyList())

    // 本机私有检索上下文：历史购买品名（用餐 / 想买 / 囤货 / 跟团订单）与已绑定群名。
    // 仅用于本地查找与排序，不进入清单导出、分享与 AI 外发。
    val history = remember(mealRecords, trackedItems, pantryItems, orders, activities) {
        val productNames = mutableMapOf<String, MutableList<String>>()
        val mealCounts = mutableMapOf<String, Int>()
        val lastUsedAt = mutableMapOf<String, Long>()
        fun addProduct(merchantId: String?, name: String?) {
            if (merchantId.isNullOrBlank() || name.isNullOrBlank()) return
            productNames.getOrPut(merchantId) { mutableListOf() }.add(name.trim())
        }
        mealRecords.forEach { record ->
            val merchantId = record.merchantId ?: return@forEach
            mealCounts[merchantId] = (mealCounts[merchantId] ?: 0) + 1
            record.eatenAtEpochMillis?.let { eatenAt ->
                lastUsedAt[merchantId] = maxOf(lastUsedAt[merchantId] ?: 0L, eatenAt)
            }
            record.itemNames.forEach { addProduct(merchantId, it) }
        }
        trackedItems.forEach { addProduct(it.merchantId, it.itemName) }
        pantryItems.forEach { addProduct(it.merchantId, it.itemName) }
        val activityMerchant = activities.associate { it.id to it.merchantId }
        orders.forEach { order ->
            val merchantId = activityMerchant[order.activityId] ?: return@forEach
            order.items.forEach { addProduct(merchantId, it.name) }
        }
        val usage = mealCounts.mapValues { (merchantId, count) ->
            MerchantUsageStats(mealCount = count, lastUsedAtEpochMillis = lastUsedAt[merchantId] ?: 0L)
        }
        MerchantHistory(
            productNames = productNames.mapValues { it.value.distinct() },
            usage = usage,
        )
    }
    val sourceNames = remember(sources) {
        sources.groupBy { it.merchantId }.mapValues { entry ->
            entry.value.map { it.sourceName }.distinct()
        }
    }
    val searchContext = MerchantSearchContext(
        productNames = history.productNames,
        sourceNames = sourceNames,
    )

    val hits = remember(loaded, filter, searchContext) {
        container.merchantRepository.searchMerchants(loaded, filter, searchContext)
    }
    val reasons = remember(hits) {
        hits.associate { it.profile.merchant.id to it.reasons }
    }
    val filteredMerchants = remember(hits, sort, activeMerchantIds, history.usage) {
        val base = hits.map { it.profile }
        when (sort) {
            MerchantSort.FAVORITE_FIRST ->
                base.sortedByDescending { it.merchant.stance == MerchantStance.FAVORITE }
            MerchantSort.FREQUENT ->
                base.sortedByDescending { history.usage[it.merchant.id]?.mealCount ?: 0 }
            MerchantSort.RECENT ->
                base.sortedByDescending {
                    history.usage[it.merchant.id]?.lastUsedAtEpochMillis
                        ?: it.merchant.updatedAtEpochMillis
                }
            MerchantSort.RECENTLY_ADDED ->
                base.sortedByDescending { it.merchant.createdAtEpochMillis }
            MerchantSort.ACTIVE_FIRST ->
                base.sortedByDescending { it.merchant.id in activeMerchantIds }
            MerchantSort.NAME_ASC ->
                base.sortedBy { it.merchant.name.lowercase(Locale.getDefault()) }
        }
    }

    val imports by remember(container) { container.database.catalogImportDao().observe() }.collectAsState(emptyList())
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    val listNames = imports.associate { it.workId to it.name }
    val activeSource = source?.takeIf { it in listNames }
    val importedIds = imports.filter { it.workId == activeSource }.mapTo(mutableSetOf()) { it.merchantId }
    MerchantDirectory(
        merchants = if (activeSource == null) filteredMerchants else filteredMerchants.filter { it.merchant.id in importedIds },
        sourceNames = listNames,
        activeSource = activeSource,
        selectSource = { source = it },
        artHistory = rememberMerchantArtHistory(container),
        smartIds = eligible,
        onOpenSmart = onOpenSmart,
        onBatchSmartConfig = { ids ->
            val selected = readyTargets.filter { it.merchantId in ids }
            if (selected.isNotEmpty()) activeBatchTargets = selected
        },
        onIgnoreAllSmart = { ids ->
            scope.launch { container.preferencesRepository.dismissSmartConfigAll(ids) }
        },
        groups = groups,
        filter = filter,
        onFilterChange = {
            query = it.query
            supplyModeName = it.supplyMode?.code
            venueCode = it.venueKind?.code
            stanceName = it.stance?.name
            groupId = it.groupId
            includeArchived = it.includeArchived
        },
        onCreateMerchant = onCreateMerchant,
        onOpenPlaces = onOpenPlaces,
        onOpenDetail = onOpenDetail,
        onLaunchPreferred = onLaunchPreferred,
        onEditMerchant = onEditMerchant,
        onCreateGroup = onCreateGroup,
        onDeleteGroup = onDeleteGroup,
        onRestoreMerchant = onRestoreMerchant,
        onBatchDeleteMerchants = { ids ->
            if (onBatchDeleteMerchants != null) {
                onBatchDeleteMerchants(ids)
            } else {
                scope.launch { container.merchantRepository.softDeleteMerchants(ids) }
            }
        },
        onBatchSetStance = { ids, stance ->
            scope.launch {
                runCatching { container.merchantRepository.batchSetStance(ids, stance) }
                    .onSuccess { onMessage("已更新 ${it.size} 家商家印象") }
                    .onFailure { onMessage(it.message ?: "更新印象失败") }
            }
        },
        onBatchSetArchived = { ids, archived ->
            scope.launch {
                runCatching { container.merchantRepository.batchSetArchived(ids, archived) }
                    .onSuccess { onMessage(if (archived) "已归档 ${it.size} 家商家" else "已恢复 ${it.size} 家商家") }
                    .onFailure { onMessage(it.message ?: "归档失败") }
            }
        },
        onBatchAssignGroup = { ids, groupId, mode ->
            scope.launch {
                runCatching { container.merchantRepository.batchAssignGroup(ids, groupId, mode) }
                    .onSuccess {
                        onMessage(if (mode == GroupAssignMode.ATTACH) "已加入分组 ${it.size} 家" else "已移出分组 ${it.size} 家")
                    }
                    .onFailure { onMessage(it.message ?: "更新分组失败") }
            }
        },
        onBringToListEditor = onBringToListEditor,
        shareSelected = { ids, close ->
            com.campuseats.ui.settings.BatchShopShareDialog(container, ids, close, onMessage)
        },
        reasons = reasons,
        onImportFavorites = onImportFavorites,
        onImportGroupList = onImportGroupList,
        onOpenCampusLists = onOpenCampusLists,
        onImportRulePack = onImportRulePack,
        visionDecision = visionDecision,
        onBack = onBack,
        sort = sort,
        onSortChange = { newSort ->
            sort = newSort
            scope.launch { container.preferencesRepository.setMerchantSortName(newSort.name) }
        },
        enabledScenes = prefs?.mealPlanning?.enabledScenes ?: MealPlanningScene.entries.toSet(),
        placesContent = placesContent,
        squareContent = squareContent,
        onWriteList = onWriteList,
        preferredSchool = prefs?.preferredSchool,
        preferredCampus = prefs?.preferredCampus,
    )

    activeBatchTargets?.let { targets ->
        BatchSmartConfigDialog(
            container = container,
            targets = targets,
            onDismiss = { activeBatchTargets = null },
            onCompleted = { msg ->
                activeBatchTargets = null
                onMessage(msg)
            },
        )
    }
}

/** 本机派生的历史品名与使用统计：仅用于本地检索与排序。 */
private data class MerchantHistory(
    val productNames: Map<String, List<String>>,
    val usage: Map<String, MerchantUsageStats>,
)

// #590 的紧凑行与批量操作在原页面为文件私有，保持相同的布局、回调及测试标记。
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun MerchantDirectory(
    merchants: List<MerchantProfile>,
    groups: List<CustomGroup>,
    filter: MerchantFilter,
    onFilterChange: (MerchantFilter) -> Unit,
    onCreateMerchant: () -> Unit,
    onOpenPlaces: () -> Unit = {},
    onOpenDetail: (String) -> Unit,
    onLaunchPreferred: (MerchantProfile) -> Unit,
    onEditMerchant: (String) -> Unit,
    onCreateGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onRestoreMerchant: (String) -> Unit = {},
    onBatchDeleteMerchants: (List<String>) -> Unit = {},
    onBatchSetStance: (List<String>, MerchantStance) -> Unit = { _, _ -> },
    onBatchSetArchived: (List<String>, Boolean) -> Unit = { _, _ -> },
    onBatchAssignGroup: (List<String>, String, GroupAssignMode) -> Unit = { _, _, _ -> },
    onBringToListEditor: (List<String>) -> Unit = {},
    shareSelected: (@Composable (List<String>, () -> Unit) -> Unit)? = null,
    reasons: Map<String, List<MerchantMatchReason>> = emptyMap(),
    onImportFavorites: () -> Unit = {},
    onImportGroupList: () -> Unit = {},
    onOpenCampusLists: () -> Unit = {},
    onImportRulePack: () -> Unit = {},
    visionDecision: com.campuseats.core.VisionDecision? = null,
    onBack: (() -> Unit)? = null,
    smartIds: Set<String> = emptySet(),
    onOpenSmart: (String) -> Unit = onOpenDetail,
    onBatchSmartConfig: (List<String>) -> Unit = { ids -> ids.firstOrNull()?.let(onOpenSmart) },
    onIgnoreAllSmart: (List<String>) -> Unit = {},
    artHistory: Map<String, List<String>> = emptyMap(),
    sort: MerchantSort = MerchantSort.FAVORITE_FIRST,
    onSortChange: (MerchantSort) -> Unit = {},
    enabledScenes: Set<MealPlanningScene> = MealPlanningScene.entries.toSet(),
    placesContent: (@Composable (onMerchants: () -> Unit, onLists: () -> Unit) -> Unit)? = null,
    squareContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    onWriteList: (() -> Unit)? = null,
    preferredSchool: String? = null,
    preferredCampus: String? = null,
    sourceNames: Map<String, String> = emptyMap(),
    activeSource: String? = null,
    selectSource: (String?) -> Unit = {},
) {
    var activeSubTab by rememberSaveable { mutableStateOf(0) }
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var showGroupDialog by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showBatchStanceDialog by remember { mutableStateOf(false) }
    var showBatchArchiveDialog by remember { mutableStateOf(false) }
    var showBatchGroupDialog by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<List<String>?>(null) }
    sharing?.let { ids -> shareSelected?.invoke(ids) { sharing = null } }
    var showBatchActionsMenu by remember { mutableStateOf(false) }
    var pickedGroupId by remember { mutableStateOf<String?>(null) }
    var groupAttachMode by remember { mutableStateOf(GroupAssignMode.ATTACH) }
    val compactSelection = LocalDensity.current.fontScale >= 1.25f ||
        LocalConfiguration.current.screenWidthDp <= 360
    val listState = rememberLazyListState()
    val visibleIds = remember(merchants) { merchants.mapTo(mutableSetOf()) { it.merchant.id } }
    val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }

    val groupBuyEnabled = MealPlanningScene.GROUP_BUYS in enabledScenes
    val favoritesImportEnabled = MealPlanningScene.DELIVERY in enabledScenes || groupBuyEnabled
    val visionEntriesHidden = visionDecision is com.campuseats.core.VisionDecision.EntryHidden

    fun exitSelectionMode() {
        selectionMode = false
        selectedIds = emptySet()
    }

    fun toggleSelect(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    BackHandler(enabled = selectionMode) {
        exitSelectionMode()
    }
    val switchToPlaces: () -> Unit = {
        if (placesContent != null) {
            exitSelectionMode()
            activeSubTab = 1
        } else {
            onOpenPlaces()
        }
    }
    val openSquare: () -> Unit = {
        if (squareContent == null) onOpenCampusLists() else activeSubTab = 2
    }
    val showMerchants: () -> Unit = { activeSubTab = 0 }
    BackHandler(enabled = activeSubTab != 0, onBack = showMerchants)
    if (activeSubTab == 1 && placesContent != null) {
        pages.SaveableStateProvider("canteens") { placesContent(showMerchants, openSquare) }
        return
    }
    if (activeSubTab == 2 && squareContent != null) {
        pages.SaveableStateProvider("square") {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.padding(horizontal = 12.dp)) {
                    DirectoryHeader(false, showMerchants, null, emptyList(), openSquare, switchToPlaces, onWriteList)
                }
                squareContent(showMerchants)
            }
        }
        return
    }
    var previousFilter by remember { mutableStateOf(filter) }
    LaunchedEffect(filter) {
        val current = filter
        if (previousFilter != current) listState.scrollToItem(0)
        previousFilter = current
    }
    val actions = buildList<Pair<String, () -> Unit>> {
        add("新建商家" to onCreateMerchant)
        if (favoritesImportEnabled && !visionEntriesHidden) add("导入收藏商家" to onImportFavorites)
        if (groupBuyEnabled && !visionEntriesHidden) add("导入微信群列表" to onImportGroupList)
        add("管理地点" to onOpenPlaces)
        add("从文件批量导入" to onImportRulePack)
        add("管理分组" to { showGroupDialog = true })
    }
    val insets = if (onBack == null) Modifier else Modifier.safeDrawingPadding()
    Column(insets.fillMaxSize()) {
        if (selectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .testTag("merchant_selection_bar"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = ::exitSelectionMode,
                        modifier = Modifier.testTag("merchant_selection_close"),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "退出多选")
                    }
                    Text(
                        text = "已选 ${selectedIds.size} 家",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("merchant_selection_count"),
                    )
                    TextButton(
                        onClick = {
                            selectedIds = if (allVisibleSelected) {
                                selectedIds - visibleIds
                            } else {
                                selectedIds + visibleIds
                            }
                        },
                        enabled = visibleIds.isNotEmpty(),
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.testTag("merchant_selection_select_all"),
                    ) {
                        if (compactSelection) {
                            Icon(Icons.Default.Checklist, if (allVisibleSelected) "取消全选" else "全选")
                        } else {
                            Text(if (allVisibleSelected) "取消全选" else "全选")
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { showBatchActionsMenu = true },
                            enabled = selectedIds.isNotEmpty(),
                            modifier = Modifier.testTag("merchant_batch_actions_menu"),
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "批量操作")
                        }
                        DropdownMenu(
                            expanded = showBatchActionsMenu,
                            onDismissRequest = { showBatchActionsMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("批量改印象") },
                                leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) },
                                onClick = {
                                    showBatchActionsMenu = false
                                    showBatchStanceDialog = true
                                },
                                modifier = Modifier.testTag("merchant_batch_action_stance"),
                            )
                            DropdownMenuItem(
                                text = { Text("批量改分组") },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                onClick = {
                                    showBatchActionsMenu = false
                                    pickedGroupId = null
                                    showBatchGroupDialog = true
                                },
                                modifier = Modifier.testTag("merchant_batch_action_group"),
                            )
                            DropdownMenuItem(
                                text = { Text("批量归档 / 恢复") },
                                leadingIcon = { Icon(Icons.Default.Unarchive, contentDescription = null) },
                                onClick = {
                                    showBatchActionsMenu = false
                                    showBatchArchiveDialog = true
                                },
                                modifier = Modifier.testTag("merchant_batch_action_archive"),
                            )
                            DropdownMenuItem(
                                text = { Text("带入食单编辑器") },
                                leadingIcon = { Icon(Icons.Default.Checklist, contentDescription = null) },
                                onClick = {
                                    showBatchActionsMenu = false
                                    onBringToListEditor(selectedIds.toList())
                                    exitSelectionMode()
                                },
                                modifier = Modifier.testTag("merchant_batch_action_list"),
                            )
                            if (shareSelected != null) {
                                DropdownMenuItem(
                                    text = { Text("删除") },
                                    onClick = {
                                        showBatchActionsMenu = false
                                        showBatchDeleteConfirm = true
                                    },
                                    modifier = Modifier.testTag("merchant_selection_delete"),
                                )
                            }
                        }
                    }
                    if (shareSelected != null) {
                        Button(
                            onClick = { sharing = selectedIds.toList() },
                            enabled = selectedIds.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.testTag("merchant_selection_share"),
                        ) {
                            Text("分享")
                        }
                    } else {
                        IconButton(
                            onClick = { showBatchDeleteConfirm = true },
                            enabled = selectedIds.isNotEmpty(),
                            modifier = Modifier.testTag("merchant_selection_delete"),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "删除")
                        }
                    }
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("merchant_list"),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            if (!selectionMode) {
                item("primary") {
                    DirectoryHeader(false, switchToPlaces, onBack, actions, openSquare)
                    if (!selectionMode) {
                        val school = preferredSchool.orEmpty().trim()
                        val campus = preferredCampus.orEmpty().trim()
                        val campusShort = campus.removeSuffix("校区").ifBlank { "校园" }
                        val place = listOf(school, campus).filter { it.isNotBlank() }.joinToString(" · ")
                        if (place.isNotBlank()) {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = PosterPalette.posterYellow),
                            border = BorderStroke(1.dp, PosterPalette.ink),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 6.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = openSquare)
                                .testTag("merchant_campus_lists_banner"),
                        ) {
                            Box(Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(start = 14.dp, top = 7.dp, bottom = 7.dp, end = 76.dp),
                                    verticalArrangement = Arrangement.spacedBy(1.dp),
                                ) {
                                    Text(
                                        "${campusShort}食单",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = PosterPalette.ink,
                                    )
                                    Text(
                                        "$place · 去逛逛 →",
                                        fontSize = 11.5.sp,
                                        color = PosterPalette.merchantBannerText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Image(
                                    painter = painterResource(R.drawable.jubao_loaf),
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).size(56.dp),
                                )
                            }
                        }
                        }
                    }
                }
                stickyHeader {
                    DirectorySearch("merchant", "搜索商家、商品或群名", filter.query) {
                        onFilterChange(filter.copy(query = it))
                    }
                }
                item("merchant_filter_header") {
                    MerchantControls(filter, onFilterChange, groups, sort, onSortChange, sourceNames, activeSource, selectSource)
                    val ready = merchants.filter { it.merchant.id in smartIds }
                    if (ready.isNotEmpty()) {
                        val readyIds = ready.map { it.merchant.id }
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("smart_library_banner"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "${ready.size} 家群通知已攒够",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("smart_library_count"),
                                )
                                TextButton(
                                    onClick = { onBatchSmartConfig(readyIds) },
                                    modifier = Modifier.testTag("smart_batch_configure"),
                                ) { Text("一键配置") }
                                TextButton(
                                    onClick = { onIgnoreAllSmart(readyIds) },
                                    modifier = Modifier.testTag("smart_ignore_all"),
                                ) { Text("全部忽略") }
                            }
                        }
                    }
                }
            }
            if (merchants.isEmpty()) {
                item { Text("没有匹配的商家", Modifier.padding(16.dp)) }
            } else {
                items(merchants, key = { it.merchant.id }) { profile ->
                    val id = profile.merchant.id
                    Column(Modifier.fillMaxWidth()) {
                        DirectoryMerchantRow(
                            profile = profile,
                            artHistory = artHistory[id].orEmpty(),
                            reasons = reasons[id].orEmpty(),
                            selectionMode = selectionMode,
                            selected = id in selectedIds,
                            onClick = {
                                if (selectionMode) {
                                    toggleSelect(id)
                                } else {
                                    onOpenDetail(id)
                                }
                            },
                            onLongClick = {
                                if (!selectionMode) {
                                    selectionMode = true
                                    selectedIds = setOf(id)
                                } else {
                                    toggleSelect(id)
                                }
                            },
                            onLaunchPreferred = { onLaunchPreferred(profile) },
                            onEdit = { onEditMerchant(id) },
                            onRestore = { onRestoreMerchant(id) },
                        )
                        HorizontalDivider(color = PosterPalette.merchantDivider)
                    }
                }
                item(key = "merchant_bottom_spacer") { Spacer(Modifier.height(72.dp)) }
            }
        }
    }

    if (showGroupDialog) {
        DirectoryGroupsDialog(groups, { showGroupDialog = false }, onCreateGroup, onDeleteGroup)
    }
    if (showBatchDeleteConfirm && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            modifier = Modifier.testTag("merchant_batch_delete_dialog"),
            title = { Text("删除所选 $count 家商家？") },
            text = {
                Text("删除后将从商家库、推荐与翻牌候选中移除这 $count 家商家，操作后可在顶部提示中立即撤销。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val toDelete = selectedIds.toList()
                        showBatchDeleteConfirm = false
                        exitSelectionMode()
                        onBatchDeleteMerchants(toDelete)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("merchant_batch_delete_confirm"),
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBatchDeleteConfirm = false },
                    modifier = Modifier.testTag("merchant_batch_delete_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showBatchStanceDialog && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchStanceDialog = false },
            modifier = Modifier.testTag("merchant_batch_stance_dialog"),
            title = { Text("批量修改印象 · $count 家") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MerchantStance.entries.forEach { stance ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        val ids = selectedIds.toList()
                                        showBatchStanceDialog = false
                                        exitSelectionMode()
                                        onBatchSetStance(ids, stance)
                                    }
                                )
                                .testTag("merchant_stance_option_${stance.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StancePill(stance)
                            Text(stance.displayName, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { showBatchStanceDialog = false },
                    modifier = Modifier.testTag("merchant_batch_stance_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showBatchArchiveDialog && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchArchiveDialog = false },
            modifier = Modifier.testTag("merchant_batch_archive_dialog"),
            title = { Text("批量归档 · $count 家") },
            text = { Text("将所选商家归档或恢复归档；选择取消则不做任何修改。") },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val ids = selectedIds.toList()
                            showBatchArchiveDialog = false
                            exitSelectionMode()
                            onBatchSetArchived(ids, false)
                        },
                        modifier = Modifier.testTag("merchant_batch_archive_restore"),
                    ) {
                        Text("恢复归档")
                    }
                    Button(
                        onClick = {
                            val ids = selectedIds.toList()
                            showBatchArchiveDialog = false
                            exitSelectionMode()
                            onBatchSetArchived(ids, true)
                        },
                        modifier = Modifier.testTag("merchant_batch_archive_confirm"),
                    ) {
                        Text("归档")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBatchArchiveDialog = false },
                    modifier = Modifier.testTag("merchant_batch_archive_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showBatchGroupDialog && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchGroupDialog = false },
            modifier = Modifier.testTag("merchant_batch_group_dialog"),
            title = { Text("批量改分组 · $count 家") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = groupAttachMode == GroupAssignMode.ATTACH,
                            onClick = { groupAttachMode = GroupAssignMode.ATTACH },
                            label = { Text("加入分组") },
                            modifier = Modifier.testTag("merchant_batch_group_mode_attach"),
                        )
                        FilterChip(
                            selected = groupAttachMode == GroupAssignMode.DETACH,
                            onClick = { groupAttachMode = GroupAssignMode.DETACH },
                            label = { Text("移出分组") },
                            modifier = Modifier.testTag("merchant_batch_group_mode_detach"),
                        )
                    }
                    if (groups.isEmpty()) {
                        Text("暂无自定义分组", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        groups.forEach { group ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(onClick = { pickedGroupId = group.id })
                                    .testTag("merchant_batch_group_option_${group.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Checkbox(checked = pickedGroupId == group.id, onCheckedChange = { pickedGroupId = group.id })
                                Text("#${group.name}", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val groupId = pickedGroupId ?: return@Button
                        val ids = selectedIds.toList()
                        showBatchGroupDialog = false
                        exitSelectionMode()
                        onBatchAssignGroup(ids, groupId, groupAttachMode)
                    },
                    enabled = pickedGroupId != null,
                    modifier = Modifier.testTag("merchant_batch_group_confirm"),
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBatchGroupDialog = false },
                    modifier = Modifier.testTag("merchant_batch_group_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MerchantControls(
    filter: MerchantFilter,
    change: (MerchantFilter) -> Unit,
    groups: List<CustomGroup>,
    sort: MerchantSort,
    sortBy: (MerchantSort) -> Unit,
    sourceNames: Map<String, String>,
    activeSource: String?,
    selectSource: (String?) -> Unit,
) {
    var sorting by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    val favorite = filter.stance == MerchantStance.FAVORITE
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
        DirectoryTab("全部", filter.supplyMode == null, "merchant_mode_all") {
            change(filter.copy(supplyMode = null, venueKind = null))
        }
        SupplyMode.all.forEach { mode ->
            val shortLabel = when (mode) {
                SupplyMode.DELIVERY -> "外卖"
                SupplyMode.CAMPUS_GROUP_MEAL -> "校园团餐"
                SupplyMode.ONLINE_BAKERY -> "团购"
                SupplyMode.RETAIL_BRAND -> "品牌"
                SupplyMode.ON_SITE -> "到店"
            }
            DirectoryTab(shortLabel, filter.supplyMode == mode, "merchant_mode_${mode.code}") {
                change(filter.copy(supplyMode = mode, venueKind = null))
            }
        }
    }
    val ink = PosterPalette.ink
    val muted = PosterPalette.muted
    val orange = PosterPalette.merchantAction
    val active = activeSource != null || filter.groupId != null || filter.includeArchived || filter.venueKind != null ||
        (filter.stance != null && !favorite)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 6.dp)
            .testTag("merchant_filter_header"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { sorting = true }
                    .testTag("merchant_sort_button")
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    sort.label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = ink,
                    maxLines = 1,
                )
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = muted,
                    modifier = Modifier.size(17.dp),
                )
            }
            DropdownMenu(sorting, { sorting = false }) {
                MerchantSort.entries.forEach { option ->
                    DropdownMenuItem({ Text(option.label) }, {
                        sorting = false
                        sortBy(option)
                    })
                }
            }
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .selectable(
                    selected = favorite,
                    role = Role.Checkbox,
                    onClick = { change(filter.copy(stance = if (favorite) null else MerchantStance.FAVORITE)) },
                )
                .testTag("merchant_favorite_only")
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = if (favorite) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = null,
                tint = if (favorite) PosterPalette.merchantAction else muted,
                modifier = Modifier.size(16.dp),
            )
            Text("只看收藏", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (favorite) orange else muted)
        }
        Spacer(Modifier.weight(1f))
        Box {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { filtering = true }
                    .testTag("merchant_filter_sheet_button")
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
                Text(
                    if (active) "筛选 · 已选" else "筛选",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (active) orange else muted,
                )
            }
            DropdownMenu(filtering, { filtering = false }) {
                @Composable
                fun option(label: String, checked: Boolean, next: MerchantFilter) {
                    DropdownMenuItem({ Text(if (checked) "✓ $label" else label) }, {
                        filtering = false
                        change(next)
                    })
                }
                DropdownMenuItem({ Text("重置筛选") }, {
                    filtering = false
                    selectSource(null)
                    change(MerchantFilter(query = filter.query))
                })
                if (sourceNames.isNotEmpty()) {
                    Text("来自食单", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelSmall)
                    sourceNames.forEach { (id, name) ->
                        DropdownMenuItem(
                            text = { Text(if (activeSource == id) "✓ $name" else name) },
                            onClick = {
                                filtering = false
                                selectSource(if (activeSource == id) null else id)
                            },
                            modifier = Modifier.testTag("merchant_source_$id"),
                        )
                    }
                }
                if (filter.supplyMode == SupplyMode.ON_SITE) {
                    OnSiteKind.entries.forEach { kind ->
                        val checked = filter.venueKind == kind
                        option(kind.displayName, checked, filter.copy(venueKind = if (checked) null else kind))
                    }
                }
                MerchantStance.entries.forEach { stance ->
                    val checked = filter.stance == stance
                    option(stance.displayName, checked, filter.copy(stance = if (checked) null else stance))
                }
                groups.forEach { group ->
                    val checked = group.id == filter.groupId
                    option("#${group.name}", checked, filter.copy(groupId = if (checked) null else group.id))
                }
                option("含归档", filter.includeArchived, filter.copy(includeArchived = !filter.includeArchived))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun DirectoryMerchantRow(
    profile: MerchantProfile,
    artHistory: List<String>,
    reasons: List<MerchantMatchReason>,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onLaunchPreferred: () -> Unit,
    onEdit: () -> Unit,
    onRestore: () -> Unit,
) {
    val merchant = profile.merchant
    val summary = merchant.menuText?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
        ?: listOfNotNull(merchant.canteen, merchant.floor).joinToString(" ").trim().ifEmpty { null }
        ?: merchant.notes?.trim()?.takeIf { it.isNotEmpty() }
        ?: merchant.campus?.takeIf { it.isNotBlank() }
        ?: reasons.lastOrNull()?.label
    val status = when {
        merchant.isArchived -> "已归档"
        merchant.stance == MerchantStance.AVOID -> "避雷"
        merchant.stance == MerchantStance.FAVORITE -> "收藏"
        else -> null
    }
    val ink = PosterPalette.ink
    val muted = PosterPalette.muted
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("merchant_card_${merchant.id}"),
    ) {
        Row(
            modifier = Modifier.padding(start = 2.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(PosterPalette.artBackground),
                contentAlignment = Alignment.Center,
            ) {
                MerchantArt(profile, 50.dp, artHistory, monogramFallback = true)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        merchant.name,
                        modifier = Modifier.weight(1f, fill = false),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (status != null) {
                        Text(
                            status,
                            modifier = Modifier.padding(start = 5.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (merchant.stance == MerchantStance.AVOID) {
                                MaterialTheme.colorScheme.error
                            } else {
                                PosterPalette.merchantAction
                            },
                        )
                    }
                }
                Text(
                    summary?.takeIf { it.isNotBlank() } ?: "点开查看代表品与地点",
                    fontSize = 13.sp,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                selectionMode -> Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.testTag("merchant_select_checkbox_${merchant.id}"),
                )
                merchant.isArchived -> IconButton(
                    onClick = onRestore,
                    modifier = Modifier.size(36.dp).testTag("merchant_restore_${merchant.id}"),
                ) {
                    Icon(Icons.Default.Unarchive, contentDescription = "恢复${merchant.name}", tint = muted, modifier = Modifier.size(20.dp))
                }
                profile.channels.isEmpty() -> IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(36.dp).testTag("merchant_add_channel_${merchant.id}"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "为${merchant.name}添加入口", tint = muted, modifier = Modifier.size(20.dp))
                }
                else -> IconButton(
                    onClick = onLaunchPreferred,
                    modifier = Modifier.size(36.dp).testTag("launch_preferred_button"),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "直达${merchant.name}",
                        tint = PosterPalette.merchantAction,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DirectoryGroupsDialog(
    groups: List<CustomGroup>,
    onDismiss: () -> Unit,
    onCreateGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
) {
    var newGroupName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理自定义分组") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        placeholder = { Text("如：午饭 / 夜宵 / 面包") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            if (newGroupName.isNotBlank()) {
                                onCreateGroup(newGroupName)
                                newGroupName = ""
                            }
                        },
                    ) {
                        Text("添加")
                    }
                }
                if (groups.isEmpty()) {
                    Text(
                        text = "还没有自定义分组",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    groups.forEach { group ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AssistChip(onClick = {}, label = { Text(group.name) })
                            IconButton(onClick = { onDeleteGroup(group.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除分组")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成")
            }
        },
    )
}
