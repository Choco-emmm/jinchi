package com.campuseats.campus

import androidx.room.withTransaction
import com.campuseats.core.AppContainer
import com.campuseats.storage.*
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.update.AppVersion
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal val foodCode = Regex("I[A-Za-z0-9_-]{22}")

@Serializable
internal enum class FoodShareKind { DISH, STALL, BAKERY, RETAIL }

@Serializable
internal data class SharedFood(
    val kind: FoodShareKind, val name: String, val merchant: String? = null,
    val school: String? = null, val campus: String? = null, val canteen: String? = null,
    val floor: String? = null, val stall: String? = null,
    val priceCents: Long? = null, val reason: String = "", val art: String? = null,
    /** 随单品自动带入的公开团购摘要，不含群名或联系方式。 */
    val groupBuyInfo: String = "",
) {
    val location get() = listOfNotNull(school, campus, canteen, floor, stall, merchant)
        .filter(String::isNotBlank).distinct().joinToString(" · ")

    fun alternative(day: Long, slot: MealSlot, now: Long): DishAlternative {
        require(kind == FoodShareKind.DISH)
        return DishAlternative(
            day, slot, name, merchantName = merchant, canteen = canteen, floor = floor, stall = stall,
            referencePriceCents = priceCents, sourceLabel = location.ifBlank { "朋友分享" },
            createdAtEpochMillis = now, sourceKey = location.ifBlank { null },
        )
    }
}

@Serializable
internal data class FoodPreview(
    val items: List<SharedFood>, val created: Long, val expires: Long,
    val schemaVersion: Int, val senderAppVersion: AppVersion,
)

internal suspend fun CampusListService.foodPreview(code: String, confirming: Boolean = false): FoodPreview {
    require(foodCode.matches(code))
    val response = post(if (confirming) "shares/deliver" else "shares/preview",
        buildJsonObject { put("code", code) }, null)
    val preview = Json.decodeFromJsonElement<FoodPreview>(response)
    if (preview.schemaVersion != RULE_PACK_VERSION || preview.senderAppVersion.code > AppVersion.current.code) {
        throw CampusServiceError(426, "upgrade_required")
    }
    require(preview.items.size in 1..30 && preview.items.all { it.name.isNotBlank() })
    return preview
}

internal suspend fun AppContainer.saveSharedStall(item: SharedFood) = database.withTransaction {
    require(item.kind == FoodShareKind.STALL && item.stall == item.name)
    val places = placeRepository.allPlaces()
    val parents = places.filter { it.kind == PlaceKind.CANTEEN && it.name == item.canteen &&
        it.school == item.school && it.campus == item.campus }
    require(parents.size <= 1) { "有多个同名食堂，请先核对校区。" }
    val parent = parents.singleOrNull() ?: placeRepository.upsert(
        PlaceDraft(name = checkNotNull(item.canteen), kind = PlaceKind.CANTEEN, school = item.school, campus = item.campus),
    )
    val stalls = places.filter { it.parentCanteenId == parent.id && it.name == item.name && it.floor == item.floor }
    require(stalls.size <= 1) { "有多个同名档口，请先核对位置。" }
    stalls.singleOrNull() ?: placeRepository.upsert(
        PlaceDraft(name = item.name, kind = PlaceKind.STALL, floor = item.floor, parentCanteenId = parent.id,
            school = item.school, campus = item.campus),
    )
}

internal suspend fun AppContainer.wantSharedFood(item: SharedFood, existingId: String?, target: String?) =
    database.withTransaction {
        require(item.kind == FoodShareKind.RETAIL || item.kind == FoodShareKind.BAKERY)
        val merchant = if (existingId == null) {
            val name = checkNotNull(item.merchant)
            require(database.merchantDao().getAllMerchants().none { it.name == name && it.deletedAtEpochMillis == null }) {
                "已有同名商家，请先选择本机商家。"
            }
            merchantRepository.createQuickMerchant(name,
                if (item.kind == FoodShareKind.RETAIL) SupplyMode.RETAIL_BRAND else SupplyMode.ONLINE_BAKERY)
        } else requireNotNull(merchantRepository.getMerchant(existingId))
        val id = merchant.merchant.id
        val existing = database.trackedItemDao().getByMerchantAndName(id, item.name)
        require(existing?.tag != TrackedItemTag.AVOID) { "你已将该单品标为避雷，保留原设置。" }
        trackedItemRepository.upsert(TrackedItemDraft(
            merchantId = id, itemName = item.name, tag = existing?.tag ?: TrackedItemTag.WANT_TO_TRY,
            targetPriceNote = target?.takeIf(String::isNotBlank) ?: existing?.targetPriceNote,
        ))
    }
