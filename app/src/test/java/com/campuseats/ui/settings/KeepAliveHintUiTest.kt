package com.campuseats.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.campuseats.testutil.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeepAliveHintUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun dismissAction_presentWhenProvided_andClickCallsCallback() {
        var dismissed = 0

        rule.setThemedContent {
            KeepAliveHintBar(
                onOpenSettings = {},
                onDismiss = { dismissed++ },
            )
        }

        rule.onNodeWithTag("keepalive_hint").assertIsDisplayed()
        rule.onNodeWithTag("keepalive_hint_dismiss").assertIsDisplayed()

        rule.onNodeWithTag("keepalive_hint_dismiss").performClick()
        rule.runOnIdle { assert(dismissed == 1) }
    }

    @Test
    fun dismissAction_hiddenWhenNotProvided() {
        rule.setThemedContent {
            KeepAliveHintBar(onOpenSettings = {})
        }

        rule.onNodeWithTag("keepalive_hint").assertIsDisplayed()
        rule.onNodeWithTag("keepalive_hint_dismiss").assertDoesNotExist()
    }
}
