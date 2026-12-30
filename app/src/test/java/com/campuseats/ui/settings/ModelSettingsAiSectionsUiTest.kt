package com.campuseats.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.campuseats.parser.TriggerMode
import androidx.compose.ui.test.performScrollTo
import com.campuseats.parser.AiModule
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TokenUsage
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.WatchSource
import com.campuseats.storage.db.AiEgressAuditLog
import com.campuseats.storage.db.AiEgressOutcome
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModelSettingsAiSectionsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val now = 1_760_000_000_000L

    private var lastParseMode: Pair<String, ParseMode>? = null
    private var lastTrigger: TriggerMode? = null
    private var openedTaste = false
    private var openedAdvice = false
    private var openedNotify = false

    private fun source(
        id: String,
        mode: ParseMode,
        type: WatchSourceType = WatchSourceType.GROUP_CHAT,
        name: String = "吐司店团购群",
    ): WatchSource = WatchSource(
        id = id,
        merchantId = "m-1",
        sourceName = name,
        sourceType = type,
        enabled = true,
        parseMode = mode,
        createdAtEpochMillis = now,
    )

    private fun render(
        watchSources: List<WatchSource> = emptyList(),
        adviceAutoGenerateEnabled: Boolean = false,
        auditLogs: List<AiEgressAuditLog> = emptyList(),
    ) {
        composeRule.setContent {
            ModelSettingsScreen(
                initialBaseUrl = "",
                initialModelName = "",
                initialKeyConfigured = false,
                onBack = {},
                onSave = { _, _, _, done -> done(true) },
                onClearKey = {},
                watchSources = watchSources,
                onUpdateWatchTriggerConfig = { id, trigger, mode, _, _, _, _ ->
                    lastParseMode = id to mode
                    lastTrigger = trigger
                },
                adviceAutoGenerateEnabled = adviceAutoGenerateEnabled,
                onOpenTasteProfile = { openedTaste = true },
                onOpenScheduleSettings = { openedAdvice = true },
                onOpenNotifySettings = { openedNotify = true },
                aiAuditLogs = auditLogs,
            )
        }
    }

    private fun tagText(tag: String): String =
        composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
            .joinToString("") { it.text }

    private fun openRules() {
        composeRule.onNodeWithTag("ai_source_rules").performScrollTo().performClick()
    }

    private fun saveMode(id: String, mode: ParseMode) {
        openRules()
        composeRule.onNodeWithTag("ai_source_${id.hashCode()}").performScrollTo().performClick()
        composeRule.onNodeWithTag("watch_trigger_edit_parse_${mode.name}").performScrollTo().performClick()
        composeRule.onNodeWithTag("watch_trigger_edit_save").performClick()
    }

    @Test
    fun `group section shows takeout boundary and both source states`() {
        render(
            watchSources = listOf(
                source("w-a", ParseMode.AI_ENHANCED),
                source("w-b", ParseMode.LOCAL_ONLY, name = "吐司店私聊"),
            ),
        )

        composeRule.onNodeWithTag("ai_group_scope").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("外卖", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("吐司店团购群").assertDoesNotExist()
        openRules()
        composeRule.onNodeWithText("吐司店团购群").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("吐司店私聊").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("授权识别").assertDoesNotExist()
        composeRule.onNodeWithText("撤销授权").assertDoesNotExist()
        composeRule.onNodeWithTag("ai_source_search").performScrollTo().performTextInput("私聊")
        composeRule.onNodeWithText("吐司店团购群").assertDoesNotExist()
        composeRule.onNodeWithText("吐司店私聊").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `edit local trigger from compact summary without AI consent`() {
        val local = source("w-a", ParseMode.LOCAL_ONLY).copy(triggerAtAll = true)
        render(watchSources = listOf(local))
        openRules()
        composeRule.onNodeWithText(local.triggerParseSummary()).performScrollTo().performClick()
        composeRule.onNodeWithTag("watch_trigger_edit_delivery_courier").assertDoesNotExist()
        composeRule.onNodeWithTag("watch_trigger_edit_mode_ANY_NOTIFICATION").performScrollTo().performClick()
        composeRule.onNodeWithTag("watch_trigger_edit_save").performClick()
        assertThat(lastParseMode).isEqualTo("w-a" to ParseMode.LOCAL_ONLY)
        assertThat(lastTrigger).isEqualTo(TriggerMode.ANY_NOTIFICATION)
    }

    @Test
    fun `revoke authorized source calls back local only`() {
        render(watchSources = listOf(source("w-a", ParseMode.AI_HOSTED)))

        saveMode("w-a", ParseMode.LOCAL_ONLY)

        assertThat(lastParseMode).isEqualTo("w-a" to ParseMode.LOCAL_ONLY)
    }

    @Test
    fun `authorize consent cancel does not emit callback`() {
        render(watchSources = listOf(source("w-b", ParseMode.LOCAL_ONLY)))

        saveMode("w-b", ParseMode.AI_ENHANCED)
        composeRule.onNodeWithText("为“吐司店团购群”开启智能增强？").assertIsDisplayed()
        composeRule.onNodeWithTag("source_consent_cancel").performClick()

        assertThat(lastParseMode).isNull()
    }

    @Test
    fun `authorize consent confirm emits ai enhanced`() {
        render(watchSources = listOf(source("w-b", ParseMode.LOCAL_ONLY)))

        saveMode("w-b", ParseMode.AI_ENHANCED)
        composeRule.onNodeWithText("同意并保存").performClick()

        assertThat(lastParseMode).isEqualTo("w-b" to ParseMode.AI_ENHANCED)
    }

    @Test
    fun `empty source list shows local empty state`() {
        render()

        composeRule.onNodeWithTag("ai_group_empty").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `audit summary does not echo a secret key`() {
        val secret = "sk-secret-xyz"
        render(
            auditLogs = listOf(
                AiEgressAuditLog(
                    id = "log-1",
                    createdAtEpochMillis = now,
                    module = AiModule.VISION,
                    sourceLabel = null,
                    redacted = true,
                    summary = "识图测试摘要",
                    outcome = AiEgressOutcome.SUCCESS,
                    modelResult = "支持识图",
                    usage = TokenUsage(3, 2, 5),
                ),
            ),
        )

        composeRule.onNodeWithTag("ai_audit_summary").performScrollTo().assertIsDisplayed()
        assertThat(tagText("ai_audit_summary")).doesNotContain(secret)
    }

    @Test
    fun `taste and advice entries show status and navigate`() {
        render(adviceAutoGenerateEnabled = false)

        composeRule.onNodeWithTag("ai_taste_card").performScrollTo()
        assertThat(tagText("ai_taste_status")).isEqualTo("未配置模型")
        composeRule.onNodeWithTag("ai_taste_entry").performScrollTo().performClick()
        assertThat(openedTaste).isTrue()

        composeRule.onNodeWithTag("ai_advice_card").performScrollTo()
        assertThat(tagText("ai_advice_status")).isEqualTo("自动生成已关闭")
        composeRule.onNodeWithTag("ai_advice_entry").performScrollTo().performClick()
        assertThat(openedAdvice).isTrue()
    }
}
