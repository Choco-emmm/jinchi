package com.campuseats.ui

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performTextReplacement
import com.campuseats.storage.DeliveryReminderKind
import com.campuseats.storage.DeliveryReminderOverride
import com.campuseats.ui.settings.DeliveryMerchantSettings
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.campuseats.testutil.TestFixtures
import com.campuseats.storage.MerchantReminderScope
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.PriceCheckPlan
import com.campuseats.ui.settings.ScheduleReminderSettingsScreen
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScheduleReminderSettingsScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun samplePlan() = PriceCheckPlan(
        id = "plan-1",
        name = "晚饭前比价",
        triggerMinuteOfDay = 18 * 60,
        repeatDays = emptySet(),
        groupId = null,
        merchantIds = emptyList(),
        silentWhenLogged = false,
        enabled = true,
        couponUrl = null,
        createdAtEpochMillis = 1_760_000_000_000L,
        updatedAtEpochMillis = 1_760_000_000_000L,
    )

    @Test
    fun sectionsRender_showMissingPermissionAndFireToggleCallbacks() {
        var deliveryToggle: Pair<String, Boolean>? = null
        var trial = false
        var settings = false
        var alertsToggled: Boolean? = null
        var masterToggled: Boolean? = null
        var mentionToggled: Boolean? = null
        var expiryToggled: Boolean? = null
        var adviceToggled: Boolean? = null
        var adviceNotifyToggled: Boolean? = null
        var planToggled: Pair<String, Boolean>? = null

        composeRule.setContent {
            ScheduleReminderSettingsScreen(
                onDeliveryToggle = { kind, enabled -> deliveryToggle = kind.name to enabled },
                groupBuyRemindersMasterEnabled = true,
                onTestOpenReminder = { trial = true },
                onOpenReminderSettings = { settings = true },
                captureAlertsEnabled = true,
                onToggleCaptureAlerts = { alertsToggled = it },
                onToggleGroupBuyReminders = { masterToggled = it },
                onTogglePersonalMention = { mentionToggled = it },
                needsReminderPermission = true,
                expirySummaryEnabled = true,
                expirySummaryHour = 10,
                expirySummaryMinute = 0,
                onToggleExpirySummary = { expiryToggled = it },
                onSetExpirySummaryTime = { _, _ -> },
                adviceAutoGenerateEnabled = true,
                adviceDailyHour = 20,
                adviceDailyMinute = 0,
                adviceNotifyEnabled = true,
                onToggleAdviceAutoGenerate = { adviceToggled = it },
                onSetAdviceTime = { _, _ -> },
                onToggleAdviceNotify = { adviceNotifyToggled = it },
                plans = listOf(samplePlan()),
                onCreatePlan = {},
                onOpenPlan = {},
                onTogglePlan = { plan, enabled -> planToggled = plan.id to enabled },
                onBack = {},
            )
        }

        composeRule.onNodeWithText("团餐提醒总开关").assertIsDisplayed()
        composeRule.onNodeWithText("系统通知权限未开启", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("group_buy_reminders_master_switch").performScrollTo().performClick()
        assertThat(masterToggled).isFalse()
        composeRule.onNodeWithText("收到开团时显示横幅").assertDoesNotExist()
        composeRule.onNodeWithText("待核实消息和截单更新提醒").assertExists()
        composeRule.onNodeWithText("未开启新开团提醒").assertExists()
        composeRule.onNodeWithText("试发开团提醒").performScrollTo().performClick()
        composeRule.onNodeWithText("系统通知设置").performScrollTo().performClick()
        assertThat(trial).isTrue()
        assertThat(settings).isTrue()
        composeRule.onNodeWithTag("capture_alerts_switch").performScrollTo().assertIsOn().performClick()
        assertThat(alertsToggled).isFalse()
        composeRule.onNodeWithText("有人单独 @ 我时提醒").assertExists()
        composeRule.onNodeWithTag("personal_mention_reminder_switch").performScrollTo().performClick()
        assertThat(mentionToggled).isFalse()
        composeRule.onNodeWithTag("delivery_approaching_switch").performScrollTo().assertIsOff().performClick()
        assertThat(deliveryToggle).isEqualTo("APPROACHING" to true)
        composeRule.onNodeWithTag("delivery_arrived_switch").performScrollTo().assertIsOn().performClick()
        assertThat(deliveryToggle).isEqualTo("ARRIVED" to false)
        composeRule.onNodeWithTag("delivery_delay_cancel_switch").performScrollTo().assertIsOn().performClick()
        assertThat(deliveryToggle).isEqualTo("DELAY_CANCEL" to false)

        composeRule.onNodeWithTag("expiry_summary_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("expiry_summary_time_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("advice_auto_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("advice_time_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("advice_notify_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("plan_toggle_plan-1").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("expiry_summary_switch").performScrollTo().performClick()
        assertThat(expiryToggled).isFalse()

        composeRule.onNodeWithTag("advice_auto_switch").performScrollTo().performClick()
        assertThat(adviceToggled).isFalse()

        composeRule.onNodeWithTag("advice_notify_switch").performScrollTo().performClick()
        assertThat(adviceNotifyToggled).isFalse()

        composeRule.onNodeWithTag("plan_toggle_plan-1").performScrollTo().performClick()
        assertThat(planToggled).isEqualTo("plan-1" to false)
    }

    @Test
    fun merchantPickerSearchesAndSavesOnlyTheChosenScope() {
        var open: Pair<MerchantReminderScope, Set<String>>? = null
        var cutoff: Pair<MerchantReminderScope, Set<String>>? = null
        renderDisabledSettings(
            onOpen = { scope, ids -> open = scope to ids },
            onCutoff = { scope, ids -> cutoff = scope to ids },
        )
        composeRule.onNodeWithTag("即将截单提醒-全部商家").performScrollTo().performClick()
        composeRule.onNodeWithTag("新开团提醒-指定商家").performScrollTo().performClick()
        composeRule.onNodeWithText("全选").performClick()
        composeRule.onNodeWithText("已选 2 家").assertExists()
        composeRule.onNodeWithText("清空").performClick()
        composeRule.onNodeWithText("已选 0 家").assertExists()
        composeRule.onNodeWithTag("reminder_search").performTextInput("米饭")
        composeRule.onNodeWithText("面馆").assertDoesNotExist()
        composeRule.onNodeWithText("米饭铺").performScrollTo().performClick()
        composeRule.onNodeWithText("已选 1 家").assertExists()
        composeRule.onNodeWithText("确定").performClick()
        assertThat(open).isEqualTo(MerchantReminderScope.SELECTED_MERCHANTS to setOf("rice"))
        assertThat(cutoff).isEqualTo(MerchantReminderScope.ALL_MERCHANTS to emptySet<String>())
    }

    @Test
    fun merchantDeliveryChoice_targetsOnlySelectedMerchantAndEvent() {
        var choice = ""
        renderDisabledSettings(onDelivery = { choice = it })
        composeRule.onNodeWithTag("delivery_merchant_settings_button")
            .assertTextEquals("按商家设置配送提醒").performScrollTo().performClick()
        composeRule.onNodeWithText("米饭铺").performClick()
        composeRule.onNodeWithTag("delivery_rice_APPROACHING_ON").performScrollTo().performClick()
        assertThat(choice).isEqualTo("rice:APPROACHING:ON")
    }

    @Test
    fun merchantDeliveryDialog_filtersEditsAndResetsAllKindsForOneMerchant() {
        val overrides = mutableStateMapOf(
            ("rice" to DeliveryReminderKind.ARRIVED) to DeliveryReminderOverride.OFF,
            ("rice" to DeliveryReminderKind.DELAY_CANCEL) to DeliveryReminderOverride.ON,
        )
        composeRule.setContent {
            DeliveryMerchantSettings(
                merchants = listOf(
                    TestFixtures.merchantProfile("rice", "米饭铺"),
                    TestFixtures.merchantProfile("noodles", "面馆"),
                ),
                deliveryOverride = { kind, id -> overrides[id to kind] ?: DeliveryReminderOverride.FOLLOW_DEFAULT },
                onChange = { id, kind, mode -> overrides[id to kind] = mode },
            )
        }
        val entry = composeRule.onNodeWithTag("delivery_merchant_settings_button")
        val approaching = composeRule.onNodeWithTag("delivery_rice_APPROACHING_ON")
        composeRule.onNodeWithText("米饭铺").assertDoesNotExist()
        entry.assertTextEquals("按商家设置配送提醒（已单独配置 1 家）").performClick()
        composeRule.onNodeWithText("按商家设置配送提醒").assertExists()
        composeRule.onNodeWithText("面馆").assertExists()
        val search = composeRule.onNodeWithTag("delivery_merchant_search")
        search.performTextInput("不存在")
        composeRule.onNodeWithText("没有匹配的商家").assertExists()
        search.performTextReplacement("米饭")
        composeRule.onNodeWithText("面馆").assertDoesNotExist()
        composeRule.onNodeWithText("已单独设置").assertExists()
        approaching.assertDoesNotExist()
        composeRule.onNodeWithText("米饭铺").performClick()
        approaching.performScrollTo().performClick().assertIsSelected()
        composeRule.onNodeWithText("恢复默认").performScrollTo().performClick()
        composeRule.runOnIdle {
            DeliveryReminderKind.entries.forEach { kind ->
                assertThat(overrides["rice" to kind]).isEqualTo(DeliveryReminderOverride.FOLLOW_DEFAULT)
            }
        }
        composeRule.onNodeWithText("恢复默认").assertDoesNotExist()
        composeRule.onNodeWithText("完成").performClick()
        search.assertDoesNotExist()
        entry.assertTextEquals("按商家设置配送提醒")
    }

    private fun renderDisabledSettings(
        onDelivery: (String) -> Unit = {},
        onOpen: (MerchantReminderScope, Set<String>) -> Unit = { _, _ -> },
        onCutoff: (MerchantReminderScope, Set<String>) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            ScheduleReminderSettingsScreen(
                merchants = listOf(
                    TestFixtures.merchantProfile("rice", "米饭铺"),
                    TestFixtures.merchantProfile("noodles", "面馆"),
                ),
                onDeliveryOverride = { id, kind, mode -> onDelivery("$id:$kind:$mode") },
                onOpenScope = onOpen,
                onCutoffScope = onCutoff,
                groupBuyRemindersMasterEnabled = false,
                onToggleGroupBuyReminders = {},
                needsReminderPermission = false,
                expirySummaryEnabled = false,
                expirySummaryHour = 10,
                expirySummaryMinute = 0,
                onToggleExpirySummary = {},
                onSetExpirySummaryTime = { _, _ -> },
                adviceAutoGenerateEnabled = false,
                adviceDailyHour = 20,
                adviceDailyMinute = 0,
                adviceNotifyEnabled = false,
                onToggleAdviceAutoGenerate = {},
                onSetAdviceTime = { _, _ -> },
                onToggleAdviceNotify = {},
                plans = emptyList(),
                onCreatePlan = {},
                onOpenPlan = {},
                onTogglePlan = { _, _ -> },
                onBack = {},
            )
        }
    }

    @Test
    fun disabledSectionsHideTimeRows() {
        renderDisabledSettings()
        composeRule.onNodeWithTag("expiry_summary_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("expiry_summary_time_button").assertDoesNotExist()
        composeRule.onNodeWithTag("advice_auto_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("advice_time_button").assertDoesNotExist()
        composeRule.onNodeWithTag("advice_notify_switch").assertDoesNotExist()
    }
}
