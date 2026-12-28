package com.campuseats.ui.meal

import com.campuseats.core.DAY_MILLIS
import com.campuseats.storage.MealRecord
import com.campuseats.storage.TrackedItem

/**
 * 记一餐品名快捷点选候选：本商家关注单品（三档全部）在前，
 * 最近 90 天历史用餐品名在后；历史按出现餐数降序，同频保持原始顺序，最多保留 [MAX_SUGGESTIONS] 个。
 * 调用方可传入全部记录或单个商家的记录。
 */
internal object MealSuggestions {

    const val HISTORY_WINDOW_DAYS: Long = 90
    const val MAX_SUGGESTIONS: Int = 8

    fun from(tracked: List<TrackedItem>, records: List<MealRecord>, now: Long): List<String> {
        val recentFrom = now - HISTORY_WINDOW_DAYS * DAY_MILLIS
        val seen = LinkedHashSet<String>()
        tracked.forEach { add(seen, it.itemName) }
        records.filter { record ->
            !record.gifted && record.eatenAtEpochMillis?.let { it in recentFrom..now } == true
        }.flatMap { it.dishNames() }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.forEach { add(seen, it.key) }
        return seen.toList().take(MAX_SUGGESTIONS)
    }

    private fun add(seen: MutableSet<String>, raw: String) {
        val cleaned = raw.trim()
        if (cleaned.isNotEmpty()) seen.add(cleaned)
    }
}

internal fun MealRecord.dishNames(): List<String> =
    items.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct()
        .ifEmpty { MealItemChips.parseLegacy(itemNames) }
