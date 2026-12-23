package com.campuseats.ui.place

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceDraft
import com.campuseats.storage.PlaceKind
import com.campuseats.testutil.setScrollableThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PlaceEditorUiTest {

    @get:Rule val composeRule = createComposeRule()

    private val canteen = Place(
        id = "c1",
        name = "三饭",
        kind = PlaceKind.CANTEEN,
        campus = "大学城校区",
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    @Test
    fun stallRequiresExistingCanteenSelectedById() {
        val saved = mutableListOf<PlaceDraft>()
        composeRule.setScrollableThemedContent {
            PlaceEditorScreen(
                existing = null,
                initialParentCanteenId = null,
                canteens = listOf(canteen),
                onBack = {},
                onSave = { saved += it },
            )
        }

        composeRule.onNodeWithTag("place_field_name").performTextInput("泰岛蛋")
        composeRule.onNodeWithTag("place_kind_STALL").performClick()
        // 未选所属食堂前不能保存。
        composeRule.onNodeWithTag("place_editor_save").assertIsNotEnabled()

        composeRule.onNodeWithTag("place_parent_c1").performClick()
        composeRule.onNodeWithTag("place_editor_save").assertIsEnabled()
        composeRule.onNodeWithTag("place_editor_save").performClick()

        assertThat(saved).hasSize(1)
        val draft = saved.single()
        assertThat(draft.name).isEqualTo("泰岛蛋")
        assertThat(draft.kind).isEqualTo(PlaceKind.STALL)
        assertThat(draft.parentCanteenId).isEqualTo("c1")
    }

    @Test
    fun canteenWithoutNameCannotSave() {
        composeRule.setScrollableThemedContent {
            PlaceEditorScreen(
                existing = null,
                initialParentCanteenId = null,
                canteens = listOf(canteen),
                onBack = {},
                onSave = {},
            )
        }

        composeRule.onNodeWithTag("place_kind_CANTEEN").performClick()
        composeRule.onNodeWithTag("place_editor_save").assertIsNotEnabled()
    }
}
