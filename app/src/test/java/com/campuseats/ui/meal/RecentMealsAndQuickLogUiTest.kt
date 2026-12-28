package com.campuseats.ui.meal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecentMealsAndQuickLogUiTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun collapsedUntilOpenedAndActionsUseCurrentTarget() {
        var opened: String? = null
        var added: DishAlternative? = null
        var repeat: MealRecordDraft? = null
        rule.setContent {
            val density = Density(LocalDensity.current.density, fontScale = 1.4f)
            CompositionLocalProvider(LocalDensity provides density) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        if (RecentMealsToggle()) {
                            RecentMealRows(
                                listOf(TestFixtures.mealRecord()), listOf(TestFixtures.merchantProfile()),
                                42L to MealSlot.DINNER, emptyList(),
                                onOpenMerchant = { opened = it },
                                onRepeat = { repeat = it },
                                onAdd = { added = it },
                            )
                        }
                    }
                }
            }
        }
        rule.onNodeWithText("再吃一次").assertDoesNotExist()
        rule.onNodeWithTag("recent_meals_toggle").performClick()
        rule.onNodeWithText("看商家").performScrollTo().performClick()
        rule.onNodeWithText("加入本餐备选").performScrollTo().performClick()
        rule.runOnIdle {
            assertThat(opened).isEqualTo("m-1")
            assertThat(added?.day).isEqualTo(42L)
            assertThat(added?.slot).isEqualTo(MealSlot.DINNER)
            assertThat(added?.referencePriceCents).isNull()
            assertThat(repeat).isNull()
        }
        rule.onNodeWithText("再吃一次").performScrollTo().performClick()
        rule.runOnIdle { assertThat(repeat?.itemNames).containsExactly("招牌套餐") }
        rule.onNodeWithTag("recent_meals_toggle").performScrollTo().performClick()
        rule.onNodeWithText("再吃一次").assertDoesNotExist()
    }

    private fun editor(back: () -> Unit, save: (MealRecordDraft) -> Unit) {
        val old = TestFixtures.mealRecord(merchantId = null, eatenAtEpochMillis = null, itemNames = emptyList())
        rule.setContent {
            MealRecordEditorScreen(
                existing = null,
                prefill = old.repeatDraft(emptySet()),
                nowEpochMillis = TestFixtures.DEFAULT_NOW_EPOCH_MILLIS,
                zoneId = ZoneId.of("Asia/Shanghai"),
                suggestions = listOf("牛肉面"),
                onSave = save,
                onBack = back,
            )
        }
    }

    @Test
    fun cancellingAfterSuggestionWritesNothing() {
        var exits = 0
        editor({ exits++ }, { error("unexpected save") })
        rule.onNodeWithTag("meal_merchant_snapshot").assertDoesNotExist()
        rule.onNodeWithTag("meal_review_input").assertDoesNotExist()
        rule.onNodeWithTag("meal_item_suggestion_0").performScrollTo().performClick()
        rule.onNodeWithTag("meal_record_back").performClick()
        rule.runOnIdle { assertThat(exits).isEqualTo(1) }
    }

    @Test
    fun unboundSuggestionCanBeEditedAndSavedOnce() {
        val saved = mutableListOf<MealRecordDraft>()
        editor({}, { saved.add(it) })
        rule.onNodeWithTag("meal_item_suggestion_0").performScrollTo().performClick()
        rule.onNodeWithTag("meal_item_chip_0").performScrollTo().performClick()
        rule.onNodeWithTag("meal_items_input").performScrollTo().performTextReplacement("番茄面")
        rule.onNodeWithTag("meal_quick_save").performClick()
        rule.runOnIdle {
            val draft = saved.single()
            assertThat(draft.itemNames).containsExactly("番茄面")
            assertThat(draft.items.single().consumeId).isNull()
            assertThat(draft.eatenAtEpochMillis).isEqualTo(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS)
            assertThat(draft.merchantId).isNull()
            assertThat(draft.paidPriceCents).isNull()
        }
    }
}
