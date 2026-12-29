package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.campuseats.storage.ActivityListSegment
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.TimeSource
import com.campuseats.testutil.TestFixtures
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class GroupBuyEmptyStateUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zoneId: ZoneId = ZoneId.of("Asia/Shanghai")
    private val nowMillis: Long = ZonedDateTime.of(2026, 4, 10, 13, 0, 0, 0, zoneId)
        .toInstant().toEpochMilli()

    @Test
    fun resolve_distinguishesAllSevenStatesAndKeepsDeterministicPriority() {
        val cutoff = resolveGroupBuyEmptyState(
            hasMerchants = true,
            hasEnabledWatchSource = true,
            hasNotificationPermission = true,
            hasReceivedNotification = true,
            hasAnyActivities = true,
            hasFilteredOutActivities = false,
            hasCutoffActivities = true,
            hasCampusActivities = true,
            isBookableOrEmptyList = true,
        )
        assertThat(cutoff).isEqualTo(GroupBuyEmptyReason.ALL_CUTOFF)

        val filterWins = resolveGroupBuyEmptyState(
            hasMerchants = false,
            hasEnabledWatchSource = false,
            hasNotificationPermission = false,
            hasReceivedNotification = false,
            hasAnyActivities = true,
            hasFilteredOutActivities = true,
            hasCutoffActivities = true,
            hasCampusActivities = true,
            isBookableOrEmptyList = true,
        )
        assertThat(filterWins).isEqualTo(GroupBuyEmptyReason.FILTER_NO_RESULTS)

        val noMerchants = resolveGroupBuyEmptyState(
            hasMerchants = false,
            hasEnabledWatchSource = false,
            hasNotificationPermission = false,
            hasReceivedNotification = false,
            hasAnyActivities = false,
            hasFilteredOutActivities = false,
            hasCutoffActivities = false,
            hasCampusActivities = false,
            isBookableOrEmptyList = true,
        )
        assertThat(noMerchants).isEqualTo(GroupBuyEmptyReason.NO_MERCHANTS)

        val noGroup = resolveGroupBuyEmptyState(
            hasMerchants = true,
            hasEnabledWatchSource = false,
            hasNotificationPermission = false,
            hasReceivedNotification = false,
            hasAnyActivities = false,
            hasFilteredOutActivities = false,
            hasCutoffActivities = false,
            hasCampusActivities = false,
            isBookableOrEmptyList = true,
        )
        assertThat(noGroup).isEqualTo(GroupBuyEmptyReason.NO_WATCH_SOURCES)

        val noPermission = resolveGroupBuyEmptyState(
            hasMerchants = true,
            hasEnabledWatchSource = true,
            hasNotificationPermission = false,
            hasReceivedNotification = false,
            hasAnyActivities = false,
            hasFilteredOutActivities = false,
            hasCutoffActivities = false,
            hasCampusActivities = false,
            isBookableOrEmptyList = true,
        )
        assertThat(noPermission).isEqualTo(GroupBuyEmptyReason.MISSING_NOTIFICATION_PERMISSION)

        val waiting = resolveGroupBuyEmptyState(
            hasMerchants = true,
            hasEnabledWatchSource = true,
            hasNotificationPermission = true,
            hasReceivedNotification = false,
            hasAnyActivities = false,
            hasFilteredOutActivities = false,
            hasCutoffActivities = false,
            hasCampusActivities = false,
            isBookableOrEmptyList = true,
        )
        assertThat(waiting).isEqualTo(GroupBuyEmptyReason.WAITING_FIRST_NOTIFICATION)

        val receivedNoGroupBuy = resolveGroupBuyEmptyState(
            hasMerchants = true,
            hasEnabledWatchSource = true,
            hasNotificationPermission = true,
            hasReceivedNotification = true,
            hasAnyActivities = false,
            hasFilteredOutActivities = false,
            hasCutoffActivities = false,
            hasCampusActivities = false,
            isBookableOrEmptyList = true,
        )
        assertThat(receivedNoGroupBuy).isEqualTo(GroupBuyEmptyReason.RECEIVED_NO_GROUP_BUY)
    }

    @Test
    fun allSevenCards_showSingleCauseNoCornerBracketsAndNoFaultAlarm() {
        val allReasons = GroupBuyEmptyReason.entries
        assertThat(allReasons).hasSize(7)
        allReasons.forEach { reason ->
            val spec = emptyStateSpec(reason, hasCampusActivities = true)
            assertThat(spec.message).isNotEmpty()
            assertThat(spec.primaryActionLabel).isNotEmpty()
            assertThat(spec.message).doesNotContain("「")
            assertThat(spec.message).doesNotContain("」")
            assertThat(spec.message).doesNotContain("『")
            assertThat(spec.message).doesNotContain("』")
            assertThat(spec.primaryActionLabel).doesNotContain("「")
            assertThat(spec.primaryActionLabel).doesNotContain("」")
        }

        val waitingSpec = emptyStateSpec(GroupBuyEmptyReason.WAITING_FIRST_NOTIFICATION)
        assertThat(waitingSpec.message).doesNotContain("故障")
        assertThat(waitingSpec.message).doesNotContain("异常")
        assertThat(waitingSpec.message).doesNotContain("失败")
        assertThat(waitingSpec.message).doesNotContain("报错")
        assertThat(waitingSpec.showSimulationAction).isTrue()
    }

    @Test
    fun section_showsNoMerchantsActionAndPreservesSimulationEntry() {
        var addedMerchant = false
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuysAndLeadsSection(
                    activities = emptyList(),
                    leads = emptyList(),
                    merchants = emptyList(),
                    zoneId = zoneId,
                    nowEpochMillis = nowMillis,
                    hasEnabledWatchSource = false,
                    hasNotificationPermission = false,
                    hasReceivedNotification = false,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                    onAddMerchant = { addedMerchant = true },
                )
            }
        }

        composeRule.onNodeWithTag("group_buy_empty_NO_MERCHANTS").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_empty_primary").performClick()
        assertThat(addedMerchant).isTrue()

        composeRule.onNodeWithTag("group_buy_try_simulation").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("sim_banner").assertIsDisplayed()
    }

    @Test
    fun section_showsNoWatchSourcesAndTriggersBindGroup() {
        var boundGroup = false
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuysAndLeadsSection(
                    activities = emptyList(),
                    leads = emptyList(),
                    merchants = listOf(TestFixtures.merchantProfile("m1", "阿强拌饭")),
                    zoneId = zoneId,
                    nowEpochMillis = nowMillis,
                    hasEnabledWatchSource = false,
                    hasNotificationPermission = false,
                    hasReceivedNotification = false,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                    onBindWatchSource = { boundGroup = true },
                )
            }
        }

        composeRule.onNodeWithTag("group_buy_empty_NO_WATCH_SOURCES").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_empty_primary").performClick()
        assertThat(boundGroup).isTrue()
    }

    @Test
    fun section_showsMissingPermissionAndWaitingAndReceivedNoGroupBuy() {
        var grantedClick = false
        var troubleshootClick = false
        var browseClick = false

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuysAndLeadsSection(
                    activities = emptyList(),
                    leads = emptyList(),
                    merchants = listOf(TestFixtures.merchantProfile("m1", "阿强拌饭")),
                    zoneId = zoneId,
                    nowEpochMillis = nowMillis,
                    hasEnabledWatchSource = true,
                    hasNotificationPermission = false,
                    hasReceivedNotification = false,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                    onRequestNotificationPermission = { grantedClick = true },
                    onOpenMessageHealth = { troubleshootClick = true },
                    onBrowseMerchants = { browseClick = true },
                )
            }
        }
        composeRule.onNodeWithTag("group_buy_empty_MISSING_NOTIFICATION_PERMISSION").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_empty_primary").performClick()
        assertThat(grantedClick).isTrue()
        assertThat(troubleshootClick).isFalse()
        assertThat(browseClick).isFalse()
    }

    @Test
    fun section_waitingFirstNotification_opensDiagnosticsAndShowsSimulation() {
        var troubleshootClick = false
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuysAndLeadsSection(
                    activities = emptyList(),
                    leads = emptyList(),
                    merchants = listOf(TestFixtures.merchantProfile("m1", "阿强拌饭")),
                    zoneId = zoneId,
                    nowEpochMillis = nowMillis,
                    hasEnabledWatchSource = true,
                    hasNotificationPermission = true,
                    hasReceivedNotification = false,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                    onOpenMessageHealth = { troubleshootClick = true },
                )
            }
        }
        composeRule.onNodeWithTag("group_buy_empty_WAITING_FIRST_NOTIFICATION").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_empty_primary").performClick()
        assertThat(troubleshootClick).isTrue()
        composeRule.onNodeWithTag("group_buy_try_simulation").assertIsDisplayed()
    }

    @Test
    fun section_receivedNoGroupBuy_triggersBrowseAndShowsSimulation() {
        var browseClick = false
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuysAndLeadsSection(
                    activities = emptyList(),
                    leads = emptyList(),
                    merchants = listOf(TestFixtures.merchantProfile("m1", "阿强拌饭")),
                    zoneId = zoneId,
                    nowEpochMillis = nowMillis,
                    hasEnabledWatchSource = true,
                    hasNotificationPermission = true,
                    hasReceivedNotification = true,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                    onBrowseMerchants = { browseClick = true },
                )
            }
        }
        composeRule.onNodeWithTag("group_buy_empty_RECEIVED_NO_GROUP_BUY").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_empty_primary").performClick()
        assertThat(browseClick).isTrue()
        composeRule.onNodeWithTag("group_buy_try_simulation").assertIsDisplayed()
    }

    @Test
    fun todayCutoffExpandsRuleTimeAndHistoryHasItsOwnEmptyState() {
        val cutoffMillis = ZonedDateTime.of(2026, 4, 10, 11, 30, 0, 0, zoneId)
            .toInstant().toEpochMilli()
        val pickupMillis = ZonedDateTime.of(2026, 4, 10, 13, 30, 0, 0, zoneId)
            .toInstant().toEpochMilli()
        val cutoffActivity = GroupBuyActivity(
            id = "a_cutoff",
            merchantId = "m1",
            activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            channelEntryId = "c-m1",
            openAtEpochMillis = cutoffMillis - 3_600_000L,
            cutoffAtEpochMillis = cutoffMillis,
            cutoffIsEstimated = false,
            timeSource = TimeSource.HISTORY,
            pickupAtEpochMillis = pickupMillis,
            mealDateEpochDay = LocalDate.of(2026, 4, 10).toEpochDay(),
            summary = "已截单测试餐",
            isClosed = false,
            // 已跟团且尚未取餐，截单后仍留在「我跟的」，历史为空。
            disposition = GroupBuyDisposition.JOINED,
            manuallyEdited = true,
            createdAtEpochMillis = cutoffMillis - 3_600_000L,
            updatedAtEpochMillis = cutoffMillis - 1_800_000L,
        )

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuysAndLeadsSection(
                    activities = listOf(cutoffActivity),
                    leads = emptyList(),
                    merchants = listOf(TestFixtures.merchantProfile("m1", "阿强拌饭")),
                    zoneId = zoneId,
                    nowEpochMillis = nowMillis,
                    initialSegment = ActivityListSegment.BOOKABLE,
                    hasEnabledWatchSource = true,
                    hasNotificationPermission = true,
                    hasReceivedNotification = true,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                )
            }
        }

        composeRule.onNodeWithTag("group_buy_empty_ALL_CUTOFF").assertDoesNotExist()
        composeRule.onNodeWithText("今日已截单 1 场").assertIsDisplayed()
        composeRule.onNodeWithText("按规律截单 11:30").assertDoesNotExist()
        composeRule.onNodeWithTag("groupbuy_today_cutoff_toggle").performClick()
        composeRule.onNodeWithText("按规律截单 11:30").assertIsDisplayed()
        composeRule.onNodeWithTag("segment_HISTORY").performClick()
        composeRule.onNodeWithText("暂无历史活动。").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_empty_primary").assertDoesNotExist()
    }

    @Test
    fun section_filterNoResults_clearsFilterAndRestoresActivity() {
        val cutoffMillis = ZonedDateTime.of(2026, 4, 10, 18, 0, 0, 0, zoneId)
            .toInstant().toEpochMilli()
        val activeActivity = GroupBuyActivity(
            id = "a_active",
            merchantId = "m1",
            activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            channelEntryId = "c-m1",
            openAtEpochMillis = nowMillis - 3_600_000L,
            cutoffAtEpochMillis = cutoffMillis,
            cutoffIsEstimated = false,
            pickupAtEpochMillis = cutoffMillis + 3_600_000L,
            mealDateEpochDay = LocalDate.of(2026, 4, 10).toEpochDay(),
            summary = "香辣鸡腿饭",
            isClosed = false,
            disposition = GroupBuyDisposition.PENDING,
            manuallyEdited = true,
            createdAtEpochMillis = nowMillis - 3_600_000L,
            updatedAtEpochMillis = nowMillis - 1_800_000L,
        )

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupBuysAndLeadsSection(
                    activities = listOf(activeActivity),
                    leads = emptyList(),
                    merchants = listOf(TestFixtures.merchantProfile("m1", "阿强拌饭")),
                    zoneId = zoneId,
                    nowEpochMillis = nowMillis,
                    initialSegment = ActivityListSegment.BOOKABLE,
                    hasEnabledWatchSource = false,
                    hasNotificationPermission = false,
                    hasReceivedNotification = false,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                )
            }
        }

        composeRule.onNodeWithTag("activity_search").assertDoesNotExist()
        composeRule.onNodeWithTag("group_filter_toggle").performClick()
        composeRule.onNodeWithTag("activity_search").performTextInput("不存在的菜名")
        composeRule.onNodeWithTag("group_buy_empty_FILTER_NO_RESULTS").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_empty_primary").performClick()
        composeRule.onNodeWithTag("group_buy_empty_FILTER_NO_RESULTS").assertDoesNotExist()
        composeRule.onNodeWithText("香辣鸡腿饭").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
    fun narrowScreenLargeFontDarkTheme_keepsEmptyStateAndActionsReachable() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = LocalDensity.current.density, fontScale = 1.4f),
            ) {
                CampusEatsTheme(darkTheme = true) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GroupBuyEmptyStateCard(
                            reason = GroupBuyEmptyReason.WAITING_FIRST_NOTIFICATION,
                            hasCampusActivities = true,
                            onPrimaryAction = {},
                            onTrySimulation = {},
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("group_buy_empty_WAITING_FIRST_NOTIFICATION").assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_empty_primary").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_try_simulation").performScrollTo().assertIsDisplayed()
    }
}
