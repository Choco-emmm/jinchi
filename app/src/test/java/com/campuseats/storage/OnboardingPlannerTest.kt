package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OnboardingPlannerTest {

    @Test
    fun groupSetupOnlyForFirstCampusVisit() {
        assertThat(OnboardingPlanner.offerGroupSetup(true, true, false)).isTrue()
        assertThat(OnboardingPlanner.offerGroupSetup(false, true, false)).isFalse()
        assertThat(OnboardingPlanner.offerGroupSetup(true, false, false)).isFalse()
        assertThat(OnboardingPlanner.offerGroupSetup(true, true, true)).isFalse()
    }

    @Test
    fun pantryOnlySkipsMealPrefsListsAndNotify() {
        val steps = OnboardingPlanner.plan(
            scenes = setOf(MealPlanningScene.PANTRY),
            autoFollow = true,
        )
        assertThat(steps).containsExactly(
            OnboardingStep.WELCOME, OnboardingStep.SCENES, OnboardingStep.READY,
        ).inOrder()
    }

    @Test
    fun deliveryOnlyIncludesMealPrefsWithoutListsOrNotify() {
        val steps = OnboardingPlanner.plan(
            scenes = setOf(MealPlanningScene.DELIVERY),
            autoFollow = true,
        )
        assertThat(steps).containsExactly(
            OnboardingStep.WELCOME,
            OnboardingStep.SCENES,
            OnboardingStep.MEAL_SLOTS,
            OnboardingStep.TASTE_LIKES,
            OnboardingStep.TASTE_TABOOS,
            OnboardingStep.BUDGET,
            OnboardingStep.READY,
        ).inOrder()
        assertThat(steps).doesNotContain(OnboardingStep.LISTS)
        assertThat(steps).doesNotContain(OnboardingStep.NOTIFY)
    }

    @Test
    fun groupBuyOnlySkipsMealPrefsAndKeepsNotifyAfterLists() {
        val steps = OnboardingPlanner.plan(
            scenes = setOf(MealPlanningScene.GROUP_BUYS),
            autoFollow = false,
        )
        assertThat(steps).containsExactly(
            OnboardingStep.WELCOME,
            OnboardingStep.SCENES,
            OnboardingStep.LISTS,
            OnboardingStep.NOTIFY,
            OnboardingStep.READY,
        ).inOrder()
        assertThat(steps).doesNotContain(OnboardingStep.MEAL_SLOTS)
        assertThat(steps).doesNotContain(OnboardingStep.TASTE_LIKES)
        assertThat(steps).doesNotContain(OnboardingStep.TASTE_TABOOS)
        assertThat(steps).doesNotContain(OnboardingStep.BUDGET)
        assertThat(steps.indexOf(OnboardingStep.LISTS))
            .isLessThan(steps.indexOf(OnboardingStep.NOTIFY))
    }

    @Test
    fun logMealOnlyWithoutMealPrefsSkipsTasteBudgetListsAndNotify() {
        val steps = OnboardingPlanner.plan(
            scenes = setOf(MealPlanningScene.DELIVERY),
            autoFollow = false,
            wantsMealPrefs = false,
        )
        assertThat(steps).containsExactly(
            OnboardingStep.WELCOME,
            OnboardingStep.SCENES,
            OnboardingStep.READY,
        ).inOrder()
    }

    @Test
    fun autoFollowToggleDoesNotChangePlannedSteps() {
        val off = OnboardingPlanner.plan(setOf(MealPlanningScene.GROUP_BUYS), autoFollow = false)
        val on = OnboardingPlanner.plan(setOf(MealPlanningScene.GROUP_BUYS), autoFollow = true)
        assertThat(on).isEqualTo(off)
    }

    @Test
    fun deliveryAndGroupBuyIncludeAllOptionalSteps() {
        val steps = OnboardingPlanner.plan(
            scenes = setOf(MealPlanningScene.DELIVERY, MealPlanningScene.GROUP_BUYS),
            autoFollow = true,
        )
        assertThat(steps).containsAtLeast(
            OnboardingStep.MEAL_SLOTS,
            OnboardingStep.TASTE_LIKES,
            OnboardingStep.TASTE_TABOOS,
            OnboardingStep.BUDGET,
            OnboardingStep.LISTS,
            OnboardingStep.NOTIFY,
        )
        assertThat(steps.first()).isEqualTo(OnboardingStep.WELCOME)
        assertThat(steps.last()).isEqualTo(OnboardingStep.READY)
    }

    @Test
    fun emptyScenesFallbackToWelcomeScenesReady() {
        val steps = OnboardingPlanner.plan(scenes = emptySet(), autoFollow = false)
        assertThat(steps).containsExactly(
            OnboardingStep.WELCOME, OnboardingStep.SCENES, OnboardingStep.READY,
        ).inOrder()
    }
}
