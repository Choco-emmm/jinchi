package com.campuseats.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.storage.ChannelPlatform
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderItem
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.testutil.setScrollableThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeTakeoutCollapseUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = 1_760_000_000_000L

    private fun order(id: String, merchant: String, status: TakeoutOrderStatus) = TakeoutOrder(
        id = id,
        platform = ChannelPlatform.MEITUAN,
        platformOrderId = id,
        merchantName = merchant,
        items = listOf(TakeoutOrderItem("米饭", 1)),
        status = status,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    @Test
    fun multipleOrders_collapseToFirstWithCount_tapExpandsAndCollapsesRemaining() {
        val orders = listOf(
            order("t-2", "二号外卖", TakeoutOrderStatus.AWAITING_PICKUP),
            order("t-1", "一号外卖", TakeoutOrderStatus.PENDING_DELIVERY),
        )

        rule.setScrollableThemedContent {
            HomeTakeoutSection(
                orders = orders,
                onMarkedPickedUp = {},
                onConfirmOwnMeal = {},
                onMarkOtherPerson = {},
                onMarkDrink = {},
            )
        }

        rule.onNodeWithTag("home_takeout_t-2").assertIsDisplayed()
        rule.onNodeWithTag("home_takeout_t-1").assertDoesNotExist()
        rule.onNodeWithText("还有 1 单外卖 · 展开").assertIsDisplayed()

        rule.onNodeWithTag("home_takeout_expand").performClick()
        rule.onNodeWithTag("home_takeout_t-2").assertIsDisplayed()
        rule.onNodeWithTag("home_takeout_t-1").assertIsDisplayed()
        rule.onNodeWithText("收起").assertIsDisplayed()

        rule.onNodeWithTag("home_takeout_expand").performClick()
        rule.onNodeWithTag("home_takeout_t-1").assertDoesNotExist()
    }

    @Test
    fun singleOrder_showsRowWithoutExpandToggle() {
        rule.setScrollableThemedContent {
            HomeTakeoutSection(
                orders = listOf(order("t-only", "一号外卖", TakeoutOrderStatus.AWAITING_PICKUP)),
                onMarkedPickedUp = {},
                onConfirmOwnMeal = {},
                onMarkOtherPerson = {},
                onMarkDrink = {},
            )
        }

        rule.onNodeWithTag("home_takeout_t-only").assertIsDisplayed()
        rule.onNodeWithTag("home_takeout_expand").assertDoesNotExist()
    }

    @Test
    fun emptyList_hidesEntireSection() {
        rule.setScrollableThemedContent {
            HomeTakeoutSection(
                orders = emptyList(),
                onMarkedPickedUp = {},
                onConfirmOwnMeal = {},
                onMarkOtherPerson = {},
                onMarkDrink = {},
            )
        }

        rule.onNodeWithTag("home_takeout").assertDoesNotExist()
    }
}
