package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem

/**
 * 今日行动台第 ④ 区「下一顿吃什么」独立宿主：
 * 上半区是本餐条件与本地翻牌决策卡（[EatDecisionSection]），
 * 下半区是独立的 AI 每日推荐（[dailySection]）。
 *
 * 两者关系固定且只在界面上说明，不再额外挂「规则」或「让 AI 帮这餐排牌」入口：
 * 本餐条件只作用于翻牌选店；AI 帮我选使用长期饮食偏好与自己的需求输入框。
 * 全局候选池规则长期生效，放在「我的 → 推荐候选池规则」，并在本餐条件面板提供直达入口。
 */
@Composable
fun WhatToEatSection(
    targetLabel: String = "下一顿",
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
    state: MealDeck = androidx.compose.runtime.remember { MealDeck() },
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
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("what_to_eat_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "$targetLabel 吃什么",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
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
        )
        dailySection()
    }
}