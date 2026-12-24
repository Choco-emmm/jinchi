package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.CourierType
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForText
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B25 部分收货对话框：默认按剩余未收全收，只调整本次实收；边界夹取到剩余量，全零不确认。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OrderReceiptDialogUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun order() = GroupBuyOrder(
        id = "o-1",
        activityId = "a-online",
        items = listOf(
            GroupBuyOrderItem("贝果", 3, 900),
            GroupBuyOrderItem("可颂", 2, 1200),
        ),
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = null,
        courier = CourierType.SF_EXPRESS_COLD,
        origin = "杭州",
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 2L,
    )

    @Test
    fun defaultsToFullRemaining_andEmitsPerLineAmounts() {
        var received: List<Int>? = null
        composeRule.setThemedContent {
            OrderReceiptDialog(order = order(), onDismiss = {}, onConfirm = { received = it })
        }
        composeRule.onNodeWithTag("receipt_count_0").assertIsDisplayed()
        composeRule.onNodeWithTag("receipt_count_1").assertIsDisplayed()
        composeRule.onNodeWithTag("receipt_confirm").performClick()
        assertThat(received).isEqualTo(listOf(3, 2))
    }

    @Test
    fun adjustsOnlyThisTime_andBoundsToRemaining() {
        var received: List<Int>? = null
        composeRule.setThemedContent {
            OrderReceiptDialog(order = order(), onDismiss = {}, onConfirm = { received = it })
        }
        composeRule.onNodeWithTag("receipt_minus_0").performClick()
        composeRule.onNodeWithTag("receipt_count_0").assertIsDisplayed()
        composeRule.onNodeWithTag("receipt_plus_0").performClick()
        composeRule.onNodeWithTag("receipt_count_0").assertIsDisplayed()
        composeRule.onNodeWithTag("receipt_confirm").performClick()
        assertThat(received).isEqualTo(listOf(3, 2))
    }

    @Test
    fun zeroAmountsShowsErrorAndDoesNotConfirm() {
        var received: List<Int>? = null
        composeRule.setThemedContent {
            OrderReceiptDialog(order = order(), onDismiss = {}, onConfirm = { received = it })
        }
        composeRule.onNodeWithTag("receipt_minus_0").performClick()
        composeRule.onNodeWithTag("receipt_minus_0").performClick()
        composeRule.onNodeWithTag("receipt_minus_0").performClick()
        composeRule.onNodeWithTag("receipt_minus_1").performClick()
        composeRule.onNodeWithTag("receipt_minus_1").performClick()
        composeRule.onNodeWithTag("receipt_confirm").performClick()
        composeRule.waitForText("请至少实收一件，或点取消")
        assertThat(received).isNull()
    }
}
