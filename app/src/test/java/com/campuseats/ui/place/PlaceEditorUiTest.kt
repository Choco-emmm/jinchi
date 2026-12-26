package com.campuseats.ui.place

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceDraft
import com.campuseats.storage.PlaceKind
import com.campuseats.testutil.setThemedContent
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
    fun restoredDraftSurvivesCancelUntilDiscardConfirmed() {
        var exits = 0
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            PlaceEditorScreen(null, null, emptyList(), onBack = { exits++ }, onSave = { error("Unexpected save") })
        }
        composeRule.onNodeWithTag("place_field_name").performTextInput("广工三饭")
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithTag("place_editor_back").performClick()
        composeRule.onNodeWithText("继续编辑").performClick()
        assertThat(exits).isEqualTo(0)
        composeRule.onNodeWithText("广工三饭").assertExists()
        composeRule.onNodeWithTag("place_editor_back").performClick()
        composeRule.onNodeWithText("放弃修改").performClick()
        assertThat(exits).isEqualTo(1)
    }

    @Test
    fun stallRequiresExistingCanteenSelectedById() {
        val saved = mutableListOf<PlaceDraft>()
        composeRule.setThemedContent {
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
        composeRule.setThemedContent {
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

    @Test
    fun nonCampusKindsHideSchoolAndCampusAndOmitThemOnSave() {
        val saved = mutableListOf<PlaceDraft>()
        composeRule.setThemedContent {
            PlaceEditorScreen(
                existing = null,
                initialParentCanteenId = null,
                canteens = listOf(canteen),
                onBack = {},
                onSave = { saved += it },
            )
        }

        // 默认通用场所：不显示学校与校区。
        composeRule.onNodeWithTag("place_field_school").assertDoesNotExist()
        composeRule.onNodeWithTag("place_field_campus").assertDoesNotExist()

        // 切到食堂：显示并可填写学校与校区。
        composeRule.onNodeWithTag("place_kind_CANTEEN").performClick()
        composeRule.onNodeWithTag("place_field_school").assertExists().performTextInput("广工")
        composeRule.onNodeWithTag("place_field_campus").assertExists().performTextInput("大学城")

        // 切到档口：归属食堂自带学校与校区，不再重复让用户填。
        composeRule.onNodeWithTag("place_kind_STALL").performClick()
        composeRule.onNodeWithTag("place_field_school").assertDoesNotExist()
        composeRule.onNodeWithTag("place_field_campus").assertDoesNotExist()

        // 切到普通餐厅与饮品店：隐藏学校与校区，且保存时不带出先前填写的校园字段。
        composeRule.onNodeWithTag("place_kind_DRINK_SHOP").performClick()
        composeRule.onNodeWithTag("place_field_school").assertDoesNotExist()
        composeRule.onNodeWithTag("place_field_campus").assertDoesNotExist()

        composeRule.onNodeWithTag("place_kind_RESTAURANT").performClick()
        composeRule.onNodeWithTag("place_field_school").assertDoesNotExist()
        composeRule.onNodeWithTag("place_field_campus").assertDoesNotExist()

        composeRule.onNodeWithTag("place_field_name").performTextInput("阿强烧腊")
        composeRule.onNodeWithTag("place_editor_save").performClick()

        assertThat(saved).hasSize(1)
        val draft = saved.single()
        assertThat(draft.kind).isEqualTo(PlaceKind.RESTAURANT)
        assertThat(draft.school).isNull()
        assertThat(draft.campus).isNull()
    }
}
