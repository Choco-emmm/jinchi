package com.campuseats.ui.pantry

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.compose.LocalActivity
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.rememberUpdatedState
import com.campuseats.core.AppContainer
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryConsumeGroupSnapshot
import com.campuseats.storage.PantryConsumeReason
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantrySpaceStatus
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PriceCheckPlan
import com.campuseats.storage.ReplenishmentEntry
import com.campuseats.storage.TrackedItemDraft
import com.campuseats.storage.TrackedItemTag
import com.campuseats.ui.components.ChannelGuideCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 囤货 / 关注单品特性编排宿主：把现货、耗尽、临期、已入库订单与待补货清单的
 * 状态收集，以及入库、消耗、撤销、记一笔、关注单品保存 / 打标 / 删除、从囤货
 * 转常回购、拉起补货等回调，从根壳层下沉到 pantry 特征包。
 * 根壳层只负责装配依赖与槽位回调，不再内联特性级状态编排。
 */
class PantryTrackedHost internal constructor(
    private val container: AppContainer,
    private val merchants: () -> List<MerchantProfile>,
    private val guide: ChannelGuideCoordinator,
    private val copyGuideDirectJump: Boolean,
    private val scope: CoroutineScope,
    private val settingsScope: CoroutineScope,
    private val onMessage: (String) -> Unit,
    private val onPrefillMeal: (MealRecordDraft) -> Unit,
    private val onNavigateToMealRecord: (String?) -> Unit,
    private val onNavigateToMerchantDetail: (String) -> Unit,
    private val purchaseState: State<List<com.campuseats.storage.Purchase>>,
    private val stockState: State<List<PantryItem>>,
    private val depletedState: State<List<PantryItem>>,
    private val urgentState: State<List<PantryItem>>,
    private val importedOrderIdsState: State<Set<String>>,
    private val replenishmentState: State<List<ReplenishmentEntry>>,
    private val spaceSnapshotState: State<PantrySpaceSnapshot>,
    private val priceCheckPlansState: State<List<PriceCheckPlan>>,
) {
    val purchases get() = purchaseState.value
    val stock: List<PantryItem> get() = stockState.value
    val depleted: List<PantryItem> get() = depletedState.value
    val urgent: List<PantryItem> get() = urgentState.value
    val importedOrderIds: Set<String> get() = importedOrderIdsState.value
    val replenishment: List<ReplenishmentEntry> get() = replenishmentState.value
    val spaceSnapshot: PantrySpaceSnapshot get() = spaceSnapshotState.value
    val priceCheckPlans: List<PriceCheckPlan> get() = priceCheckPlansState.value

    fun savePantryDraft(draft: PantryItemDraft) {
        scope.launch {
            runCatching { container.pantryRepository.upsert(draft) }
                .onSuccess { onMessage("已入库“${it.itemName}”") }
                .onFailure { onMessage(it.message ?: "入库失败") }
        }
    }

    fun consumePantry(item: PantryItem) {
        scope.launch { container.pantryRepository.consumeOne(item.id) }
    }

    suspend fun consumePantryAndAwait(item: PantryItem): Boolean =
        container.pantryRepository.consumeOne(item.id) != null

    /** 组内默认扣减：仓库按最早到期且未过期批次选批；返回被扣减批次所在整组快照。 */
    suspend fun consumeGroupAndAwait(batches: List<PantryItem>): PantryConsumeGroupSnapshot? =
        container.pantryRepository.consumeFromGroup(batches, preferredItemId = null)

    /** 批次余量校正并记录原因；送人 / 丢弃不写用餐记录与偏好。失败返回 false，库存不被部分改动。 */
    suspend fun adjustStockAndAwait(
        item: PantryItem,
        newQuantity: Int,
        reason: PantryConsumeReason,
    ): Boolean = runCatching {
        container.pantryRepository.adjustQuantity(item, newQuantity, reason)
    }.isSuccess

    fun undoPantry(itemId: String) {
        scope.launch { container.pantryRepository.undoLastConsumption(itemId) }
    }

    suspend fun undoPantryAndAwait(itemId: String): Boolean =
        container.pantryRepository.undoLastConsumption(itemId)

    /** 整组撤销：恢复批次组内全部批次的基线余量。 */
    suspend fun undoPantryGroupAndAwait(itemId: String): Boolean =
        container.pantryRepository.undoPantryGroup(itemId)

    suspend fun undoConsumed(items: List<PantryItem>): Boolean =
        container.pantryRepository.undoRound(items.map { it.id })

    fun logConsumed(items: List<PantryItem>) {
        scope.launch {
            val lines = container.pantryRepository.linesForConsumption(items.map { it.id })
            if (lines.size != items.size || lines.isEmpty()) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    onMessage("这次扣减已变化，请重新核对库存")
                }
                return@launch
            }
            val merchantId = lines.map { it.merchantId }.distinct().singleOrNull()
            val privateSnapshot = if (merchantId == null) {
                items.mapNotNull { it.sourceLabel?.trim()?.takeIf { label -> label.isNotEmpty() } }
                    .distinct()
                    .singleOrNull()
                    ?: items.singleOrNull()?.let { com.campuseats.storage.PRIVATE_SOURCE_FALLBACK }
            } else {
                null
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                onPrefillMeal(
                    MealRecordDraft(
                        merchantId = merchantId,
                        merchantNameSnapshot = privateSnapshot,
                        itemNames = lines.map { it.name },
                        items = lines,
                    ),
                )
                onNavigateToMealRecord(merchantId)
            }
        }
    }

    fun logPantryMeal(item: PantryItem) {
        val merchantId = item.merchantId
        onPrefillMeal(
            MealRecordDraft(
                merchantId = merchantId,
                merchantNameSnapshot = merchantId?.let { null }
                    ?: item.sourceLabel?.trim()?.takeIf { it.isNotEmpty() }
                    ?: com.campuseats.storage.PRIVATE_SOURCE_FALLBACK,
                itemNames = listOf(item.itemName),
                paidPriceCents = null,
            ),
        )
        onNavigateToMealRecord(merchantId)
    }

    fun saveTrackedDraft(draft: TrackedItemDraft) {
        scope.launch {
            runCatching { container.trackedItemRepository.upsert(draft) }
                .onSuccess { onMessage("已记录关注单品“${it.itemName}”") }
                .onFailure { onMessage(it.message ?: "记录关注单品失败") }
        }
    }

    fun setTrackedTag(id: String, tag: TrackedItemTag) {
        scope.launch {
            runCatching { container.trackedItemRepository.setTag(id, tag) }
                .onFailure { onMessage(it.message ?: "更新单品标记失败") }
        }
    }

    /** 把清单单品标记为单品避雷；显式打标优先于既有避雷保护。 */
    fun setTrackedAvoid(entry: ReplenishmentEntry) {
        setTrackedTag(entry.tracked.id, TrackedItemTag.AVOID)
    }

    fun deleteTracked(id: String) {
        scope.launch {
            runCatching { container.trackedItemRepository.delete(id) }
                .onFailure { onMessage(it.message ?: "删除关注单品失败") }
        }
    }

    /** 把查价计划 / 采购建议上的单品加入采购清单（标记想买）；已存在则并入同一条记录。 */
    fun upsertWant(merchantId: String, itemName: String) {
        scope.launch {
            runCatching {
                container.trackedItemRepository.upsert(
                    TrackedItemDraft(
                        merchantId = merchantId,
                        itemName = itemName,
                        tag = TrackedItemTag.WANT_TO_TRY,
                    ),
                )
            }.onSuccess { onMessage("已加入采购清单“${it.itemName}”") }
                .onFailure { onMessage(it.message ?: "加入采购清单失败") }
        }
    }

    /** 编辑目标好价备注；传 null 清空。 */
    fun updateTrackedNote(id: String, note: String?) {
        scope.launch {
            runCatching { container.trackedItemRepository.updateTargetPriceNote(id, note) }
                .onFailure { onMessage(it.message ?: "保存目标好价失败") }
        }
    }

    /**
     * 记录 / 解除单品与本地跟团订单的确认关联。
     * 关联只存订单 ID：不生成订单、库存或餐次；同名歧义或不再需要时传 null 即可取消关联。
     */
    fun setTrackedLinkedOrder(id: String, linkedOrderId: String?) {
        scope.launch {
            runCatching { container.trackedItemRepository.setLinkedOrder(id, linkedOrderId) }
                .onSuccess { onMessage(if (linkedOrderId == null) "已取消订单关联" else "已关联订单") }
                .onFailure { onMessage(it.message ?: "更新订单关联失败") }
        }
    }

    /**
     * 想买清单上的关联切换：已有关联则取消；未关联时按同商家 + 同品名在当前在途快照里确认一笔订单。
     * 若存在多笔同名候选，先关联第一笔，用户可随时在清单上取消关联，避免歧义被固化。
     */
    fun toggleTrackedLink(entry: ReplenishmentEntry) {
        val current = entry.tracked.linkedOrderId
        if (current != null) {
            setTrackedLinkedOrder(entry.tracked.id, null)
            return
        }
        val candidates = spaceSnapshot.inflightOrders + spaceSnapshot.receivedOrders +
            spaceSnapshot.pendingShipmentOrders
        val match = candidates.firstOrNull { order ->
            order.merchantId == entry.tracked.merchantId &&
                order.itemNames.any { it.trim() == entry.tracked.itemName.trim() }
        }
        if (match == null) {
            onMessage("当前没有匹配的在途订单，先下单后再关联")
            return
        }
        setTrackedLinkedOrder(entry.tracked.id, match.orderId)
    }

    fun staplePantryAsStaple(item: PantryItem) {
        val merchantId = item.merchantId
        if (merchantId == null) {
            onMessage("私人来源条目暂不能加入常回购")
            return
        }
        scope.launch {
            runCatching {
                container.trackedItemRepository.stapleFromPantry(merchantId, item.itemName)
            }
                .onSuccess { onMessage("已加入常回购“${it.itemName}”") }
                .onFailure { onMessage(it.message ?: "加入常回购失败") }
        }
    }

    fun launchReplenishment(entry: ReplenishmentEntry) {
        val profile = merchants().firstOrNull { it.merchant.id == entry.tracked.merchantId }
        if (profile != null && profile.preferredChannel != null) {
            guide.launchPreferred(profile, skipGuide = copyGuideDirectJump)
        } else {
            onNavigateToMerchantDetail(entry.tracked.merchantId)
        }
    }

    fun setSpaceStatus(storage: PantryStorageType, status: PantrySpaceStatus) {
        settingsScope.launch {
            runCatching { container.preferencesRepository.setPantrySpaceStatus(storage, status) }
                .onFailure { onMessage(it.message ?: "更新空间状态失败") }
        }
    }

    fun setSpaceCap(storage: PantryStorageType, cap: Int?) {
        settingsScope.launch {
            runCatching { container.preferencesRepository.setPantrySoftItemCap(storage, cap) }
                .onFailure { onMessage(it.message ?: "保存件数上限失败") }
        }
    }

    fun setSpaceNote(storage: PantryStorageType, note: String?) {
        settingsScope.launch {
            runCatching { container.preferencesRepository.setPantryCapacityNote(storage, note) }
                .onFailure { onMessage(it.message ?: "保存容积备注失败") }
        }
    }
}

@Composable
fun rememberPantryTrackedHost(
    container: AppContainer,
    merchants: List<MerchantProfile>,
    guide: ChannelGuideCoordinator,
    copyGuideDirectJump: Boolean,
    onMessage: (String) -> Unit,
    onPrefillMeal: (MealRecordDraft) -> Unit,
    onNavigateToMealRecord: (String?) -> Unit,
    onNavigateToMerchantDetail: (String) -> Unit,
): PantryTrackedHost {
    val scope = rememberCoroutineScope()
    val settingsScope = (LocalActivity.current as? LifecycleOwner)?.lifecycleScope ?: scope
    val purchaseState = remember(container) { container.pantryRepository.observePurchases() }
        .collectAsState(initial = emptyList())
    val stockState = remember(container) { container.pantryRepository.observeStock() }
        .collectAsState(initial = emptyList())
    val depletedState = remember(container) { container.pantryRepository.observeDepleted() }
        .collectAsState(initial = emptyList())
    val urgentState = remember(container) { container.pantryRepository.observeUrgentStock() }
        .collectAsState(initial = emptyList())
    val importedOrderIdsState = remember(container) { container.pantryRepository.observeImportedOrderIds() }
        .collectAsState(initial = emptySet())
    val snapshotFlow = remember(container) { container.pantrySpaceInflightService.observeSnapshot() }
    val replenishmentState = remember(container, snapshotFlow) {
        container.replenishmentListProvider.observeReplenishmentList(snapshotFlow)
    }.collectAsState(initial = emptyList())
    val spaceSnapshotState = remember(snapshotFlow) { snapshotFlow }
        .collectAsState(initial = PantrySpaceSnapshot(zones = emptyList(), inflightOrders = emptyList()))
    val priceCheckPlansState = remember(container) { container.priceCheckPlanRepository.observeEnabledPlans() }
        .collectAsState(initial = emptyList())

    val latestMerchants = rememberUpdatedState(merchants)
    val latestMessage = rememberUpdatedState(onMessage)
    val latestPrefillMeal = rememberUpdatedState(onPrefillMeal)
    val latestNavigateMeal = rememberUpdatedState(onNavigateToMealRecord)
    val latestNavigateMerchant = rememberUpdatedState(onNavigateToMerchantDetail)

    return remember(container, guide, copyGuideDirectJump, scope) {
        PantryTrackedHost(
            container = container,
            merchants = { latestMerchants.value },
            guide = guide,
            copyGuideDirectJump = copyGuideDirectJump,
            scope = scope,
            settingsScope = settingsScope,
            onMessage = { latestMessage.value(it) },
            onPrefillMeal = { latestPrefillMeal.value(it) },
            onNavigateToMealRecord = { latestNavigateMeal.value(it) },
            onNavigateToMerchantDetail = { latestNavigateMerchant.value(it) },
            purchaseState = purchaseState,
            stockState = stockState,
            depletedState = depletedState,
            urgentState = urgentState,
            importedOrderIdsState = importedOrderIdsState,
            replenishmentState = replenishmentState,
            spaceSnapshotState = spaceSnapshotState,
            priceCheckPlansState = priceCheckPlansState,
        )
    }
}
