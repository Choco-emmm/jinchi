package com.campuseats.ui.eat

import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealSlot
import java.time.Instant
import java.time.ZoneId

/** UI-thread holder. Only meal data survives removal of the composable, never callbacks or views. */
class FlipSessionStore {
    private val sessions = mutableMapOf<Pair<Long, MealSlot>, MealDeck>()

    internal fun deck(day: Long, slot: MealSlot, initial: MealDeck? = null): MealDeck {
        val key = day to slot
        val existing = sessions[key]
        if (initial == null || initial.sessionKey != null) {
            if (existing != null) return existing
        }
        // Home callbacks (including failed keep rollbacks) mutate their own holder.
        // On recreation move the session to that fresh holder, never to another meal.
        val active = initial?.takeIf { it.sessionKey == null } ?: MealDeck()
        if (existing != null) active.restoreFrom(existing)
        active.sessionKey = key
        sessions[key] = active
        return active
    }

    internal fun clear() = sessions.clear()

    internal companion object {
        val process = FlipSessionStore()
    }
}

// Existing home callers supply HomeMeal.label and the slot display name.
// Match the same calendar formatter, including dates across New Year.
internal fun homeFlipTarget(
    label: String,
    slotLabel: String?,
    now: Long,
    zone: ZoneId,
): Pair<Long, MealSlot>? {
    if (now == Long.MIN_VALUE) return null
    val slot = MealSlot.entries.find { it.displayName == slotLabel } ?: return null
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
    val day = (today..today + 6).firstOrNull {
        HomeGroupSummary.mealDayLabel(it, today) + slot.displayName == label
    } ?: return null
    return day to slot
}
