package com.campuseats.ui.home

import com.campuseats.storage.MealPlanningScene
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class QuickAddMenuTest {

    private fun actionsWithAll() = QuickAddActions(
        onAddMerchant = {},
        onRecordMeal = {},
        onCaptureMeal = {},
        onRecordGroup = {},
        onCaptureGroup = {},
        onRecordOrder = {},
        onImportFavorites = {},
        onImportGroupList = {},
        onImportPantry = {},
        onAddPantry = {},
        onOpenLists = {},
    )

    private val allScenes = MealPlanningScene.entries.toSet()

    @Test
    fun merchantsPagePrioritizesAddMerchantAndImports() {
        val entries = buildQuickAddEntries(HomeTab.MERCHANTS, allScenes, actionsWithAll())
        assertThat(entries.map { it.id }.take(3)).isEqualTo(
            listOf(
                QuickAddEntryId.ADD_MERCHANT,
                QuickAddEntryId.IMPORT_FAVORITES,
                QuickAddEntryId.IMPORT_GROUP_LIST,
            ),
        )
    }

    @Test
    fun pantryPagePrioritizesPantryStock() {
        val entries = buildQuickAddEntries(HomeTab.PANTRY, allScenes, actionsWithAll())
        assertThat(entries.map { it.id }.take(2)).isEqualTo(
            listOf(QuickAddEntryId.ADD_PANTRY, QuickAddEntryId.IMPORT_PANTRY),
        )
    }

    @Test
    fun groupPagePrioritizesCaptureAndRecordActivity() {
        val entries = buildQuickAddEntries(HomeTab.GROUP_BUYS, allScenes, actionsWithAll())
        assertThat(entries.map { it.id }.take(3)).isEqualTo(
            listOf(
                QuickAddEntryId.CAPTURE_GROUP,
                QuickAddEntryId.RECORD_GROUP,
                QuickAddEntryId.RECORD_ORDER,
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
                QuickAddEntryId.CAPTURE_GROUP,
                QuickAddEntryId.RECORD_ORDER,
                QuickAddEntryId.IMPORT_GROUP_LIST,
                QuickAddEntryId.ADD_PANTRY,
                QuickAddEntryId.IMPORT_PANTRY,
            ),
        )
        assertThat(entries.map { it.id }).contains(QuickAddEntryId.RECORD_MEAL)
    }

    @Test
    fun favoritesImportHiddenWhenOnlyPantrySceneEnabled() {
        val entries = buildQuickAddEntries(
            HomeTab.TODAY,
            setOf(MealPlanningScene.PANTRY),
            actionsWithAll(),
        )
        assertThat(entries.map { it.id }).containsNoneIn(
            listOf(QuickAddEntryId.IMPORT_FAVORITES),
        )
    }

    @Test
    fun favoritesImportShownInDailyOrGroupBuyScene() {
        val daily = buildQuickAddEntries(
            HomeTab.TODAY,
            setOf(MealPlanningScene.DELIVERY),
            actionsWithAll(),
        )
        assertThat(daily.map { it.id }).contains(QuickAddEntryId.IMPORT_FAVORITES)
        val groupBuy = buildQuickAddEntries(
            HomeTab.TODAY,
            setOf(MealPlanningScene.GROUP_BUYS),
            actionsWithAll(),
        )
        assertThat(groupBuy.map { it.id }).contains(QuickAddEntryId.IMPORT_FAVORITES)
    }

    @Test
    fun missingCallbackProducesNoEntry() {
        val entries = buildQuickAddEntries(HomeTab.TODAY, allScenes, QuickAddActions())
        assertThat(entries).isEmpty()
    }
}
