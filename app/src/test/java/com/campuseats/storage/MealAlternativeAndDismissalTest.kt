package com.campuseats.storage

import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MealAlternativeAndDismissalTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun keepAlternative_isIdempotent_andScopedByMealAndActivity() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val prefs = UserPreferencesRepository(TestFixtures.newTestDataStore(tempFolder.root, backgroundScope), clock)

        val day = 20_370L
        prefs.keepAlternative(day, MealSlot.LUNCH, "merchant-1", "activity-1")
        prefs.keepAlternative(day, MealSlot.LUNCH, "merchant-1", "activity-1")
        prefs.keepAlternative(day, MealSlot.LUNCH, "merchant-1", "activity-1")

        val saved = prefs.observeMealAlternatives().first()
        assertThat(saved).containsExactly(
            MealAlternative(day, MealSlot.LUNCH, "merchant-1", "activity-1"),
        )

        // Same merchant, next session or next meal are tracked independently.
        prefs.keepAlternative(day, MealSlot.LUNCH, "merchant-1", "activity-2")
        prefs.keepAlternative(day, MealSlot.DINNER, "merchant-1", "activity-1")
        assertThat(prefs.observeMealAlternatives().first()).hasSize(3)
    }

    @Test
    fun dismissAndRestoreMealActivity_scopedToExactMealAndSession_withoutAffectingOthers() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val prefs = UserPreferencesRepository(TestFixtures.newTestDataStore(tempFolder.root, backgroundScope), clock)

        val today = 20_370L
        val tomorrow = today + 1

        // Dismiss activity-1 for today's lunch twice (idempotent).
        prefs.dismissMealActivity(today, MealSlot.LUNCH, "activity-1")
        prefs.dismissMealActivity(today, MealSlot.LUNCH, "activity-1")

        val dismissed = prefs.observeDismissedMealActivities().first()
        assertThat(dismissed).containsExactly(
            MealDismissedActivity(today, MealSlot.LUNCH, "activity-1"),
        )

        // Same meal, different activity (e.g. same merchant's next session) is NOT dismissed.
        val lunchIds = dismissed.filter { it.day == today && it.slot == MealSlot.LUNCH }.map { it.activityId }.toSet()
        assertThat(lunchIds).contains("activity-1")
        assertThat(lunchIds).doesNotContain("activity-2")

        // Next meal (dinner) and next day (tomorrow lunch) are NOT affected.
        val dinnerIds = dismissed.filter { it.day == today && it.slot == MealSlot.DINNER }.map { it.activityId }.toSet()
        val tomorrowLunchIds = dismissed.filter { it.day == tomorrow && it.slot == MealSlot.LUNCH }.map { it.activityId }.toSet()
        assertThat(dinnerIds).isEmpty()
        assertThat(tomorrowLunchIds).isEmpty()

        // Restoring removes only that meal/activity entry.
        prefs.restoreMealActivity(today, MealSlot.LUNCH, "activity-1")
        assertThat(prefs.observeDismissedMealActivities().first()).isEmpty()
    }
}
