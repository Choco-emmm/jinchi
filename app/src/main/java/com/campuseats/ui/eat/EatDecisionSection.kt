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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.input.pointer.pointerInput
import com.campuseats.storage.SupplyMode
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.campuseats.R
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.ui.components.StancePill
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.components.SupplyModePill
import com.campuseats.ui.theme.DarkDeckBackLeft
import com.campuseats.ui.theme.DarkDeckBackRight
import com.campuseats.ui.theme.DarkDeckPaper
import com.campuseats.ui.theme.TABULAR_NUMERALS
import com.campuseats.ui.theme.WarmDeckBackLeft
import com.campuseats.ui.theme.WarmDeckBackRight
import com.campuseats.ui.theme.WarmDeckPaper
import com.campuseats.ui.theme.tabularNumerals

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
    internal var aiLoading by mutableStateOf(false)
    internal val reasonCache = mutableMapOf<String, Map<Pair<String, String?>, String>>()
    internal var configurationRevision by mutableIntStateOf(0)
        private set
    internal var cursor by mutableIntStateOf(-1)
    internal var kept by mutableStateOf(emptyList<Recommendation>())
    internal var preference by mutableStateOf("均衡")
    internal var source by mutableStateOf<SupplyMode?>(null)
    internal var filters by mutableStateOf(RecommendationFilters())
    internal var roundFinished by mutableStateOf(false)
        private set
    internal var roundsWithoutNewAlternatives by mutableIntStateOf(0)
        private set
    internal var guidanceDismissed by mutableStateOf(false)
    internal var temporaryDemand by mutableStateOf("")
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
        configurationRevision++
        reasonCache.clear()
        history = emptyList()
        cursor = -1
        roundFinished = false
        applyAiOrder(emptyList())
        newAlternativeAdded = false
        aiLoading = false
        seen.clear()
    }
}

private const val FLIP_TRANSITION_MILLIS = 180

/**
 * 「今天吃什么」大翻牌抽签卡片：
 * 展示商家名、自定义分组、历史参考价与透明推荐理由，支持按分组/商家印象筛选候选池。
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
    state: MealDeck = remember { MealDeck() },
    alternatives: List<Pair<String, String?>> = emptyList(),
    onFlip: () -> Unit = {},
    onKeep: (Recommendation) -> Unit = {},
    onRemoveAlternative: (Pair<String, String?>) -> Unit = {},
    nowEpochMillis: Long = Long.MIN_VALUE,
    onAskAiForAlternatives: (List<Recommendation>, (Pair<String, String?>?) -> Unit) -> Unit = { _, done -> done(null) },
    onAskAiForRound: (String) -> Unit = {},
    onSession: (String) -> Unit = {},
    onReviewSession: (String) -> Unit = onSession,
    pickupLocations: Map<String, String> = emptyMap(),
    weighted: Boolean = false,
    aiAvailable: Boolean = false,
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
    val pool = recommendations.filter {
        it.profile.merchant.stance != MerchantStance.AVOID &&
            (state.source == null || it.profile.merchant.supplyMode == state.source)
    }
    val available = pool.filter { item -> history.none { it.key == item.key } }
    val unseen = available.filter { it.key !in state.seen }
    val shown = history.getOrNull(index)
    val live = pool.firstOrNull { it.key == shown?.key }
    val current = live ?: shown
    val saved = (alternatives + state.kept.map { it.key }).distinct()
    var appliedPreference by remember(state) { mutableStateOf(state.preference) }
    var appliedSource by remember(state) { mutableStateOf(state.source) }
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
    LaunchedEffect(state.preference, state.source, filters) {
        val changed = appliedPreference != state.preference || appliedSource != state.source || appliedFilters != filters
        appliedPreference = state.preference
        appliedSource = state.source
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
    if (merchants.isEmpty() && history.isEmpty() && saved.isEmpty()) {
        EatEmptyCard("还没有常吃或团餐商家", "录入常点的外卖店或校园团餐，配置首选渠道入口。",
            "添加第一家商家", onAddMerchant, Modifier.testTag("eat_empty_guide"))
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val conditions = buildList {
            add(preferenceSummary(state.preference))
            add(when (state.source) {
                SupplyMode.DELIVERY -> "只看外卖"
                SupplyMode.CAMPUS_GROUP_MEAL -> "只看团餐"
                else -> "全部来源"
            })
            add(groups.find { it.id == filters.groupId }?.let { "分组 #${it.name}" } ?: "全部分组")
            add(filters.stance?.let { "印象 ${it.displayName}" } ?: "全部印象")
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "本餐条件",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    conditions.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("meal_effective_filters"),
                )
            }
            TextButton(
                onClick = { showConditions = !showConditions },
                modifier = Modifier.testTag("meal_conditions_toggle"),
            ) { Text(if (showConditions) "收起条件" else "换条件") }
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
            if (state.source == mode) return
            state.source = mode
            closeAfterChange()
        }
        fun pickFilters(next: RecommendationFilters) {
            if (next == filters) return
            onFiltersChange(next)
            closeAfterChange()
        }
        if (showConditions) {
            MealConditionsPanel(
                state = state,
                groups = groups,
                filters = filters,
                aiAvailable = aiAvailable,
                onPreference = ::pickPreference,
                onSource = ::pickSource,
                onFilters = ::pickFilters,
                onAskAiForRound = onAskAiForRound,
                modifier = Modifier.bringIntoViewRequester(conditionsAnchor),
            )
        }
        if (current == null && pool.isEmpty() && history.isEmpty()) {
            EatEmptyCard("当前餐次暂无可推荐的商家", "试试其他筛选条件，或添加新店。",
                "去商家管理", onOpenMerchantList, Modifier.testTag("eat_no_recommendation_guide"))
        } else if (index < 0) {
            MerchantDeck(pool.size) {
                Column(Modifier.fillMaxWidth().clickable { next() }.padding(24.dp).testTag("eat_reveal_action"), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painterResource(R.drawable.deck_bowl), null, Modifier.size(72.dp))
                    Text("点牌揭晓")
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
            FlowRow {
                TextButton(onClick = { state.startNextRound() }, modifier = Modifier.testTag("meal_next_round")) {
                    Text(if (availableAlternatives.isEmpty()) "再来一组" else "继续翻牌")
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
            Button(onClick = { state.reset() }) { Text("重新洗牌") }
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
                }.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "翻牌选店",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${index + 1} / ${minOf(VISIBLE_CARDS_PER_ROUND, history.size + unseen.size)}",
                        style = MaterialTheme.typography.labelMedium.tabularNumerals(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("eat_deck_progress"),
                    )
                }

                if (index > 0) {
                    TextButton(
                        onClick = { index-- },
                        modifier = Modifier.testTag("eat_previous_button_top"),
                    ) { Text("上一张") }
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
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("eat_next_button"),
                        ) {
                            Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("换一家")
                        }
                        if (live != null && (live.activityId != null || live.profile.merchant.supplyMode == SupplyMode.DELIVERY)) Button(
                            onClick = { live.activityId?.let(onSession) ?: onLaunch(live.profile) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("eat_choose_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("就吃它")
                        }
                    }
                }

                if (live == null) Text("已失效，仅供回看")
                else FlowRow {
                    Button(onClick = { next(true) }) { Text("留备选") }
                }
                if (live != null) TextButton(
                    onClick = { onOpenMerchant(current.profile.merchant.id) },
                    modifier = Modifier.testTag("eat_open_merchant_button"),
                ) {
                    Text("详情")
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
                merchantNames = merchants.associate { it.merchant.id to it.merchant.name },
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
                    val activityId = item.activityId
                    if (activityId != null) onSession(activityId)
                    else onLaunch(item.profile)
                },
                onClose = { comparing = false },
            )
        }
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
    aiAvailable: Boolean,
    onPreference: (String) -> Unit,
    onSource: (SupplyMode?) -> Unit,
    onFilters: (RecommendationFilters) -> Unit,
    onAskAiForRound: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
            Text("选店倾向", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("熟悉", "均衡", "尝新").forEach { label ->
                    FilterChip(
                        selected = state.preference == label,
                        onClick = { onPreference(label) },
                        label = { Text(label) },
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
                FilterChip(
                    selected = state.source == null,
                    onClick = { onSource(null) },
                    label = { Text("全部来源") },
                    modifier = Modifier.testTag("meal_source_ALL"),
                )
                FilterChip(
                    selected = state.source == SupplyMode.DELIVERY,
                    onClick = { onSource(SupplyMode.DELIVERY) },
                    label = { Text("只看外卖") },
                    modifier = Modifier.testTag("meal_source_DELIVERY"),
                )
                FilterChip(
                    selected = state.source == SupplyMode.CAMPUS_GROUP_MEAL,
                    onClick = { onSource(SupplyMode.CAMPUS_GROUP_MEAL) },
                    label = { Text("只看团餐") },
                    modifier = Modifier.testTag("meal_source_CAMPUS_GROUP_MEAL"),
                )
            }
            if (groups.isNotEmpty()) {
                Text("分组", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = filters.groupId == null,
                        onClick = { onFilters(filters.copy(groupId = null)) },
                        label = { Text("全部分组") },
                        modifier = Modifier.testTag("eat_filter_group_ALL"),
                    )
                    groups.forEach { group ->
                        FilterChip(
                            selected = filters.groupId == group.id,
                            onClick = {
                                onFilters(filters.copy(groupId = if (filters.groupId == group.id) null else group.id))
                            },
                            label = { Text("#${group.name}") },
                            modifier = Modifier.testTag("eat_filter_group_${group.id}"),
                        )
                    }
                }
            }
            Text("店铺印象", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filters.stance == null,
                    onClick = { onFilters(filters.copy(stance = null)) },
                    label = { Text("全部印象") },
                    modifier = Modifier.testTag("eat_filter_stance_ALL"),
                )
                MerchantStance.entries.filterNot { it == MerchantStance.AVOID }.forEach { stance ->
                    FilterChip(
                        selected = filters.stance == stance,
                        onClick = {
                            onFilters(filters.copy(stance = if (filters.stance == stance) null else stance))
                        },
                        label = { Text(stance.displayName) },
                        modifier = Modifier.testTag("eat_filter_stance_${stance.name}"),
                    )
                }
            }
            if (aiAvailable) {
                Text("一句话需求（AI 可选）", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = state.temporaryDemand,
                    onValueChange = { state.temporaryDemand = it },
                    placeholder = { Text("例如：想吃清淡一点，预算 15 以内") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("meal_temporary_demand"),
                )
                TextButton(
                    onClick = { onAskAiForRound(state.temporaryDemand.trim()) },
                    enabled = state.temporaryDemand.isNotBlank() && !state.aiLoading,
                    modifier = Modifier.testTag("meal_temporary_ai_request"),
                ) { Text(if (state.aiLoading) "正在安排…" else "让 AI 按这句话排牌") }
                Text(
                    "未配置 AI 或离线时，仍可用上面的条件本地翻牌。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
private fun MerchantDeck(candidateCount: Int, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val paper = lerp(colors.surface, if (dark) DarkDeckPaper else WarmDeckPaper, if (dark) 0.07f else 0.10f)
    val shape = RoundedCornerShape(24.dp)
    val layers = deckBackLayerCount(candidateCount)
    Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = if (layers > 0) 12.dp else 0.dp)) {
        repeat(layers) { layer ->
            val left = layer == 0
            val tint = when {
                dark && left -> DarkDeckBackLeft
                dark -> DarkDeckBackRight
                left -> WarmDeckBackLeft
                else -> WarmDeckBackRight
            }
            Box(
                Modifier.matchParentSize()
                    .offset(x = if (left) (-4).dp else 4.dp, y = (-5).dp)
                    .rotate(if (left) -1.8f else 1.8f)
                    .background(lerp(colors.surface, tint, if (dark) 0.45f else 0.72f), shape)
                    .testTag("eat_back_layer_$layer"),
            )
        }
        Card(
            shape = shape,
            colors = CardDefaults.cardColors(containerColor = paper, contentColor = colors.onSurface),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth().testTag("eat_recommendation_card"),
        ) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecommendationBody(recommendation: Recommendation, zone: java.time.ZoneId, aiReason: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val merchant = recommendation.profile.merchant
            Text(
                text = merchant.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).testTag("eat_recommendation_name"),
            )
            Image(
                painter = painterResource(if (merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL || merchant.id.hashCode() % 2 == 0) R.drawable.deck_bowl else R.drawable.deck_roll),
                contentDescription = null,
                modifier = Modifier.size(if (LocalDensity.current.fontScale > 1.25f) 48.dp else 72.dp),
            )
        }

        if (!aiReason.isNullOrBlank()) Text("AI 推荐理由 · $aiReason", modifier = Modifier.testTag("meal_ai_reason"))
        else Text("本地依据 · ${recommendation.profile.merchant.supplyMode.displayName}", style = MaterialTheme.typography.bodySmall)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SupplyModePill(recommendation.profile.merchant.supplyMode)
            StancePill(recommendation.profile.merchant.stance)
            recommendation.profile.groups.forEach { group ->
                StatusPill(
                    text = "#${group.name}",
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (recommendation.profile.merchant.supplyMode == SupplyMode.DELIVERY && recommendation.referencePriceCents != null) {
                StatusPill(
                    text = "参考 ${Money.formatYuan(recommendation.referencePriceCents)}",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontFeatureSettings = TABULAR_NUMERALS,
                )
            }
        }

        if (recommendation.profile.merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL) {
            val session = recommendation.session
            val format = java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(zone)
            Text(session?.summary?.ifBlank { "暂无本场菜单" } ?: "暂无可订场次")
            session?.cutoff?.let { Text("截单 " + format.format(java.time.Instant.ofEpochMilli(it))) }
            session?.pickup?.let { Text("取餐 " + format.format(java.time.Instant.ofEpochMilli(it))) }
            if (recommendation.reasonTexts.isNotEmpty()) {
                Text("推荐依据", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(modifier = Modifier.testTag("eat_reason_list"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    recommendation.reasonTexts.forEach { reason ->
                        Text("· $reason", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            return@Column
        }
        Text(
            text = "为什么推荐它",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(
            modifier = Modifier.testTag("eat_reason_list"),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            recommendation.reasonTexts.forEach { reason ->
                Text(
                    text = "· $reason",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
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
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Button(onClick = onAction) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(actionText)
            }
        }
    }
}
