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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Shuffle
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
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.recommend.RecommendationReason
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.components.StancePill
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.components.SupplyModePill
import com.campuseats.ui.theme.TABULAR_NUMERALS
import com.campuseats.ui.theme.tabularNumerals
import kotlin.math.abs

private const val VISIBLE_CARDS_PER_ROUND = 5

class MealDeck {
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
    internal var roundFinished by mutableStateOf(false)
        private set
    internal var roundsWithoutNewAlternatives by mutableIntStateOf(0)
        private set
    internal var guidanceDismissed by mutableStateOf(false)
    internal val seen = mutableSetOf<Pair<String, String?>>()

    internal fun finishRound() {
        if (roundFinished) return
        roundFinished = true
        roundsWithoutNewAlternatives = if (newAlternativeAdded) 0 else roundsWithoutNewAlternatives + 1
        newAlternativeAdded = false
    }

    internal fun startNextRound() {
        if (!roundFinished) return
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
 * 本餐条件只作用于这里的本地翻牌；AI 推荐由独立的「AI 帮我选」区承担。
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
    onFlip: () -> Unit = {},
    onKeep: (Recommendation) -> Unit = {},
    onRemoveAlternative: (Pair<String, String?>) -> Unit = {},
    nowEpochMillis: Long = Long.MIN_VALUE,
    onAskAiForAlternatives: (List<Recommendation>, (Pair<String, String?>?) -> Unit) -> Unit = { _, done -> done(null) },
    onSession: (String) -> Unit = {},
    onReviewSession: (String) -> Unit = onSession,
    pickupLocations: Map<String, String> = emptyMap(),
    weighted: Boolean = false,
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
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
    val pool = recommendations.filter {
        val isPantry = it.pantryItem != null
        val allowedBySource = when {
            state.pantryOnly -> isPantry
            state.source == null -> true
            else -> !isPantry && it.profile.merchant.supplyMode == state.source
        }
        it.profile.merchant.stance != MerchantStance.AVOID && allowedBySource
    }
    val available = pool.filter { item -> history.none { it.key == item.key } }
    val unseen = available.filter { it.key !in state.seen }
    val shown = history.getOrNull(index)
    val live = pool.firstOrNull { it.key == shown?.key }
    val current = live ?: shown
    val saved = (alternatives + state.kept.map { it.key }).distinct()
    var appliedPreference by remember(state) { mutableStateOf(state.preference) }
    var appliedSource by remember(state) { mutableStateOf(state.source) }
    var appliedPantryOnly by remember(state) { mutableStateOf(state.pantryOnly) }
    var appliedFilters by remember(state) { mutableStateOf(filters) }
    val haptics = LocalHapticFeedback.current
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
        val choices = unseen.ifEmpty { available }
        if (choices.isNotEmpty()) {
            val preference = when (state.preference) {
                "熟悉" -> com.campuseats.storage.ExplorationLevel.CAUTIOUS
                "尝新" -> com.campuseats.storage.ExplorationLevel.ADVENTUROUS
                else -> com.campuseats.storage.ExplorationLevel.BALANCED
            }
            val pick = if (weighted || state.preference != "均衡") drawMealCard(choices, history, state.aiOrder, preference)
                else state.aiOrder.firstNotNullOfOrNull { key -> choices.find { it.key == key } } ?: choices.first()
            history += pick
            state.seen += pick.key
        } else {
            state.finishRound()
        }
    }
    var needsFirstDraw by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state.preference, state.source, state.pantryOnly, filters) {
        val changed = appliedPreference != state.preference || appliedSource != state.source ||
            appliedPantryOnly != state.pantryOnly || appliedFilters != filters
        appliedPreference = state.preference
        appliedSource = state.source
        appliedPantryOnly = state.pantryOnly
        appliedFilters = filters
        if (changed) {
            state.reset()
            showConditions = false
            needsFirstDraw = true
        }
    }
    // The filtered repository flow may emit an empty initial snapshot. Draw only from the new pool.
    LaunchedEffect(needsFirstDraw, pool, history.size) {
        if (needsFirstDraw && pool.isNotEmpty()) {
            needsFirstDraw = false
            if (history.isEmpty()) next()
        }
    }
    if (merchants.isEmpty() && recommendations.isEmpty() && history.isEmpty() && saved.isEmpty()) {
        EatEmptyCard("还没有常吃或团餐商家", "录入常点的外卖店或校园团餐，配置首选渠道入口。",
            "添加第一家商家", onAddMerchant, Modifier.testTag("eat_empty_guide"))
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val conditions = buildList {
            add(preferenceSummary(state.preference))
            add(when {
                state.pantryOnly -> "只看囤货"
                state.source == SupplyMode.DELIVERY -> "只看外卖"
                state.source == SupplyMode.CAMPUS_GROUP_MEAL -> "只看团餐"
                else -> "全部来源"
            })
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
                    Text(
                        "只影响下方翻牌选店；AI 帮我选按长期饮食偏好另给建议。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("meal_conditions_scope"),
                    )
                }
                OutlinedButton(
                    onClick = { showConditions = !showConditions },
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 36.dp).testTag("meal_conditions_toggle"),
                ) { Text(if (showConditions) "收起本餐条件" else "调整本餐条件") }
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
            if (next.stance != null || next.groupId != null) state.pantryOnly = false
            onFiltersChange(next)
            closeAfterChange()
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
        val deckEmpty = recommendations.isEmpty() && history.isEmpty() && saved.isEmpty()
        if (!deckEmpty) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "翻牌选店 · 本地按本餐条件排序",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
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
                if (current != null && index >= 0) {
                    Text(
                        text = "${index + 1} / ${minOf(VISIBLE_CARDS_PER_ROUND, history.size + unseen.size)}",
                        style = MaterialTheme.typography.labelMedium.tabularNumerals(),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("eat_deck_progress"),
                    )
                }
            }
        }
        if (deckEmpty) {
            EatEmptyCard("当前餐次暂无可推荐的商家", "试试其他筛选条件，或添加新店。",
                "去商家管理", onOpenMerchantList, Modifier.testTag("eat_no_recommendation_guide"))
        } else if (index < 0) {
            MerchantDeck(pool.size, cover = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { next() }
                        .padding(horizontal = 20.dp, vertical = 20.dp)
                        .testTag("eat_reveal_action"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "今吃 · 翻牌选店",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.deck_art_onigiri),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(64.dp),
                        )
                        Image(
                            painter = painterResource(R.drawable.deck_art_bowl),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(96.dp),
                        )
                        Image(
                            painter = painterResource(R.drawable.deck_art_curry),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(64.dp),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(28.dp))
                            .padding(horizontal = 26.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Default.Shuffle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "点牌揭晓",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                    Text(
                        text = "按本餐条件翻牌，先翻一张看看，不吃亏",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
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
                if (unseen.isEmpty()) {
                    TextButton(
                        onClick = { state.reset() },
                        modifier = Modifier.testTag("meal_reshuffle_button"),
                    ) {
                        Text("重新洗牌", style = MaterialTheme.typography.labelMedium)
                    }
                }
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
                            "想换个口味吗？可以调整本餐的选店倾向和来源，只影响这一餐，已留的备选会保留。",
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
        } else MerchantDeck(pool.size) {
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
                }.padding(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (index > 0) {
                    TextButton(
                        onClick = { index-- },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.heightIn(min = 32.dp).testTag("eat_previous_button_top"),
                    ) { Text("上一张", fontWeight = FontWeight.SemiBold) }
                }
                AnimatedContent(
                    targetState = current,
                    transitionSpec = { flipTransition() },
                    label = "eat_recommendation_flip",
                ) { shown ->
                    RecommendationBody(shown, zone, state.aiReasons[shown.key])
                }

                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stacked = maxWidth < 236.dp || LocalDensity.current.fontScale > 1.25f
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        maxItemsInEachRow = if (stacked) 1 else 2,
                    ) {
                        OutlinedButton(
                            onClick = { next() },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("eat_next_button"),
                        ) {
                            Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("换一家", fontWeight = FontWeight.SemiBold)
                        }
                        if (live != null && (live.activityId != null ||
                                live.profile.merchant.supplyMode == SupplyMode.DELIVERY ||
                                live.pantryItem != null)
                        ) Button(
                            onClick = {
                                val pantry = live.pantryItem
                                if (pantry != null) {
                                    pendingPantryEat = pantry
                                } else {
                                    live.activityId?.let(onSession) ?: onLaunch(live.profile)
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("eat_choose_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("就吃它", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (live == null) Text(
                    "已失效，仅供回看",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                else FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    OutlinedButton(
                        onClick = { next(true) },
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text("留备选", fontWeight = FontWeight.SemiBold) }
                }
                if (live != null && live.pantryItem == null) TextButton(
                    onClick = { onOpenMerchant(current.profile.merchant.id) },
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("eat_open_merchant_button"),
                ) {
                    Text("详情", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        FlowRow {
            if (saved.isNotEmpty()) TextButton(
                onClick = { comparing = true; aiCompareResult = null },
                modifier = Modifier.testTag("meal_compare_alternatives"),
            ) { Text("查看并比较本餐备选（${saved.size}）") }
        }
        if (comparing) {
            val valid = validMealAlternatives(saved, recommendations, nowEpochMillis)
            MealAlternativeComparisonDialog(
                alternatives = valid,
                savedCount = saved.size,
                unavailableKeys = saved.filter { key -> valid.none { it.profile.merchant.id == key.first && it.activityId == key.second } },
                merchantNames = merchants.associate { it.merchant.id to it.merchant.name } +
                    recommendations.mapNotNull { rec ->
                        rec.pantryItem?.let { pantry ->
                            rec.profile.merchant.id to "囤货「${pantry.itemName}」"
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
    "熟悉" -> "熟悉（优先常吃）"
    "尝新" -> "尝新（多推没吃过的）"
    else -> "均衡（常吃与尝新兼顾）"
}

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
                "只影响这一餐，不会改动长期饮食偏好。改动后按新条件重新发牌，已留的本餐备选会保留。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("meal_conditions_help"),
            )
            Text(
                "这些条件只用于上方翻牌选店；AI 帮我选按长期饮食偏好和它自己的输入框推荐，不用这里的条件，也不会改动这里的翻牌记录。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("meal_conditions_ai_scope"),
            )
            if (onOpenPoolRules != null) {
                TextButton(
                    onClick = onOpenPoolRules,
                    modifier = Modifier.testTag("meal_open_pool_rules"),
                ) { Text("全局长效规则：推荐候选池规则（来源开关 / 团餐取餐窗口）") }
                Text(
                    "上面是只影响这一餐的临时条件；全局规则长期保留，在「我的」也能找到。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
                "熟悉多推常吃，尝新多推没吃过的；只调整翻牌顺序，不会排除任何商家。",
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
private fun MerchantDeck(candidateCount: Int, cover: Boolean = false, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    val layers = deckBackLayerCount(candidateCount)
    Box(
        Modifier.fillMaxWidth().padding(
            start = 2.dp,
            end = 2.dp,
            top = if (layers > 0) 12.dp else 2.dp,
            bottom = 2.dp,
        ),
    ) {
        repeat(layers) { layer ->
            Box(
                Modifier.matchParentSize()
                    .padding(horizontal = 12.dp * (layer + 1))
                    .offset(y = (-5).dp * (layer + 1))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                    .testTag("eat_back_layer_$layer"),
            )
        }
        Card(
            shape = shape,
            colors = CardDefaults.cardColors(
                containerColor = if (cover) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().testTag("eat_recommendation_card"),
        ) {
            content()
        }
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
                .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(mealArtRes(merchant)),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(if (compact) 82.dp else 112.dp),
            )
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
                .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(mealArtRes(recommendation.profile.merchant)),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(if (compact) 82.dp else 112.dp),
            )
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
                    painter = painterResource(R.drawable.deck_art_onigiri),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(62.dp),
                )
                Image(
                    painter = painterResource(R.drawable.deck_art_bowl),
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

/** 从品牌审稿目录现成食物单图中按店名与供给形态选一张，不使用旧吉祥物。 */
internal fun mealArtRes(merchant: Merchant): Int {
    val name = buildString {
        append(merchant.name)
        merchant.aliases.forEach { append(' ').append(it) }
        append(" ").append(merchant.notes.orEmpty())
    }.lowercase()
    fun has(vararg words: String) = words.any { it in name }
    return when {
        has("麻辣烫", "麻辣拌", "冒菜", "串串") -> R.drawable.deck_art_malatang
        has("拉面", "汤面", "豚骨", "米线", "粉") -> R.drawable.deck_art_ramen
        has("泡面", "方便面", "杯面", "宿舍面") -> R.drawable.deck_art_cup_noodles
        has("饭团", "寿司", "紫菜包饭") -> R.drawable.deck_art_onigiri
        has("咖喱", "蛋包饭") -> R.drawable.deck_art_curry
        has("贝果", "轻食", "沙拉", "健康") -> R.drawable.deck_art_bagel
        has("蛋糕", "蛋糕卷", "甜卷", "甜品") -> R.drawable.deck_art_cherry_roll
        has("抹茶", "拿铁", "奶茶", "茶饮", "饮品", "饮料", "咖啡") -> R.drawable.deck_art_milk_tea
        has("可颂", "牛角包", "牛角", "黄油卷", "盐面包", "面包", "吐司", "三明治", "卷饼", "饼", "烘焙") -> R.drawable.deck_art_shio_pan
        has("照烧", "烤肉", "鸡排", "鸡腿", "便当", "卤肉", "叉烧") -> R.drawable.deck_art_teriyaki
        has("饭", "盖饭", "煲仔", "炒饭", "食堂", "快餐") -> R.drawable.deck_art_curry
        merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL -> R.drawable.deck_art_curry
        merchant.supplyMode == SupplyMode.ONLINE_BAKERY -> R.drawable.deck_art_shio_pan
        merchant.supplyMode == SupplyMode.RETAIL_BRAND -> R.drawable.deck_art_milk_tea
        else -> {
            val arts = listOf(
                R.drawable.deck_art_onigiri,
                R.drawable.deck_art_curry,
                R.drawable.deck_art_cream_bun,
                R.drawable.deck_art_shio_pan,
                R.drawable.deck_art_matcha,
                R.drawable.deck_art_cherry_roll,
                R.drawable.deck_art_teriyaki,
                R.drawable.deck_art_ramen,
                R.drawable.deck_art_bagel,
                R.drawable.deck_art_cup_noodles,
                R.drawable.deck_art_milk_tea,
                R.drawable.deck_art_malatang,
            )
            arts[abs(merchant.id.hashCode()) % arts.size]
        }
    }
}