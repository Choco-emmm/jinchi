package com.campuseats.ui.review

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.campuseats.core.Money
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealReviewAggregator
import com.campuseats.storage.ReviewDishStat
import com.campuseats.storage.ReviewPeriod
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.meal.JournalLongPosterDialog
import com.campuseats.ui.meal.JournalLongPosterRenderer
import com.campuseats.ui.meal.MealReviewScreen
import com.campuseats.ui.meal.posterIntent
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JournalSharePosterUiTest {
    @get:Rule val compose = createComposeRule()

    @Before
    fun clearFileProviderPathCache() {
        val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        cacheField.isAccessible = true
        (cacheField.get(null) as? MutableMap<*, *>)?.clear()
    }

    private val renderer = JournalLongPosterRenderer
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-20T04:00:00Z").toEpochMilli()
    private val meal = MealRecord(
        id = "one",
        merchantId = "shop",
        channelEntryId = null,
        eatenAtEpochMillis = now,
        mealSlot = null,
        itemNames = listOf("汤面"),
        paidPriceCents = 1234L,
        couponNote = "宿舍拼单群",
        sentiment = null,
        reviewNote = "私密短评",
        photoPaths = emptyList(),
        gifted = false,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )
    private val names = mapOf("shop" to "面馆")
    private val week = MealReviewAggregator.summarize(listOf(meal), ReviewPeriod.WEEK, now, zone, names)

    @Test
    fun weeklyAndMonthlyPostersUseTheirOwnPeriodAndTotals() {
        val earlier = meal.copy(id = "two", eatenAtEpochMillis = now - 10 * 86400000L)
        for (period in listOf(ReviewPeriod.WEEK, ReviewPeriod.MONTH)) {
            val summary = MealReviewAggregator.summarize(listOf(meal, earlier), period, now, zone, names)
            val lines = renderer.lines(summary, false)
            assertThat(lines.first()).isEqualTo(period.label + "饮食手账")
            assertThat(lines[1]).isEqualTo(summary.periodLabel)
            assertThat(lines).contains(if (period == ReviewPeriod.WEEK) "已记支出  ¥12.34" else "已记支出  ¥24.68")
            val image = renderer.render(lines)
            assertThat(image.height).isGreaterThan(image.width)
        }
    }

    @Test
    fun hiddenAmountsAreAbsentAndExportIsIdenticalToPreview() {
        val lines = renderer.lines(week.copy(purchaseSpentCents = 888L, consumedValueCents = 999L), true)
        assertThat(lines.joinToString()).doesNotContainMatch("¥|12\\.34|8\\.88|9\\.99|支出|均价|参考价值")
        val image = renderer.render(lines)
        val context = RuntimeEnvironment.getApplication()
        val provider = context.packageManager.resolveContentProvider(
            context.packageName + ".posters",
            android.content.pm.PackageManager.GET_META_DATA,
        )
        assertThat(provider).isNotNull()
        assertThat(provider!!.name).isEqualTo(com.campuseats.campus.SharePosterProvider::class.java.name)
        val intent = posterIntent(context, image) { _, file -> android.net.Uri.fromFile(file) }
        assertThat(intent.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(intent.type).isEqualTo("image/png")
        val uri = intent.clipData!!.getItemAt(0).uri!!
        assertThat(uri.path).contains("share-posters")
        val exported = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
        assertThat(image.sameAs(exported)).isTrue()
    }

    @Test
    fun missingCostIsOmittedButRealZeroIsPreserved() {
        val unknown = MealReviewAggregator.summarize(
            listOf(meal.copy(paidPriceCents = null)), ReviewPeriod.WEEK, now, zone, names,
        )
        val lines = renderer.lines(unknown, false)
        assertThat(lines).contains("价格未知  1")
        assertThat(lines.joinToString()).doesNotContain("¥")
        assertThat(renderer.lines(week.copy(spentCents = 0L), false)).contains("已记支出  ¥0.00")
    }

    @Test
    fun privateNotesContactsGroupsAndEmbeddedPricesStayOut() {
        val summary = week.copy(
            factComment = "私人点评",
            dishes = listOf("13812345678", "同学群", "微信 abc", "套餐￥99").map { ReviewDishStat(it, 1) },
        )
        val text = renderer.lines(summary, true).joinToString()
        assertThat(text).contains("面馆")
        assertThat(text).doesNotContainMatch("群|13812345678|微信|私人点评|私密短评|￥")
    }

    @Test
    fun longNamesAndExtremeAmountsFitMeasuredBitmapWithoutEllipsis() {
        val name = "手工拉面".repeat(35)
        val lines = renderer.lines(week.copy(dishes = listOf(ReviewDishStat(name, 1)), spentCents = Long.MAX_VALUE), false)
        assertThat(lines.joinToString()).contains(Money.formatYuan(Long.MAX_VALUE))
        val layouts = renderer.layouts(lines)
        assertThat(layouts.single { it.text.startsWith(name) }.lineCount).isGreaterThan(1)
        for (layout in layouts) {
            assertThat(layout.getLineEnd(layout.lineCount - 1)).isEqualTo(layout.text.length)
            repeat(layout.lineCount) {
                assertThat(layout.getEllipsisCount(it)).isEqualTo(0)
                assertThat(layout.getLineWidth(it)).isAtMost(layout.width.toFloat() + 1f)
            }
        }
        assertThat(renderer.render(lines).height).isAtLeast(layouts.sumOf { it.height + 20 } + 228)
    }

    @Test
    fun cancelOnNarrowScreenKeepsReportAndAllowsMonthlyPreview() {
        compose.setThemedContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MealReviewScreen(listOf(meal), names, zone, now, true, onEditRecord = {}, onBack = {})
            }
        }
        for (period in listOf("WEEK", "MONTH")) {
            compose.onNodeWithTag("review_period_$period").performClick()
            compose.onNodeWithTag("journal_open").performScrollTo().performClick()
            compose.waitForTag("journal_preview").assertIsDisplayed()
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithTag("journal_preview").assertDoesNotExist()
            compose.onNodeWithTag("review_top_bar_title").assertIsDisplayed()
        }
    }

    @Test
    fun failedGenerationCanBeDismissedAndRetried() {
        val open = mutableStateOf(true)
        var fail = true
        compose.setThemedContent {
            if (open.value) {
                JournalLongPosterDialog(week, true, onDismiss = { open.value = false }) {
                    if (fail) error("fixture")
                    renderer.render(it)
                }
            }
        }
        compose.waitForTag("journal_error").assertIsDisplayed()
        compose.onNodeWithText("确认分享").assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle {
            fail = false
            open.value = true
        }
        compose.waitForTag("journal_preview").assertIsDisplayed()
    }
}
