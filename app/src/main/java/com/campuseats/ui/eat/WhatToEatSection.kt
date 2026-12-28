package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.Place

/**
 * 今日行动台第 ④ 区「下一顿吃什么」独立宿主：
 * 上半区是本餐目标餐次、备选入口与本地翻牌决策卡（[EatDecisionSection]）；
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
            EatDecisionSection(
                recommendations = if (filters == activeFilters) recommendations else emptyList(),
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
        }
    }
    if (showAiSheet) {
        AiChooseSheet(targetMealLabel = targetMealLabel, onDismiss = { showAiSheet = false }) {
            dailySection()
        }
    }
}
