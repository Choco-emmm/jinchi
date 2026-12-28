package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.foodart.FoodArtInput
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.ui.components.FoodArtImage

@Composable
internal fun ActivityFoodArt(
    activity: GroupBuyActivity?,
    orders: List<GroupBuyOrder> = emptyList(),
    modifier: Modifier = Modifier.size(36.dp),
) {
    // 只取本场首个完整品名。没有订单时沿用翻牌的本场摘要，不借用商家代表图。
    val item = orders.asSequence()
        .filter { activity == null || it.activityId == activity.id }
        .flatMap { it.items.asSequence() }
        .firstOrNull { it.name.isNotBlank() }
    FoodArtImage(
        input = FoodArtInput(
            merchantId = activity?.merchantId?.takeIf { it.isNotBlank() },
            item = item?.name.orEmpty(),
            dish = if (item == null) activity?.summary.orEmpty() else "",
        ),
        modifier = modifier,
    )
}
