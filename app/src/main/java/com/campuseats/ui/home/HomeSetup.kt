package com.campuseats.ui.home

import androidx.compose.runtime.*
import com.campuseats.core.AppContainer
import com.campuseats.storage.*
import com.campuseats.ui.AppRoutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal data class FirstSteps(
    val welcome: Boolean,
    val next: Boolean,
    val groupRoute: String,
    val configure: () -> Unit,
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
): FirstSteps {
    val prefs = container.preferencesRepository
    val welcome by produceState(false, container, completed) {
        value = false
        if (!completed) {
            val existing = container.merchantRepository.observeAllMerchants().first().isNotEmpty() ||
                container.groupBuyRepository.getAllActivities().isNotEmpty() ||
                container.mealRecordRepository.observeAllRecords().first().isNotEmpty() ||
                container.pantryRepository.observeAll().first().isNotEmpty()
            if (existing) prefs.completeMealPlanningOnboarding() else value = true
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
        configure = { if (welcome && !completed) scope.launch { prefs.beginStartup() } },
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
    val entries = remember(activities, orders, imported) {
        val online = activities.filter { it.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY }.associateBy { it.id }
        orders.filter { it.awaitsReceipt(imported) }.mapNotNull { order -> online[order.activityId]?.let { it to order } }
    }
    if (entries.isEmpty()) return null
    return {
        PendingReceipts(entries, names, open) { id ->
            scope.launch {
                runCatching { repository.setReceived(id, true) }
                    .onSuccess { message("已收到货，可在订单详情撤销") }
                    .onFailure { message(it.message ?: "收货失败") }
            }
        }
    }
}
