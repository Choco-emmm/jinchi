package com.campuseats.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import com.campuseats.storage.LocalProfile
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealSlot
import com.campuseats.testutil.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class ProfileTabB35UiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2025-10-10T12:00:00+08:00").toEpochMilli()

    private fun record(id: String, priceCents: Long?) = MealRecord(
        id = id,
        merchantId = "m-a",
        channelEntryId = null,
        eatenAtEpochMillis = now,
        mealSlot = MealSlot.LUNCH,
        itemNames = listOf("双拼"),
        paidPriceCents = priceCents,
        couponNote = null,
        sentiment = null,
        reviewNote = null,
        photoPaths = emptyList(),
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    @Test
    fun greetingUsesProfileAndHidesAmounts() {
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                profile = LocalProfile(nickname = "小饱", school = "广东工业大学"),
                hideAmounts = true,
                mealRecords = listOf(record("r1", 1380)),
                zoneId = zone,
                nowEpochMillis = now,
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
                onSaveProfile = {},
                onToggleHideAmounts = {},
            )
        }

        composeRule.onNodeWithText("中午好，小饱").assertIsDisplayed()
        composeRule.onNodeWithText("广东工业大学").assertIsDisplayed()
        // 隐藏金额后不出现价格。
        composeRule.onNodeWithText("¥13.80").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_hide_amounts_switch").assertIsDisplayed()
    }

    @Test
    fun noProfileFallsBackToGenericCopy() {
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                profile = null,
                hideAmounts = false,
                mealRecords = emptyList(),
                zoneId = zone,
                nowEpochMillis = now,
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
                onSaveProfile = {},
                onToggleHideAmounts = {},
            )
        }

        composeRule.onNodeWithText("今天也要好好吃饭呀").assertIsDisplayed()
        composeRule.onNodeWithText("还没有用餐记录，记一餐开始吧").assertIsDisplayed()
    }

    @Test
    fun profileEditorEntryIsPresent() {
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                profile = null,
                hideAmounts = false,
                mealRecords = emptyList(),
                zoneId = zone,
                nowEpochMillis = now,
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
                onSaveProfile = {},
                onToggleHideAmounts = {},
            )
        }

        composeRule.onNodeWithTag("profile_edit").assertIsDisplayed()
    }

    @Test
    fun profileDialogFormRendersFromInitial() {
        var saved: LocalProfile? = null
        composeRule.setThemedContent {
            ProfileEditorDialog(
                initial = LocalProfile(nickname = "小饱", school = "广东工业大学"),
                onDismiss = {},
                onSave = { saved = it },
            )
        }

        composeRule.onNodeWithTag("profile_field_nickname").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_field_school").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_field_campus").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_field_note").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_field_pickup").assertIsDisplayed()
        assertThat(saved).isNull()
    }
}
