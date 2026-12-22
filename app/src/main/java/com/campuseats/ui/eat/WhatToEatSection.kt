package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import kotlinx.coroutines.launch

/**
 * 今日行动台第 ④ 区「下一顿吃什么」独立宿主：
 * 上半区是本餐目标餐次、备选入口与本地翻牌决策卡（[EatDecisionSection]），
 * 下半区是独立的 AI 每日推荐（[dailySection]）。
 *
 * 本餐条件只作用于翻牌选店；卡底「AI 帮我选」先定位到既有的 AI 推荐入口，
 * 换牌本身不发起模型请求。全局候选池规则长期生效，放在「我的 → 推荐候选池规则」。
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
    onEatPantry: (PantryItem) -> Unit = {},
    onOpenPoolRules: (() -> Unit)? = null,
    state: MealDeck = remember { MealDeck() },
    alternatives: List<Pair<String, String?>> = emptyList(),
    onFlip: () -> Unit = {},
    onKeep: (Recommendation) -> Unit = {},
    onRemoveAlternative: (Pair<String, String?>) -> Unit = {},
    nowEpochMillis: Long = Long.MIN_VALUE,
    onAskAiForAlternatives: (List<Recommendation>, (Pair<String, String?>?) -> Unit) -> Unit = { _, done -> done(null) },
    onSession: (String) -> Unit = {},
    onReviewSession: (String) -> Unit = onSession,
    pickupLocations: Map<String, String> = emptyMap(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    targetSelector: (@Composable () -> Unit)? = null,
    onAskAi: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val dailyAnchor = remember { BringIntoViewRequester() }
    val askAi: () -> Unit = onAskAi ?: {
        scope.launch { dailyAnchor.bringIntoView() }
        Unit
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("what_to_eat_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EatDecisionSection(
            recommendations = recommendations,
            state = state,
            alternatives = alternatives,
            onFlip = onFlip,
            onKeep = onKeep,
            onRemoveAlternative = onRemoveAlternative,
            nowEpochMillis = nowEpochMillis,
            onAskAiForAlternatives = onAskAiForAlternatives,
            onSession = onSession,
            onReviewSession = onReviewSession,
            pickupLocations = pickupLocations,
            weighted = true,
            zone = zone,
            groups = groups,
            filters = filters,
            merchants = merchants,
            onFiltersChange = onFiltersChange,
            onLaunch = onLaunch,
            onOpenMerchant = onOpenMerchant,
            onAddMerchant = onAddMerchant,
            onOpenMerchantList = onOpenMerchantList,
            onEatPantry = onEatPantry,
            onOpenPoolRules = onOpenPoolRules,
            targetSelector = targetSelector,
            onAskAi = askAi,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(dailyAnchor)
                .testTag("daily_recommendation_anchor"),
        ) {
            dailySection()
        }
    }
}