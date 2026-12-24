package com.campuseats.storage

import com.campuseats.core.Money
import com.campuseats.order.OrderPrefill

/**
 * 囤货截图批量录入对话框中可勾选 / 微调的单行商品草稿。
 * 温区、生产日期与到期日逐件独立保留，批量操作只作用于勾选行。
 */
data class PantryImportRow(
    val selected: Boolean = true,
    val name: String,
    val quantityText: String,
    val unit: String,
    val priceText: String,
    val storageType: PantryStorageType,
    val producedOn: Int? = null,
    val expiresOn: Int? = null,
    val note: String = "",
    val reminder: String = PantryItem.DEFAULT_REMINDER_DAYS_BEFORE.toString(),
    val life: String = "",
    val months: Boolean = false,
    val purchasedText: String = "",
    val priceIsTotal: Boolean = false,
    val orderRowIndex: Int? = null,
    val allocatedPaidCents: Long? = null,
    val sourceScreenshotHash: String? = null,
    val recognizedSpec: String? = null,
    /** 该商品已从本单入库的数量（只读核对用）；null 表示尚未入库。 */
    val alreadyStockedQuantity: Int? = null,
)

/**
 * 识别结果按商品逐行预填：品名 / 实收数量 / 单位 / 参考单价进表单；
 * 价格看不清或缺失时留空，绝不编造单价。
 */
fun pantryImportRowsFromPrefill(
    prefill: OrderPrefill,
    defaultStorageType: PantryStorageType = PantryStorageType.FRIDGE,
): List<PantryImportRow> = prefill.items.map { item ->
    PantryImportRow(
        name = item.name,
        recognizedSpec = item.recognizedSpec,
        quantityText = item.quantity.coerceAtLeast(1).toString(),
        unit = "份",
        priceText = if (item.unitPriceCents > 0) Money.formatYuanPlain(item.unitPriceCents) else "",
        storageType = defaultStorageType,
    )
}

/**
 * 调整入库数量时同步修正总价模式下的购买总份数：
 * 例如按 1 份 ¥25 切到「按商品总价填写」后，再把入库数量加到 4 份，购买总份数应跟随为 4，
 * 否则会卡在「购买总份数不能少于入库数量」；从 4 份减到 1 份时仍保留购买总份数 4 用于折算单价。
 */
fun PantryImportRow.withQuantityText(text: String): PantryImportRow {
    val nextQty = text.trim().toIntOrNull()
    val originalPurchased = purchasedText.trim().toIntOrNull()
    val synced = priceIsTotal && originalPurchased != null && nextQty != null && nextQty > originalPurchased
    return if (synced) copy(quantityText = text, purchasedText = nextQty.toString()) else copy(quantityText = text)
}

/**
 * 批量入库前校验：只收录勾选行；返回待写入草稿与逐条错误信息。
 * 校验期不写库，全部通过后由仓储在单个事务内整体写入；取消或校验失败都不产生囤货条目。
 */
fun buildPantryImportDrafts(
    merchantId: String?,
    rows: List<PantryImportRow>,
): Pair<List<PantryItemDraft>, List<String>> {
    val drafts = mutableListOf<PantryItemDraft>()
    val errors = mutableListOf<String>()
    rows.forEachIndexed { index, row ->
        if (!row.selected) return@forEachIndexed
        val cleanedName = row.name.trim()
        val qty = row.quantityText.trim().toIntOrNull()
        val purchased = row.purchasedText.ifBlank { row.quantityText }.trim().toIntOrNull()
        val price = Money.parseYuanToCents(row.priceText)
        val days = row.reminder.trim().toIntOrNull()
        val life = row.life.trim().toIntOrNull()
        val expiry = row.expiresOn ?: if (row.producedOn != null && life != null && life in 1..9999) {
            expiryFromProducedOn(row.producedOn, life, row.months)
        } else null
        when {
            cleanedName.isEmpty() -> errors += "第 ${index + 1} 条品名不能为空"
            qty == null || qty <= 0 -> errors += "第 ${index + 1} 条入库数量需大于 0"
            days == null || days !in 1..30 -> errors += "第 ${index + 1} 条提醒需为 1 至 30 天"
            row.life.isNotBlank() && (life == null || life !in 1..9999 || row.producedOn == null) ->
                errors += "第 ${index + 1} 条请填写生产日期和有效保质期"
            expiry != null && row.producedOn != null && expiry < row.producedOn -> errors += "第 ${index + 1} 条到期日早于生产日期"
            purchased == null || purchased < qty -> errors += "第 ${index + 1} 条购买总份数不能少于入库数量"
            row.priceText.isNotBlank() && (price == null || price < 0) -> errors += "第 ${index + 1} 条单价有误"
            else -> drafts += PantryItemDraft(
                merchantId = merchantId,
                sourceScreenshotHash = row.sourceScreenshotHash,
                recognizedSpec = row.recognizedSpec,
                itemName = cleanedName,
                quantity = qty,
                purchasedQuantity = purchased,
                allocatedPaidCents = row.allocatedPaidCents ?: when {
                    price == null -> null
                    row.priceIsTotal -> price
                    price <= Long.MAX_VALUE / purchased -> price * purchased
                    else -> null
                },
                unit = row.unit.trim().ifEmpty { "份" },
                storageType = row.storageType,
                producedOnEpochDay = row.producedOn,
                expiresOnEpochDay = expiry,
                note = row.note.trim().ifEmpty { null },
                reminderDaysBefore = days,
                referencePriceCents = if (row.priceIsTotal && price != null) {
                    allocatePurchase(listOf(PurchaseLine(purchased, price)), price)?.single()?.unitCents
                } else price,
            )
        }
    }
    if (rows.none { it.selected }) errors += "请至少勾选一个入库商品"
    return (if (errors.isEmpty()) drafts else emptyList<PantryItemDraft>()) to errors
}
