package com.campuseats.ui.home

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.campuseats.campus.BrowseLocationStore
import com.campuseats.core.AppContainer
import com.campuseats.storage.*
import com.campuseats.ui.AppRoutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal val LocalOnboardingLocations = staticCompositionLocalOf<BrowseLocationStore?> { null }

internal data class FirstSteps(
    val welcome: Boolean,
    val next: Boolean,
    val groupRoute: String,
    val configure: (MealPlanningPreferences) -> Unit,
    val skip: () -> Unit,
    val dismiss: () -> Unit,
)

@Composable
internal fun rememberFirstSteps(
    container: AppContainer,
    scope: kotlinx.coroutines.CoroutineScope,
    completed: Boolean,
    merchants: List<MerchantProfile>,
    hasRecords: Boolean,
    monitoring: Boolean,
    showMessage: (String) -> Unit,
): FirstSteps {
    val prefs = container.preferencesRepository
    // 在引导里导入清单或加店后返回，不能把刚添加的数据当作升级依据。
    var welcome by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(completed) {
        if (completed) welcome = false
        else if (!welcome) {
            val existing = container.merchantRepository.observeAllMerchants().first().isNotEmpty() ||
                container.groupBuyRepository.getAllActivities().isNotEmpty() ||
                container.mealRecordRepository.observeAllRecords().first().isNotEmpty() ||
                container.pantryRepository.observeAll().first().isNotEmpty()
            if (existing) prefs.completeMealPlanningOnboarding() else {
                prefs.startMealPlanningOnboarding()
                welcome = true
            }
        }
    }
    val pending by remember(prefs) { prefs.observeStartupPending() }.collectAsState(initial = false)
    val finished = hasRecords || monitoring
    LaunchedEffect(pending, finished) {
        if (pending && finished) prefs.finishStartup()
    }
    val canOpen = merchants.any { it.merchant.supplyMode.groupBuyActivityEntry() is GroupBuyActivityEntry.Allowed }
    return FirstSteps(
        welcome && !completed, pending && !finished,
        if (canOpen) AppRoutes.newGroupActivity() else AppRoutes.newMerchant(SupplyMode.CAMPUS_GROUP_MEAL),
        configure = { value ->
            scope.launch {
                runCatching {
                    prefs.updateMealPlanningPreferences(value)
                    prefs.beginStartup()
                }.onFailure { showMessage(it.message ?: "保存首页设置失败") }
            }
        },
        skip = { scope.launch { prefs.completeMealPlanningOnboarding() } },
        dismiss = { scope.launch { prefs.finishStartup() } },
    )
}

@Composable
internal fun pendingReceiptContent(
    activities: List<GroupBuyActivity>,
    orders: List<GroupBuyOrder>,
    imported: Set<String>,
    names: Map<String, String>,
    repository: GroupBuyOrderRepository,
    message: (String) -> Unit,
    open: (String) -> Unit,
): (@Composable () -> Unit)? {
    val scope = rememberCoroutineScope()
    val entries = remember(activities, orders, imported, names) {
        val online = activities.filter { it.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY }.associateBy { it.id }
        orders.mapNotNull { order -> online[order.activityId]?.let { it to order } }
    }
    if (entries.isEmpty()) return null
    val todayEpochDay = remember { com.campuseats.core.SystemClock() }.today().toEpochDay()
    fun classify(activity: GroupBuyActivity, order: GroupBuyOrder) =
        entry(activity, order, names, imported, todayEpochDay)
    val pendingShipment = entries
        .filter { (_, order) -> order.fulfillmentState(imported, todayEpochDay) == OrderFulfillmentState.PENDING_SHIPMENT }
        .map { (activity, order) -> classify(activity, order) }
    val inTransit = entries
        .filter { (_, order) -> order.fulfillmentState(imported, todayEpochDay) == OrderFulfillmentState.IN_TRANSIT }
        .map { (activity, order) -> classify(activity, order) }
    val awaiting = entries
        .filter { (_, order) -> order.awaitingPantryImport(imported) }
        .map { (activity, order) -> classify(activity, order) }
    if (pendingShipment.isEmpty() && inTransit.isEmpty() && awaiting.isEmpty()) return null
    return {
        PendingReceiptsSection(
            pendingShipment = pendingShipment,
            pendingReceipts = inTransit,
            awaitingImport = awaiting,
            onOpenActivity = open,
            onMarkReceived = { id ->
                scope.launch {
                    runCatching { repository.setReceived(id, true) }
                        .onSuccess { message("已收到货，可在订单详情撤销") }
                        .onFailure { message(it.message ?: "收货失败") }
                }
            },
        )
    }
}

private fun entry(
    activity: GroupBuyActivity,
    order: GroupBuyOrder,
    names: Map<String, String>,
    imported: Set<String>,
    todayEpochDay: Long,
) = PendingReceiptEntry(
    activityId = activity.id,
    orderId = order.id,
    merchantName = names[activity.merchantId] ?: activity.summary,
    summary = activity.summary,
    itemNames = order.items.map { it.name },
    itemCount = order.itemCount,
    notes = order.notes,
    state = order.fulfillmentState(imported, todayEpochDay),
    nextAction = order.nextActionLabel(imported, todayEpochDay),
)
