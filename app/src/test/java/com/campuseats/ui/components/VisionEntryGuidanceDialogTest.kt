package com.campuseats.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.campuseats.core.VisionEntryDisabledReason
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 识图引导弹窗（Spec 2）三按钮行为：去配置触发跳转并关闭；暂时不用仅关闭、不写偏好；
 * 不再显示触发「不再显示」回调并关闭。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VisionEntryGuidanceDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun mount(
        onOpenSettings: () -> Unit = {},
        onDismiss: () -> Unit = {},
        onDontShowAgain: (() -> Unit)? = null,
    ) {
        composeRule.setThemedContent {
            VisionEntryGuidanceDialog(
                reason = VisionEntryDisabledReason.NOT_CONFIGURED,
                onOpenSettings = onOpenSettings,
                onDismiss = onDismiss,
                onDontShowAgain = onDontShowAgain,
            )
        }
    }

    @Test
    fun openSettings_invokesSettingsAndDismiss() {
        var settingsOpened = false
        var dismissed = false
        mount(onOpenSettings = { settingsOpened = true }, onDismiss = { dismissed = true })

        composeRule.onNodeWithTag("vision_guide_open_settings").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertThat(settingsOpened).isTrue()
        assertThat(dismissed).isTrue()
    }

    @Test
    fun later_dismissesWithoutPersistingDontShow() {
        var dismissed = false
        var dontShowCalled = false
        mount(
            onDismiss = { dismissed = true },
            onDontShowAgain = { dontShowCalled = true },
        )

        composeRule.onNodeWithTag("vision_guide_later").performClick()
        composeRule.waitForIdle()

        assertThat(dismissed).isTrue()
        assertThat(dontShowCalled).isFalse()
    }

    @Test
    fun dontShowAgain_invokesDontShowAndDismiss() {
        var dontShowCalled = false
        var dismissed = false
        mount(
            onDismiss = { dismissed = true },
            onDontShowAgain = { dontShowCalled = true },
        )

        composeRule.onNodeWithTag("vision_guide_dont_show").performClick()
        composeRule.waitForIdle()

        assertThat(dontShowCalled).isTrue()
        assertThat(dismissed).isTrue()
    }
}
