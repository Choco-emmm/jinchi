package com.campuseats.ui.merchant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.campuseats.core.AppContainer
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.GroupAssignMode
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantSearchContext
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.MerchantUsageStats
import java.util.Locale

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
) {
    // 筛选状态是这个 Tab 的唯一真相来源：Chip 的选中态与列表内容都从同一份 filter 派生。
    // 列表不再靠「换 Flow 实例」驱动，而是在同一帧内由 allMerchants + filter 同步推导，
    // 避免 Chip 已变、列表仍停在上一次筛选结果的时序差（#165 / #178）。
    var query by rememberSaveable { mutableStateOf("") }
    var supplyModeName by rememberSaveable { mutableStateOf<String?>(null) }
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
    val preferredCampus by remember(container) { container.preferencesRepository.observePreferredCampus() }.collectAsState(initial = null)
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

    // 非搜索类筛选变化时由 MerchantListScreen 内部通过 LazyListState 回到顶部，
    // 避免整棵子树重建把底部筛选面板（BottomSheet）中途关闭（同时保留 #178 回到顶部语义）。
    MerchantListScreen(
        merchants = filteredMerchants,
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
        campusLabel = preferredCampus?.displayName,
        onBack = onBack,
        showTopBar = onBack != null,
        sort = sort,
        onSortChange = { newSort ->
            sort = newSort
            scope.launch { container.preferencesRepository.setMerchantSortName(newSort.name) }
        },
        enabledScenes = prefs?.mealPlanning?.enabledScenes ?: MealPlanningScene.entries.toSet(),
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
