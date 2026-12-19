package com.campuseats.recommend

import com.campuseats.storage.MealSlot
import kotlinx.coroutines.CancellationException

internal data class MealAiTarget(val epochDay: Long, val slot: MealSlot)
internal data class MealAiOption(
    val merchantId: String,
    val activityId: String?,
    val cutoff: Long?,
    val pickup: Long? = null,
    val pickupLocation: String? = null,
    val summary: String? = null,
)

/** 备选比较时送往 Prompt 的场次级信息：菜单摘要 / 取餐 / 截单 / 取餐点。 */
data class MealCompareContext(
    val merchantId: String,
    val summary: String? = null,
    val pickupAtEpochMillis: Long? = null,
    val cutoffAtEpochMillis: Long? = null,
    val pickupLocation: String? = null,
)

/** 页面作用域内按餐次保留最后一次有效推荐。模型只能调整现有候选顺序。 */
internal class MealAiDeck(private val now: () -> Long) {
    private data class Result(val request: String, val options: List<MealAiOption>)
    private val saved = mutableMapOf<MealAiTarget, Result>()
    private val active = mutableSetOf<MealAiTarget>()
    private val requests = mutableMapOf<MealAiTarget, Any>()

    fun local(target: MealAiTarget) {
        requests.remove(target)
        active.remove(target)
    }

    private fun valid(options: List<MealAiOption>, available: List<MealAiOption>): List<MealAiOption> {
        val instant = now()
        return options.distinct().filter { it in available && (it.cutoff == null || it.cutoff > instant) }
    }

    fun current(target: MealAiTarget, available: List<MealAiOption>): List<MealAiOption> =
        if (target in active) valid(saved[target]?.options.orEmpty(), available) else emptyList()

    suspend fun request(
        target: MealAiTarget,
        context: String,
        authorized: Boolean,
        pool: () -> List<MealAiOption>,
        generate: suspend (List<MealAiOption>) -> List<MealAiOption>,
    ): Boolean {
        local(target)
        if (!authorized) return false
        val snapshot = pool()
        val candidates = valid(snapshot, snapshot)
        if (candidates.isEmpty()) return false
        val cached = saved[target]
        if (cached?.request == context && valid(cached.options, candidates).isNotEmpty()) {
            active.add(target)
            return true
        }
        val token = Any()
        requests[target] = token
        try {
            val response = generate(candidates)
            if (requests[target] !== token || response.any { it !in candidates }) return false
            val usable = valid(response, pool())
            if (usable.isEmpty()) return false
            saved[target] = Result(context, usable)
            active.add(target)
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        } finally {
            if (requests[target] === token) requests.remove(target)
        }
    }
}
