package com.campuseats.ui.groupbuy

import com.campuseats.storage.inflightLines
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.campuseats.core.Money
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.PantryImportRow
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PantryZoneHistory
import com.campuseats.storage.purchasePrices
import com.campuseats.storage.purchaseShares
import com.campuseats.ui.pantry.PantryScreenshotImportDialog
import com.campuseats.ui.pantry.rememberPantryHistory

@Composable
fun OrderPantryImportDialog(
    order: GroupBuyOrder,
    merchantId: String,
    merchantName: String,
    todayEpochDay: Int,
    alreadyImported: Boolean,
    onDismiss: () -> Unit,
    onConfirm: suspend (List<PantryItemDraft>) -> Unit,
    existingItems: List<PantryItem> = emptyList(),
    zoneHistory: PantryZoneHistory? = null,
) {
    // 子表单只在首次组合时读取 initialRows，先等温区和批次一起就绪。
    val history = zoneHistory ?: rememberPantryHistory(existingItems) ?: return
    val prices = order.purchasePrices()
    val shares = order.purchaseShares()
    // 已从本单入库的批次按品名汇总，供入库前核对；只读展示，不回写订单。
    val lines = order.inflightLines(existingItems)
    val rows = order.items.mapIndexed { index, item ->
        val line = lines[index]
        val ordered = line.quantity
        val already = line.imported
        val unimported = if (order.receivedCount > 0) line.awaitingImport else ordered - already
        PantryImportRow(
            name = item.name,
            orderRowIndex = index,
            allocatedPaidCents = shares?.get(index)?.paidCents,
            quantityText = unimported.coerceAtLeast(0).toString(),
            unit = "份",
            priceText = Money.formatYuanPlain(prices[index]),
            purchasedText = ordered.toString(),
            storageType = history.zone(merchantId, item.name)
                ?: history.defaultZone(PantryStorageType.FREEZER),
            alreadyStockedQuantity = already,
        )
    }
    key(order, merchantId, lines) {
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
}
