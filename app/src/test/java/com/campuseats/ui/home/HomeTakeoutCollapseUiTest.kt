package com.campuseats.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MealSlot
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderItem
import com.campuseats.takeout.TakeoutOrderRole
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.testutil.setScrollableThemedContent
import com.google.common.truth.Truth.assertThat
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

    @Test
    fun narrowLargeFont_keepsPickupPointHorizontalAndSeparatedFromActionButton() {
        val takeout = TakeoutOrder(
            id = "t-large",
            platform = ChannelPlatform.MEITUAN,
            platformOrderId = "t-large",
            merchantName = "东区煎饼摊",
            items = listOf(TakeoutOrderItem("鸡蛋灌饼", 1)),
            pickupPointRaw = "东区外卖柜",
            status = TakeoutOrderStatus.AWAITING_PICKUP,
            role = TakeoutOrderRole.OWN_MEAL,
            mealSlot = MealSlot.BREAKFAST,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )

        rule.setScrollableThemedContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = base.density, fontScale = 1.4f),
            ) {
                Box(Modifier.width(320.dp)) {
                    HomeTakeoutSection(
                        orders = listOf(takeout),
                        onMarkedPickedUp = {},
                    )
                }
            }
        }

        val mealBounds = rule.onNodeWithText("本人餐次 · 早餐").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pickupBounds = rule.onNodeWithText("取餐点：东区外卖柜").assertIsDisplayed().getUnclippedBoundsInRoot()
        val merchantBounds = rule.onNodeWithText("东区煎饼摊").assertIsDisplayed().getUnclippedBoundsInRoot()
        val buttonBounds = rule.onNodeWithTag("home_takeout_picked_up_t-large").assertIsDisplayed().getUnclippedBoundsInRoot()
        // 取餐点独占信息列中的独立行（位于餐次行下方），大字窄屏下操作按钮折到商家名下方，不挤压不重叠。
        assertThat(pickupBounds.top.value).isAtLeast(mealBounds.bottom.value)
        assertThat(buttonBounds.top.value).isAtLeast(merchantBounds.bottom.value)
    }
}
