package com.campuseats.ui.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.campuseats.testutil.setThemedContent
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotifyCaptureTakeoutGateUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun releaseModeHidesTakeoutSwitchesAndDiagnosticControls() {
        rule.setThemedContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = true,
                ignoredSources = emptyList(),
                showExperimentalTakeout = false,
                diagnosticAvailable = true,
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
            )
        }

        rule.onNodeWithText("外卖待办（实验）").assertDoesNotExist()
        rule.onNodeWithTag("takeout_platform_switch").assertDoesNotExist()
        rule.onNodeWithTag("takeout_platform_switch_taobao").assertDoesNotExist()
        rule.onNodeWithTag("takeout_diag_meituan_switch").assertDoesNotExist()
        rule.onNodeWithTag("takeout_diag_taobao_switch").assertDoesNotExist()
    }

    @Test
    fun debugModeExposesTakeoutSwitchesAndDiagnosticControls() {
        rule.setThemedContent {
            NotifyCaptureSettingsScreen(
                permissionGranted = true,
                ignoredSources = emptyList(),
                showExperimentalTakeout = true,
                diagnosticAvailable = true,
                auditLogs = emptyList(),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onOpenPermissionSettings = {},
                onRemoveIgnoredSource = {},
                onClearAuditLogs = {},
            )
        }

        rule.onNodeWithText("外卖待办（实验）").assertExists()
        rule.onNodeWithTag("takeout_platform_switch").assertExists()
        rule.onNodeWithTag("takeout_platform_switch_taobao").assertExists()
        rule.onNodeWithTag("takeout_diag_meituan_switch").assertExists()
        rule.onNodeWithTag("takeout_diag_taobao_switch").assertExists()
    }
}
