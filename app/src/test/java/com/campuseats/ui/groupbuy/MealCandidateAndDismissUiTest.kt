package com.campuseats.ui.groupbuy

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.waitForTag
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MealCandidateAndDismissUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = 1_760_000_000_000L
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    private val p1 = PickupPoint("pp-1", "三饭南门", emptyList(), 0, now, now)

    private fun merchant(id: String, name: String, stance: MerchantStance = MerchantStance.FAVORITE) = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = stance,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )

    private fun campusActivity(
        id: String,
        merchantId: String,
        slot: CampusMealSlot = CampusMealSlot.LUNCH,
        summary: String = "今日午餐套餐",
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        followed: Boolean = false,
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = now + 7_200_000L,
        summary = summary,
        isClosed = false,
        disposition = disposition,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        followed = followed,
        mealSlot = slot,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = listOf("pp-1"),
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    @Test
    fun addAlternative_isVisibleAndIdempotent_onRepeatedTaps() {
        val savedAlternatives = mutableListOf<String>()
        var alternativeIds by mutableStateOf(emptySet<String>())
        val a1 = campusActivity("a1", "m1")

        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = listOf(a1),
                leads = emptyList(),
                merchants = listOf(merchant("m1", "老王黄焖鸡")),
                zoneId = zone,
                nowEpochMillis = now,
                alternativeActivityIds = alternativeIds,
                onAddAlternative = { activity ->
                    if (activity.id !in savedAlternatives) {
                        savedAlternatives.add(activity.id)
                    }
                    alternativeIds = alternativeIds + activity.id
                },
                onConvertLead = { _, _, _, _, _, _ -> },
                onDiscardLead = {},
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { _, _ -> },
                onDeleteActivity = {},
                onFollow = { _, _ -> },
                onSetReminder = { _, _, _ -> },
                onLaunchChannel = {},
                pickupPointsForMerchant = { listOf(p1) },
                pickupPointName = { if (it == "pp-1") "三饭南门" else null },
            )
        }

        rule.waitForTag("add_alternative_a1")
        rule.onNodeWithTag("add_alternative_a1").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("加入备选").assertIsDisplayed()

        // Tap repeatedly — must remain idempotent.
        rule.onNodeWithTag("add_alternative_a1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("已备选").assertIsDisplayed()
        rule.onNodeWithTag("add_alternative_a1").performClick()
        rule.waitForIdle()

        assertThat(savedAlternatives).containsExactly("a1")
    }

    @Test
    fun dismissForMeal_collapsesAndRestores_withoutMutatingMerchantOrNextSession() {
        val m1 = merchant("m1", "老王黄焖鸡", stance = MerchantStance.FAVORITE)
        val aLunch = campusActivity("a-lunch", "m1", slot = CampusMealSlot.LUNCH, summary = "午餐黄焖鸡", followed = true)
        val aDinnerSameMerchant = campusActivity("a-dinner", "m1", slot = CampusMealSlot.DINNER, summary = "晚餐黄焖鸡", followed = false)
        var dismissedIds by mutableStateOf(emptySet<String>())
        val setDispositionCalls = mutableListOf<Pair<String, GroupBuyDisposition>>()

        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = listOf(aLunch, aDinnerSameMerchant),
                leads = emptyList(),
                merchants = listOf(m1),
                zoneId = zone,
                nowEpochMillis = now,
                dismissedActivityIds = dismissedIds,
                onDismissForMeal = { dismissedIds = dismissedIds + it.id },
                onRestoreForMeal = { dismissedIds = dismissedIds - it.id },
                onConvertLead = { _, _, _, _, _, _ -> },
                onDiscardLead = {},
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { act, disp -> setDispositionCalls.add(act.id to disp) },
                onDeleteActivity = {},
                onFollow = { _, _ -> },
                onSetReminder = { _, _, _ -> },
                onLaunchChannel = {},
                pickupPointsForMerchant = { listOf(p1) },
                pickupPointName = { if (it == "pp-1") "三饭南门" else null },
            )
        }

        rule.waitForTag("dismiss_for_meal_a-lunch")
        rule.onNodeWithTag("dismiss_for_meal_a-lunch").performScrollTo().performClick()
        rule.waitForIdle()

        // Lunch session is collapsed; same merchant's dinner session remains visible!
        assertThat(rule.onAllNodesWithTag("dismiss_for_meal_a-lunch").fetchSemanticsNodes()).isEmpty()
        rule.onNodeWithTag("dismiss_for_meal_a-dinner").performScrollTo().assertIsDisplayed()

        // Recoverable section is visible with count = 1.
        rule.onNodeWithTag("meal_dismissed_section").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("本餐暂不考虑（1）").assertIsDisplayed()

        // Expand and restore the original activity.
        rule.onNodeWithTag("meal_dismissed_section").performClick()
        rule.waitForTag("restore_for_meal_a-lunch")
        rule.onNodeWithTag("restore_for_meal_a-lunch").performScrollTo().performClick()
        rule.waitForIdle()

        // Restored back into active list; merchant stance, disposition, followed untouched!
        rule.onNodeWithTag("dismiss_for_meal_a-lunch").performScrollTo().assertIsDisplayed()
        assertThat(rule.onAllNodesWithTag("meal_dismissed_section").fetchSemanticsNodes()).isEmpty()
        assertThat(setDispositionCalls).isEmpty()
        assertThat(m1.merchant.stance).isEqualTo(MerchantStance.FAVORITE)
        assertThat(aLunch.disposition).isEqualTo(GroupBuyDisposition.PENDING)
        assertThat(aLunch.isClosed).isFalse()
        assertThat(aLunch.followed).isTrue()
    }

    @Test
    fun allActivitiesDismissed_stillShowsRecoverableEntry_insteadOfEmptyState() {
        val a1 = campusActivity("a-only", "m1")
        var dismissedIds by mutableStateOf(setOf("a-only"))

        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = listOf(a1),
                leads = emptyList(),
                merchants = listOf(merchant("m1", "老王黄焖鸡")),
                zoneId = zone,
                nowEpochMillis = now,
                dismissedActivityIds = dismissedIds,
                onRestoreForMeal = { dismissedIds = dismissedIds - it.id },
                onConvertLead = { _, _, _, _, _, _ -> },
                onDiscardLead = {},
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { _, _ -> },
                onDeleteActivity = {},
                onFollow = { _, _ -> },
                onSetReminder = { _, _, _ -> },
                onLaunchChannel = {},
                pickupPointsForMerchant = { listOf(p1) },
                pickupPointName = { if (it == "pp-1") "三饭南门" else null },
            )
        }

        rule.waitForTag("meal_dismissed_section")
        rule.onNodeWithTag("meal_dismissed_section").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("meal_dismissed_section").performClick()
        rule.waitForTag("restore_for_meal_a-only")
        rule.onNodeWithTag("restore_for_meal_a-only").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("dismiss_for_meal_a-only").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
    fun narrowScreen_largeFont_longText_actionsRemainReachable() {
        val a1 = campusActivity(
            id = "a-long",
            merchantId = "m1",
            summary = "超长套餐说明：香辣黄焖鸡米饭配冰镇柠檬红茶加双份虎皮鸡蛋",
        )
        rule.setScrollableThemedContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.4f)) {
                GroupBuysAndLeadsSection(
                    activities = listOf(a1),
                    leads = emptyList(),
                    merchants = listOf(merchant("m1", "校外超长名字黄焖鸡米饭专门店")),
                    zoneId = zone,
                    nowEpochMillis = now,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                    onFollow = { _, _ -> },
                    onSetReminder = { _, _, _ -> },
                    onLaunchChannel = {},
                    pickupPointsForMerchant = { listOf(p1) },
                    pickupPointName = { if (it == "pp-1") "三饭南门取餐点" else null },
                )
            }
        }

        rule.waitForTag("add_alternative_a-long")
        rule.onNodeWithTag("add_alternative_a-long").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dismiss_for_meal_a-long").performScrollTo().assertIsDisplayed()
    }
}
