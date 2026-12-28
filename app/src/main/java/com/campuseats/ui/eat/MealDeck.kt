package com.campuseats.ui.eat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.campuseats.core.Clock
import com.campuseats.core.SystemClock
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.ExplorationLevel
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import kotlin.random.Random

internal val Recommendation.key get() = profile.merchant.id to activityId
private const val ROUND_LIMIT = 5

internal data class MealDeckSummary(
    val current: Recommendation?,
    val live: Recommendation?,
    val position: Int,
    val total: Int,
    val finished: Boolean,
    val canGoBack: Boolean,
    val alternatives: List<Pair<String, String?>>,
    val newAlternatives: Int,
    val roundsWithoutNewAlternatives: Int,
)

/** One instance per target meal. Only revealed cards are committed to a round. */
class MealDeckPolicy(
    private val clock: Clock = SystemClock(),
    private val sample: () -> Double = { Random.nextDouble() },
) {
    private var history by mutableStateOf(emptyList<Recommendation>())
    private var cursor by mutableIntStateOf(-1)
    private var finished by mutableStateOf(false)
    private val seen = mutableSetOf<Pair<String, String?>>()
    private var kept by mutableStateOf(emptyList<Pair<String, String?>>())
    private var additions by mutableIntStateOf(0)
    private var priorEmptyRounds by mutableIntStateOf(0)
    internal var filters by mutableStateOf(RecommendationFilters())
    internal var source by mutableStateOf<SupplyMode?>(null)
    internal var preference by mutableStateOf(ExplorationLevel.BALANCED)
    internal var aiOrder by mutableStateOf(emptyList<Pair<String, String?>>())
        private set
    internal var aiLoading by mutableStateOf(false)

    internal fun applyAiOrder(keys: List<Pair<String, String?>>) {
        aiOrder = keys
    }

    internal fun eligible(recommendations: List<Recommendation>): List<Recommendation> {
        val now = clock.nowEpochMillis()
        return recommendations.filter { card ->
            val merchant = card.profile.merchant
            merchant.stance != MerchantStance.AVOID && (source == null || merchant.supplyMode == source) &&
                (card.session?.cutoff?.let { it > now } ?: true)
        }.distinctBy { it.key }
    }

    private fun remaining(pool: List<Recommendation>) = pool
        .filter { card -> history.none { it.key == card.key } }

    internal fun summary(
        recommendations: List<Recommendation>,
        alternatives: List<Pair<String, String?>> = emptyList(),
    ): MealDeckSummary {
        val pool = eligible(recommendations)
        val shown = history.getOrNull(cursor)
        val live = pool.firstOrNull { it.key == shown?.key }
        val total = if (finished) history.size else minOf(ROUND_LIMIT, history.size + remaining(pool).size)
        return MealDeckSummary(
            current = live ?: shown, live = live, position = minOf(cursor + 1, total), total = total,
            finished = finished, canGoBack = cursor > 0, alternatives = (alternatives + kept).distinct(),
            newAlternatives = additions,
            roundsWithoutNewAlternatives = when {
                additions > 0 -> 0
                finished -> priorEmptyRounds + 1
                else -> priorEmptyRounds
            },
        )
    }

    internal fun previous() {
        if (cursor > 0) cursor--
    }

    internal fun nextRound() {
        if (additions > 0) priorEmptyRounds = 0 else if (finished) priorEmptyRounds++
        additions = 0
        history = emptyList()
        cursor = -1
        finished = false
    }

    internal fun removeAlternative(key: Pair<String, String?>) {
        kept = kept - key
    }

    /** Returns only a newly kept, still eligible card for persistence by the host. */
    internal fun advance(
        recommendations: List<Recommendation>,
        keep: Boolean = false,
        alternatives: List<Pair<String, String?>> = emptyList(),
    ): Recommendation? {
        val pool = eligible(recommendations)
        val shown = history.getOrNull(cursor)
        val added = if (keep) pool.find { it.key == shown?.key && it.key !in alternatives && it.key !in kept } else null
        if (added != null) {
            kept = kept + added.key
            additions++
        }
        if (cursor + 1 < history.size) {
            cursor++
            return added
        }
        val choices = if (finished || history.size >= ROUND_LIMIT) emptyList() else remaining(pool)
        if (choices.isEmpty()) {
            if (history.isNotEmpty()) {
                cursor = history.size
                finished = true
            }
            return added
        }
        val pick = draw(choices.filter { it.key !in seen }.ifEmpty { choices })
        cursor = history.size
        history += pick
        seen += pick.key
        return added
    }

    private fun draw(choices: List<Recommendation>): Recommendation =
        drawMealCard(choices, history, aiOrder, preference, sample)
}

internal fun drawMealCard(
    choices: List<Recommendation>, history: List<Recommendation>, aiOrder: List<Pair<String, String?>>,
    preference: ExplorationLevel, sample: () -> Double = { Random.nextDouble() },
): Recommendation {
    aiOrder.firstNotNullOfOrNull { key -> choices.find { it.key == key } }?.let { return it }
    val merchants = history.map { it.profile.merchant.id }
    val otherShops = choices.filter { it.profile.merchant.id !in merchants }.ifEmpty { choices }
    val historyCanteens = history.mapNotNullTo(mutableSetOf()) { it.canteenGroupId }
    val otherStrata = if (historyCanteens.isEmpty()) {
        otherShops
    } else {
        otherShops.filter { it.canteenGroupId == null || it.canteenGroupId !in historyCanteens }
            .ifEmpty { otherShops }
    }
    val categories = history.flatMapTo(mutableSetOf()) { it.categories() }
    val varied = otherStrata.filter { card -> card.categories().none { it in categories } }
        .ifEmpty { otherStrata }
    val scores = varied.map { card ->
        val familiar = card.lastEatenAtEpochMillis != null || card.profile.merchant.stance == MerchantStance.FAVORITE
        val preferred = when (preference) {
            ExplorationLevel.BALANCED -> false
            ExplorationLevel.CAUTIOUS -> familiar
            ExplorationLevel.ADVENTUROUS -> !familiar
        }
        card to card.score + if (preferred) 40.0 else 0.0
    }
    // First draw stays within two good reviews of the strongest match.
    // Subsequent draws leave room for lower-ranked options.
    val threshold = if (history.isEmpty()) scores.maxOf { it.second } - 20.0 else Double.NEGATIVE_INFINITY
    val eligibleWeights = scores.filter { it.second >= threshold }
        .map { (card, score) -> card to (score + 56.0).coerceAtLeast(1.0) }
    // 按食堂/商家分层均衡权重：同一食堂下档口/单品再多，整体总权重仍为单层均值，不压过其他食堂或商家。
    val strata = eligibleWeights.groupBy { (card, _) -> card.canteenGroupId ?: card.profile.merchant.id }
        .values.map { group -> group to group.map { it.second }.average() }
    var ticket = sample() * strata.sumOf { it.second }
    for ((group, average) in strata) {
        if (ticket < average) {
            var within = ticket * group.size
            for ((card, weight) in group) {
                if (within < weight) return card
                within -= weight
            }
            return group.last().first
        }
        ticket -= average
    }
    return strata.last().first.last().first
}

// A diversity hint only. Never present inferred categories as menu or price evidence.
private val foodTypes = Regex("面包|贝果|吐司|寿司|沙拉|轻食|汉堡|披萨|饺子|馄饨|麻辣烫|米粉|米线|面|饭|粥|饼")

private fun Recommendation.categories(): Set<String> = buildSet {
    profile.groups.forEach { add(it.id) }
    val description = session?.summary?.takeIf { it.isNotBlank() } ?: merchantName
    foodTypes.findAll(description).forEach { add(it.value) }
}

// Keep the original weighted draw for the opening pool. Later arrivals form a FIFO
// behind it, even when a subsequent emission reorders or re-scores the whole pool.
internal class FlipQueue {
    private var opening by mutableStateOf<List<Pair<String, String?>>?>(null)
    private var tail by mutableStateOf(emptyList<Pair<String, String?>>())

    fun clear() {
        opening = null
        tail = emptyList()
    }

    fun update(pool: List<Recommendation>) {
        val keys = pool.mapTo(linkedSetOf()) { it.key }
        val original = opening
        if (original == null) {
            if (keys.isNotEmpty()) opening = keys.toList()
            return
        }
        opening = original.filter { it in keys }
        val retained = tail.filter { it in keys }
        keys.removeAll(original.toSet())
        keys.removeAll(retained.toSet())
        tail = retained + keys
    }

    fun choices(available: List<Recommendation>): List<Recommendation> {
        val original = opening ?: return available
        val byKey = available.associateBy { it.key }
        return original.mapNotNull { byKey[it] }.ifEmpty {
            tail.firstNotNullOfOrNull { byKey[it] }?.let { listOf(it) } ?: available
        }
    }
}

internal fun MealDeck.reconcile(pool: List<Recommendation>, valid: List<Recommendation>) {
    queue.update(pool)
    val byKey = pool.associateBy { it.key }
    val all = valid.associateBy { it.key }
    kept = kept.mapNotNull { all[it.key] }
    seen.retainAll(byKey.keys)
    val before = history.take(cursor.coerceIn(0, history.size)).count { it.key in byKey }
    val atEnd = roundFinished && cursor >= history.size
    history = history.mapNotNull { byKey[it.key] }
    cursor = if (atEnd) history.size else minOf(before, history.lastIndex)
}

internal fun List<Recommendation>.eligibleFlipCards(nowEpochMillis: Long): List<Recommendation> =
    filter { card ->
        card.profile.merchant.stance != MerchantStance.AVOID &&
            (card.session?.cutoff?.let { it > nowEpochMillis } ?: true)
    }.distinctBy { it.key }
