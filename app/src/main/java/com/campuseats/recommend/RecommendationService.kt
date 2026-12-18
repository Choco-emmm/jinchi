package com.campuseats.recommend

import com.campuseats.core.Clock
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealRecordRepository
import com.campuseats.storage.RecommendationPoolPolicy
import com.campuseats.storage.assignedOnly
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantRepository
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
) {
    fun observeRecommendations(
        filters: RecommendationFilters = RecommendationFilters(),
        targetEpochDay: Long? = null,
        targetSlot: com.campuseats.storage.MealSlot? = null,
    ): Flow<List<Recommendation>> {
        val merchants: Flow<List<MerchantProfile>> = merchantRepository.observeMerchants()
        val records: Flow<List<MealRecord>> = mealRecordRepository.observeAllRecords()
        return combine(
            merchants,
            records,
            urgentProvider.observeUrgentCutoffs(),
            bookableProvider.observeBookableMeals(),
            policyFlow,
        ) { merchantList, recordList, urgent, bookableMeals, policy ->
            val targeted = targetEpochDay != null && targetSlot != null
            val now = clock.nowEpochMillis()
            val sessions = if (!targeted) bookableMeals else bookableMeals.filter {
                it.mealDateEpochDay == targetEpochDay && it.mealSlot?.name == targetSlot?.name &&
                    (it.cutoff == null || it.cutoff > now)
            }
            val available = MealAvailability(sessions, urgent, policy).forTarget(
                targetEpochDay, targetSlot, clock.today().toEpochDay().toInt(), clock.nowEpochMillis(),
            )
            val ranked = engine.rank(
                candidates = merchantList,
                recordsByMerchant = recordList.assignedOnly().groupBy { it.merchantId!! },
                urgentCutoffs = available.urgent,
                filters = filters,
                antiRepeatMode = if (targeted) AntiRepeatMode.DOWNGRAGE else AntiRepeatMode.HARD_EXCLUDE,
                nowEpochMillis = clock.nowEpochMillis(),
                todayEpochDay = clock.today().toEpochDay().toInt(),
                policy = policy,
                bookableMeals = available.meals,
                targetSlot = targetSlot,
            )
            if (!targeted) return@combine ranked
            val byMerchant = available.meals.groupBy { it.merchantId }
            ranked.flatMap { pick ->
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
