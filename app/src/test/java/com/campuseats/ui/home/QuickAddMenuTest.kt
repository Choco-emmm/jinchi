package com.campuseats.ui.home

import com.campuseats.storage.MealPlanningScene
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class QuickAddMenuTest {

    private fun actionsWithAll() = QuickAddActions(
        onAddMerchant = {},
        onRecordMeal = {},
        onRecordGroup = {},
        onRecordOrder = {},
        onAddPantry = {},
    )

    private val allScenes = MealPlanningScene.entries.toSet()

    @Test
    fun merchantsPagePrioritizesAddMerchantAndRecordMeal() {
        val entries = buildQuickAddEntries(HomeTab.MERCHANTS, allScenes, actionsWithAll())
        assertThat(entries.map { it.id }.take(3)).isEqualTo(
            listOf(
                QuickAddEntryId.ADD_MERCHANT,
                QuickAddEntryId.RECORD_MEAL,
                QuickAddEntryId.RECORD_GROUP,
            ),
        )
    }

    @Test
    fun pantryPagePrioritizesPantryStock() {
        val entries = buildQuickAddEntries(HomeTab.PANTRY, allScenes, actionsWithAll())
        assertThat(entries.map { it.id }.take(2)).isEqualTo(
            listOf(QuickAddEntryId.ADD_PANTRY, QuickAddEntryId.RECORD_MEAL),
        )
    }

    @Test
    fun groupPagePrioritizesCaptureAndRecordActivity() {
        val entries = buildQuickAddEntries(HomeTab.GROUP_BUYS, allScenes, actionsWithAll())
        assertThat(entries.map { it.id }.take(3)).isEqualTo(
            listOf(
                QuickAddEntryId.RECORD_GROUP,
                QuickAddEntryId.RECORD_ORDER,
                QuickAddEntryId.ADD_MERCHANT,
            ),
        )
    }

    @Test
    fun todayPagePrioritizesMealQuickAdd() {
        val entries = buildQuickAddEntries(HomeTab.TODAY, allScenes, actionsWithAll())
        assertThat(entries.first().id).isEqualTo(QuickAddEntryId.RECORD_MEAL)
    }

    @Test
    fun closedScenesHideRelatedEntries() {
        val entries = buildQuickAddEntries(
            HomeTab.TODAY,
            setOf(MealPlanningScene.DELIVERY),
            actionsWithAll(),
        )
        assertThat(entries.map { it.id }).containsNoneIn(
            listOf(
                QuickAddEntryId.RECORD_GROUP,
                QuickAddEntryId.RECORD_ORDER,
                QuickAddEntryId.ADD_PANTRY,
            ),
        )
        assertThat(entries.map { it.id }).contains(QuickAddEntryId.RECORD_MEAL)
    }

    @Test
    fun pantryEntryHiddenWhenOnlyDeliverySceneEnabled() {
        val entries = buildQuickAddEntries(
            HomeTab.TODAY,
            setOf(MealPlanningScene.DELIVERY),
            actionsWithAll(),
        )
        assertThat(entries.map { it.id }).containsNoneIn(
            listOf(QuickAddEntryId.ADD_PANTRY),
        )
    }

    @Test
    fun pantryEntryShownInPantryOrGroupBuyScene() {
        val pantry = buildQuickAddEntries(
            HomeTab.TODAY,
            setOf(MealPlanningScene.PANTRY),
            actionsWithAll(),
        )
        assertThat(pantry.map { it.id }).contains(QuickAddEntryId.ADD_PANTRY)
        val groupBuy = buildQuickAddEntries(
            HomeTab.TODAY,
            setOf(MealPlanningScene.GROUP_BUYS),
            actionsWithAll(),
        )
        assertThat(groupBuy.map { it.id }).containsNoneIn(
            listOf(QuickAddEntryId.ADD_PANTRY),
        )
    }

    @Test
    fun missingCallbackProducesNoEntry() {
        val entries = buildQuickAddEntries(HomeTab.TODAY, allScenes, QuickAddActions())
        assertThat(entries).isEmpty()
    }
}
