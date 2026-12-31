package com.campuseats.ui.lists

import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.campus.containsFavorite
import com.campuseats.campus.privateListRecommendation
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MenuItem
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.PLACE_ENTRY_SUPPLY_MODE
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackFilter
import com.campuseats.storage.backup.RulePackMerchant
import java.util.Locale
import java.util.UUID

/**
 * 「添加推荐」页面的数据来源（C03 / C24）。
 *
 * 收藏与最近吃过复用商家、场所及单品的勾选状态。
 * 编码为显式稳定字符串常量，不使用 `::class.simpleName`。
 */
enum class AddRecommendationSource(val code: String, val label: String) {
    MERCHANTS("MERCHANTS", "商家"),
    PLACES("PLACES", "场所与档口"),
    MENU_ITEMS("MENU_ITEMS", "现有单品"),
    MANUAL("MANUAL", "手写未建档"),
    FAVORITES("FAVORITES", "我的收藏"),
    RECENT("RECENT", "最近吃过");

    companion object {
        fun fromCode(raw: String?): AddRecommendationSource =
            entries.firstOrNull { it.code == raw } ?: MERCHANTS
    }
}

/** 待加入的手写未建档条目。 */
data class ManualRecommendationEntry(
    val id: String = UUID.randomUUID().toString(),
    val kind: String = ListRecommendation.KIND_ITEM,
    val name: String,
    val merchantOrPlace: String = "",
    val priceText: String = "",
    val reason: String = "",
    /** 默认 false：仅写入当前私人食单草稿，勾选后才额外保存到本机商家库。 */
    val saveToLocalMerchantLibrary: Boolean = false,
) {
    fun toListRecommendation(): ListRecommendation {
        val trimmedName = name.trim()
        val trimmedLocation = merchantOrPlace.trim()
        return ListRecommendation(
            id = id,
            kind = if (kind == ListRecommendation.KIND_PLACE) ListRecommendation.KIND_PLACE else ListRecommendation.KIND_ITEM,
            name = trimmedName,
            merchantName = if (kind == ListRecommendation.KIND_ITEM) trimmedLocation else "",
            placeName = if (kind == ListRecommendation.KIND_PLACE) trimmedLocation else "",
            priceText = priceText.trim(),
            reason = reason.trim(),
        )
    }
}

/** 确认加入后的应用结果。 */
data class AddRecommendationResult(
    val updatedDraft: CampusListDraft,
    val addedCount: Int,
    /** 仅包含用户显式勾选「同时保存到本机商家库」的手写条目。 */
    val merchantsToSaveToLibrary: List<ManualRecommendationEntry>,
)

/**
 * 「添加推荐」页面的纯状态模型。
 *
 * 所有筛选条件（[searchQuery]、[supplyModeFilter]、[stanceFilter]、[placeKindFilter]、[includeArchived]）
 * 与跨来源勾选集合（[selectedMerchantIds]、[selectedPlaceIds]、[selectedMenuItemIds]、[selectedManualEntryIds]）
 * 严格分离：切换标签页或修改搜索/筛选绝不丢失任何已选条目。
 */
data class AddRecommendationState(
    val existingDraft: CampusListDraft,
    val catalog: RulePackCatalog? = null,
    val places: List<Place> = emptyList(),
    val menuItems: List<MenuItem> = emptyList(),
    val activeSource: AddRecommendationSource = AddRecommendationSource.MERCHANTS,
    val searchQuery: String = "",
    val supplyModeFilter: SupplyMode? = null,
    val stanceFilter: MerchantStance? = null,
    val includeArchived: Boolean = false,
    val placeKindFilter: PlaceKind? = null,
    val selectedMerchantIds: Set<String> = emptySet(),
    val selectedPlaceIds: Set<String> = emptySet(),
    val selectedMenuItemIds: Set<String> = emptySet(),
    val manualEntries: List<ManualRecommendationEntry> = emptyList(),
    val selectedManualEntryIds: Set<String> = emptySet(),
    val favorites: List<FavoriteMenuItem> = emptyList(),
    val records: List<MealRecord> = emptyList(),
    val selectedFavoriteIds: Set<String> = emptySet(),
    val groupBuyInfoByMerchant: Map<String, String> = emptyMap(),
) {
    private val existingPlaceIds: Set<String> by lazy {
        buildSet {
            existingDraft.merchants.values.forEach { merchant ->
                if (merchant.isPlaceEntry) merchant.placeId?.takeIf { it.isNotBlank() }?.let(::add)
            }
            existingDraft.recommendations.forEach { rec ->
                if (rec.kind == ListRecommendation.KIND_PLACE) rec.sourcePlaceId?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
    }

    private val existingMenuItemIds: Set<String> by lazy {
        buildSet {
            existingDraft.recommendations.forEach { rec ->
                rec.sourceMenuItemId?.takeIf { it.isNotBlank() }?.let(::add)
                if (rec.id.startsWith(MENU_ITEM_REC_ID_PREFIX)) {
                    add(rec.id.removePrefix(MENU_ITEM_REC_ID_PREFIX))
                }
            }
        }
    }

    private val existingMerchantPlaceKeys: Set<String> by lazy {
        existingDraft.merchants.keys
    }

    private val placeById: Map<String, Place> by lazy {
        places.associateBy { it.id }
    }

    private val merchantNameById: Map<String, String> by lazy {
        buildMap {
            catalog?.choices.orEmpty().forEach { put(it.id, it.merchant.name) }
            existingDraft.merchants.forEach { (id, m) -> putIfAbsent(id, m.name) }
        }
    }

    /** 复用 [RulePackFilter] 与 [RulePackCatalog.filterChoices] 完成商家名 / 别名检索与筛选。 */
    fun merchantFilter(): RulePackFilter = RulePackFilter(
        query = searchQuery,
        supplyMode = supplyModeFilter,
        stance = stanceFilter,
        includeArchived = includeArchived,
    )

    fun visibleMerchants(): List<RulePackChoice> =
        catalog?.filterChoices(merchantFilter()).orEmpty()

    fun visiblePlaces(): List<Place> {
        val query = searchQuery.trim()
        return places.filter { place ->
            if (placeKindFilter != null && place.kind != placeKindFilter) return@filter false
            if (query.isEmpty()) return@filter true
            val parentName = place.parentCanteenId?.let { placeById[it]?.name }.orEmpty()
            place.name.contains(query, ignoreCase = true) ||
                place.aliases.any { it.contains(query, ignoreCase = true) } ||
                parentName.contains(query, ignoreCase = true) ||
                place.stallNumber.orEmpty().contains(query, ignoreCase = true)
        }
    }

    fun visibleMenuItems(): List<MenuItem> {
        val query = searchQuery.trim()
        return menuItems.filter { item ->
            if (query.isEmpty()) return@filter true
            val merchantName = merchantNameById[item.merchantId].orEmpty()
            item.name.contains(query, ignoreCase = true) ||
                item.aliases.any { it.contains(query, ignoreCase = true) } ||
                merchantName.contains(query, ignoreCase = true)
        }
    }

    fun visibleManualEntries(): List<ManualRecommendationEntry> {
        val query = searchQuery.trim()
        if (query.isEmpty()) return manualEntries
        return manualEntries.filter { entry ->
            entry.name.contains(query, ignoreCase = true) ||
                entry.merchantOrPlace.contains(query, ignoreCase = true) ||
                entry.reason.contains(query, ignoreCase = true)
        }
    }

    fun parentCanteenName(place: Place): String? =
        place.parentCanteenId?.let { placeById[it]?.name }

    fun merchantNameFor(item: MenuItem): String =
        merchantNameById[item.merchantId].orEmpty()

    fun placeNameFor(item: MenuItem): String =
        item.placeId?.let { placeById[it]?.name }.orEmpty()

    fun isMerchantInDraft(choice: RulePackChoice): Boolean =
        choice.id in existingMerchantPlaceKeys || choice.id in savedMerchantIds

    private val savedMerchantIds by lazy {
        favorites.filter { it.workId == "local:merchant" && existingDraft.containsFavorite(it) }
            .mapTo(mutableSetOf()) { it.recommendationId }
    }

    fun isPlaceInDraft(place: Place): Boolean =
        place.id in existingMerchantPlaceKeys ||
            place.id in existingPlaceIds ||
            existingDraft.merchants.values.any { it.isPlaceEntry && it.placeId == place.id }

    fun isMenuItemInDraft(item: MenuItem): Boolean =
        item.id in existingMenuItemIds

    fun isManualEntryInDraft(entry: ManualRecommendationEntry): Boolean {
        val key = normalizedManualKey(entry.toListRecommendation())
        return existingDraft.recommendations.any {
            it.id == entry.id || normalizedManualKey(it) == key
        }
    }

    /** 当前待加入总项数（跨全部来源累计，不含已在食单中的重复项）。 */
    fun pendingCount(): Int {
        val merchantCount = visibleOrSelectedMerchantChoices().size
        val placeCount = places.count { it.id in selectedPlaceIds && !isPlaceInDraft(it) }
        val itemCount = menuItems.count { it.id in selectedMenuItemIds && !isMenuItemInDraft(it) }
        val manualCount = manualEntries.count { it.id in selectedManualEntryIds && !isManualEntryInDraft(it) }
        return merchantCount + placeCount + itemCount + manualCount + selectedFavoriteIds.size
    }

    private fun visibleOrSelectedMerchantChoices(): List<RulePackChoice> =
        catalog?.choices.orEmpty().filter { it.id in selectedMerchantIds && !isMerchantInDraft(it) }

    fun toggleMerchant(choiceId: String): AddRecommendationState {
        val choice = catalog?.choices?.firstOrNull { it.id == choiceId } ?: return this
        if (isMerchantInDraft(choice)) return this
        val next = if (choiceId in selectedMerchantIds) selectedMerchantIds - choiceId else selectedMerchantIds + choiceId
        return copy(selectedMerchantIds = next)
    }

    fun togglePlace(placeId: String): AddRecommendationState {
        val place = places.firstOrNull { it.id == placeId } ?: return this
        if (isPlaceInDraft(place)) return this
        val next = if (placeId in selectedPlaceIds) selectedPlaceIds - placeId else selectedPlaceIds + placeId
        return copy(selectedPlaceIds = next)
    }

    fun toggleMenuItem(itemId: String): AddRecommendationState {
        val item = menuItems.firstOrNull { it.id == itemId } ?: return this
        if (isMenuItemInDraft(item)) return this
        val next = if (itemId in selectedMenuItemIds) selectedMenuItemIds - itemId else selectedMenuItemIds + itemId
        return copy(selectedMenuItemIds = next)
    }

    fun toggleManualEntry(entryId: String): AddRecommendationState {
        val entry = manualEntries.firstOrNull { it.id == entryId } ?: return this
        if (isManualEntryInDraft(entry)) return this
        val next = if (entryId in selectedManualEntryIds) selectedManualEntryIds - entryId else selectedManualEntryIds + entryId
        return copy(selectedManualEntryIds = next)
    }

    fun addManualEntry(entry: ManualRecommendationEntry): AddRecommendationState {
        val trimmed = entry.copy(
            name = entry.name.trim(),
            merchantOrPlace = entry.merchantOrPlace.trim(),
            priceText = entry.priceText.trim(),
            reason = entry.reason.trim(),
        )
        if (trimmed.name.isEmpty()) return this
        val nextEntries = manualEntries + trimmed
        val nextSelected = if (isManualEntryInDraft(trimmed)) {
            selectedManualEntryIds
        } else {
            selectedManualEntryIds + trimmed.id
        }
        return copy(manualEntries = nextEntries, selectedManualEntryIds = nextSelected)
    }

    fun removeManualEntry(entryId: String): AddRecommendationState = copy(
        manualEntries = manualEntries.filterNot { it.id == entryId },
        selectedManualEntryIds = selectedManualEntryIds - entryId,
    )

    fun setManualEntrySaveToLibrary(entryId: String, save: Boolean): AddRecommendationState = copy(
        manualEntries = manualEntries.map {
            if (it.id == entryId) it.copy(saveToLocalMerchantLibrary = save) else it
        },
    )

    /** 「全选当前结果」：仅勾选当前来源 + 当前筛选下可见且尚未在食单中的条目。 */
    fun selectAllVisible(): AddRecommendationState = when (activeSource) {
        AddRecommendationSource.FAVORITES, AddRecommendationSource.RECENT -> setPersonalSelection(true)
        AddRecommendationSource.MERCHANTS -> {
            val ids = visibleMerchants().filterNot(::isMerchantInDraft).map { it.id }
            copy(selectedMerchantIds = selectedMerchantIds + ids)
        }
        AddRecommendationSource.PLACES -> {
            val ids = visiblePlaces().filterNot(::isPlaceInDraft).map { it.id }
            copy(selectedPlaceIds = selectedPlaceIds + ids)
        }
        AddRecommendationSource.MENU_ITEMS -> {
            val ids = visibleMenuItems().filterNot(::isMenuItemInDraft).map { it.id }
            copy(selectedMenuItemIds = selectedMenuItemIds + ids)
        }
        AddRecommendationSource.MANUAL -> {
            val ids = visibleManualEntries().filterNot(::isManualEntryInDraft).map { it.id }
            copy(selectedManualEntryIds = selectedManualEntryIds + ids)
        }
    }

    /** 「取消当前选择」：仅取消当前来源 + 当前筛选下可见条目的勾选，不影响其他来源或被筛选隐藏的已选项。 */
    fun clearVisibleSelection(): AddRecommendationState = when (activeSource) {
        AddRecommendationSource.FAVORITES, AddRecommendationSource.RECENT -> setPersonalSelection(false)
        AddRecommendationSource.MERCHANTS -> {
            val ids = visibleMerchants().map { it.id }.toSet()
            copy(selectedMerchantIds = selectedMerchantIds - ids)
        }
        AddRecommendationSource.PLACES -> {
            val ids = visiblePlaces().map { it.id }.toSet()
            copy(selectedPlaceIds = selectedPlaceIds - ids)
        }
        AddRecommendationSource.MENU_ITEMS -> {
            val ids = visibleMenuItems().map { it.id }.toSet()
            copy(selectedMenuItemIds = selectedMenuItemIds - ids)
        }
        AddRecommendationSource.MANUAL -> {
            val ids = visibleManualEntries().map { it.id }.toSet()
            copy(selectedManualEntryIds = selectedManualEntryIds - ids)
        }
    }

    /**
     * 将全部跨来源待选项合并进草稿副本，严格去重：
     * - 商家 / 场所写入 [CampusListDraft.merchants]（场所保留 `placeId`、`placeKind`、`parentCanteenId`）
     * - 单品写入 [CampusListDraft.recommendations]，同时把已建档的所属商家补挂到 [CampusListDraft.merchants]
     * - 手写条目写入 [CampusListDraft.recommendations]
     * - 手写条目默认不触发本机商家库写入，仅勾选了 `saveToLocalMerchantLibrary` 的条目会出现在返回值列表中
     */
    fun applyToDraft(draft: CampusListDraft = existingDraft): AddRecommendationResult {
        val nextMerchants = LinkedHashMap(draft.merchants)
        val nextRecs = draft.recommendations.toMutableList()
        val existingRecIds = nextRecs.mapTo(mutableSetOf()) { it.id }
        val existingRecMenuIds = nextRecs.mapNotNullTo(mutableSetOf()) { it.sourceMenuItemId }
        val existingRecManualKeys = nextRecs.mapTo(mutableSetOf()) { normalizedManualKey(it) }
        val existingDraftPlaceIds = nextMerchants.values
            .mapNotNullTo(mutableSetOf()) { if (it.isPlaceEntry) it.placeId else null }

        var addedCount = 0

        // 1. 商家
        catalog?.choices.orEmpty()
            .filter { it.id in selectedMerchantIds }
            .forEach { choice ->
                if (choice.id !in nextMerchants) {
                    nextMerchants[choice.id] = choice.merchant
                    addedCount++
                }
            }

        // 2. 场所与档口（保留 placeKind / parentCanteenId）
        places
            .filter { it.id in selectedPlaceIds }
            .forEach { place ->
                if (place.id !in nextMerchants && place.id !in existingDraftPlaceIds) {
                    nextMerchants[place.id] = place.toRulePackMerchant(parentCanteenName(place))
                    existingDraftPlaceIds += place.id
                    addedCount++
                }
            }

        // 3. 现有单品：推荐记入 recommendations，所属商家补挂到 merchants（线上团购等也属于商家）。
        val choicesById = catalog?.choices.orEmpty().associateBy { it.id }
        menuItems
            .filter { it.id in selectedMenuItemIds }
            .forEach { item ->
                val merchantChoice = choicesById[item.merchantId]
                if (merchantChoice != null && item.merchantId !in nextMerchants) {
                    nextMerchants[item.merchantId] = merchantChoice.merchant
                }
                val recId = "$MENU_ITEM_REC_ID_PREFIX${item.id}"
                if (recId !in existingRecIds && item.id !in existingRecMenuIds) {
                    nextRecs += ListRecommendation(
                        id = recId,
                        kind = ListRecommendation.KIND_ITEM,
                        name = item.name.trim(),
                        merchantName = merchantNameFor(item),
                        placeName = placeNameFor(item),
                        priceText = formatReferencePrice(item.referencePriceCents),
                        reason = "",
                        sourceMenuItemId = item.id,
                        sourcePlaceId = item.placeId,
                        sourceMerchantId = item.merchantId,
                        supplyMode = merchantChoice?.merchant?.supplyMode?.takeIf { it.isNotBlank() },
                        groupBuyInfo = groupBuyInfoByMerchant[item.merchantId].orEmpty(),
                    )
                    existingRecIds += recId
                    existingRecMenuIds += item.id
                    addedCount++
                }
            }

        // 4. 手写未建档条目
        val toSaveToLibrary = mutableListOf<ManualRecommendationEntry>()
        manualEntries
            .filter { it.id in selectedManualEntryIds }
            .forEach { entry ->
                val rec = entry.toListRecommendation()
                if (rec.name.isNotEmpty()) {
                    val key = normalizedManualKey(rec)
                    if (rec.id !in existingRecIds && key !in existingRecManualKeys) {
                        nextRecs += rec
                        existingRecIds += rec.id
                        existingRecManualKeys += key
                        addedCount++
                        if (entry.saveToLocalMerchantLibrary) {
                            toSaveToLibrary += entry
                        }
                    }
                }
            }

        // 仅独立的公开快照走此分支。本机收藏已合入相应的商家、场所、单品集合。
        if (selectedFavoriteIds.isNotEmpty()) {
            favorites.forEach { favorite ->
                val rec = favorite.privateListRecommendation().let { base ->
                    if (base.groupBuyInfo.isNotBlank()) base
                    else base.copy(
                        groupBuyInfo = base.sourceMerchantId?.let(groupBuyInfoByMerchant::get).orEmpty(),
                    )
                }
                if (rec.id in selectedFavoriteIds && !draft.containsFavorite(favorite) && existingRecIds.add(rec.id)) {
                    nextRecs += rec
                    addedCount++
                }
            }
        }

        return AddRecommendationResult(
            updatedDraft = draft.copy(
                merchants = nextMerchants,
                recommendations = nextRecs,
            ),
            addedCount = addedCount,
            merchantsToSaveToLibrary = toSaveToLibrary,
        )
    }

    companion object {
        const val MENU_ITEM_REC_ID_PREFIX = "menu-item:"

        private fun normalizedManualKey(rec: ListRecommendation): String =
            listOf(rec.kind, rec.name, rec.merchantName, rec.placeName)
                .joinToString("|") { it.trim().lowercase(Locale.ROOT) }
    }
}

fun Place.toRulePackMerchant(parentCanteenName: String? = null): RulePackMerchant =
    RulePackMerchant(
        name = name.trim(),
        supplyMode = PLACE_ENTRY_SUPPLY_MODE,
        aliases = aliases,
        canteen = if (isStall) parentCanteenName?.trim()?.takeIf { it.isNotEmpty() } else if (isCanteen) name.trim() else null,
        floor = floor?.trim()?.takeIf { it.isNotEmpty() },
        stall = if (isStall) name.trim() else null,
        entryKind = ENTRY_KIND_PLACE,
        placeId = id,
        placeKind = kind.code,
        parentCanteenId = parentCanteenId,
    )

fun formatReferencePrice(priceCents: Long?): String {
    if (priceCents == null || priceCents < 0L) return ""
    val yuan = priceCents / 100L
    val cents = priceCents % 100L
    return if (cents == 0L) {
        "${yuan}元"
    } else {
        String.format(Locale.ROOT, "%d.%02d元", yuan, cents)
    }
}
