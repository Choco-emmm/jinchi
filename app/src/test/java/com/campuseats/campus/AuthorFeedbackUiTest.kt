package com.campuseats.campus

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.waitForNode
import com.campuseats.ui.settings.PublicationSection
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
class AuthorFeedbackUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun authorSeesScopedFeedbackAdoptsToDraftAndIgnoresOthers() {
        val shop = RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL")
        val draft = CampusListDraft("draft", "午餐", "作者", "简介", mapOf("entry" to shop), "学校", "校区")
        val work = AuthorWork(
            "work-1", "published", "", 2,
            draft.forReview("作者").copy(merchants = listOf(shop)), listOf("entry"),
        )
        val items = mutableListOf(
            FeedbackItem(
                id = "f1", workId = "work-1", entryId = "entry", kind = "correction",
                message = "截单时间应为 20:30", status = "open", workName = "午餐",
                merchantName = "饭团", workVersion = 2, created = 100,
            ),
            FeedbackItem(
                id = "f2", workId = "work-1", entryId = "entry", kind = "supplement",
                message = "周三不开团", status = "open", workName = "午餐",
                merchantName = "饭团", workVersion = 2, created = 101,
            ),
        )
        val handles = mutableListOf<JsonObject>()
        var adopted: Triple<String, String, FeedbackItem>? = null
        val account = AuthorAccount(CampusListService { path, body, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "1")
                    put("nickname", "作者")
                    put("token", "token")
                }
                "works/mine" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "works/contact-restrictions" -> buildJsonObject {
                    put("emailNotifications", true)
                    put("restrictions", JsonArray(emptyList()))
                }
                "works/feedback" -> buildJsonObject {
                    put("feedback", Json.encodeToJsonElement(items))
                }
                "works/feedback/handle" -> {
                    handles.add(body)
                    val id = body.getValue("id").jsonPrimitive.content
                    val action = body.getValue("action").jsonPrimitive.content
                    val index = items.indexOfFirst { it.id == id }
                    items[index] = items[index].copy(status = if (action == "adopt") "adopted" else "ignored")
                    Json.encodeToJsonElement(items[index]).jsonObject
                }
                else -> error("unexpected route: $path")
            }
        }, FakeSecretStore())
        runBlocking { account.login("a@example.org", "123456") }
        compose.setScrollableThemedContent {
            PublicationSection(
                account, emptyList(), onEdit = {}, onLogin = {},
                onAdoptFeedback = { owner, targetWork, item ->
                    adopted = Triple(owner, targetWork.id, item)
                },
            )
        }

        compose.waitForNode(hasText("清单反馈"))
        compose.waitForNode(hasText("截单时间应为 20:30"))
        compose.onNodeWithText("周三不开团").assertExists()
        compose.onNodeWithText("资料有误").assertExists()
        compose.onNodeWithText("补充资料").assertExists()
        compose.onAllNodesWithText("待处理").assertCountEquals(2)

        compose.onNodeWithTag("feedback_adopt_f1").performScrollTo().performClick()
        compose.waitForNode(hasText("已采纳到草稿"))
        assertThat(adopted!!.first).isEqualTo("1")
        assertThat(adopted!!.second).isEqualTo("work-1")
        assertThat(adopted!!.third.id).isEqualTo("f1")
        assertThat(handles.last().getValue("id").jsonPrimitive.content).isEqualTo("f1")
        assertThat(handles.last().getValue("action").jsonPrimitive.content).isEqualTo("adopt")
        compose.onNodeWithText("已采纳到草稿；请在草稿中核对后按审核规则提交。").assertExists()

        compose.onNodeWithTag("feedback_ignore_f2").performScrollTo().performClick()
        compose.waitForNode(hasText("已忽略"))
        assertThat(handles.last().getValue("id").jsonPrimitive.content).isEqualTo("f2")
        assertThat(handles.last().getValue("action").jsonPrimitive.content).isEqualTo("ignore")
        compose.onNodeWithText("已忽略这条反馈。").assertExists()
        compose.onNodeWithText("采纳到草稿").assertDoesNotExist()
    }

    @Test
    fun adoptFeedbackAppendsOnceAndKeepsDraftLink() {
        val shop = RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL", ruleNote = "原有规则")
        val other = RulePackMerchant("隔壁店", "CAMPUS_GROUP_MEAL")
        val draft = CampusListDraft(
            "draft-1", "午餐", "作者", "简介",
            mapOf("local-a" to shop, "local-b" to other), "学校", "校区",
            workId = "work-1", owner = "author-1", baseVersion = 2,
            entryIds = mapOf("local-a" to "entry-a", "local-b" to "entry-b"),
        )
        val item = FeedbackItem(
            id = "f1", workId = "work-1", entryId = "entry-a",
            message = "截单时间应为 20:30", merchantName = "饭团",
        )
        val adopted = draft.adoptFeedback(item)
        assertThat(adopted.workId).isEqualTo("work-1")
        assertThat(adopted.entryIds).isEqualTo(draft.entryIds)
        assertThat(adopted.merchants.getValue("local-b")).isEqualTo(other)
        assertThat(adopted.merchants.getValue("local-a").ruleNote)
            .isEqualTo("原有规则\n【清单反馈】截单时间应为 20:30")
        assertThat(adopted.adoptFeedback(item)).isSameInstanceAs(adopted)
        val byName = draft.copy(entryIds = emptyMap()).adoptFeedback(item)
        assertThat(byName.merchants.getValue("local-a").ruleNote).contains("截单时间应为 20:30")
    }
}