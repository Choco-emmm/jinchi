package com.campuseats.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.notify.NotificationHealthStatus
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.settings.NotifyCaptureSettingsScreen
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationHealthBannerUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun manualFallbackDoesNotBlameDisconnectedServiceWithoutPermission() {
        mount(false, false, true)
        composeRule.onNodeWithText("通知使用权未授予").assertExists()
        composeRule.onNodeWithTag("notify_manual_return").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun alreadyGrantedShowsLocalCheckInsteadOfRequestingAccessAgain() {
        mount(true, false, true)
        composeRule.onNodeWithTag("health_banner_expand").performClick()
        composeRule.onNodeWithText("刷新连接状态").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("repair_listener_settings").performScrollTo().assertIsDisplayed()
    }

    private fun mount(
        permissionGranted: Boolean,
        listenerConnected: Boolean,
        batteryOptimizationIgnored: Boolean,
        health: NotificationHealthStatus = NotificationHealthStatus.EMPTY,
    ) {
        composeRule.setContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = permissionGranted,
                listenerConnected = listenerConnected,
                batteryOptimizationIgnored = batteryOptimizationIgnored,
                ignoredSources = emptyList(),
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                notifyGuideSeen = true,
                notificationHealth = health,
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
            )
        }
    }

    @Test
    fun allGreen_collapsesToSingleSummaryRow() {
        mount(
            permissionGranted = true,
            listenerConnected = true,
            batteryOptimizationIgnored = true,
        )

        composeRule.onNodeWithTag("health_banner_summary").assertIsDisplayed()
        composeRule.onNodeWithText("通知捕获运行正常").assertIsDisplayed()
        // 折叠态不展开权限 / 保活 / 健康诊断明细。
        composeRule.onNodeWithTag("notify_permission_button").assertDoesNotExist()
        composeRule.onNodeWithTag("keep_alive_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("battery_opt_button").assertDoesNotExist()
    }

    @Test
    fun permissionMissing_canOpenDiagnostics() {
        mount(
            permissionGranted = false,
            listenerConnected = true,
            batteryOptimizationIgnored = true,
        )

        composeRule.onNodeWithText("通知使用权未授予").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("notify_permission_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("health_banner_expand").performClick()
        composeRule.onNodeWithTag("keep_alive_switch").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun listenerDisconnected_canOpenDiagnostics() {
        mount(
            permissionGranted = true,
            listenerConnected = false,
            batteryOptimizationIgnored = true,
        )

        composeRule.onNodeWithTag("health_banner_expand").performClick()
        composeRule.onNodeWithText("监听服务已断连").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("notify_permission_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun batteryOptimizationIgnored_canOpenDiagnostics() {
        mount(
            permissionGranted = true,
            listenerConnected = true,
            batteryOptimizationIgnored = false,
        )

        composeRule.onNodeWithText("后台保活未完成").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("health_banner_expand").performClick()
        composeRule.onNodeWithTag("battery_opt_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun collapsedRow_canBeManuallyExpanded() {
        mount(
            permissionGranted = true,
            listenerConnected = true,
            batteryOptimizationIgnored = true,
        )

        composeRule.onNodeWithTag("notify_permission_button").assertDoesNotExist()
        composeRule.onNodeWithTag("health_banner_expand").performClick()
        composeRule.waitForTag("notify_permission_button").performScrollTo().assertIsDisplayed()
    }
}
