package com.campuseats.ui.merchant

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSource
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.scrollAndClickTag
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WatchSourceEditDialog236UiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val profile = TestFixtures.merchantProfile(id = "m-1", name = "栗子面包团")
    private val globalLexicon = StoredKeywordList(
        open = listOf("开团", "接龙", "下单"),
        stop = listOf("截单"),
        block = listOf("广告"),
    )

    @Test
    fun groupMuteSwitchPersistsByIdAcrossDialogReopen() {
        val scope = CoroutineScope(Dispatchers.IO)
        try {
            val store = TestFixtures.newTestDataStore(tempFolder.newFolder(), scope)
            val repository = UserPreferencesRepository(store)
            val preferences = repository.observePreferences()
            val source = WatchSource(
                id = "ws-1", merchantId = "m-1", sourceName = "栗子接龙群",
                sourceType = WatchSourceType.GROUP_CHAT, enabled = true,
                keywordList = globalLexicon, createdAtEpochMillis = 1L,
            )
            composeRule.setThemedContent {
                MerchantDetailScreen(
                    profile = profile, onBack = {}, onEdit = {}, onUpdateStance = {},
                    onToggleArchive = {}, onSoftDelete = {}, onLaunchChannel = {}, onLaunchNoteUrl = {},
                    watchSources = listOf(source),
                    sourcePreferences = preferences.collectAsState(UserPreferences()).value,
                    onGroupMuteChange = { id, mode -> scope.launch { repository.setGroupMuteOverride(id, mode) } },
                )
            }
            composeRule.scrollAndClickTag("merchant_detail_tab_notes")
            composeRule.scrollAndClickTag("detail_source_card_0")
            val toggle = composeRule.onNodeWithTag("detail_source_group_mute")
            toggle.performScrollTo().assertIsOff().performClick()
            composeRule.waitUntil(5_000) {
                runBlocking { preferences.first().groupMuteOverrideFor(source.id) } == GroupNotificationMuteOverride.MUTE
            }
            composeRule.onNodeWithTag("detail_source_edit_cancel").performClick()
            composeRule.scrollAndClickTag("detail_source_card_0")
            composeRule.onNodeWithText("屏蔽微信群通知").assertExists()
            toggle.performScrollTo().assertIsOn().performClick()
            composeRule.waitUntil(5_000) {
                runBlocking { preferences.first().groupMuteOverrideFor(source.id) } == GroupNotificationMuteOverride.KEEP
            }
            toggle.assertIsOff()
            runBlocking { repository.setGlobalGroupNotificationMuteDefault(true) }
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("恢复跟随默认").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("恢复跟随默认").performScrollTo().performClick()
            composeRule.waitUntil(5_000) {
                runBlocking { preferences.first().groupMuteOverrideFor(source.id) } == GroupNotificationMuteOverride.FOLLOW_DEFAULT
            }
            toggle.performScrollTo().assertIsOn()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun watchSourceCard_hidesStandaloneSignalSwitch_andDialogShowsTwoStepLayoutWithFixedFooter() {
        val src = WatchSource(
            id = "ws-1",
            merchantId = "m-1",
            sourceName = "栗子接龙群",
            sourceType = WatchSourceType.GROUP_CHAT,
            enabled = true,
            keywordList = globalLexicon,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerKeywords = globalLexicon.open,
            parseMode = ParseMode.LOCAL_ONLY,
            createdAtEpochMillis = 1L,
        )
        var restoredKeywords: StoredKeywordList? = null
        var restoredTriggerKeywords: List<String>? = null

        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                watchSources = listOf(src),
                globalKeywords = globalLexicon,
                onUpdateWatchSource = { _, _, kw, _ -> restoredKeywords = kw },
                onUpdateWatchTriggerConfig = { _, _, _, _, _, _, kw -> restoredTriggerKeywords = kw },
            )
        }

        composeRule.scrollAndClickTag("merchant_detail_tab_notes")

        // AC1: Standalone 「信号即开团」 switch is removed.
        composeRule.onNodeWithTag("detail_source_signal_0").assertDoesNotExist()
        composeRule.onNodeWithText("信号即开团").assertDoesNotExist()
        // AC3: Outer card summary matches following global open keywords.
        composeRule.onNodeWithText("词表：跟随全局开团词（3 词）").assertExists()

        // Open edit dialog
        composeRule.scrollAndClickTag("detail_source_card_0")

        // AC1: Two-step plain-language headings exist.
        composeRule.onNodeWithText("第一步：选择识别模式").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_source_edit_keywords")
            .performScrollTo()
            .assertTextContains("开团，接龙，下单")
        composeRule.onNodeWithText("第二步：设置触发条件").performScrollTo().assertIsDisplayed()

        // AC4: Fixed footer actions stay outside scroll body and displayed.
        composeRule.onNodeWithTag("detail_source_edit_footer").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_source_edit_delete").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_source_edit_restore_global").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_source_edit_cancel").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_source_edit_save").assertIsDisplayed()

        // AC3: Restore global keywords syncs both keywordList and triggerKeywords.
        composeRule.onNodeWithTag("detail_source_edit_restore_global").performClick()
        assertThat(restoredKeywords).isEqualTo(globalLexicon.copy(
            followsGlobal = com.campuseats.parser.LocalKeywordCategory.entries.toSet(),
        ))
        assertThat(restoredTriggerKeywords).containsExactly("开团", "接龙", "下单")
    }
}
