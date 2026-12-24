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
                    "works/feedback" -> put("feedback", JsonArray(emptyList()))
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
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo().performClick()
        compose.onNodeWithText("公开取餐点 北门").assertExists()
        compose.onNodeWithText("开团词 开饭").assertExists()
        // 已有联系方式默认勾选；本清单不携带该电话，逐项取消。
        compose.onNodeWithTag("pack_contact_0").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pack_contact_0").performScrollTo().performClick()
        compose.onNodeWithTag("school").performTextInput("学校甲")
        compose.onNodeWithTag("campus").performTextInput("校区乙")
        assertThat(request).isNull()
        compose.onNodeWithText("确认投稿").performClick()
        compose.waitForNode(hasText("待审核", substring = true))
        val sent = request.toString()
        listOf("内部群", "private-id", "秘密", "channels", "contacts", "13800000000").forEach { assertThat(sent).doesNotContain(it) }
        listOf("开饭", "学校甲", "北门", "senderAppVersion").forEach { assertThat(sent).contains(it) }
    }

    @Test
    fun restoredWorkHasReadableHistoryAndRequiresExplicitRevisionSubmission() {
        val shop = RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL",
            contacts = listOf(RulePackContact(wechatId = "tea_owner", joinInstructions = "报学校"),
                RulePackContact(phone = "13800000000")))
        val original = CampusListDraft("draft", "午餐", "作者", "简介", mapOf("entry" to shop), "学校", "校区")
        val live = AuthorWork("work", "published", "", 2, original.forReview("作者").copy(merchants = listOf(shop)), listOf("entry"))
        var sent: JsonObject? = null
        val account = AuthorAccount(CampusListService { path, body, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "1")
                    put("nickname", "作者")
                    put("token", "token")
                }
                "works/mine" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(live))) }
                "works/feedback" -> buildJsonObject { put("feedback", JsonArray(emptyList())) }
                "works/version" -> {
                    val number = body.getValue("version").jsonPrimitive.int
                    Json.encodeToJsonElement(live.copy(contentVersion = number,
                        content = live.content.copy(note = "旧版说明$number"))).jsonObject
                }
                "works/submit" -> {
                    sent = body
                    Json.encodeToJsonElement(live).jsonObject
                }
                else -> error(path)
            }
        }, FakeSecretStore())
        runBlocking { account.login("a@example.org", "123456") }
        val drafts = androidx.compose.runtime.mutableStateListOf<CampusListDraft>()
        compose.setScrollableThemedContent {
            PublicationSection(account, drafts, onEdit = {
                drafts.add(it.copy(merchants = it.merchants.mapValues { pair -> pair.value.copy(ruleNote = "下午") }))
            }, onLogin = {})
        }
        fun click(label: String) {
            compose.waitForNode(hasText(label))
            compose.onNodeWithText(label).performScrollTo().performClick()
        }
        click("午餐 · 已发布 · 第 2 版")
        click("历史版本")
        click("上一版")
        compose.waitForNode(hasText("旧版说明1"))
        click("修订清单")
        click("提交修订 · 午餐")
        fun owner() = compose.onNode(hasText("微信号 tea_owner") and isToggleable())
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo().performClick()
        owner().assertIsOn()
        compose.onNodeWithText("取消").performClick()
        click("提交修订 · 午餐")
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo().performClick()
        owner().assertIsOn()
        // 本清单不携带该电话，逐项取消。
        compose.onNodeWithTag("pack_contact_1").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pack_contact_1").performScrollTo().performClick()
        assertThat(sent).isNull()
        compose.onNodeWithText("确认提交修订").performClick()
        compose.waitForIdle()
        assertThat(sent!!.getValue("entryIds")).isEqualTo(JsonArray(listOf(JsonPrimitive("entry"))))
        assertThat(sent!!.getValue("baseVersion")).isEqualTo(JsonPrimitive(2))
        assertThat(sent.toString()).contains("下午")
        assertThat(sent.toString()).contains("tea_owner")
        assertThat(sent.toString()).contains("报学校")
        assertThat(sent.toString()).doesNotContain("13800000000")
    }

    @Test
    fun submissionCoversQrContactsNoContactMerchantReturnedReasonAndResetsSelectionOnReshare() {
        val qr = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val withContacts = RulePackMerchant(
            "早茶",
            "CAMPUS_GROUP_MEAL",
            contacts = listOf(
                RulePackContact(wechatId = "tea_wx", phone = "13900000000", qrBase64 = qr, joinInstructions = "备注校区"),
                RulePackContact(phone = "13700000000"),
            ),
        )
        val withoutContacts = RulePackMerchant("面馆", "CAMPUS_GROUP_MEAL")
        val draft = CampusListDraft(
            "draft-qr", "早餐", "作者", "简介",
            linkedMapOf("a" to withContacts, "b" to withoutContacts),
            "学校甲", "校区乙",
        )
        val submissions = mutableListOf<JsonObject>()
        val account = AuthorAccount(CampusListService { path, body, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "1")
                    put("nickname", "作者")
                    put("token", "token")
                }
                "works/mine" -> buildJsonObject {
                    val items = submissions.lastOrNull()?.let { last ->
                        listOf(buildJsonObject {
                            put("id", "work-qr")
                            put("status", "returned")
                            put("reason", "请核对二维码清晰度")
                            put("contentVersion", 0)
                            put("content", last.getValue("content"))
                            put("entryIds", JsonArray(listOf(JsonPrimitive("e1"), JsonPrimitive("e2"))))
                        })
                    }.orEmpty()
                    put("works", JsonArray(items))
                }
                "works/submit" -> {
                    submissions += body
                    buildJsonObject {
                        put("id", "work-qr")
                        put("status", "pending")
                        put("reason", "")
                        put("contentVersion", 0)
                        put("content", body.getValue("content"))
                        put("entryIds", JsonArray(listOf(JsonPrimitive("e1"), JsonPrimitive("e2"))))
                    }
                }
                else -> error(path)
            }
        }, FakeSecretStore())
        runBlocking { account.login("a@example.org", "123456") }
        compose.setScrollableThemedContent {
            PublicationSection(account, listOf(draft), onEdit = {}, onLogin = {})
        }
        compose.onNodeWithText("投稿 · 早餐").performScrollTo().performClick()
        compose.waitForNode(hasText("确认投稿"))
        val primaryContact = hasText("微信号 tea_wx") and isToggleable()
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo().performClick()
        compose.onNode(primaryContact).assertIsOn()
        // 逐项取消未采用的电话；保留主联系人。
        compose.onNodeWithTag("pack_contact_1").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pack_contact_1").performScrollTo().performClick()
        compose.onNodeWithText("确认投稿").performClick()
        compose.waitForNode(hasText("请核对二维码清晰度"))
        compose.onNodeWithText("早餐 · 已退回").assertExists()
        val firstPayload = submissions.single().toString()
        listOf("tea_wx", "13900000000", "备注校区", "面馆").forEach { assertThat(firstPayload).contains(it) }
        assertThat(firstPayload).doesNotContain(qr)
        assertThat(firstPayload).doesNotContain("qrBase64")
        assertThat(firstPayload).doesNotContain("13700000000")

        // 再次打开回到默认勾选状态，需逐项复核；本份不带任何联系方式。
        compose.onNodeWithText("投稿 · 早餐").performScrollTo().performClick()
        compose.waitForNode(hasText("确认投稿"))
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo().performClick()
        compose.onNode(primaryContact).performScrollTo().assertIsOn()
        compose.onNode(primaryContact).performScrollTo().performClick()
        compose.onNodeWithTag("pack_contact_1").performScrollTo().performClick()
        compose.onNodeWithText("确认投稿").performClick()
        compose.waitForIdle()
        val secondPayload = submissions.last().toString()
        listOf("tea_wx", "13900000000", "备注校区", "13700000000", "contacts").forEach {
            assertThat(secondPayload).doesNotContain(it)
        }
    }

    @Test
    fun submissionDialogCollapsesMerchantsDefaultsToAllContactsAndQuickAddedContactEntersPayload() {
        val merchant = RulePackMerchant("便当", "CAMPUS_GROUP_MEAL",
            contacts = listOf(RulePackContact(wechatId = "wx_existing"), RulePackContact(phone = "13800000000")),
            pickupPoints = listOf("北门"))
        val draft = CampusListDraft("draft", "午餐", "作者", "简介", mapOf("private-id" to merchant), "学校甲", "校区乙")
        val submissions = mutableListOf<JsonObject>()
        val account = AuthorAccount(CampusListService { path, body, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "1"); put("nickname", "甲"); put("token", "token")
                }
                "works/mine" -> buildJsonObject { put("works", JsonArray(listOfNotNull(submissions.lastOrNull()))) }
                "works/feedback" -> buildJsonObject { put("feedback", JsonArray(emptyList())) }
                "works/submit" -> {
                    val work = buildJsonObject {
                        put("id", "key"); put("status", "pending"); put("reason", ""); put("contentVersion", 0)
                        put("content", body.getValue("content"))
                        put("entryIds", JsonArray(listOf(JsonPrimitive("private-id"))))
                    }
                    submissions += work
                    work
                }
                else -> error(path)
            }
        }, FakeSecretStore())
        runBlocking { account.login("a@example.org", "123456") }
        compose.setScrollableThemedContent {
            PublicationSection(account, listOf(draft), onEdit = {}, onLogin = {})
        }
        compose.onNodeWithText("投稿 · 午餐").performScrollTo().performClick()
        compose.waitForNode(hasText("确认投稿"))
        // 文案：已默认勾选，可逐项取消。
        compose.onNodeWithText("已默认勾选，可逐项取消", substring = true).assertExists()
        // 默认折叠：摘要含已选联系方式/取餐点数；商家卡片与选择器不展开。
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("联系方式 2 · 取餐点 1").assertIsDisplayed()
        compose.onNodeWithText("微信号 wx_existing").assertDoesNotExist()
        compose.onNodeWithText("公开取餐点 北门").assertDoesNotExist()

        // 展开后已有联系方式默认勾选；逐项取消电话。
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo().performClick()
        compose.onNodeWithTag("pack_contact_0").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pack_contact_1").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pack_contact_1").performScrollTo().performClick()
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo()
        compose.onNodeWithText("联系方式 1 · 取餐点 1").assertIsDisplayed()

        // 直接补充联系方式，随本次投稿发出。
        compose.onNodeWithTag("quick_contact_phone").performScrollTo().performTextInput("13911112222")
        compose.onNodeWithTag("quick_contact_add_0").performScrollTo().performClick()
        compose.onNodeWithTag("pack_dialog_summary_0").performScrollTo()
        compose.onNodeWithText("联系方式 2 · 取餐点 1").assertIsDisplayed()

        compose.onNodeWithText("确认投稿").performClick()
        compose.waitForNode(hasText("待审核", substring = true))
        val sent = submissions.single().toString()
        assertThat(sent).contains("wx_existing")
        assertThat(sent).contains("13911112222")
        assertThat(sent).doesNotContain("13800000000")
    }
}
