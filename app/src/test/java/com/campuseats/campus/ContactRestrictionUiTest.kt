package com.campuseats.campus

import androidx.compose.runtime.mutableStateListOf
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
class ContactRestrictionUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun authorSeesMaskedDisabledFieldCanToggleMailAppealAndGoRevise() {
        val shop = RulePackMerchant(
            "饭团", "CAMPUS_GROUP_MEAL",
            contacts = listOf(com.campuseats.storage.backup.RulePackContact(wechatId = "raw_secret_wx")),
        )
        val draft = CampusListDraft("draft", "午餐", "作者", "简介", mapOf("entry" to shop), "学校", "校区")
        val work = AuthorWork(
            "work-1", "published", "", 2,
            draft.forReview("作者").copy(merchants = listOf(shop)), listOf("entry"),
        )
        var notificationsEnabled = true
        var appealSubmitted: JsonObject? = null
        var notificationPayload: JsonObject? = null
        val account = AuthorAccount(CampusListService { path, body, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "1")
                    put("nickname", "作者")
                    put("token", "token")
                }
                "works/mine" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
                "works/feedback" -> buildJsonObject { put("feedback", JsonArray(emptyList())) }
                "works/contact-restrictions" -> buildJsonObject {
                    put("emailNotifications", notificationsEnabled)
                    put("restrictions", buildJsonArray {
                        add(buildJsonObject {
                            put("workId", "work-1")
                            put("workName", "午餐合集")
                            put("merchantName", "饭团")
                            put("entryId", "entry")
                            put("field", "wechatId")
                            put("ref", "hashed-ref")
                            put("maskedValue", "ra***wx")
                            put("reason", "商家要求停止分享个人微信号")
                            put("nextStep", "请更换为商家号或申请复核")
                            put("versions", JsonArray(listOf(JsonPrimitive(1))))
                            put("updated", 100)
                            if (appealSubmitted != null) {
                                put("appeal", buildJsonObject {
                                    put("id", "appeal-1")
                                    put("status", "pending")
                                    put("message", "商家已授权使用此号")
                                    put("resolution", "")
                                    put("created", 101)
                                    put("updated", 101)
                                })
                            }
                        })
                    })
                }
                "works/notifications" -> {
                    notificationPayload = body
                    notificationsEnabled = body.getValue("enabled").jsonPrimitive.boolean
                    buildJsonObject { put("enabled", notificationsEnabled) }
                }
                "works/contact-appeals" -> {
                    appealSubmitted = body
                    buildJsonObject {
                        put("id", "appeal-1")
                        put("status", "pending")
                        put("message", body.getValue("message"))
                        put("resolution", "")
                        put("created", 101)
                        put("updated", 101)
                    }
                }
                else -> error("unexpected route: $path")
            }
        }, FakeSecretStore())
        runBlocking { account.login("a@example.org", "123456") }
        val edited = mutableStateListOf<CampusListDraft>()
        compose.setScrollableThemedContent {
            PublicationSection(account, emptyList(), onEdit = { edited.add(it) }, onLogin = {})
        }

        compose.waitForNode(hasText("微信号 ra***wx", substring = true))
        compose.onNodeWithText("停用理由：商家要求停止分享个人微信号", substring = true).assertExists()
        compose.onNodeWithText("后续建议：请更换为商家号或申请复核", substring = true).assertExists()
        compose.onNodeWithText("影响版本：第 1 版", substring = true).assertExists()
        compose.onNodeWithText("raw_secret_wx", substring = true).assertDoesNotExist()
        compose.onNodeWithText("已停用的联系方式与复核", substring = true).assertExists()

        // Preference toggle sends explicit enabled state and reports result.
        compose.onNodeWithTag("author_email_notifications").performScrollTo().performClick()
        compose.waitForNode(hasText("已关闭邮件通知", substring = true))
        assertThat(notificationPayload!!.getValue("enabled").jsonPrimitive.boolean).isFalse()
        assertThat(notificationsEnabled).isFalse()

        // Revision entry creates a correction draft based on the published version.
        compose.onNodeWithText("修订清单联系方式").performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(edited).hasSize(1)
        assertThat(edited.single().workId).isEqualTo("work-1")
        assertThat(edited.single().baseVersion).isEqualTo(2)

        // Appeal dialog requires a note, sends only field identifiers + note, and hides button while pending.
        compose.onNodeWithText("申请复核").performScrollTo().performClick()
        compose.waitForNode(hasText("申请复核联系方式"))
        compose.onNodeWithText("提交复核申请").assertIsNotEnabled()
        compose.onNodeWithTag("appeal_message").performTextInput("商家已授权使用此号")
        compose.onNodeWithText("提交复核申请").performClick()
        compose.waitForNode(hasText("已提交复核申请", substring = true))
        val sent = appealSubmitted!!
        assertThat(sent.getValue("workId").jsonPrimitive.content).isEqualTo("work-1")
        assertThat(sent.getValue("entryId").jsonPrimitive.content).isEqualTo("entry")
        assertThat(sent.getValue("field").jsonPrimitive.content).isEqualTo("wechatId")
        assertThat(sent.getValue("ref").jsonPrimitive.content).isEqualTo("hashed-ref")
        assertThat(sent.getValue("message").jsonPrimitive.content).isEqualTo("商家已授权使用此号")
        compose.waitForNode(hasText("最近复核：待管理员处理", substring = true))
        compose.onNodeWithText("申请复核").assertDoesNotExist()
    }
}