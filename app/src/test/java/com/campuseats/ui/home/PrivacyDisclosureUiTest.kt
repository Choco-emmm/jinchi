package com.campuseats.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PrivacyDisclosureUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun profileDisclosureExplainsDataAndOpensAiSettings() {
        var openedAiSettings = false
        composeRule.setContent {
            MaterialTheme {
                ProfileTabBody(
                    contentPadding = PaddingValues(0.dp),
                    onOpenBackup = {},
                    onOpenNotifySettings = {},
                    onOpenByokSettings = { openedAiSettings = true },
                )
            }
        }

        composeRule.onNodeWithTag("profile_privacy").performScrollTo().performClick()
        composeRule.onNodeWithTag("privacy_dialog_title").assertIsDisplayed()
        composeRule.onNodeWithText("群通知").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("AI 外发").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("备份与分享").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("privacy_open_model_settings").performScrollTo().performClick()

        assertThat(openedAiSettings).isTrue()
    }

    @Test
    fun profileDisclosureLinksToNotificationSourceSettings() {
        var openedNotifySettings = false
        composeRule.setContent {
            MaterialTheme {
                ProfileTabBody(
                    contentPadding = PaddingValues(0.dp),
                    onOpenBackup = {},
                    onOpenNotifySettings = { openedNotifySettings = true },
                    onOpenByokSettings = {},
                )
            }
        }

        composeRule.onNodeWithTag("profile_privacy").performScrollTo().performClick()
        composeRule.onNodeWithTag("privacy_open_notify_settings").performClick()

        assertThat(openedNotifySettings).isTrue()
    }
}
