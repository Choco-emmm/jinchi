package com.campuseats.storage

import com.campuseats.storage.db.CatalogImport

/** 单品详情里的一条用餐历史。 */
data class DishMealHistory(
    val recordId: String,
    val merchantId: String?,
    val merchantName: String?,
    val stall: String?,
    val eatenAtEpochMillis: Long?,
    val mealSlot: MealSlot?,
    val paidPriceCents: Long?,
    val sentiment: MealSentiment?,
    val reviewNote: String?,
)

/** 单品详情里的一条个人评价（来自含该单品的用餐记录）。 */
data class DishReview(
    val sentiment: MealSentiment?,
    val note: String,
    val merchantName: String?,
    val eatenAtEpochMillis: Long?,
)

/** 单品详情里的一条囤货 / 购买历史（来自同名囤货条目）。 */
data class DishPantryHistory(
    val itemId: String,
    val itemName: String,
    val quantity: Int,
    val unit: String,
    val storageType: PantryStorageType,
    val merchantId: String?,
    val merchantName: String?,
    val sourceLabel: String?,
    val referencePriceCents: Long?,
    val inStock: Boolean,
)

/**
 * 菜品 / 商品独立详情（B06）：全部由导入与日常记录聚合得出，不要求逐项手动建档，
 * 仅浏览不会写入任何业务数据。
 */
data class DishDetail(
    val dishName: String,
    val merchantId: String?,
    val merchantName: String?,
    /** 可选挂靠的场所 ID（食堂或档口）；未关联商家时可直接锚定场所。 */
    val placeId: String? = null,
    val canteen: String?,
    val floor: String?,
    val stall: String?,
    val sourceLabel: String?,
    val locationText: String?,
    val referencePriceCents: Long?,
    val pricedRecordCount: Int,
    val targetPriceNote: String?,
    val tags: List<TrackedItemTag>,
    val reviews: List<DishReview>,
    val mealHistory: List<DishMealHistory>,
    val pantryHistory: List<DishPantryHistory>,
    val stockQuantity: Int,
    val lastEatenAtEpochMillis: Long?,
) {
    val recordCount: Int get() = mealHistory.size
    val hasMerchant: Boolean get() = !merchantId.isNullOrBlank()

    /** 来源：优先同校清单 / 私人来源说明，其次商家名，再次本人记录。 */
    val sourceText: String
        get() = sourceLabel?.takeIf { it.isNotBlank() }
            ?: merchantName?.takeIf { it.isNotBlank() }
            ?: "我的记录"

    val hasAnyEvidence: Boolean
        get() = mealHistory.isNotEmpty() || pantryHistory.isNotEmpty() || tags.isNotEmpty()

    fun toAlternative(day: Long, slot: MealSlot, nowEpochMillis: Long): DishAlternative = DishAlternative(
        day = day,
        slot = slot,
        dishName = dishName,
        merchantId = merchantId,
        merchantName = merchantName,
        placeId = placeId,
        canteen = canteen,
        floor = floor,
        stall = stall,
        referencePriceCents = referencePriceCents,
        sourceLabel = sourceLabel,
        createdAtEpochMillis = nowEpochMillis,
    )
}

/**
 * 从导入与日常记录聚合单品详情：同名匹配忽略首尾空白与大小写。
 * 不读写数据库、不改偏好；视图层只读调用。
 */
object DishDetailComposer {
    private fun matchesName(candidate: String, dishName: String): Boolean =
        candidate.trim().equals(dishName.trim(), ignoreCase = true)

    fun compose(
        dishName: String,
        merchantId: String?,
        records: List<MealRecord>,
        trackedItems: List<TrackedItem>,
        pantryItems: List<PantryItem>,
        merchants: List<MerchantProfile>,
        catalogImports: List<CatalogImport> = emptyList(),
    ): DishDetail {
        val target = dishName.trim()
        val profileById = merchants.associateBy { it.merchant.id }
        val recordsInScope = records
            .filter { merchantId.isNullOrBlank() || it.merchantId == merchantId }
            .filter { record -> record.itemNames.any { matchesName(it, target) } }
            .orderedTimedThenUntimed()
        val trackedInScope = trackedItems
            .filter { merchantId.isNullOrBlank() || it.merchantId == merchantId }
            .filter { matchesName(it.itemName, target) }
        val pantryInScope = pantryItems
            .filter { item -> matchesName(item.itemName, target) }
            .filter { item -> merchantId.isNullOrBlank() || item.merchantId == merchantId }
            .sortedWith(
                compareByDescending<PantryItem> { !it.isDepleted }
                    .thenByDescending { it.updatedAtEpochMillis },
            )

        // 来源商家：显式指定优先，其次最近用餐记录、关注单品、囤货条目。
        val resolvedMerchantId = merchantId?.takeIf { it.isNotBlank() }
            ?: recordsInScope.firstNotNullOfOrNull { it.merchantId }
            ?: trackedInScope.firstOrNull()?.merchantId
            ?: pantryInScope.firstNotNullOfOrNull { it.merchantId }
        val profile = resolvedMerchantId?.let(profileById::get)
        val merchant = profile?.merchant

        val recordStall = recordsInScope.firstNotNullOfOrNull {
            it.stall?.trim()?.takeIf(String::isNotEmpty)
        }
        val resolvedPlaceId = recordsInScope.firstNotNullOfOrNull {
            it.placeId?.trim()?.takeIf(String::isNotEmpty)
        }
        val canteen = merchant?.canteen?.trim()?.takeIf(String::isNotEmpty)
        val floor = merchant?.floor?.trim()?.takeIf(String::isNotEmpty)
        val stall = merchant?.stall?.trim()?.takeIf(String::isNotEmpty) ?: recordStall
        val locationText = buildList {
            merchant?.school?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            merchant?.campus?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            canteen?.let(::add)
            floor?.let(::add)
            stall?.let(::add)
            merchant?.name?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
        }.distinct().joinToString(" · ").takeIf { it.isNotBlank() }

        val catalogSource = profile?.merchant?.id?.let { id ->
            catalogImports
                .filter { it.merchantId == id }
                .maxByOrNull { it.contentVersion }
        }?.let { imported ->
            "同校清单《${imported.name}》" + imported.author.trim()
                .takeIf { it.isNotEmpty() }
                ?.let { " · $it" }
                .orEmpty()
        }
        val pantrySource = pantryInScope.firstNotNullOfOrNull {
            it.sourceLabel?.trim()?.takeIf(String::isNotEmpty)
        }
        val sourceLabel = catalogSource ?: pantrySource

        val pricedRecords = recordsInScope.filter { it.paidPriceCents != null }
        val referencePriceCents = pricedRecords.firstOrNull()?.paidPriceCents
            ?: pantryInScope.firstNotNullOfOrNull { it.referencePriceCents }
        val targetPriceNote = trackedInScope.firstNotNullOfOrNull {
            it.targetPriceNote?.trim()?.takeIf(String::isNotEmpty)
        }

        val reviews = recordsInScope.mapNotNull { record ->
            val note = record.reviewNote?.trim().orEmpty()
            if (record.sentiment == null && note.isEmpty()) {
                null
            } else {
                DishReview(
                    sentiment = record.sentiment,
                    note = note,
                    merchantName = record.merchantId?.let { profileById[it]?.merchant?.name }
                        ?: record.merchantNameSnapshot,
                    eatenAtEpochMillis = record.eatenAtEpochMillis,
                )
            }
        }

        val mealHistory = recordsInScope.map { record ->
            DishMealHistory(
                recordId = record.id,
                merchantId = record.merchantId,
                merchantName = record.merchantId?.let { profileById[it]?.merchant?.name }
                    ?: record.merchantNameSnapshot,
                stall = record.stall?.trim()?.takeIf(String::isNotEmpty) ?: stall,
                eatenAtEpochMillis = record.eatenAtEpochMillis,
                mealSlot = record.mealSlot,
                paidPriceCents = record.paidPriceCents,
                sentiment = record.sentiment,
                reviewNote = record.reviewNote,
            )
        }

        val pantryHistory = pantryInScope.map { item ->
            DishPantryHistory(
                itemId = item.id,
                itemName = item.itemName,
                quantity = item.quantity,
                unit = item.unit,
                storageType = item.storageType,
                merchantId = item.merchantId,
                merchantName = item.merchantId?.let { profileById[it]?.merchant?.name },
                sourceLabel = item.sourceLabel,
                referencePriceCents = item.referencePriceCents,
                inStock = !item.isDepleted,
            )
        }

        return DishDetail(
            dishName = target,
            merchantId = profile?.merchant?.id,
            merchantName = merchant?.name,
            placeId = resolvedPlaceId,
            canteen = canteen,
            floor = floor,
            stall = stall,
            sourceLabel = sourceLabel,
            locationText = locationText,
            referencePriceCents = referencePriceCents,
            pricedRecordCount = pricedRecords.size,
            targetPriceNote = targetPriceNote,
            tags = trackedInScope.map { it.tag }.distinct(),
            reviews = reviews,
            mealHistory = mealHistory,
            pantryHistory = pantryHistory,
            stockQuantity = pantryInScope.filter { !it.isDepleted }.sumOf { it.quantity },
            lastEatenAtEpochMillis = recordsInScope.mapNotNull { it.eatenAtEpochMillis }.maxOrNull(),
        )
    }
}