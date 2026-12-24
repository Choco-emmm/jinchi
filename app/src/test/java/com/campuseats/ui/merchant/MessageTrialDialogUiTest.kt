package com.campuseats.ui.merchant

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageTrialDialogUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val now = 1_760_000_000_000L

    private fun profile(): MerchantProfile {
        val merchant = Merchant(
            id = "m-1",
            name = "面包商家B",
            aliases = emptyList(),
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        return MerchantProfile(
            merchant = merchant,
            channels = listOf(
                ChannelEntry(
                    id = "c-1",
                    merchantId = "m-1",
                    platform = ChannelPlatform.WECHAT_GROUP,
                    label = "群接龙",
                    rawTarget = "campus-eats://group/m-1",
                    isPreferred = true,
                    createdAtEpochMillis = now,
                ),
            ),
            groups = emptyList(),
        )
    }

    private fun source() = WatchSource(
        id = "src-1",
        merchantId = "m-1",
        sourceName = "面包商家B群",
        sourceType = WatchSourceType.GROUP_CHAT,
        enabled = true,
        createdAtEpochMillis = now,
    )

    private fun mount() {
        composeRule.setContent {
            MessageTrialDialog(
                merchants = listOf(profile()),
                source = source(),
                onDismiss = {},
            )
        }
    }

    @Test
    fun initialState_showsWaitingHint() {
        mount()

        composeRule.onNodeWithTag("trial_waiting").assertIsDisplayed()
        composeRule.onNodeWithText("等待首次消息").assertIsDisplayed()
    }

    @Test
    fun openMessage_showsTypeMerchantAndSlot() {
        mount()

        composeRule.onNodeWithTag("trial_input").performTextInput("面包商家B：明日下午团开啦 栗子泥奶酪球")
        composeRule.onNodeWithTag("trial_run").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("类型：开团").assertIsDisplayed()
        composeRule.onNodeWithTag("trial_slot_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("trial_note").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun noiseMessage_showsInsufficientState() {
        mount()

        composeRule.onNodeWithTag("trial_input").performTextInput("[转账] 已收款")
        composeRule.onNodeWithTag("trial_run").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("trial_insufficient").assertIsDisplayed()
        composeRule.onNodeWithText("样本不足", substring = true).assertIsDisplayed()
    }
}
