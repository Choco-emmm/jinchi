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
import androidx.compose.ui.input.pointer.pointerInput
import com.campuseats.storage.SupplyMode
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    var index by state::cursor
    var history by state::history
    var view by remember(state) { mutableStateOf("") }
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
            view = ""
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
        val conditions = listOfNotNull(state.preference, when (state.source) {
            SupplyMode.DELIVERY -> "只看外卖"
            SupplyMode.CAMPUS_GROUP_MEAL -> "只看团餐"
            else -> "全部来源"
        }, filters.stance?.displayName, groups.find { it.id == filters.groupId }?.name)
        Text("本餐条件 · ${conditions.joinToString(" · ")}", style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("meal_effective_filters"))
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
                TextButton(onClick = { state.startNextRound(); view = "" }, modifier = Modifier.testTag("meal_next_round")) {
                    Text(if (availableAlternatives.isEmpty()) "再来一组" else "继续翻牌")
                }
            }
            if (state.roundsWithoutNewAlternatives >= 2 && !state.guidanceDismissed) {
                Column(Modifier.testTag("meal_temporary_taste_help"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("想换个口味吗？这些条件只影响本餐。")
                    OutlinedTextField(
                        value = state.temporaryDemand,
                        onValueChange = { state.temporaryDemand = it },
                        label = { Text("用一句话描述这餐想吃什么") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("meal_temporary_demand"),
                    )
                    if (state.temporaryDemand.isNotBlank()) TextButton(
                        onClick = { onAskAiForRound(state.temporaryDemand.trim()) },
                        enabled = !state.aiLoading,
                        modifier = Modifier.testTag("meal_temporary_ai_request"),
                    ) { Text(if (state.aiLoading) "正在安排…" else "让 AI 按这句话排牌") }
                    FlowRow {
                        listOf("熟悉", "均衡", "尝新").forEach { label ->
                            FilterChip(state.preference == label, {
                                state.preference = label
                                state.dismissGuidance()
                            }, { Text(label) })
                        }
                        listOf(SupplyMode.DELIVERY, SupplyMode.CAMPUS_GROUP_MEAL).forEach { mode ->
                            FilterChip(state.source == mode, {
                                state.source = mode.takeUnless { it == state.source }
                                state.dismissGuidance()
                            }, { Text(if (mode == SupplyMode.DELIVERY) "只看外卖" else "只看团餐") })
                        }
                    }
                    TextButton(onClick = { state.dismissGuidance() }, modifier = Modifier.testTag("meal_skip_taste_help")) {
                        Text("先不用")
                    }
                }
            }
            Button(onClick = { state.reset(); view = "" }) { Text("重新洗牌") }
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
                        onClick = { index--; view = "" },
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
            listOf("换条件").forEach { label ->
                TextButton(onClick = { view = if (view == label) "" else label }) { Text(label) }
            }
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
        if (view == "换条件" || index < 0 && !state.roundFinished) {
            FlowRow {
                listOf("熟悉", "均衡", "尝新").forEach { label ->
                    FilterChip(state.preference == label, { state.preference = label; state.dismissGuidance() }, { Text(label) })
                }
                listOf(SupplyMode.DELIVERY, SupplyMode.CAMPUS_GROUP_MEAL).forEach { mode ->
                    FilterChip(state.source == mode, {
                        state.source = mode.takeUnless { it == state.source }
                        state.dismissGuidance()
                    }, { Text(if (mode == SupplyMode.DELIVERY) "只看外卖" else "只看团餐") })
                }
            }
        }
        EatFilterRow(groups, filters, onFiltersChange)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EatFilterRow(
    groups: List<CustomGroup>,
    filters: RecommendationFilters,
    onFiltersChange: (RecommendationFilters) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (groups.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filters.groupId == null,
                    onClick = { onFiltersChange(filters.copy(groupId = null)) },
                    label = { Text("全部分组") },
                    modifier = Modifier.testTag("eat_filter_group_ALL"),
                )
                groups.forEach { group ->
                    FilterChip(
                        selected = filters.groupId == group.id,
                        onClick = {
                            onFiltersChange(
                                filters.copy(groupId = if (filters.groupId == group.id) null else group.id)
                            )
                        },
                        label = { Text("#${group.name}") },
                        modifier = Modifier.testTag("eat_filter_group_${group.id}"),
                    )
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = filters.stance == null,
                onClick = { onFiltersChange(filters.copy(stance = null)) },
                label = { Text("全部印象") },
                modifier = Modifier.testTag("eat_filter_stance_ALL"),
            )
            MerchantStance.entries.filterNot { it == MerchantStance.AVOID }.forEach { stance ->
                FilterChip(
                    selected = filters.stance == stance,
                    onClick = {
                        onFiltersChange(
                            filters.copy(stance = if (filters.stance == stance) null else stance)
                        )
                    },
                    label = { Text(stance.displayName) },
                    modifier = Modifier.testTag("eat_filter_stance_${stance.name}"),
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
