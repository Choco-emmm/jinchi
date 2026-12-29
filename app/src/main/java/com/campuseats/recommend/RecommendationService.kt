package com.campuseats.recommend

import com.campuseats.campus.SavedEntryFavoriteStore

import com.campuseats.core.Clock
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealRecordRepository
import com.campuseats.storage.PantryItem
import com.campuseats.storage.RecommendationPoolPolicy
import com.campuseats.storage.assignedOnly
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/** Provides urgent campus group-meal cutoffs that boost daily recommendations. */
interface UrgentGroupMealProvider {
    fun observeUrgentCutoffs(): Flow<Map<String, Long>>
}

object NoUrgentGroupMeals : UrgentGroupMealProvider {
    override fun observeUrgentCutoffs(): Flow<Map<String, Long>> = flowOf(emptyMap())
}

/** 提供此刻可订中的校园团餐摘要，供推荐候选池按取餐窗口实时准入。 */
interface BookableActivityProvider {
    fun observeBookableMeals(): Flow<List<BookableMealActivity>>
}

object NoBookableMeals : BookableActivityProvider {
    override fun observeBookableMeals(): Flow<List<BookableMealActivity>> = flowOf(emptyList())
}

/**
 * 把仓库数据装配成「翻牌候选队列」，业务排序全部委托给纯 Kotlin [RecommendationEngine]。
 */
class RecommendationService(
    private val merchantRepository: MerchantRepository,
    private val mealRecordRepository: MealRecordRepository,
    private val urgentProvider: UrgentGroupMealProvider,
    private val clock: Clock,
    private val engine: RecommendationEngine = RecommendationEngine(),
    private val bookableProvider: BookableActivityProvider = NoBookableMeals,
    private val policyFlow: Flow<RecommendationPoolPolicy> = flowOf(RecommendationPoolPolicy.DEFAULT),
    private val pantryStockFlow: Flow<List<PantryItem>> = flowOf(emptyList()),
    private val placeFlow: Flow<List<Place>> = flowOf(emptyList()),
    private val savedEntryFavoriteStore: SavedEntryFavoriteStore? = null,
) {
    fun observeRecommendations(
        filters: RecommendationFilters = RecommendationFilters(),
        targetEpochDay: Long? = null,
        targetSlot: com.campuseats.storage.MealSlot? = null,
    ): Flow<List<Recommendation>> {
        val rawMerchants = merchantRepository.observeMerchants()
        val merchants: Flow<List<MerchantProfile>> = savedEntryFavoriteStore?.let { store ->
            combine(rawMerchants, store.changes) { profiles, _ -> store.recommendationProfiles(profiles) }
        } ?: rawMerchants
        val records: Flow<List<MealRecord>> = mealRecordRepository.observeAllRecords()
        val policyPantryPlaces = combine(policyFlow, pantryStockFlow, placeFlow) { policy, stock, places ->
            Triple(policy, stock, places)
        }
        return combine(
            merchants,
            records,
            urgentProvider.observeUrgentCutoffs(),
            bookableProvider.observeBookableMeals(),
            policyPantryPlaces,
        ) { merchantList, recordList, urgent, bookableMeals, extras ->
            val (policy, pantryStock, places) = extras
            val canteenByPlaceId = places.mapNotNull { place ->
                when (place.kind) {
                    PlaceKind.CANTEEN -> place.id to place.id
                    PlaceKind.STALL -> place.parentCanteenId?.let { place.id to it }
                    else -> null
                }
            }.toMap()
            val canteenGroupByMerchant = merchantList.mapNotNull { profile ->
                val merchant = profile.merchant
                val canteenId = merchant.placeId?.let(canteenByPlaceId::get)
                    ?: merchant.id.takeIf {
                        merchant.supplyMode == SupplyMode.ON_SITE && merchant.venueKind == OnSiteKind.CANTEEN
                    }
                canteenId?.let { merchant.id to it }
            }.toMap()
            val targeted = targetEpochDay != null && targetSlot != null
            val now = clock.nowEpochMillis()
            val todayEpochDay = clock.today().toEpochDay().toInt()
            val sessions = if (!targeted) bookableMeals else bookableMeals.filter {
                it.mealDateEpochDay == targetEpochDay && it.mealSlot?.name == targetSlot?.name &&
                    (it.cutoff == null || it.cutoff > now)
            }
            val available = MealAvailability(sessions, urgent, policy).forTarget(
                targetEpochDay, targetSlot, todayEpochDay, clock.nowEpochMillis(),
            )
            val ranked = engine.rank(
                candidates = merchantList,
                recordsByMerchant = recordList.assignedOnly().groupBy { it.merchantId!! },
                urgentCutoffs = available.urgent,
                filters = filters,
                antiRepeatMode = if (targeted) AntiRepeatMode.DOWNGRAGE else AntiRepeatMode.HARD_EXCLUDE,
                nowEpochMillis = clock.nowEpochMillis(),
                todayEpochDay = todayEpochDay,
                policy = policy,
                bookableMeals = available.meals,
                targetSlot = targetSlot,
                canteenGroupByMerchant = canteenGroupByMerchant,
            )
            val targetDay = targetEpochDay ?: todayEpochDay.toLong()
            val pantryCandidates = if (
                policy.includePantryStock && targetDay == todayEpochDay.toLong() &&
                filters.stance == null && filters.groupId == null &&
                filters.venueKind == null && filters.canteenPlaceIds.isEmpty()
            ) {
                val merchantNames = merchantList.associate { it.merchant.id to it.merchant.name }
                pantryStock.asSequence()
                    .filter { it.quantity > 0 && it.depletedAtEpochMillis == null }
                    .map { item ->
                        pantryRecommendation(
                            item = item,
                            todayEpochDay = todayEpochDay,
                            sourceName = pantrySourceName(item, merchantNames),
                        )
                    }
                    .toList()
            } else {
                emptyList()
            }
            val rankedWithPantry = (ranked + pantryCandidates).sortedWith(
                compareByDescending<Recommendation> { it.score }.thenBy { it.merchantName },
            )
            if (!targeted) return@combine rankedWithPantry
            val byMerchant = available.meals.groupBy { it.merchantId }
            rankedWithPantry.flatMap { pick ->
                if (pick.pantryItem != null) return@flatMap listOf(pick)
                val matches = byMerchant[pick.profile.merchant.id].orEmpty()
                if (matches.isEmpty()) listOf(pick) else matches.map { session ->
                    val sessionCutoff = session.urgentCutoff?.takeIf {
                        it > now && it <= now + com.campuseats.storage.GroupBuyRepository.URGENT_WINDOW_MILLIS
                    }
                    val reasons = pick.reasons.filterNot { it is RecommendationReason.GroupMealClosing } +
                        listOfNotNull(sessionCutoff?.let {
                            RecommendationReason.GroupMealClosing(((it - now) / 60_000L).coerceAtLeast(0L))
                        })
                    pick.copy(
                        session = session,
                        urgentCutoffAtEpochMillis = sessionCutoff,
                        reasons = reasons,
                    )
                }
            }
        }
    }
}
