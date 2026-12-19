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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.R
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.ui.theme.DarkSiteAvocado
import com.campuseats.ui.theme.DarkSiteBorder
import com.campuseats.ui.theme.DarkSiteButter
import com.campuseats.ui.theme.DarkSiteButton
import com.campuseats.ui.theme.DarkSiteCard
import com.campuseats.ui.theme.DarkSiteChipBg
import com.campuseats.ui.theme.DarkSiteChipSelected
import com.campuseats.ui.theme.DarkSiteChipSelectedInk
import com.campuseats.ui.theme.DarkSiteInk
import com.campuseats.ui.theme.DarkSiteInkMuted
import com.campuseats.ui.theme.DarkSiteLineSoft
import com.campuseats.ui.theme.DarkSiteOnRed
import com.campuseats.ui.theme.DarkSitePaper
import com.campuseats.ui.theme.DarkSiteRed
import com.campuseats.ui.theme.DarkSiteRedDeep
import com.campuseats.ui.theme.DarkSiteShadow
import com.campuseats.ui.theme.SiteAvocado
import com.campuseats.ui.theme.SiteButter
import com.campuseats.ui.theme.SiteInk
import com.campuseats.ui.theme.SiteInkMuted
import com.campuseats.ui.theme.SiteInkSoft
import com.campuseats.ui.theme.SiteLineSoft
import com.campuseats.ui.theme.SiteOnRed
import com.campuseats.ui.theme.SitePaper
import com.campuseats.ui.theme.SitePaperPure
import com.campuseats.ui.theme.SitePeach
import com.campuseats.ui.theme.SiteRed
import com.campuseats.ui.theme.SiteRedDeep
import com.campuseats.ui.theme.SiteYellow
import com.campuseats.ui.theme.TABULAR_NUMERALS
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
        val palette = deckPalette()
        val summaryShape = RoundedCornerShape(18.dp)
        Box(Modifier.fillMaxWidth().padding(end = 4.dp, bottom = 4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .deckSurface(palette.front, palette.border, 2.dp, summaryShape, palette.shadow, 3.dp, 3.dp)
                    .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "本餐条件",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.mutedOnCard,
                    )
                    Text(
                        conditions.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = palette.onCard,
                        modifier = Modifier.testTag("meal_effective_filters"),
                    )
                }
                DeckPillButton(
                    text = if (showConditions) "收起条件" else "换条件",
                    onClick = { showConditions = !showConditions },
                    container = if (showConditions) palette.selectedChip else SiteButter,
                    content = if (showConditions) palette.selectedChipInk else SiteInk,
                    border = if (showConditions) palette.border else SiteInk,
                    shadow = palette.shadow,
                    minHeight = 40.dp,
                    horizontalPadding = 14.dp,
                    verticalPadding = 6.dp,
                    textStyle = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.testTag("meal_conditions_toggle"),
                )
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
            MerchantDeck(pool.size, cover = true) {
                Column(
                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { next() }
                        .padding(horizontal = 20.dp, vertical = 18.dp).testTag("eat_reveal_action"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "今日隐藏菜单",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.4.sp,
                        color = palette.accent,
                    )
                    // 官网首屏：黄油色块托住 05.1 笑脸大碗与橘饱，右下角贴「开饭啦！」贴纸。
                    Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier.fillMaxWidth(0.88f)
                                .rotate(-1.2f)
                                .background(SiteButter, RoundedCornerShape(30.dp))
                                .border(2.dp, SiteInk, RoundedCornerShape(30.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(R.drawable.deck_hero),
                                contentDescription = null,
                                modifier = Modifier.fillMaxWidth().aspectRatio(620f / 555f),
                            )
                        }
                        Box(Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = (-2).dp).rotate(5f)) {
                            Text(
                                text = "开饭啦！",
                                modifier = Modifier
                                    .deckSurface(SiteAvocado, SiteInk, 2.dp, RoundedCornerShape(50), SiteInk, 1.5.dp, 2.dp)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = SiteInk,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.padding(top = 4.dp)
                            .deckSurface(palette.accent, palette.border, 2.dp, RoundedCornerShape(50), palette.shadow, 3.dp, 4.dp)
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.Shuffle, contentDescription = null, tint = palette.onAccent, modifier = Modifier.size(20.dp))
                        Text(
                            text = "点牌揭晓",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = palette.onAccent,
                        )
                    }
                    Text(
                        text = "点击卡片或按钮揭晓下一顿",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedOnCard,
                    )
                }
            }
        } else if (current == null) {
            Text("这轮翻完了", color = palette.onCard, fontWeight = FontWeight.ExtraBold)
            val availableAlternatives = validMealAlternatives(saved, recommendations, nowEpochMillis)
            when (availableAlternatives.size) {
                0 -> Text("还没有可用备选，可以再来一组", color = palette.mutedOnCard)
                1 -> Text("已留备选：${availableAlternatives.single().merchantName}", color = palette.mutedOnCard)
                else -> Text("已有 ${availableAlternatives.size} 个可用备选，可以集中比较", color = palette.mutedOnCard)
            }
            FlowRow {
                TextButton(
                    onClick = { state.startNextRound() },
                    colors = ButtonDefaults.textButtonColors(contentColor = palette.accentDeep),
                    modifier = Modifier.testTag("meal_next_round"),
                ) {
                    Text(if (availableAlternatives.isEmpty()) "再来一组" else "继续翻牌", fontWeight = FontWeight.ExtraBold)
                }
            }
            if (state.roundsWithoutNewAlternatives >= 2 && !state.guidanceDismissed) {
                Box(Modifier.fillMaxWidth().testTag("meal_temporary_taste_help").padding(end = 4.dp, bottom = 4.dp)) {
                    Column(
                        Modifier.fillMaxWidth()
                            .deckSurface(SiteButter, SiteInk, 2.dp, RoundedCornerShape(18.dp), SiteInk, 3.dp, 3.dp)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "连续两轮没有留下备选",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = SiteInk,
                        )
                        Text(
                            "想换个口味吗？可以调整本餐的选店倾向和来源，只影响这一餐，已留的备选会保留。",
                            style = MaterialTheme.typography.bodySmall,
                            color = SiteInkSoft,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            DeckPillButton(
                                text = "调整本餐条件",
                                onClick = {
                                    state.dismissGuidance()
                                    revealConditions = true
                                    showConditions = true
                                },
                                container = SiteRed,
                                content = SiteOnRed,
                                border = SiteInk,
                                shadow = SiteInk,
                                shadowX = 3.dp,
                                shadowY = 4.dp,
                                minHeight = 40.dp,
                                horizontalPadding = 14.dp,
                                verticalPadding = 6.dp,
                                textStyle = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.testTag("meal_temporary_adjust"),
                            )
                            DeckPillButton(
                                text = "先不用",
                                onClick = { state.dismissGuidance() },
                                container = SitePaperPure,
                                content = SiteInk,
                                border = SiteInk,
                                shadow = SiteInk,
                                minHeight = 40.dp,
                                horizontalPadding = 14.dp,
                                verticalPadding = 6.dp,
                                textStyle = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.testTag("meal_skip_taste_help"),
                            )
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                DeckPillButton(
                    text = "重新洗牌",
                    onClick = { state.reset() },
                    container = palette.accent,
                    content = palette.onAccent,
                    border = palette.border,
                    shadow = palette.shadow,
                    shadowX = 3.dp,
                    shadowY = 4.dp,
                    minHeight = 44.dp,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.background(SiteYellow, RoundedCornerShape(50))
                            .border(2.dp, SiteInk, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "翻牌选店",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = SiteInk,
                        )
                    }
                    Text(
                        text = "${index + 1} / ${minOf(VISIBLE_CARDS_PER_ROUND, history.size + unseen.size)}",
                        style = MaterialTheme.typography.labelMedium.tabularNumerals(),
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.mutedOnCard,
                        modifier = Modifier.testTag("eat_deck_progress"),
                    )
                }

                MerchantDeck(pool.size) {
                    Column(
                        modifier = Modifier.fillMaxWidth().pointerInput(current, pool, saved) {
                            var dx = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dx = 0f },
                                onDragEnd = {
                                    if (dx < -48.dp.toPx()) next()
                                    if (dx > 48.dp.toPx() && live != null) next(true)
                                },
                            ) { _, delta -> dx += delta }
                        }.padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (index > 0) {
                            TextButton(
                                onClick = { index-- },
                                colors = ButtonDefaults.textButtonColors(contentColor = palette.accentDeep),
                                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 32.dp).testTag("eat_previous_button_top"),
                            ) { Text("上一张", fontWeight = FontWeight.ExtraBold) }
                        }
                        AnimatedContent(
                            targetState = current,
                            transitionSpec = { flipTransition() },
                            label = "eat_recommendation_flip",
                        ) { shown ->
                            RecommendationBody(shown, zone, state.aiReasons[shown.key])
                        }
                    }
                }

                BoxWithConstraints(Modifier.fillMaxWidth().padding(end = 4.dp, bottom = 3.dp)) {
                    val stacked = maxWidth < 236.dp || LocalDensity.current.fontScale > 1.25f
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        maxItemsInEachRow = if (stacked) 1 else 2,
                    ) {
                        DeckPillButton(
                            text = "换一家",
                            onClick = { next() },
                            container = palette.paperButton,
                            content = palette.onCard,
                            border = palette.border,
                            shadow = palette.shadow,
                            leadingIcon = Icons.Default.Shuffle,
                            minHeight = 46.dp,
                            modifier = Modifier.weight(1f).testTag("eat_next_button"),
                        )
                        if (live != null && (live.activityId != null || live.profile.merchant.supplyMode == SupplyMode.DELIVERY)) {
                            DeckPillButton(
                                text = "就吃它",
                                onClick = { live.activityId?.let(onSession) ?: onLaunch(live.profile) },
                                container = palette.accent,
                                content = palette.onAccent,
                                border = palette.border,
                                shadow = palette.shadow,
                                shadowX = 3.dp,
                                shadowY = 4.dp,
                                leadingIcon = Icons.AutoMirrored.Filled.OpenInNew,
                                minHeight = 46.dp,
                                modifier = Modifier.weight(1f).testTag("eat_choose_button"),
                            )
                        }
                    }
                }

                if (live == null) Text(
                    "已失效，仅供回看",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedOnCard,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                else FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    DeckPillButton(
                        text = "留备选",
                        onClick = { next(true) },
                        container = palette.paperButton,
                        content = palette.onCard,
                        border = palette.border,
                        shadow = palette.shadow,
                        minHeight = 42.dp,
                        horizontalPadding = 18.dp,
                        verticalPadding = 8.dp,
                        textStyle = MaterialTheme.typography.labelLarge,
                    )
                }
                if (live != null) TextButton(
                    onClick = { onOpenMerchant(current.profile.merchant.id) },
                    colors = ButtonDefaults.textButtonColors(contentColor = palette.accentDeep),
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("eat_open_merchant_button"),
                ) {
                    Text("详情", fontWeight = FontWeight.ExtraBold)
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
    val palette = deckPalette()
    val panelShape = RoundedCornerShape(22.dp)
    Box(modifier.fillMaxWidth().padding(end = 4.dp, bottom = 4.dp)) {
        Column(
            Modifier.fillMaxWidth()
                .deckSurface(palette.front, palette.border, 2.5.dp, panelShape, palette.shadow, 3.dp, 4.dp)
                .padding(14.dp).testTag("meal_conditions_panel"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "调整本餐条件",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = palette.onCard,
            )
            Text(
                "只影响这一餐，不会改动长期饮食偏好。改动后按新条件重新发牌，已留的本餐备选会保留。",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedOnCard,
                modifier = Modifier.testTag("meal_conditions_help"),
            )
            Text("选店倾向", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = palette.accentDeep)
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
                color = palette.mutedOnCard,
            )
            Text("来源范围", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = palette.accentDeep)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MealFilterChip(
                    selected = state.source == null,
                    onClick = { onSource(null) },
                    label = "全部来源",
                    modifier = Modifier.testTag("meal_source_ALL"),
                )
                MealFilterChip(
                    selected = state.source == SupplyMode.DELIVERY,
                    onClick = { onSource(SupplyMode.DELIVERY) },
                    label = "只看外卖",
                    modifier = Modifier.testTag("meal_source_DELIVERY"),
                )
                MealFilterChip(
                    selected = state.source == SupplyMode.CAMPUS_GROUP_MEAL,
                    onClick = { onSource(SupplyMode.CAMPUS_GROUP_MEAL) },
                    label = "只看团餐",
                    modifier = Modifier.testTag("meal_source_CAMPUS_GROUP_MEAL"),
                )
            }
            if (groups.isNotEmpty()) {
                Text("分组", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = palette.accentDeep)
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
            Text("店铺印象", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = palette.accentDeep)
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
            if (aiAvailable) {
                Text("一句话需求（AI 可选）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = palette.accentDeep)
                OutlinedTextField(
                    value = state.temporaryDemand,
                    onValueChange = { state.temporaryDemand = it },
                    placeholder = { Text("例如：想吃清淡一点，预算 15 以内") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.border,
                        focusedContainerColor = palette.paperButton,
                        unfocusedContainerColor = palette.paperButton,
                        focusedTextColor = palette.onCard,
                        unfocusedTextColor = palette.onCard,
                        cursorColor = palette.accent,
                        focusedPlaceholderColor = palette.mutedOnCard,
                        unfocusedPlaceholderColor = palette.mutedOnCard,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("meal_temporary_demand"),
                )
                TextButton(
                    onClick = { onAskAiForRound(state.temporaryDemand.trim()) },
                    enabled = state.temporaryDemand.isNotBlank() && !state.aiLoading,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = palette.accentDeep,
                        disabledContentColor = palette.mutedOnCard.copy(alpha = 0.6f),
                    ),
                    modifier = Modifier.testTag("meal_temporary_ai_request"),
                ) { Text(if (state.aiLoading) "正在安排…" else "让 AI 按这句话排牌", fontWeight = FontWeight.ExtraBold) }
                Text(
                    "未配置 AI 或离线时，仍可用上面的条件本地翻牌。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedOnCard,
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

private data class DeckPalette(
    val border: Color,
    val shadow: Color,
    val cover: Color,
    val front: Color,
    val backLeft: Color,
    val backRight: Color,
    val onCard: Color,
    val mutedOnCard: Color,
    val accent: Color,
    val accentDeep: Color,
    val onAccent: Color,
    val paperButton: Color,
    val artWell: Color,
    val artWellBorder: Color,
    val chipBg: Color,
    val selectedChip: Color,
    val selectedChipInk: Color,
)

@Composable
private fun deckPalette(): DeckPalette {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (dark) DeckPalette(
        border = DarkSiteBorder,
        shadow = DarkSiteShadow,
        cover = DarkSiteCard,
        front = DarkSiteCard,
        backLeft = DarkSiteButter,
        backRight = DarkSiteAvocado,
        onCard = DarkSiteInk,
        mutedOnCard = DarkSiteInkMuted,
        accent = DarkSiteRed,
        accentDeep = DarkSiteRedDeep,
        onAccent = DarkSiteOnRed,
        paperButton = DarkSiteButton,
        artWell = DarkSitePaper,
        artWellBorder = DarkSiteLineSoft,
        chipBg = DarkSiteChipBg,
        selectedChip = DarkSiteChipSelected,
        selectedChipInk = DarkSiteChipSelectedInk,
    ) else DeckPalette(
        border = SiteInk,
        shadow = SiteInk,
        cover = SitePaperPure,
        front = SitePaperPure,
        backLeft = SiteButter,
        backRight = SiteAvocado,
        onCard = SiteInk,
        mutedOnCard = SiteInkMuted,
        accent = SiteRed,
        accentDeep = SiteRedDeep,
        onAccent = SiteOnRed,
        paperButton = SitePaperPure,
        artWell = SitePaper,
        artWellBorder = SiteLineSoft,
        chipBg = SitePaperPure,
        selectedChip = SiteInk,
        selectedChipInk = SitePaperPure,
    )
}

/**
 * 官网粗野主义硬投影 + 粗描边表面：在同一个 draw 节点里先画出「卡片 ∪ 偏移卡片」的
 * 墨色剪影（硬投影与描边同色时焊成一整块），再填内部底色。
 * 这样圆角处不会因两个抗锯齿边缘叠加而露出一条浅色细缝，描边与投影之间也没有台阶感。
 */
private fun Modifier.deckSurface(
    container: Color,
    border: Color,
    borderWidth: Dp,
    shape: Shape,
    shadow: Color? = null,
    shadowX: Dp = 0.dp,
    shadowY: Dp = 0.dp,
): Modifier = drawBehind {
    val outline = shape.createOutline(size, layoutDirection, this)
    val bw = borderWidth.toPx()
    val dx = shadowX.toPx()
    val dy = shadowY.toPx()
    if (shadow != null && shadow == border && (dx != 0f || dy != 0f)) {
        val card = Path().apply { addOutline(outline) }
        val shifted = Path().apply {
            addOutline(outline)
            translate(Offset(dx, dy))
        }
        val silhouette = Path()
        silhouette.op(card, shifted, PathOperation.Union)
        drawPath(silhouette, border)
    } else {
        if (shadow != null) translate(dx, dy) { drawOutline(outline, shadow) }
        drawOutline(outline, border)
    }
    if (bw > 0f && size.width > bw * 2 && size.height > bw * 2) {
        val inner = shape.createOutline(Size(size.width - bw * 2, size.height - bw * 2), layoutDirection, this)
        translate(bw, bw) { drawOutline(inner, container) }
    } else {
        drawOutline(outline, container)
    }
}

/** 官网翻牌正面的红色虚线内框（CSS: 3px dashed red, outline-offset:-15px）。 */
private fun Modifier.dashedOutline(
    color: Color,
    inset: Dp = 7.dp,
    radius: Dp = 20.dp,
    width: Dp = 2.5.dp,
): Modifier = drawBehind {
    val i = inset.toPx()
    if (size.width <= i * 2 || size.height <= i * 2) return@drawBehind
    drawRoundRect(
        color = color,
        topLeft = Offset(i, i),
        size = Size(size.width - i * 2, size.height - i * 2),
        cornerRadius = CornerRadius(radius.toPx()),
        style = Stroke(
            width = width.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 7.dp.toPx()), 0f),
        ),
    )
}

@Composable
private fun MerchantDeck(candidateCount: Int, cover: Boolean = false, content: @Composable () -> Unit) {
    val palette = deckPalette()
    val shape = RoundedCornerShape(26.dp)
    val layers = deckBackLayerCount(candidateCount)
    Box(
        Modifier.fillMaxWidth().padding(
            start = 6.dp,
            end = 16.dp,
            top = if (layers > 0) 12.dp else 4.dp,
            bottom = 14.dp,
        ),
    ) {
        repeat(layers) { layer ->
            val left = layer == 0
            // 背层比主卡窄一圈、只在小角度内倾斜，只从顶边探出，不在右侧阴影外露出细碎色条。
            Box(
                Modifier.matchParentSize()
                    .padding(horizontal = 10.dp)
                    .offset(x = if (left) (-2).dp else 2.dp, y = (-3).dp)
                    .rotate(if (left) -2f else 2f)
                    .background(if (left) palette.backLeft else palette.backRight, shape)
                    .border(2.dp, palette.border, shape)
                    .testTag("eat_back_layer_$layer"),
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth()
                .deckSurface(
                    container = if (cover) palette.cover else palette.front,
                    border = palette.border,
                    borderWidth = 3.dp,
                    shape = shape,
                    shadow = palette.shadow,
                    shadowX = 5.dp,
                    shadowY = 6.dp,
                )
                .testTag("eat_recommendation_card"),
        ) {
            if (cover) Box(Modifier.fillMaxWidth().dashedOutline(palette.accent)) { content() } else content()
        }
    }
}

@Composable
private fun DeckPillButton(
    text: String,
    onClick: () -> Unit,
    container: Color,
    content: Color,
    border: Color,
    modifier: Modifier = Modifier,
    shadow: Color? = null,
    shadowX: Dp = 2.dp,
    shadowY: Dp = 3.dp,
    leadingIcon: ImageVector? = null,
    minHeight: Dp = 46.dp,
    horizontalPadding: Dp = 16.dp,
    verticalPadding: Dp = 10.dp,
    textStyle: TextStyle? = null,
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .heightIn(min = minHeight)
            .then(
                if (shadow != null) {
                    Modifier.deckSurface(container, border, 2.dp, shape, shadow, shadowX, shadowY)
                } else {
                    Modifier.background(container, shape).border(2.dp, border, shape)
                },
            )
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = textStyle ?: MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.ExtraBold,
            color = content,
        )
    }
}

/** 官网贴纸标签：墨色描边 + 黄油/牛油果/蜜桃色块的胶囊小签。 */
@Composable
private fun DeckTag(text: String, container: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .background(container, shape)
            .border(1.5.dp, SiteInk, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = SiteInk,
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
    val palette = deckPalette()
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .background(if (selected) palette.selectedChip else palette.chipBg, shape)
            .border(2.dp, if (selected) palette.selectedChip else palette.border, shape)
            .clip(shape)
            .selectable(selected = selected, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            color = if (selected) palette.selectedChipInk else palette.onCard,
        )
    }
}

/** 官网翻牌菜单的四张食物图：拉面碗 / 照烧饭 / 饺子 / 吐司，按店名与供给形态稳定映射。 */
private fun mealArtRes(merchant: Merchant): Int {
    val name = merchant.name.lowercase()
    return when {
        listOf("吐司", "面包", "贝果", "三明治", "烘焙", "蛋糕", "bakery", "bread", "toast", "cake").any { it in name } ->
            R.drawable.deck_art_toast
        listOf("拉面", "面", "粉", "汤", "ramen", "noodle").any { it in name } ->
            R.drawable.deck_art_bowl
        listOf("饺", "馄饨", "小笼", "包子", "生煎", "gyoza", "dumpling").any { it in name } ->
            R.drawable.deck_art_gyoza
        merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL -> R.drawable.deck_art_rice
        merchant.supplyMode == SupplyMode.ONLINE_BAKERY || merchant.supplyMode == SupplyMode.RETAIL_BRAND -> R.drawable.deck_art_toast
        else -> when ((merchant.id.hashCode() and Int.MAX_VALUE) % 4) {
            0 -> R.drawable.deck_art_rice
            1 -> R.drawable.deck_art_bowl
            2 -> R.drawable.deck_art_gyoza
            else -> R.drawable.deck_art_toast
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecommendationBody(recommendation: Recommendation, zone: java.time.ZoneId, aiReason: String?) {
    val merchant = recommendation.profile.merchant
    val palette = deckPalette()
    val compact = LocalDensity.current.fontScale > 1.25f
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 官网翻牌背面的 .flip-art 插画槽：纸色底 + 细线框 + 居中官方插画。
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = if (compact) 112.dp else 142.dp)
                .background(palette.artWell, RoundedCornerShape(18.dp))
                .border(1.5.dp, palette.artWellBorder, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(mealArtRes(merchant)),
                contentDescription = null,
                modifier = Modifier.size(if (compact) 92.dp else 122.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = merchant.supplyMode.displayName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.6.sp,
                color = palette.accentDeep,
            )
            if (merchant.supplyMode == SupplyMode.DELIVERY && recommendation.referencePriceCents != null) {
                Text(
                    text = "参考 ${Money.formatYuan(recommendation.referencePriceCents)}",
                    style = MaterialTheme.typography.labelMedium.tabularNumerals(),
                    fontWeight = FontWeight.ExtraBold,
                    color = palette.accentDeep,
                )
            }
        }
        Text(
            text = merchant.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Start,
            color = palette.onCard,
            modifier = Modifier.fillMaxWidth().testTag("eat_recommendation_name"),
        )

        if (!aiReason.isNullOrBlank()) {
            Text(
                text = "AI 推荐理由 · $aiReason",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.onCard,
                modifier = Modifier.fillMaxWidth().testTag("meal_ai_reason"),
            )
        } else {
            Text(
                text = "本地依据 · ${merchant.supplyMode.displayName}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedOnCard,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val modeTag = when (merchant.supplyMode) {
                SupplyMode.DELIVERY -> SiteButter
                SupplyMode.CAMPUS_GROUP_MEAL -> SiteAvocado
                SupplyMode.ONLINE_BAKERY -> SitePeach
                SupplyMode.RETAIL_BRAND -> SiteYellow
            }
            DeckTag(merchant.supplyMode.displayName, modeTag)
            DeckTag(
                merchant.stance.displayName,
                if (merchant.stance == MerchantStance.FAVORITE) SiteAvocado else SitePaperPure,
            )
            recommendation.profile.groups.forEach { group ->
                DeckTag("#${group.name}", SitePeach)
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
                    color = palette.onCard,
                )
                session?.cutoff?.let {
                    Text(
                        "截单 " + format.format(java.time.Instant.ofEpochMilli(it)),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedOnCard,
                    )
                }
                session?.pickup?.let {
                    Text(
                        "取餐 " + format.format(java.time.Instant.ofEpochMilli(it)),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedOnCard,
                    )
                }
                if (recommendation.reasonTexts.isNotEmpty()) {
                    Text(
                        "推荐依据",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = palette.accentDeep,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Column(modifier = Modifier.testTag("eat_reason_list"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        recommendation.reasonTexts.forEach { reason ->
                            Text("· $reason", style = MaterialTheme.typography.bodyMedium, color = palette.onCard)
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
                fontWeight = FontWeight.ExtraBold,
                color = palette.accentDeep,
            )
            Column(
                modifier = Modifier.testTag("eat_reason_list"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                recommendation.reasonTexts.forEach { reason ->
                    Text("· $reason", style = MaterialTheme.typography.bodyMedium, color = palette.onCard)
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
    val palette = deckPalette()
    val shape = RoundedCornerShape(26.dp)
    Box(Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 4.dp, bottom = 14.dp)) {
        Column(
            modifier = modifier.fillMaxWidth()
                .deckSurface(palette.cover, palette.border, 3.dp, shape, palette.shadow, 5.dp, 6.dp)
                .dashedOutline(palette.accent)
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(0.84f)
                    .background(SiteButter, RoundedCornerShape(28.dp))
                    .border(2.dp, SiteInk, RoundedCornerShape(28.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.deck_hero),
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().aspectRatio(620f / 555f),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                color = palette.onCard,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = palette.mutedOnCard,
            )
            DeckPillButton(
                text = actionText,
                onClick = onAction,
                container = palette.accent,
                content = palette.onAccent,
                border = palette.border,
                shadow = palette.shadow,
                shadowX = 3.dp,
                shadowY = 4.dp,
                leadingIcon = Icons.Default.Add,
                minHeight = 46.dp,
                horizontalPadding = 20.dp,
            )
        }
    }
}