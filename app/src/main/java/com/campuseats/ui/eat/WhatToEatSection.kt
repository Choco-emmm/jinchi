package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.PantryItem
import com.campuseats.storage.Place
import com.campuseats.storage.SupplyMode

/**
 * 今日行动台第 ④ 区「下一顿吃什么」独立宿主：
 * [FoodPoster] 展示当前牌，[EatDecisionSection] 负责首抽、空态与轮次结束。
 * 卡底「AI 帮我选」打开独立底部面板（[AiChooseSheet]），承载 AI 每日推荐。
 *
 * 本餐条件只作用于翻牌选店；打开面板与换牌都不发起模型请求，主动提交才沿用当前授权与
 * 模型配置。全局候选池规则长期生效，放在「我的 → 推荐候选池规则」。
 */
@Composable
fun WhatToEatSection(
    recommendations: List<Recommendation>,
    groups: List<CustomGroup>,
    filters: RecommendationFilters,
    merchants: List<MerchantProfile>,
    onFiltersChange: (RecommendationFilters) -> Unit,
    onLaunch: (MerchantProfile) -> Unit,
    onOpenMerchant: (String) -> Unit,
    onAddMerchant: () -> Unit,
    onOpenMerchantList: () -> Unit,
    dailySection: @Composable () -> Unit,
    targetMealLabel: String,
    onEatPantry: (PantryItem) -> Unit = {},
    onOpenPoolRules: (() -> Unit)? = null,
    state: MealDeck = remember { MealDeck() },
    alternatives: List<Pair<String, String?>> = emptyList(),
    dishAlternatives: List<DishAlternative> = emptyList(),
    onFlip: () -> Unit = {},
    onKeep: (Recommendation) -> Unit = {},
    onRemoveAlternative: (Pair<String, String?>) -> Unit = {},
    onRemoveDishAlternative: (DishAlternative) -> Unit = {},
    onChooseDishAlternative: (DishAlternative) -> Unit = {},
    onSaveDishMerchant: (DishAlternative) -> Unit = {},
    onOpenDish: ((String, String?) -> Unit)? = null,
    onOpenCanteen: (String) -> Unit = {},
    canteenPlaces: List<Place> = emptyList(),
    onOpenCanteenPlace: (String) -> Unit = {},
    defaultCanteenIds: Set<String> = emptySet(),
    targetSlotLabel: String? = null,
    onSaveDefaultCanteens: ((Set<String>) -> Unit)? = null,
    nowEpochMillis: Long = Long.MIN_VALUE,
    onAskAiForAlternatives: (List<Recommendation>, (Pair<String, String?>?) -> Unit) -> Unit = { _, done -> done(null) },
    onSession: (String) -> Unit = {},
    onReviewSession: (String) -> Unit = onSession,
    pickupLocations: Map<String, String> = emptyMap(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    targetSelector: (@Composable () -> Unit)? = null,
    onAskAi: (() -> Unit)? = null,
    aiConfigured: Boolean = true,
    targetEpochDay: Long? = null,
    mealSlot: MealSlot? = null,
    sessionStore: FlipSessionStore = FlipSessionStore.process,
) {
    val target = if (targetEpochDay != null && mealSlot != null) {
        targetEpochDay to mealSlot
    } else {
        homeFlipTarget(targetMealLabel, targetSlotLabel, nowEpochMillis, zone)
    }
    val deck = remember(sessionStore, target, state) {
        if (target == null) state else {
            if (state.sessionKey == null) state.filters = filters
            sessionStore.deck(target.first, target.second, state)
        }
    }
    val activeFilters = if (target == null) filters else deck.chosenFilters ?: deck.filters
    LaunchedEffect(deck, filters, activeFilters) {
        if (activeFilters != filters) onFiltersChange(activeFilters)
    }
    var showAiSheet by remember(deck) { mutableStateOf(false) }
    val askAi: () -> Unit = onAskAi ?: { showAiSheet = true }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("what_to_eat_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        key(deck) {
            val cards = if (filters == activeFilters) recommendations else emptyList()
            val eligible = cards.eligibleFlipCards(nowEpochMillis)
            val pool = eligible.filter {
                when {
                    deck.pantryOnly -> it.pantryItem != null
                    deck.source == null -> true
                    else -> it.pantryItem == null && it.profile.merchant.supplyMode == deck.source
                }
            }
            var receivedPool by remember(activeFilters) { mutableStateOf(false) }
            LaunchedEffect(pool, eligible, cards, activeFilters, filters) {
                if (filters != activeFilters || (cards.isEmpty() && !receivedPool)) return@LaunchedEffect
                receivedPool = true
                deck.reconcile(pool, eligible)
            }
            var tentative by remember { mutableStateOf<Pair<String, String?>?>(null) }
            val shown = deck.history.getOrNull(deck.cursor)
            val current = pool.firstOrNull { it.key == shown?.key }
            // Keep the existing initial draw, empty state and round summary.
            if (shown == null) {
                EatDecisionSection(
                    recommendations = cards,
                    state = deck,
                    alternatives = alternatives,
                    dishAlternatives = dishAlternatives,
                    onFlip = onFlip,
                    onKeep = onKeep,
                    onRemoveAlternative = onRemoveAlternative,
                    onRemoveDishAlternative = onRemoveDishAlternative,
                    onChooseDishAlternative = onChooseDishAlternative,
                    onSaveDishMerchant = onSaveDishMerchant,
                    onOpenDish = onOpenDish,
                    onOpenCanteen = onOpenCanteen,
                    canteenPlaces = canteenPlaces,
                    onOpenCanteenPlace = onOpenCanteenPlace,
                    defaultCanteenIds = defaultCanteenIds,
                    targetSlotLabel = targetSlotLabel,
                    onSaveDefaultCanteens = onSaveDefaultCanteens,
                    nowEpochMillis = nowEpochMillis,
                    onAskAiForAlternatives = onAskAiForAlternatives,
                    onSession = onSession,
                    onReviewSession = onReviewSession,
                    pickupLocations = pickupLocations,
                    weighted = true,
                    zone = zone,
                    groups = groups,
                    filters = activeFilters,
                    merchants = merchants,
                    onFiltersChange = {
                        if (target != null) deck.chosenFilters = it
                        deck.filters = it
                        onFiltersChange(it)
                    },
                    onLaunch = onLaunch,
                    onOpenMerchant = onOpenMerchant,
                    onAddMerchant = onAddMerchant,
                    onOpenMerchantList = onOpenMerchantList,
                    onEatPantry = onEatPantry,
                    onOpenPoolRules = onOpenPoolRules,
                    targetSelector = targetSelector,
                    onAskAi = askAi,
                    aiConfigured = aiConfigured,
                )
            } else if (current != null) {
                targetSelector?.invoke()
                val saved = (alternatives + deck.kept.map { it.key }).distinct()
                var comparing by remember { mutableStateOf(false) }
                var loading by remember { mutableStateOf(false) }
                var result by remember { mutableStateOf<Pair<String, String?>?>(null) }

                var stockDetail by remember { mutableStateOf<PantryItem?>(null) }
                fun remove(id: Pair<String, String?>) {
                    deck.kept = deck.kept.filterNot { it.key == id }
                    onRemoveAlternative(id)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    PosterFilters(deck, activeFilters, groups, canteenPlaces, onOpenPoolRules,
                        onSaveDefaultCanteens, onOpenCanteenPlace) {
                        if (target != null) deck.chosenFilters = it
                        deck.filters = it
                        onFiltersChange(it)
                    }
                    TextButton({ comparing = true }, Modifier.testTag("meal_compare_alternatives")) {
                        Text("本餐备选 ${saved.size + dishAlternatives.size}")
                    }
                }
                FoodPoster(
                    card = current,
                    slot = target?.second ?: mealSlot ?: MealSlot.entries.find { it.displayName == targetSlotLabel },
                    fact = current.flipFactReason(nowEpochMillis, zone),
                    onDetail = {
                        val stock = current.pantryItem
                        val activity = current.activityId
                        when {
                            stock != null -> stockDetail = stock
                            activity != null -> onReviewSession(activity)
                            else -> onOpenMerchant(current.profile.merchant.id)
                        }
                    },
                    onNext = {
                        onFlip()
                        deck.nextPoster(pool)
                    },
                    onAskAi = askAi,
                    onChoose = { tentative = current.key },
                )
                stockDetail?.let { stock ->
                    AlertDialog(
                        onDismissRequest = { stockDetail = null },
                        title = { Text(stock.itemName) },
                        text = { Text("${stock.storageType.displayName} · 剩余 ${stock.quantity}${stock.unit}") },
                        confirmButton = { TextButton({ stockDetail = null }) { Text("关闭") } },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val compact = PaddingValues(horizontal = 2.dp, vertical = 8.dp)
                    TextButton({ deck.cursor-- }, Modifier.testTag("eat_previous_button_top"), contentPadding = compact,
                        enabled = deck.cursor > 0) { Text("上一张") }
                    val kept = current.key in saved
                    val label = if (kept) "已留备选" else "留备选"
                    TextButton(
                        onClick = {
                            if (kept) remove(current.key) else {
                                deck.kept += current
                                deck.recordNewAlternative()
                                onKeep(current)
                            }
                        },
                        contentPadding = compact,
                        modifier = Modifier.testTag("eat_keep_button").semantics { contentDescription = label },
                    ) { Text(label) }
                    TextButton({ deck.reset() }, Modifier.testTag("meal_reshuffle_button"), contentPadding = compact) { Text("重新洗牌") }
                }
                if (current.profile.merchant.venueKind == OnSiteKind.CANTEEN) {
                    TextButton({ onOpenCanteen(current.profile.merchant.id) },
                        Modifier.testTag("eat_open_canteen_picker")) { Text("按档口选菜") }
                }
                if (comparing) {
                    val valid = validMealAlternatives(saved, cards, nowEpochMillis)
                    MealAlternativeComparisonDialog(
                        alternatives = valid,
                        savedCount = saved.size + dishAlternatives.size,
                        unavailableKeys = saved.filter { id -> valid.none { it.key == id } },
                        merchantNames = merchants.associate { it.merchant.id to it.merchant.name } +
                            cards.associate { it.profile.merchant.id to it.merchantName },
                        pickupLocations = pickupLocations,
                        zone = zone,
                        aiLoading = loading,
                        aiResult = result,
                        onAskAi = {
                            loading = true
                            onAskAiForAlternatives(valid) {
                                result = it
                                loading = false
                            }
                        },
                        onDismissAiResult = { result = null },
                        onRemove = { remove(it.key) },
                        onRemoveKey = ::remove,
                        onOpenMerchant = onOpenMerchant,
                        onReviewSession = onReviewSession,
                        onChoose = {
                            tentative = it.key
                            comparing = false
                        },
                        onClose = { comparing = false },
                        dishAlternatives = dishAlternatives,
                        onRemoveDishAlternative = onRemoveDishAlternative,
                        onChooseDishAlternative = onChooseDishAlternative,
                        onSaveDishMerchant = onSaveDishMerchant,
                        onOpenDish = onOpenDish,
                        aiConfigured = aiConfigured,
                    )
                }
            }
            eligible.firstOrNull { it.key == tentative }?.let { pick ->
                TextButton({ tentative = null }, Modifier.testTag("flip_tentative")) {
                    Text("暂定 · ${pick.merchantName}　撤销")
                }
            }
        }
    }
    if (showAiSheet) {
        AiChooseSheet(targetMealLabel = targetMealLabel, onDismiss = { showAiSheet = false }) {
            dailySection()
        }
    }
}

@Composable
private fun PosterFilters(
    deck: MealDeck,
    filters: RecommendationFilters,
    groups: List<CustomGroup>,
    places: List<Place>,
    onRules: (() -> Unit)?,
    onSave: ((Set<String>) -> Unit)?,
    onPlace: (String) -> Unit,
    change: (RecommendationFilters) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var rules by remember { mutableStateOf(false) }
    fun applyScope(next: RecommendationFilters = filters) {
        expanded = false
        deck.reset()
        if (next != filters) change(next)
    }
    Box {
        TextButton({ expanded = true }, Modifier.testTag("meal_conditions_toggle")) { Text("调整条件") }
        DropdownMenu(expanded, { expanded = false }, Modifier.testTag("meal_conditions_panel")) {
            listOf("熟悉", "均衡", "尝新").forEach { label ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    deck.preference = label
                    applyScope()
                })
            }
            listOf(null, SupplyMode.DELIVERY, SupplyMode.CAMPUS_GROUP_MEAL).forEach { mode ->
                DropdownMenuItem(text = { Text(mode?.displayName ?: "全部来源") }, onClick = {
                    deck.pantryOnly = false
                    deck.source = mode
                    applyScope()
                })
            }
            DropdownMenuItem(text = { Text("只看囤货") }, onClick = {
                deck.pantryOnly = true
                deck.source = null
                applyScope()
            })
            DropdownMenuItem(text = { Text("全部类型") }, onClick = { applyScope(filters.copy(venueKind = null)) })
            OnSiteKind.entries.forEach { kind ->
                DropdownMenuItem(text = { Text(kind.displayName) },
                    onClick = { applyScope(filters.copy(venueKind = kind)) })
            }
            if (filters.canteenPlaceIds.isNotEmpty()) {
                DropdownMenuItem(text = { Text("全部食堂") },
                    onClick = { applyScope(filters.copy(canteenPlaceIds = emptySet())) })
            }
            places.forEach { place ->
                val ids = filters.canteenPlaceIds
                val selected = place.id in ids
                DropdownMenuItem(text = { Text(if (selected) "✓ ${place.name}" else place.name) }, onClick = {
                    applyScope(filters.copy(canteenPlaceIds = if (selected) ids - place.id else ids + place.id))
                })
                DropdownMenuItem(text = { Text("查看${place.name}") }, onClick = {
                    expanded = false
                    onPlace(place.id)
                })
            }
            if (onSave != null && places.isNotEmpty()) {
                DropdownMenuItem(text = { Text("设为本餐次默认食堂") }, onClick = {
                    expanded = false
                    onSave(filters.canteenPlaceIds)
                })
            }
            DropdownMenuItem(text = { Text("全部分组") }, onClick = { applyScope(filters.copy(groupId = null)) })
            groups.forEach { group ->
                DropdownMenuItem(text = { Text("#${group.name}") },
                    onClick = { applyScope(filters.copy(groupId = group.id)) })
            }
            DropdownMenuItem(text = { Text("全部印象") }, onClick = { applyScope(filters.copy(stance = null)) })
            MerchantStance.entries.filterNot { it == MerchantStance.AVOID }.forEach { stance ->
                DropdownMenuItem(text = { Text(stance.displayName) },
                    onClick = { applyScope(filters.copy(stance = stance)) })
            }
            if (onRules != null) DropdownMenuItem(text = { Text("推荐候选池规则") }, onClick = {
                expanded = false
                onRules()
            })
            DropdownMenuItem(text = { Text("翻牌规则") }, onClick = {
                expanded = false
                rules = true
            })
        }
    }
    if (rules) DeckRulesSheet(onDismiss = { rules = false })
}
