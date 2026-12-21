package com.campuseats.campus

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.backup.*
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
class PublicationUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun guestCanContinueAfterLoginAndOnlyConfirmedFieldsLeaveDevice() {
        var request: JsonObject? = null
        val account = AuthorAccount(CampusListService { path, body, token ->
            buildJsonObject {
                when (path) {
                    "auth/login" -> {
                        put("id", "1")
                        put("nickname", "甲")
                        put("token", "token")
                    }
                    "works/mine" -> put("works", JsonArray(listOfNotNull(request)))
                    "works/submit" -> {
                        check(token == "token")
                        request = buildJsonObject {
                            put("content", body.getValue("content"))
                            put("id", "key")
                            put("entryIds", JsonArray(listOf(JsonPrimitive("entry"))))
                            put("status", "pending")
                            put("reason", "")
                            put("contentVersion", 0)
                        }
                        request!!.forEach { (key, value) -> put(key, value) }
                    }
                    else -> error(path)
                }
            }
        }, FakeSecretStore())
        val merchant = RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL",
            contacts = listOf(RulePackContact(phone = "13800000000")),
            channels = listOf(RulePackChannel(ChannelPlatform.WECHAT_GROUP, "私密", "秘密")),
            groupTemplates = listOf(GroupRuleTemplate("内部群", open = listOf("开饭"))),
            pickupPoints = listOf("北门"))
        val draft = CampusListDraft("draft", "午餐", "作者", "简介", mapOf("private-id" to merchant))
        compose.setScrollableThemedContent {
            PublicationSection(account, listOf(draft), onEdit = {}, onLogin = {
                runBlocking { account.login("a@example.org", "123456") }
            })
        }
        compose.onNodeWithText("投稿 · 午餐").performScrollTo().performClick()
        compose.waitForNode(hasText("确认投稿"))
        compose.onNodeWithText("公开取餐点 北门").assertExists()
        compose.onNodeWithText("开团词 开饭").assertExists()
        compose.onNodeWithTag("school").performTextInput("学校甲")
        compose.onNodeWithTag("campus").performTextInput("校区乙")
        assertThat(request).isNull()
        compose.onNodeWithText("确认投稿").performClick()
        compose.waitForNode(hasText("待审核", substring = true))
        val sent = request.toString()
        listOf("内部群", "private-id", "秘密", "channels", "contacts", "13800000000").forEach { assertThat(sent).doesNotContain(it) }
        listOf("开饭", "学校甲", "北门", "senderAppVersion").forEach { assertThat(sent).contains(it) }
    }
}
