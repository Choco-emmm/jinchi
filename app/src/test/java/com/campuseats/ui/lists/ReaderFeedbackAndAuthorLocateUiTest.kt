package com.campuseats.ui.lists

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.campuseats.campus.*
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForNode
import com.campuseats.ui.settings.WorkFeedback
import com.campuseats.ui.settings.feedbackEntryKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReaderFeedbackAndAuthorLocateUiTest {
    @get:Rule val compose = createComposeRule()

    private val shop = RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL", ruleNote = "原规则")
    private val draft = CampusListDraft(
        "draft", "午餐", "作者", "简介", mapOf("local" to shop), "学校", "校区",
        workId = "work", owner = "1", baseVersion = 2, entryIds = mapOf("local" to "entry"),
    )
    private val work = AuthorWork("work", "published", "", 2, draft.forReview("作者"), listOf("entry"))
    private val item = FeedbackItem(
        "f", "work", "entry", message = "周三不开团", merchantName = "饭团",
        workName = "午餐", created = 1700000000,
    )
    private val actions = mutableListOf<JsonObject>()
    private val saves = mutableListOf<CampusListDraft>()

    @Test
    fun unimportedReaderRetriesSamePrivateMessage() {
        val attempts = mutableListOf<JsonObject>()
        val service = CampusListService { path, body, token ->
            check(path == "feedback/submit" && token == null)
            attempts.add(body)
            if (attempts.size == 1) error("offline")
            Json.encodeToJsonElement(item).jsonObject
        }
        var result = ""
        compose.setThemedContent {
            FoodListReaderPreviewScreen(
                draft, onExit = {}, feedbackService = service, onFeedbackMessage = { result = it },
            )
        }
        compose.onNodeWithTag("food_list_reader_preview_list").performScrollToNode(hasTestTag("reader_more_entry"))
        compose.onNodeWithTag("reader_more_entry").performClick()
        compose.onNodeWithText("反馈给作者").performClick()
        compose.onNodeWithText("《午餐》 · 饭团").assertExists()
        compose.onNodeWithTag("reader_feedback_message").performTextInput(item.message)
        compose.onNodeWithText("发送").performClick()
        compose.waitForNode(hasText("重试"))
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle {
            assertThat(result).contains("已私下发送")
            assertThat(attempts).hasSize(2)
            assertThat(attempts.first()).isEqualTo(attempts.last())
            assertThat(attempts.last()).isEqualTo(buildJsonObject {
                put("workId", "work")
                put("entryId", "entry")
                put("kind", "correction")
                put("message", item.message)
            })
        }
    }

    private fun openFeedback(current: AuthorWork = work) {
        val account = AuthorAccount(CampusListService { path, body, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "1")
                    put("nickname", "作者")
                    put("token", "test")
                }
                "works/feedback" -> buildJsonObject {
                    put("feedback", Json.encodeToJsonElement(listOf(
                        item, item.copy(id = "other", workId = "other", message = "其他作品"),
                        item.copy(id = "second", message = "周三开团"),
                    )))
                }
                "works/feedback/handle" -> {
                    actions.add(body)
                    Json.encodeToJsonElement(item.copy(status = "ignored")).jsonObject
                }
                else -> error(path)
            }
        }, FakeSecretStore())
        runBlocking { account.login("a@example.org", "123456") }
        compose.setThemedContent {
            var focus by remember { mutableStateOf<String?>(null) }
            val scope = rememberCoroutineScope()
            if (focus == null) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    WorkFeedback(account, "1", "work") { feedback ->
                        focus = feedbackEntryKey("1", current, draft, feedback)
                        focus != null
                    }
                }
            } else {
                val controller = remember { FoodListAutosaveController(draft, scope, { saves.add(it) }) }
                FoodListEditorScreen(
                    controller, onBack = { focus = null }, onShareAndPublish = {},
                    initialFocusEntryKey = focus,
                )
            }
        }
        expandFeedback()
    }

    private fun expandFeedback() {
        compose.waitForNode(hasText("管理反馈（2 条待处理）"))
        compose.onNodeWithText("管理反馈（2 条待处理）").performClick()
        compose.onNodeWithText(item.message).assertExists()
        compose.onNodeWithText("其他作品").assertDoesNotExist()
    }

    @Test
    fun ignoreOnlyHandlesChosenFeedback() {
        openFeedback()
        compose.onNodeWithTag("feedback_ignore_f").performScrollTo().performClick()
        compose.waitForNode(hasText("已忽略"))
        compose.onNodeWithText("管理反馈（1 条待处理）").assertExists()
        assertThat(actions.single()["action"]?.jsonPrimitive?.content).isEqualTo("ignore")
        assertThat(actions.single()["id"]?.jsonPrimitive?.content).isEqualTo("f")
        assertThat(saves).isEmpty()
    }

    @Test
    fun locateCancelAndReopenLeaveConflictingFeedbackAndDraftUntouched() {
        openFeedback()
        for (id in listOf("f", "second")) {
            compose.onNodeWithTag("feedback_locate_$id").performScrollTo().performClick()
            compose.waitForNode(hasTestTag("food_list_editor_merchant_local"))
            compose.onNodeWithTag("food_list_editor_merchant_local").assertIsDisplayed().performClick()
            compose.onNodeWithTag("food_list_editor_item_name").performTextReplacement("临时改名")
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithTag("food_list_editor_back").performClick()
            expandFeedback()
        }
        assertThat(saves).isEmpty()
        assertThat(actions).isEmpty()
    }

    @Test
    fun removedEntryNeverTargetsSameNameReplacementEvenWithStaleDraft() {
        openFeedback(work.copy(entryIds = listOf("replacement")))
        compose.onNodeWithTag("feedback_locate_f").performScrollTo().performClick()
        compose.waitForNode(hasText("原条目已移除，无法定位"))
        compose.onNodeWithTag("food_list_editor_list").assertDoesNotExist()
        val replaced = draft.copy(entryIds = mapOf("local" to "replacement"))
        assertThat(feedbackEntryKey("1", work, replaced, item)).isNull()
        assertThat(actions).isEmpty()
        assertThat(saves).isEmpty()
    }
}
