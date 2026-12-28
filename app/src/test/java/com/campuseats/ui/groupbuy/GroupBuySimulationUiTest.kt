package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.campuseats.storage.ActivityListSegment
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.OnboardingDraft
import com.campuseats.storage.OnboardingStep
import com.campuseats.ui.home.MealGuide
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class GroupBuySimulationUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun walkthrough_showsSampleLabelOnEveryStep_fromMessageToPickupCompletion() {
        var dismissed = false
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuySimulationDialog(onDismiss = { dismissed = true })
            }
        }

        // Step 1: sample group message and extracted details
        composeRule.onNodeWithText("模拟开团 · 1/3").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_step_message").assertExists()
        composeRule.onNodeWithText("老王黄焖鸡").assertExists()
        composeRule.onNodeWithText("11:30 截单").assertExists()
        composeRule.onNodeWithText("广工三饭南门 / 广工三饭北门").assertExists()
        composeRule.onNodeWithTag("sim_next_follow").performScrollTo().performClick()

        // Step 2: choose pickup point and simulate following
        composeRule.onNodeWithText("模拟开团 · 2/3").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_step_follow").assertExists()
        composeRule.onNodeWithTag("sim_pickup_option_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_confirm_follow").performScrollTo().performClick()

        // Step 3: pickup receipt reflects selected point and completes in memory
        composeRule.onNodeWithText("模拟开团 · 3/3").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_step_pickup").assertExists()
        composeRule.onNodeWithText("广工三饭北门").assertExists()
        composeRule.onNodeWithTag("sim_confirm_pickup").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_completed_state").assertExists()
        composeRule.onNodeWithText("已取餐").assertExists()

        // Exit immediately
        composeRule.onNodeWithTag("sim_exit").performClick()
        assertThat(dismissed).isTrue()
    }

    @Test
    fun exitMidwayAndReenter_resetsAllProgressWithoutResidualState() {
        var visible by mutableStateOf(true)
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                if (visible) {
                    GroupBuySimulationDialog(onDismiss = { visible = false })
                }
            }
        }

        // Advance to Step 2 and pick the second pickup point
        composeRule.onNodeWithTag("sim_next_follow").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_pickup_option_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_exit").performClick()
        assertThat(visible).isFalse()

        // Re-enter: must start fresh at Step 1
        composeRule.runOnIdle { visible = true }
        composeRule.onNodeWithTag("sim_step_message").assertExists()
        composeRule.onNodeWithTag("sim_next_follow").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_confirm_follow").performScrollTo().performClick()
        // Default first pickup point should be selected again, not the previous exit's choice
        composeRule.onNodeWithText("广工三饭南门").assertExists()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
    fun narrowScreenLargeFontDarkTheme_keepsActionsReachable() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = LocalDensity.current.density, fontScale = 1.4f),
            ) {
                CampusEatsTheme(darkTheme = true) {
                    GroupBuySimulationDialog(onDismiss = {})
                }
            }
        }

        composeRule.onNodeWithTag("sim_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_exit").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_next_follow").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("sim_next_follow").performClick()
        composeRule.onNodeWithTag("sim_confirm_follow").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("sim_confirm_follow").performClick()
        composeRule.onNodeWithTag("sim_confirm_pickup").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun groupBuysEmptyState_opensSimulationWithoutTriggeringAnyWriteCallbacks() {
        var anyWriteCallbackCalled = false
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuysAndLeadsSection(
                    activities = emptyList(),
                    leads = emptyList(),
                    merchants = emptyList(),
                    zoneId = ZoneId.of("Asia/Shanghai"),
                    nowEpochMillis = 1_766_000_000_000L,
                    initialSegment = ActivityListSegment.BOOKABLE,
                    onConvertLead = { _, _, _, _, _, _ -> anyWriteCallbackCalled = true },
                    onDiscardLead = { anyWriteCallbackCalled = true },
                    onOpenActivity = { anyWriteCallbackCalled = true },
                    onCreateActivity = { anyWriteCallbackCalled = true },
                    onSetDisposition = { _, _ -> anyWriteCallbackCalled = true },
                    onDeleteActivity = { anyWriteCallbackCalled = true },
                    onSetReminder = { _, _, _ -> anyWriteCallbackCalled = true },
                    onLaunchChannel = { anyWriteCallbackCalled = true },
                    onJoinCampus = { _, _, _, _ -> anyWriteCallbackCalled = true },
                    onSaveOrder = { anyWriteCallbackCalled = true },
                    onCompleteCampus = { anyWriteCallbackCalled = true },
                    onConfirmReceipt = { anyWriteCallbackCalled = true },
                )
            }
        }

        composeRule.onNodeWithTag("group_buy_try_simulation").performClick()
        composeRule.onNodeWithTag("sim_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_next_follow").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_confirm_follow").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_confirm_pickup").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_exit").performClick()

        // Zero write callbacks fired; empty state remains intact
        assertThat(anyWriteCallbackCalled).isFalse()
        composeRule.onNodeWithTag("group_buy_empty_NO_MERCHANTS").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_try_simulation").assertIsDisplayed()
    }

    @Test
    fun onboardingReadyStep_opensSimulationWithoutCompletingOnboardingOrChangingDraft() {
        var finishCalled = false
        var draftChangeCalled = false
        var notifyCalled = false
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                MealGuide(
                    initial = MealPlanningPreferences(onboardingCompleted = false),
                    draft = OnboardingDraft(activeStep = OnboardingStep.READY.name),
                    onDraftChange = { draftChangeCalled = true },
                    onFinish = { finishCalled = true },
                    onRestore = {},
                    onSkip = {},
                    onDiscover = {},
                    onAddMerchant = {},
                    onNotify = { notifyCalled = true },
                    onModel = {},
                )
            }
        }

        composeRule.onNodeWithTag("onboarding_try_simulation").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("sim_next_follow").performScrollTo().performClick()
        composeRule.onNodeWithTag("sim_exit").performClick()

        // Returns cleanly to READY with zero side effects
        composeRule.onNodeWithTag("onboarding_finish").assertExists()
        assertThat(finishCalled).isFalse()
        assertThat(draftChangeCalled).isFalse()
        assertThat(notifyCalled).isFalse()
    }
}
