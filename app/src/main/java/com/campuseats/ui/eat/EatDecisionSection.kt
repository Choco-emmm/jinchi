package com.campuseats.ui.eat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.campuseats.R
import com.campuseats.ui.meal.RecentMealsQuickActions
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.recommend.RecommendationReason
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.components.StancePill
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.components.SupplyModePill
import com.campuseats.ui.theme.TABULAR_NUMERALS
import com.campuseats.ui.theme.tabularNumerals

private const val VISIBLE_CARDS_PER_ROUND = 5

class MealDeck {
    internal var sessionKey: Pair<Long, MealSlot>? = null
    internal var queue = FlipQueue()
        private set
    internal var history by mutableStateOf(emptyList<Recommendation>())
    internal var aiOrder by mutableStateOf(emptyList<Pair<String, String?>>())
        private set
    internal var aiReasons by mutableStateOf(emptyMap<Pair<String, String?>, String>())
        private set
    internal fun applyAiOrder(keys: List<Pair<String, String?>>, reasons: Map<Pair<String, String?>, String> = emptyMap()) {
        aiOrder = keys
        aiReasons = reasons.filterKeys { it in keys }.filterValues { it.isNotBlank() }
    }
    internal var cursor by mutableIntStateOf(-1)
    internal var kept by mutableStateOf(emptyList<Recommendation>())
    internal var preference by mutableStateOf("均衡")
    internal var source by mutableStateOf<SupplyMode?>(null)
    internal var pantryOnly by mutableStateOf(false)
    internal var filters by mutableStateOf(RecommendationFilters())
    // A user-selected scope takes precedence over defaults reapplied by a recreated home.
    internal var chosenFilters by mutableStateOf<RecommendationFilters?>(null)
    internal var roundFinished by mutableStateOf(false)
        private set
    internal var roundsWithoutNewAlternatives by mutableIntStateOf(0)
        private set
    internal var guidanceDismissed by mutableStateOf(false)
    internal val seen = mutableSetOf<Pair<String, String?>>()

    internal fun restoreFrom(previous: MealDeck) {
        history = previous.history
        cursor = previous.cursor
        kept = previous.kept
        preference = previous.preference
        source = previous.source
        pantryOnly = previous.pantryOnly
        chosenFilters = previous.chosenFilters
        filters = chosenFilters ?: previous.filters
        roundFinished = previous.roundFinished
        roundsWithoutNewAlternatives = previous.roundsWithoutNewAlternatives
        guidanceDismissed = previous.guidanceDismissed
        newAlternativeAdded = previous.newAlternativeAdded
        seen.addAll(previous.seen)
        applyAiOrder(previous.aiOrder, previous.aiReasons)
        queue = previous.queue
    }

    internal fun finishRound() {
        if (roundFinished) return
        roundFinished = true
        roundsWithoutNewAlternatives = if (newAlternativeAdded) 0 else roundsWithoutNewAlternatives + 1
        newAlternativeAdded = false
    }

    internal fun startNextRound() {
        if (!roundFinished) return
        queue.clear()
        history = emptyList()
        cursor = -1
        roundFinished = false
    }

    internal fun dismissGuidance() {
        guidanceDismissed = true
    }

    private var newAlternativeAdded = false
    internal fun recordNewAlternative() { newAlternativeAdded = true }

    internal fun reset() {
        queue.clear()
        history = emptyList()
        cursor = -1
        roundFinished = false
        applyAiOrder(emptyList())
        newAlternativeAdded = false
        seen.clear()
    }
}

private const val FLIP_TRANSITION_MILLIS = 180

/**
 * 「今天吃什么」大翻牌抽签卡片：
 * 展示商家名、自定义分组、历史参考价与透明推荐理由，支持按分组/商家印象筛选候选池。
 * 本餐条件只作用于这里的本地翻牌；AI 推荐由卡底「AI 帮我选」面板独立承担。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EatDecisionSection(
    recommendations: List<Recommendation>,
    groups: List<CustomGroup>,
    filters: RecommendationFilters,
    merchants: List<MerchantProfile>,
    onFiltersChange: (RecommendationFilters) -> Unit,
    onLaunch: (MerchantProfile) -> Unit,
    onOpenMerchant: (String) -> Unit,
    onAddMerchant: () -> Unit,
    onOpenMerchantList: () -> Unit,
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
    canteenPlaces: List<com.campuseats.storage.Place> = emptyList(),
    onOpenCanteenPlace: (String) -> Unit = {},
    defaultCanteenIds: Set<String> = emptySet(),
    targetSlotLabel: String? = null,
    onSaveDefaultCanteens: ((Set<String>) -> Unit)? = null,
    nowEpochMillis: Long = Long.MIN_VALUE,
    onAskAiForAlternatives: (List<Recommendation>, (Pair<String, String?>?) -> Unit) -> Unit = { _, done -> done(null) },
    onSession: (String) -> Unit = {},
    onReviewSession: (String) -> Unit = onSession,
    pickupLocations: Map<String, String> = emptyMap(),
    weighted: Boolean = false,
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    targetSelector: (@Composable () -> Unit)? = null,
    onAskAi: (() -> Unit)? = null,
    aiConfigured: Boolean = true,
) {
    var index by state::cursor
    var history by state::history
    var showConditions by remember(state) { mutableStateOf(false) }
    var revealConditions by remember(state) { mutableStateOf(false) }
    val conditionsAnchor = remember(state) { BringIntoViewRequester() }
    var comparing by remember(state) { mutableStateOf(false) }
    var compareLoading by remember(state) { mutableStateOf(false) }
    var aiCompareResult by remember(state) { mutableStateOf<Pair<String, String?>?>(null) }
    var pendingPantryEat by remember(state) { mutableStateOf<PantryItem?>(null) }
    var showDeckRules by remember(state) { mutableStateOf(false) }
    val hasPantry = recommendations.any { it.pantryItem != null }
    val eligibleCards = recommendations.eligibleFlipCards(nowEpochMillis)
    val pool = eligibleCards.filter {
        val isPantry = it.pantryItem != null
        val allowedBySource = when {
            state.pantryOnly -> isPantry
            state.source == null -> true
            else -> !isPantry && it.profile.merchant.supplyMode == state.source
        }
        allowedBySource
    }
    val available = pool.filter { item -> history.none { it.key == item.key } }
    val pending = state.queue.choices(available)
    val unseen = pending.filter { it.key !in state.seen }
    val shown = history.getOrNull(index)
    val live = pool.firstOrNull { it.key == shown?.key }
    val current = live ?: shown
    val saved = (alternatives + state.kept.map { it.key }).distinct()
    val haptics = LocalHapticFeedback.current
    fun drawChoice(
        choices: List<Recommendation>,
        priorHistory: List<Recommendation>,
    ): Recommendation {
        val preference = when (state.preference) {
            "熟悉" -> com.campuseats.storage.ExplorationLevel.CAUTIOUS
            "尝新" -> com.campuseats.storage.ExplorationLevel.ADVENTUROUS
            else -> com.campuseats.storage.ExplorationLevel.BALANCED
        }
        return if (weighted || state.preference != "均衡") {
            drawMealCard(choices, priorHistory, state.aiOrder, preference)
        } else {
            state.aiOrder.firstNotNullOfOrNull { key -> choices.find { it.key == key } } ?: choices.first()
        }
    }
    fun next(keep: Boolean = false) {
        onFlip()
        if (keep && live != null && live.key !in saved) {
            state.kept += live
            state.recordNewAlternative()
            onKeep(live)
        }
        if (index >= 0) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        val forward = history.indices.firstOrNull { i -> i > index && pool.any { it.key == history[i].key } }
        if (forward != null) {
            index = forward
            return
        }
        if (state.roundFinished) return
        index = history.size
        if (history.size >= VISIBLE_CARDS_PER_ROUND || available.isEmpty()) {
            state.finishRound()
            return
        }
        val choices = unseen.ifEmpty { pending }
        if (choices.isNotEmpty()) {
            val pick = drawChoice(choices, history)
            history += pick
            state.seen += pick.key
        } else {
            state.finishRound()
        }
    }
    var appliedPreference by remember(state) { mutableStateOf(state.preference) }
    var appliedSource by remember(state) { mutableStateOf(state.source) }
    var appliedPantryOnly by remember(state) { mutableStateOf(state.pantryOnly) }
    var appliedFilters by remember(state) { mutableStateOf(filters) }
    LaunchedEffect(state, state.preference, state.source, state.pantryOnly, filters) {
        val changed = appliedPreference != state.preference || appliedSource != state.source ||
            appliedPantryOnly != state.pantryOnly || appliedFilters != filters
        val onlyCanteenScopeChanged = appliedPreference == state.preference &&
            appliedSource == state.source &&
            appliedPantryOnly == state.pantryOnly &&
            appliedFilters.copy(canteenPlaceIds = filters.canteenPlaceIds) == filters &&
            appliedFilters.canteenPlaceIds != filters.canteenPlaceIds
        appliedPreference = state.preference
        appliedSource = state.source
        appliedPantryOnly = state.pantryOnly
        appliedFilters = filters
        if (changed) {
            state.reset()
            if (!onlyCanteenScopeChanged) showConditions = false
        }
    }
    // 首次展示直接翻出第一张牌，不把用户自动抽出的牌计入「翻牌」动作；筛选/换组/再翻一组后同样自动露出。
    // Home starts collection with an empty placeholder on every remount.
    var receivedPool by remember(state, filters) { mutableStateOf(false) }
    LaunchedEffect(state, recommendations, eligibleCards, pool, history, state.roundFinished, filters) {
        if (state.sessionKey != null) {
            if (recommendations.isEmpty() && !receivedPool) return@LaunchedEffect
            receivedPool = true
            state.reconcile(pool, eligibleCards)
        }
        if (history.isEmpty() && !state.roundFinished && pool.isNotEmpty()) {
            val candidates = state.queue.choices(pool)
            val choices = candidates.filter { it.key !in state.seen }.ifEmpty { candidates }
            val pick = drawChoice(choices, emptyList())
            state.history = listOf(pick)
            state.seen += pick.key
            index = 0
        }
    }
    if (merchants.isEmpty() && recommendations.isEmpty() && history.isEmpty() && saved.isEmpty() && dishAlternatives.isEmpty()) {
        Column {
            RecentMealsQuickActions(merchants, state.sessionKey, dishAlternatives, onOpenMerchant)
            EatEmptyCard("还没有常吃或团餐商家", "录入常点的外卖店或校园团餐，配置首选渠道入口。",
                "添加第一家商家", onAddMerchant, Modifier.testTag("eat_empty_guide"))
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (targetSelector != null || saved.isNotEmpty() || dishAlternatives.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (targetSelector != null) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) { targetSelector() }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                TextButton(
                    onClick = { comparing = true; aiCompareResult = null },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 44.dp).testTag("meal_compare_alternatives"),
                ) {
                    Text("本餐备选 ${saved.size + dishAlternatives.size} ›", fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val legacyCanteens = (merchants + recommendations.map { it.profile })
            .map { it.merchant }
            .distinctBy { it.id }
            .filter {
                it.supplyMode == SupplyMode.ON_SITE &&
                    it.venueKind == OnSiteKind.CANTEEN &&
                    it.placeId == null
            }
            .map { merchant ->
                merchants.firstOrNull { it.merchant.id == merchant.id }
                    ?: recommendations.firstOrNull { it.profile.merchant.id == merchant.id }?.profile
                    ?: com.campuseats.storage.MerchantProfile(merchant, emptyList(), emptyList())
            }
        val canteenOptions = buildList {
            canteenPlaces.forEach { place ->
                add(CanteenScopeOption(id = place.id, name = place.name, isPlace = true))
            }
            val existingIds = canteenPlaces.mapTo(mutableSetOf()) { it.id }
            legacyCanteens.forEach { profile ->
                if (profile.merchant.id !in existingIds) {
                    add(CanteenScopeOption(id = profile.merchant.id, name = profile.merchant.name, isPlace = false))
                }
            }
        }
        val conditions = buildList {
            add(preferenceSummary(state.preference))
            add(when {
                state.pantryOnly -> "只看囤货"
                state.source == SupplyMode.DELIVERY -> "只看外卖"
                state.source == SupplyMode.CAMPUS_GROUP_MEAL -> "只看团餐"
                else -> "全部来源"
            })
            if (filters.canteenPlaceIds.isNotEmpty()) {
                val names = canteenOptions.filter { it.id in filters.canteenPlaceIds }.map { it.name }
                add(if (names.isNotEmpty()) "食堂 ${names.joinToString("、")}" else "已选 ${filters.canteenPlaceIds.size} 个食堂")
            }
            add(groups.find { it.id == filters.groupId }?.let { "分组 #${it.name}" } ?: "全部分组")
            add(filters.stance?.let { "印象 ${it.displayName}" } ?: "全部印象")
        }
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "本餐条件",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        conditions.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("meal_effective_filters"),
                    )
                }
                OutlinedButton(
                    onClick = { showConditions = !showConditions },
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 36.dp).testTag("meal_conditions_toggle"),
                ) { Text(if (showConditions) "收起" else "调整条件") }
            }
        }
        LaunchedEffect(showConditions, revealConditions) {
            if (showConditions && revealConditions) {
                withFrameNanos { }
                conditionsAnchor.bringIntoView()
                revealConditions = false
            }
        }
        fun closeAfterChange() {
            state.dismissGuidance()
            showConditions = false
        }
        fun pickPreference(label: String) {
            if (state.preference == label) return
            state.preference = label
            closeAfterChange()
        }
        fun pickSource(mode: SupplyMode?) {
            if (!state.pantryOnly && state.source == mode) return
            state.pantryOnly = false
            state.source = mode
            closeAfterChange()
        }
        fun pickPantryOnly(enabled: Boolean) {
            if (state.pantryOnly == enabled && (enabled || state.source == null)) return
            state.source = null
            state.pantryOnly = enabled
            closeAfterChange()
        }
        fun pickFilters(next: RecommendationFilters) {
            if (next == filters) return
            if (next.stance != null || next.groupId != null || next.canteenPlaceIds.isNotEmpty()) state.pantryOnly = false
            val onlyCanteenChanged = filters.copy(canteenPlaceIds = next.canteenPlaceIds) == next &&
                filters.canteenPlaceIds != next.canteenPlaceIds
            onFiltersChange(next)
            if (onlyCanteenChanged) {
                state.dismissGuidance()
            } else {
                closeAfterChange()
            }
        }
        if (showConditions) {
            MealConditionsPanel(
                state = state,
                groups = groups,
                filters = filters,
                hasPantry = hasPantry,
                onPreference = ::pickPreference,
                onSource = ::pickSource,
                onPantryOnly = ::pickPantryOnly,
                onFilters = ::pickFilters,
                canteenOptions = canteenOptions,
                defaultCanteenIds = defaultCanteenIds,
                targetSlotLabel = targetSlotLabel,
                onSaveDefaultCanteens = onSaveDefaultCanteens,
                onOpenCanteenOption = { opt ->
                    state.dismissGuidance()
                    showConditions = false
                    if (opt.isPlace) onOpenCanteenPlace(opt.id) else onOpenCanteen(opt.id)
                },
                onOpenPoolRules = onOpenPoolRules?.let { open ->
                    {
                        state.dismissGuidance()
                        showConditions = false
                        open()
                    }
                },
                modifier = Modifier.bringIntoViewRequester(conditionsAnchor),
            )
        }
        val deckEmpty = recommendations.isEmpty() && history.isEmpty() && saved.isEmpty() && dishAlternatives.isEmpty()
        if (!deckEmpty) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "翻牌选店",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { state.reset() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 36.dp).testTag("meal_reshuffle_button"),
                ) { Text("重新洗牌", style = MaterialTheme.typography.labelMedium) }
                IconButton(
                    onClick = { showDeckRules = true },
                    modifier = Modifier.size(44.dp).testTag("eat_deck_rules_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "翻牌规则",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        val awaitingFirstDraw = !deckEmpty && history.isEmpty() && !state.roundFinished && pool.isNotEmpty()
        if (deckEmpty) {
            EatEmptyCard("当前餐次暂无可推荐的商家", "试试其他筛选条件，或添加新店。",
                "去商家管理", onOpenMerchantList, Modifier.testTag("eat_no_recommendation_guide"))
        } else if (awaitingFirstDraw) {
            MerchantDeck {
                Box(Modifier.fillMaxWidth().height(220.dp))
            }
        } else if (history.isEmpty() && pool.isEmpty()) {
            EatEmptyCard("当前餐次暂无可推荐的商家", "试试其他筛选条件，或添加新店。",
                "去商家管理", onOpenMerchantList, Modifier.testTag("eat_no_recommendation_guide"))
        } else if (current == null) {
            Text("这轮翻完了")
            val availableAlternatives = validMealAlternatives(saved, recommendations, nowEpochMillis)
            when (availableAlternatives.size) {
                0 -> Text("还没有可用备选，可以再来一组")
                1 -> Text("已留备选：${availableAlternatives.single().merchantName}")
                else -> Text("已有 ${availableAlternatives.size} 个可用备选，可以集中比较")
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(
                    onClick = { state.startNextRound() },
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("meal_next_round"),
                ) {
                    Text("再翻一组", fontWeight = FontWeight.SemiBold)
                }
                Text(
                    "优先翻本餐还没看过的",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("meal_next_round_hint"),
                )
            }
            if (state.roundsWithoutNewAlternatives >= 2 && !state.guidanceDismissed) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().testTag("meal_temporary_taste_help"),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "连续两轮没有留下备选",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "换个口味或来源试试，仅影响本餐。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    state.dismissGuidance()
                                    revealConditions = true
                                    showConditions = true
                                },
                                modifier = Modifier.testTag("meal_temporary_adjust"),
                            ) { Text("调整本餐条件") }
                            TextButton(
                                onClick = { state.dismissGuidance() },
                                modifier = Modifier.testTag("meal_skip_taste_help"),
                            ) { Text("先不用") }
                        }
                    }
                }
            }
        } else MerchantDeck {
            val currentSaved = live != null && live.key in saved
            fun toggleKeep() {
                val item = live ?: return
                val key = item.key
                if (key in saved) {
                    state.kept = state.kept.filterNot { it.key == key }
                    onRemoveAlternative(key)
                } else {
                    state.kept = state.kept + item
                    state.recordNewAlternative()
                    onKeep(item)
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
            Column(
                modifier = Modifier.pointerInput(current, pool, saved) {
                    var dx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dx = 0f },
                        onDragEnd = {
                            if (dx < -48.dp.toPx()) next()
                            if (dx > 48.dp.toPx() && live != null) next(true)
                        },
                    ) { _, delta -> dx += delta }
                }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (index >= 0) {
                        Text(
                            text = "${index + 1} / ${minOf(VISIBLE_CARDS_PER_ROUND, history.size + available.size)}",
                            style = MaterialTheme.typography.labelSmall.tabularNumerals(),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                .testTag("eat_deck_progress"),
                        )
                    }
                    if (index > 0) {
                        TextButton(
                            onClick = { index-- },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 36.dp).testTag("eat_previous_button_top"),
                        ) { Text("上一张", fontWeight = FontWeight.SemiBold) }
                    }
                    Spacer(Modifier.weight(1f))
                    if (live != null) {
                        IconButton(
                            onClick = { toggleKeep() },
                            modifier = Modifier
                                .size(48.dp)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(24.dp))
                                .testTag("eat_keep_button"),
                        ) {
                            Icon(
                                imageVector = if (currentSaved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = if (currentSaved) "已留备选" else "留备选",
                                tint = if (currentSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                AnimatedContent(
                    targetState = current,
                    transitionSpec = { flipTransition() },
                    label = "eat_recommendation_flip",
                ) { shown ->
                    RecommendationBody(shown, zone, state.aiReasons[shown.key])
                }

                MealDeckActionButtons(
                    canChoose = live != null && (live.activityId != null ||
                        live.profile.merchant.supplyMode == SupplyMode.DELIVERY ||
                        live.pantryItem != null),
                    onNext = { next() },
                    onAskAi = onAskAi,
                    onChoose = {
                        if (live != null) {
                            val pantry = live.pantryItem
                            if (pantry != null) {
                                pendingPantryEat = pantry
                            } else {
                                live.activityId?.let(onSession) ?: onLaunch(live.profile)
                            }
                        }
                    },
                )

                if (live == null) Text(
                    "已失效，仅供回看",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                if (live != null && live.pantryItem == null) TextButton(
                    onClick = { onOpenMerchant(current.profile.merchant.id) },
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("eat_open_merchant_button"),
                ) {
                    Text("详情", fontWeight = FontWeight.SemiBold)
                }
                val isCanteenCard = current.profile.merchant.let {
                    it.supplyMode == SupplyMode.ON_SITE && it.venueKind == OnSiteKind.CANTEEN
                }
                if (live != null && isCanteenCard) TextButton(
                    onClick = { onOpenCanteen(current.profile.merchant.id) },
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("eat_open_canteen_picker"),
                ) {
                    Text("按档口选菜", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        RecentMealsQuickActions(merchants, state.sessionKey, dishAlternatives, onOpenMerchant)

        if (comparing) {
            val valid = validMealAlternatives(saved, recommendations, nowEpochMillis)
            MealAlternativeComparisonDialog(
                alternatives = valid,
                savedCount = saved.size + dishAlternatives.size,
                unavailableKeys = saved.filter { key -> valid.none { it.profile.merchant.id == key.first && it.activityId == key.second } },
                dishAlternatives = dishAlternatives,
                onRemoveDishAlternative = onRemoveDishAlternative,
                onChooseDishAlternative = onChooseDishAlternative,
                onSaveDishMerchant = onSaveDishMerchant,
                onOpenDish = onOpenDish,
                aiConfigured = aiConfigured,
                merchantNames = merchants.associate { it.merchant.id to it.merchant.name } +
                    recommendations.mapNotNull { rec ->
                        rec.pantryItem?.let { pantry ->
                            rec.profile.merchant.id to "囤货·${pantry.itemName}"
                        }
                    }.toMap(),
                pickupLocations = pickupLocations,
                zone = zone,
                aiLoading = compareLoading,
                aiResult = aiCompareResult,
                onAskAi = {
                    compareLoading = true
                    onAskAiForAlternatives(valid) { result ->
                        aiCompareResult = result
                        compareLoading = false
                    }
                },
                onDismissAiResult = { aiCompareResult = null },
                onRemove = { item ->
                    val key = item.profile.merchant.id to item.activityId
                    state.kept = state.kept.filterNot { it.key == key }
                    onRemoveAlternative(key)
                },
                onRemoveKey = { key ->
                    state.kept = state.kept.filterNot { it.key == key }
                    onRemoveAlternative(key)
                },
                onOpenMerchant = onOpenMerchant,
                onReviewSession = onReviewSession,
                onChoose = { item ->
                    val pantry = item.pantryItem
                    if (pantry != null) {
                        comparing = false
                        pendingPantryEat = pantry
                    } else {
                        val activityId = item.activityId
                        if (activityId != null) onSession(activityId)
                        else onLaunch(item.profile)
                    }
                },
                onClose = { comparing = false },
            )
        }
    }
    if (showDeckRules) {
        DeckRulesSheet(onDismiss = { showDeckRules = false })
    }
    pendingPantryEat?.let { pantry ->
        val sourceName = recommendations.firstOrNull { it.pantryItem?.id == pantry.id }
            ?.profile?.merchant?.aliases?.firstOrNull()
        PantryEatConfirmDialog(
            item = pantry,
            todayEpochDay = todayEpochDayFrom(nowEpochMillis, zone),
            sourceName = sourceName,
            onConfirm = {
                pendingPantryEat = null
                onEatPantry(pantry)
            },
            onDismiss = { pendingPantryEat = null },
        )
    }
}

private fun preferenceSummary(preference: String): String = when (preference) {
    "熟悉" -> "熟悉"
    "尝新" -> "尝新"
    else -> "均衡"
}

private data class CanteenScopeOption(
    val id: String,
    val name: String,
    val isPlace: Boolean,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MealConditionsPanel(
    state: MealDeck,
    groups: List<CustomGroup>,
    filters: RecommendationFilters,
    hasPantry: Boolean,
    onPreference: (String) -> Unit,
    onSource: (SupplyMode?) -> Unit,
    onPantryOnly: (Boolean) -> Unit,
    onFilters: (RecommendationFilters) -> Unit,
    canteenOptions: List<CanteenScopeOption> = emptyList(),
    defaultCanteenIds: Set<String> = emptySet(),
    targetSlotLabel: String? = null,
    onSaveDefaultCanteens: ((Set<String>) -> Unit)? = null,
    onOpenCanteenOption: (CanteenScopeOption) -> Unit = {},
    onOpenPoolRules: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag("meal_conditions_panel"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("调整本餐条件", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "仅影响本餐翻牌，不改长期偏好。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("meal_conditions_help"),
            )
            Text("选店倾向", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("熟悉", "均衡", "尝新").forEach { label ->
                    MealFilterChip(
                        selected = state.preference == label,
                        onClick = { onPreference(label) },
                        label = label,
                        modifier = Modifier.testTag("meal_preference_$label"),
                    )
                }
            }
            Text(
                "只调整翻牌顺序，不排除商家",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("来源范围", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MealFilterChip(
                    selected = !state.pantryOnly && state.source == null,
                    onClick = { onSource(null) },
                    label = "全部来源",
                    modifier = Modifier.testTag("meal_source_ALL"),
                )
                MealFilterChip(
                    selected = state.source == SupplyMode.DELIVERY && !state.pantryOnly,
                    onClick = { onSource(SupplyMode.DELIVERY) },
                    label = "只看外卖",
                    modifier = Modifier.testTag("meal_source_DELIVERY"),
                )
                MealFilterChip(
                    selected = !state.pantryOnly && state.source == SupplyMode.CAMPUS_GROUP_MEAL,
                    onClick = { onSource(SupplyMode.CAMPUS_GROUP_MEAL) },
                    label = "只看团餐",
                    modifier = Modifier.testTag("meal_source_CAMPUS_GROUP_MEAL"),
                )
                if (hasPantry) MealFilterChip(
                    selected = state.pantryOnly,
                    onClick = { onPantryOnly(!state.pantryOnly) },
                    label = "只看囤货",
                    modifier = Modifier.testTag("meal_source_PANTRY"),
                )
            }
            // 到店子类型：仅在 ON_SITE 候选内区分食堂 / 普通餐厅 / 饮品店 / 通用实体店。
            Text("到店子类型", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MealFilterChip(
                    selected = filters.venueKind == null,
                    onClick = { onFilters(filters.copy(venueKind = null)) },
                    label = "全部类型",
                    modifier = Modifier.testTag("eat_filter_venue_ALL"),
                )
                OnSiteKind.entries.forEach { kind ->
                    MealFilterChip(
                        selected = filters.venueKind == kind,
                        onClick = {
                            onFilters(filters.copy(venueKind = if (filters.venueKind == kind) null else kind))
                        },
                        label = kind.displayName,
                        modifier = Modifier.testTag("eat_filter_venue_${kind.code}"),
                    )
                }
            }
            // 食堂范围（多选）与「在某个食堂内选」直达入口（第 89 条）。
            if (canteenOptions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "食堂范围",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (onSaveDefaultCanteens != null) {
                        val isDefault = filters.canteenPlaceIds == defaultCanteenIds
                        val slotName = targetSlotLabel?.takeIf { it.isNotBlank() } ?: "本餐次"
                        TextButton(
                            onClick = { onSaveDefaultCanteens(filters.canteenPlaceIds) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 32.dp).testTag("eat_save_canteen_default"),
                        ) {
                            Text(
                                if (isDefault) "已设为${slotName}默认" else "设为${slotName}默认",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MealFilterChip(
                        selected = filters.canteenPlaceIds.isEmpty(),
                        onClick = { onFilters(filters.copy(canteenPlaceIds = emptySet())) },
                        label = "全部食堂",
                        modifier = Modifier.testTag("eat_filter_canteen_ALL"),
                    )
                    canteenOptions.forEach { canteen ->
                        val selected = canteen.id in filters.canteenPlaceIds
                        MealFilterChip(
                            selected = selected,
                            onClick = {
                                val next = if (selected) {
                                    filters.canteenPlaceIds - canteen.id
                                } else {
                                    filters.canteenPlaceIds + canteen.id
                                }
                                onFilters(filters.copy(canteenPlaceIds = next))
                            },
                            label = canteen.name,
                            modifier = Modifier.testTag("eat_filter_canteen_${canteen.id}"),
                        )
                    }
                }
                Text(
                    "可多选食堂，按食堂分层均衡权重；仅改范围不影响其他餐次默认。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (filters.venueKind == OnSiteKind.CANTEEN && canteenOptions.isNotEmpty()) {
                Text("在某个食堂内选", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    canteenOptions.forEach { canteen ->
                        MealFilterChip(
                            selected = false,
                            onClick = { onOpenCanteenOption(canteen) },
                            label = canteen.name,
                            modifier = Modifier.testTag("eat_open_canteen_${canteen.id}"),
                        )
                    }
                }
            }
            if (groups.isNotEmpty()) {
                Text("分组", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MealFilterChip(
                        selected = filters.groupId == null,
                        onClick = { onFilters(filters.copy(groupId = null)) },
                        label = "全部分组",
                        modifier = Modifier.testTag("eat_filter_group_ALL"),
                    )
                    groups.forEach { group ->
                        MealFilterChip(
                            selected = filters.groupId == group.id,
                            onClick = {
                                onFilters(filters.copy(groupId = if (filters.groupId == group.id) null else group.id))
                            },
                            label = "#${group.name}",
                            modifier = Modifier.testTag("eat_filter_group_${group.id}"),
                        )
                    }
                }
            }
            Text("店铺印象", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MealFilterChip(
                    selected = filters.stance == null,
                    onClick = { onFilters(filters.copy(stance = null)) },
                    label = "全部印象",
                    modifier = Modifier.testTag("eat_filter_stance_ALL"),
                )
                MerchantStance.entries.filterNot { it == MerchantStance.AVOID }.forEach { stance ->
                    MealFilterChip(
                        selected = filters.stance == stance,
                        onClick = {
                            onFilters(filters.copy(stance = if (filters.stance == stance) null else stance))
                        },
                        label = stance.displayName,
                        modifier = Modifier.testTag("eat_filter_stance_${stance.name}"),
                    )
                }
            }
            if (onOpenPoolRules != null) {
                TextButton(
                    onClick = onOpenPoolRules,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("meal_open_pool_rules"),
                ) { Text("推荐候选池规则（长期生效）") }
            }
        }
    }
}

/**
 * 翻牌过渡：约 180ms 的轻滑淡入。
 * 使用标准 Compose 动画管线，系统「移除动画」把时长缩放为 0 时自动退化为瞬时切换。
 */
private fun flipTransition(): ContentTransform {
    val slideSpec = tween<IntOffset>(durationMillis = FLIP_TRANSITION_MILLIS, easing = FastOutSlowInEasing)
    val fadeSpec = tween<Float>(durationMillis = FLIP_TRANSITION_MILLIS, easing = FastOutSlowInEasing)
    return (slideInHorizontally(slideSpec) { width -> width / 8 } + fadeIn(fadeSpec))
        .togetherWith(fadeOut(fadeSpec) + slideOutHorizontally(slideSpec) { width -> -width / 8 })
}

@Composable
private fun MerchantDeck(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier.fillMaxWidth().padding(start = 2.dp, end = 5.dp, top = 1.dp, bottom = 5.dp),
    ) {
        Box(
            Modifier.matchParentSize()
                .offset(x = 3.dp, y = 4.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f), shape),
        )
        Card(
            shape = shape,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.fillMaxWidth().testTag("eat_recommendation_card"),
        ) {
            val paperColor = MaterialTheme.colorScheme.surfaceContainerLow
            val dotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            Box(
                modifier = Modifier.fillMaxWidth().drawBehind {
                    drawRect(paperColor)
                    val spacing = 7.dp.toPx()
                    val dotRadius = 1.15.dp.toPx()
                    var y = spacing / 2f
                    while (y < size.height) {
                        var x = spacing / 2f
                        while (x < size.width) {
                            drawCircle(dotColor, radius = dotRadius, center = Offset(x, y))
                            x += spacing
                        }
                        y += spacing
                    }
                },
            ) {
                content()
            }
        }
    }
}

@Composable
private fun MealDeckActionButtons(
    canChoose: Boolean,
    onNext: () -> Unit,
    onAskAi: (() -> Unit)?,
    onChoose: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 280.dp || LocalDensity.current.fontScale > 1.25f
        if (stacked) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DeckNextButton(onClick = onNext, modifier = Modifier.fillMaxWidth().testTag("eat_next_button"))
                DeckAskAiButton(onClick = { onAskAi?.invoke() }, modifier = Modifier.fillMaxWidth().testTag("eat_ask_ai_button"))
                if (canChoose) {
                    DeckChooseButton(onClick = onChoose, modifier = Modifier.fillMaxWidth().testTag("eat_choose_button"))
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DeckNextButton(onClick = onNext, modifier = Modifier.weight(1f).testTag("eat_next_button"))
                DeckAskAiButton(onClick = { onAskAi?.invoke() }, modifier = Modifier.weight(1f).testTag("eat_ask_ai_button"))
                if (canChoose) {
                    DeckChooseButton(onClick = onChoose, modifier = Modifier.weight(1f).testTag("eat_choose_button"))
                }
            }
        }
    }
}

@Composable
private fun DeckNextButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 44.dp),
    ) {
        Text(
            text = "换一个",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DeckAskAiButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary,
        ),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 44.dp),
    ) {
        Text(
            text = "AI 帮我选",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DeckChooseButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 44.dp),
    ) {
        Text(
            text = "就吃这个",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun MealFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
        shape = RoundedCornerShape(24.dp),
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecommendationBody(recommendation: Recommendation, zone: java.time.ZoneId, aiReason: String?) {
    val pantry = recommendation.pantryItem
    if (pantry != null) {
        PantryRecommendationBody(recommendation, pantry, aiReason)
        return
    }
    val merchant = recommendation.profile.merchant
    val compact = LocalDensity.current.fontScale > 1.25f
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) 108.dp else 136.dp)
                .background(
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.35f),
                    RoundedCornerShape(18.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            RecommendationArt(recommendation, Modifier.size(if (compact) 82.dp else 112.dp))
        }
        Text(
            text = merchant.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().testTag("eat_recommendation_name"),
        )

        if (!aiReason.isNullOrBlank()) {
            Text(
                text = "AI 推荐理由 · $aiReason",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().testTag("meal_ai_reason"),
            )
        } else {
            Text(
                text = "本地依据 · ${merchant.supplyMode.displayName}",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SupplyModePill(merchant.supplyMode)
            StancePill(merchant.stance)
            recommendation.profile.groups.forEach { group ->
                StatusPill(
                    text = "#${group.name}",
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (merchant.supplyMode == SupplyMode.DELIVERY && recommendation.referencePriceCents != null) {
                StatusPill(
                    text = "参考 ${Money.formatYuan(recommendation.referencePriceCents)}",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontFeatureSettings = TABULAR_NUMERALS,
                )
            }
        }

        if (merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL) {
            val session = recommendation.session
            val format = java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(zone)
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    session?.summary?.ifBlank { "暂无本场菜单" } ?: "暂无可订场次",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                session?.cutoff?.let {
                    Text(
                        "截单 " + format.format(java.time.Instant.ofEpochMilli(it)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                session?.pickup?.let {
                    Text(
                        "取餐 " + format.format(java.time.Instant.ofEpochMilli(it)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (recommendation.reasonTexts.isNotEmpty()) {
                    Text(
                        "推荐依据",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Column(modifier = Modifier.testTag("eat_reason_list"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        recommendation.reasonTexts.forEach { reason ->
                            Text("· $reason", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
            return@Column
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "为什么推荐它",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier.testTag("eat_reason_list"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                recommendation.reasonTexts.forEach { reason ->
                    Text("· $reason", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PantryRecommendationBody(
    recommendation: Recommendation,
    pantry: PantryItem,
    aiReason: String?,
) {
    val compact = LocalDensity.current.fontScale > 1.25f
    val expiryReason = recommendation.reasons.filterIsInstance<RecommendationReason.PantryExpiry>().firstOrNull()
    val freshnessText = expiryReason?.describe() ?: "保质期内"
    val urgent = expiryReason?.freshness == PantryFreshness.EXPIRED ||
        expiryReason?.freshness == PantryFreshness.EXPIRING
    Column(
        modifier = Modifier.fillMaxWidth().testTag("eat_pantry_card"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) 108.dp else 136.dp)
                .background(
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.35f),
                    RoundedCornerShape(18.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            RecommendationArt(recommendation, Modifier.size(if (compact) 82.dp else 112.dp))
        }
        Text(
            text = pantry.itemName,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().testTag("eat_recommendation_name"),
        )
        if (!aiReason.isNullOrBlank()) {
            Text(
                text = "AI 推荐理由 · $aiReason",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().testTag("meal_ai_reason"),
            )
        } else {
            Text(
                text = "本地依据 · 囤货现货",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusPill(
                text = "囤货现货",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            StatusPill(
                text = "余 ${pantry.quantity}${pantry.unit}",
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StatusPill(
                text = "存放：${pantry.storageType.displayName}",
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StatusPill(
                text = freshnessText,
                containerColor = if (urgent) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer,
                contentColor = if (urgent) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            pantry.referencePriceCents?.let { price ->
                StatusPill(
                    text = "参考 ${Money.formatYuan(price)}",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontFeatureSettings = TABULAR_NUMERALS,
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "为什么推荐它",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier.testTag("eat_reason_list"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                recommendation.reasonTexts.forEach { reason ->
                    Text("· $reason", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun EatEmptyCard(
    title: String,
    description: String,
    actionText: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(24.dp)
    Card(
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(R.drawable.food_r01_rice_ball),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(62.dp),
                )
                Image(
                    painter = painterResource(R.drawable.food_g02_bowl),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(82.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 44.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(actionText, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
