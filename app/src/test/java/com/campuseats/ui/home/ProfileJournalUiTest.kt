package com.campuseats.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.storage.LocalProfile
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealSlot
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.campuseats.testutil.setThemedContent
import com.campuseats.ui.meal.MealReviewScreen
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class ProfileJournalUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-27T18:00:00+08:00").toEpochMilli()

    private fun at(isoDate: String, hour: Int = 12): Long =
        Instant.parse("${isoDate}T${hour.toString().padStart(2, '0')}:00:00+08:00").toEpochMilli()

    private fun meal(
        id: String,
        merchantId: String,
        isoDate: String,
        priceCents: Long?,
        items: List<String>,
    ): MealRecord {
        val time = at(isoDate)
        return MealRecord(
            id = id,
            merchantId = merchantId,
            channelEntryId = null,
            eatenAtEpochMillis = time,
            mealSlot = MealSlot.LUNCH,
            itemNames = items,
            paidPriceCents = priceCents,
            couponNote = null,
            sentiment = null,
            reviewNote = null,
            photoPaths = emptyList(),
            createdAtEpochMillis = time,
            updatedAtEpochMillis = time,
        )
    }

    private val names = mapOf(
        "m-a" to "甜品商家A",
        "m-b" to "面包商家B",
        "m-c" to "月初老店C",
    )

    private val sampleRecords = listOf(
        // 本周（12-21..12-27）
        meal("r1", "m-a", "2026-12-22", 1800, listOf("双拼")),
        meal("r2", "m-a", "2026-12-24", 1600, listOf("双拼")),
        meal("r3", "m-b", "2026-12-26", 2200, listOf("海盐卷")),
        // 本月早期（不在本周）
        meal("r4", "m-c", "2026-12-05", 3000, listOf("烧腊饭")),
    )

    private val samplePantry = listOf(
        PantryItem(
            id = "p-1",
            merchantId = "m-b",
            itemName = "全麦贝果",
            quantity = 0,
            purchasedQuantity = 4,
            allocatedPaidCents = 4000L,
            unit = "袋",
            storageType = PantryStorageType.FREEZER,
            producedOnEpochDay = null,
            expiresOnEpochDay = null,
            referencePriceCents = 1000L,
            sourceOrderId = null,
            note = null,
            depletedAtEpochMillis = at("2026-12-25", 19),
            createdAtEpochMillis = at("2026-12-21", 10),
            updatedAtEpochMillis = at("2026-12-25", 19),
        ),
    )

    @Test
    fun profileJournalSwitchesWeekAndMonthAndOpensReview() {
        var openedReview = false
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                profile = LocalProfile(nickname = "小饱"),
                mealRecords = sampleRecords,
                merchantNames = names,
                purchaseStock = samplePantry,
                zoneId = zone,
                nowEpochMillis = now,
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
                onOpenReview = { openedReview = true },
            )
        }

        // 区分「用餐记录」（快捷入口）与「用餐复盘」（常用工具入口），且无作者账号占位。
        composeRule.onNodeWithText("用餐记录").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_meal_review").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("author_account").assertDoesNotExist()

        // 默认本周手账：展示周期标签、常吃商家、单品、新发现的店、支出构成、清空囤货与事实点评。
        composeRule.onNodeWithTag("profile_diet_journal").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("profile_journal_period_label", useUnmergedTree = true)
            .assertTextContains("本周 · 12月21日–12月27日")
        composeRule.onNodeWithTag("profile_journal_merchants", useUnmergedTree = true)
            .assertTextContains("甜品商家A", substring = true)
        composeRule.onNodeWithTag("profile_journal_dishes", useUnmergedTree = true)
            .assertTextContains("双拼", substring = true)
        composeRule.onNodeWithTag("profile_journal_new_merchants", useUnmergedTree = true)
            .assertTextContains("甜品商家A", substring = true)
        composeRule.onNodeWithTag("profile_journal_spend", useUnmergedTree = true)
            .assertTextContains("¥96.00", substring = true)
        composeRule.onNodeWithTag("profile_journal_depleted", useUnmergedTree = true)
            .assertTextContains("1 件", substring = true)
        composeRule.onNodeWithTag("profile_journal_comment", useUnmergedTree = true).assertIsDisplayed()

        // 切换到本月手账：包含 12-05 的「月初老店C」与 30 元用餐支出。
        composeRule.onNodeWithTag("profile_journal_period_MONTH").performClick()
        composeRule.onNodeWithTag("profile_journal_period_label", useUnmergedTree = true)
            .assertTextContains("本月 · 2026年12月")
        composeRule.onNodeWithTag("profile_journal_spend", useUnmergedTree = true)
            .assertTextContains("¥126.00", substring = true)

        // 点击手账卡片进入完整复盘页。
        composeRule.onNodeWithTag("profile_diet_journal").performClick()
        assertThat(openedReview).isTrue()
    }

    @Test
    fun hideAmountsHidesSpendOnProfileJournalWhileKeepingNonMonetaryFacts() {
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                mealRecords = sampleRecords,
                merchantNames = names,
                purchaseStock = samplePantry,
                hideAmounts = true,
                zoneId = zone,
                nowEpochMillis = now,
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
            )
        }

        composeRule.onNodeWithTag("profile_journal_spend", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("profile_greeting").assertTextContains("—", substring = true)
        composeRule.onNodeWithText("¥126.00", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("profile_journal_merchants", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("profile_journal_depleted", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("profile_journal_comment", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun purchaseOnlyReviewDoesNotInventMealExpenses() {
        composeRule.setThemedContent {
            MealReviewScreen(
                records = emptyList(),
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                pantry = samplePantry,
                onEditRecord = {},
                onBack = {},
            )
        }
        composeRule.onNodeWithTag("review_spent_breakdown")
            .assertTextContains("支出构成：采购 ¥40.00")
        composeRule.onNodeWithText("¥0.00", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("常吃商家").assertDoesNotExist()
    }

    @Test
    fun reviewScreenShowsJournalHighlightAndSwitchesPeriod() {
        composeRule.setThemedContent {
            MealReviewScreen(
                records = sampleRecords,
                merchantNames = names,
                zoneId = zone,
                nowEpochMillis = now,
                hideAmounts = false,
                pantry = samplePantry,
                onEditRecord = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithTag("review_period_label").assertTextContains("本周 · 12月21日–12月27日")
        composeRule.onNodeWithTag("review_journal_highlight").assertIsDisplayed()
        composeRule.onNodeWithTag("review_new_merchants").assertTextContains("甜品商家A", substring = true)
        composeRule.onNodeWithTag("review_depleted_pantry").assertTextContains("1 件", substring = true)
        composeRule.onNodeWithTag("review_fact_comment").assertIsDisplayed()

        composeRule.onNodeWithTag("review_period_MONTH").performClick()
        composeRule.onNodeWithTag("review_period_label").assertTextContains("本月 · 2026年12月")
    }

    @Test
    @Config(qualifiers = "w320dp-h1900dp")
    fun narrowScreenLargeFontDarkModeRendersProfileJournalCleanly() {
        composeRule.setContent {
            CampusEatsTheme(darkTheme = true) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1.4f),
                ) {
                    ProfileTabBody(
                        contentPadding = PaddingValues(0.dp),
                        profile = LocalProfile(nickname = "小饱", school = "广东工业大学"),
                        mealRecords = sampleRecords,
                        merchantNames = names,
                        purchaseStock = samplePantry,
                        zoneId = zone,
                        nowEpochMillis = now,
                        onOpenBackup = {},
                        onOpenNotifySettings = {},
                        onOpenByokSettings = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("profile_greeting").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_diet_journal").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("profile_journal_period_WEEK").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_journal_period_MONTH").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_journal_comment", useUnmergedTree = true).assertIsDisplayed()
    }
}
