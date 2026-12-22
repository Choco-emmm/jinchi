package com.campuseats.ui.groupbuy

import androidx.compose.runtime.Composable
import com.campuseats.core.Money
import com.campuseats.storage.purchasePrices
import com.campuseats.storage.purchaseShares
import com.campuseats.storage.PantryImportRow
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryStorageType
import com.campuseats.ui.pantry.PantryScreenshotImportDialog
import com.campuseats.storage.GroupBuyOrder

@Composable
fun OrderPantryImportDialog(
    order: GroupBuyOrder,
    merchantId: String,
    merchantName: String,
    todayEpochDay: Int,
    alreadyImported: Boolean,
    onDismiss: () -> Unit,
    onConfirm: suspend (List<PantryItemDraft>) -> Unit,
) {
    val prices = order.purchasePrices()
    val shares = order.purchaseShares()
    val rows = order.items.mapIndexed { index, item ->
        PantryImportRow(
            name = item.name,
            orderRowIndex = index,
            allocatedPaidCents = shares?.get(index)?.paidCents,
            quantityText = item.quantity.coerceAtLeast(1).toString(),
            unit = "份",
            priceText = Money.formatYuanPlain(prices[index]),
            purchasedText = item.quantity.coerceAtLeast(1).toString(),
            storageType = PantryStorageType.FREEZER,
        )
    }
    PantryScreenshotImportDialog(
        merchants = emptyList(),
        todayEpochDay = todayEpochDay,
        recognition = null,
        photoPort = null,
        visionDecision = null,
        onOpenAiSettings = {},
        onDismiss = onDismiss,
        onConfirm = { drafts -> onConfirm(drafts.map { it.copy(sourceOrderId = order.id) }) },
        orderMerchantId = merchantId,
        title = if (alreadyImported) "$merchantName · 已入库" else "$merchantName · 收货入库",
        initialRows = rows,
        unallocatedPaidCents = order.totalPaidCents?.takeIf { prices.any { price -> price == null } },
    )
}
