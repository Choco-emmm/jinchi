package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.campuseats.core.AppContainer
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.FoodArtSource
import com.campuseats.foodart.resolveFoodArt
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.FoodArtPicker
import com.campuseats.ui.components.LocalFoodArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

@Composable
internal fun rememberMerchantArtHistory(container: AppContainer): Map<String, List<String>> =
    remember(container) {
        combine(
            container.groupBuyRepository.observeActivities(),
            container.groupBuyOrderRepository.observeOrders(),
            container.pantryRepository.observeAll(),
            container.mealRecordRepository.observeAllRecords(),
        ) { activities, orders, batches, meals ->
            merchantArtHistory(activities.associate { it.id to it.merchantId }, orders, batches, meals)
        }.flowOn(Dispatchers.Default)
    }.collectAsState(initial = emptyMap()).value

internal fun merchantArtHistory(
    merchantByActivity: Map<String, String>,
    orders: List<GroupBuyOrder>,
    batches: List<PantryItem>,
    meals: List<MealRecord>,
): Map<String, List<String>> {
    val history = mutableMapOf<String, MutableList<String>>()
    fun record(merchantId: String?, names: List<String>) {
        if (merchantId.isNullOrBlank()) return
        val distinct = names.distinct()
        // 每笔只投一票。多品名仅在全部指向同一形态时取完整品名，否则仍占分母。
        val name = distinct.singleOrNull() ?: distinct.firstOrNull()?.takeIf {
            distinct.map { resolveFoodArt(FoodArtInput(item = it, merchantId = merchantId)).type }
                .distinct().singleOrNull() != null
        }
        history.getOrPut(merchantId) { mutableListOf() }.add(name.orEmpty())
    }

    val imported = batches.groupBy { it.sourceOrderId?.takeIf(String::isNotBlank) }.toMutableMap()
    val screenshots = imported.remove(null).orEmpty().groupBy {
        it.merchantId to it.sourceScreenshotHash?.takeIf(String::isNotBlank)
    }
    for ((source, stock) in screenshots) {
        val (merchantId, hash) = source
        if (hash == null) stock.forEach { record(merchantId, listOf(it.itemName)) }
        else record(merchantId, stock.map { it.itemName })
    }
    for (order in orders) {
        val merchantId = merchantByActivity[order.activityId] ?: continue
        val stock = imported.remove(order.id).orEmpty().filter { it.merchantId == merchantId }
        val names = order.items.map { it.name }
        record(merchantId, names.ifEmpty { stock.map { it.itemName } })
    }
    // 原订单已删除时，同一来源留下的多个批次仍只代表一次购买。
    for (stock in imported.values) {
        record(stock.map { it.merchantId }.distinct().singleOrNull(), stock.map { it.itemName })
    }
    meals.forEach { record(it.merchantId, it.itemNames) }
    return history
}

@Composable
internal fun MerchantArt(
    profile: MerchantProfile,
    size: Dp,
    history: List<String>,
    editable: Boolean = false,
    monogramFallback: Boolean = false,
) {
    val merchant = profile.merchant
    val input = FoodArtInput(
        merchantId = merchant.id,
        merchant = merchant.name,
        aliases = merchant.aliases,
        history = history,
        merchantView = true,
    )
    if (editable) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            FoodArtImage(input, Modifier.size(size))
            FoodArtPicker(input)
        }
    } else if (monogramFallback && LocalFoodArt.current.resolve(input).source == FoodArtSource.FALLBACK) {
        val name = merchant.name.trim().ifEmpty { "店" }
        Surface(
            modifier = Modifier.size(size).clearAndSetSemantics {},
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(name.substring(0, name.offsetByCodePoints(0, 1)), style = MaterialTheme.typography.titleMedium)
            }
        }
    } else {
        FoodArtImage(input, Modifier.size(size))
    }
}
