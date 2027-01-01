package com.campuseats.ui.lists

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.AuthorAccount
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CampusListService
import com.campuseats.campus.CampusServiceError
import com.campuseats.campus.CampusScopeTarget
import com.campuseats.campus.ContactRestriction
import com.campuseats.campus.FeedbackItem
import com.campuseats.campus.HttpCampusListService
import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.campus.SCOPE_ANYWHERE
import com.campuseats.campus.SCOPE_MULTI_CAMPUS
import com.campuseats.campus.SCOPE_REGION
import com.campuseats.campus.SCOPE_SINGLE_CAMPUS
import com.campuseats.campus.SCOPE_VERSION
import com.campuseats.campus.Submission
import com.campuseats.campus.forReview
import com.campuseats.core.AppContainer
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackChannel
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class PublishFoodListUiTest {

    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()

    @get:Rule
    val rules = uiTestRuleChain(resources, compose, temp)

    private val servers = mutableListOf<ServerSocket>()
    private val serverScopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        serverScopes.forEach { it.cancel() }
        serverScopes.clear()
        servers.forEach { it.close() }
        servers.clear()
    }

    private fun scrollToTag(tag: String) {
        compose.onNodeWithTag("publish_food_list_scroll")
            .performScrollToNode(hasTestTag(tag))
    }

    private fun sampleDraft(
        id: String = UUID.randomUUID().toString(),
        scopeKind: String = SCOPE_SINGLE_CAMPUS,
        school: String = "广东工业大学",
        campus: String = "大学城校区",
        scopeTargets: List<CampusScopeTarget> = emptyList(),
        region: String = "",
        qrBase64: String = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        wechatId: String = "bakery_wx",
    ): CampusListDraft {
        val merchant = RulePackMerchant(
            name = "麦香面包",
            supplyMode = "CAMPUS_GROUP_MEAL",
            channels = listOf(
                RulePackChannel(ChannelPlatform.WECHAT_GROUP, "内部私密群", "secret-group-id"),
            ),
            groupTemplates = listOf(GroupRuleTemplate("私密群名", open = listOf("开团"))),
            pickupPoints = listOf("东区门口"),
            contacts = listOf(
                RulePackContact(
                    wechatId = wechatId,
                    phone = "13800001111",
                    qrBase64 = qrBase64,
                    joinInstructions = "备注大学城",
                ),
            ),
        )
        return CampusListDraft(
            id = id,
            name = "大学城面包食单",
            author = "面包爱好者",
            note = "精选常吃面包房",
            merchants = linkedMapOf("local-m1" to merchant),
            school = school,
            campus = campus,
            sourceWorkId = "origin-work-1",
            sourceAuthor = "原作者甲",
            sourceName = "城南早餐原单",
            sourceVersion = 3,
            recommendations = listOf(
                ListRecommendation(
                    id = "rec-1",
                    kind = ListRecommendation.KIND_ITEM,
                    name = "海盐卷",
                    merchantName = "麦香面包",
                    priceText = "8元",
                    sourceMenuItemId = "private-menu-99",
                    sourcePlaceId = "private-place-77",
                ),
            ),
            scopeKind = scopeKind,
            scopeTargets = scopeTargets,
            region = region,
            sections = listOf("私人分区草稿"),
        )
    }

    @Test
    fun publicPreviewStripsPrivateMembershipsQrAndUnauthorizedFieldsAcrossAllFourScopes() {
        val singleDraft = sampleDraft(scopeKind = SCOPE_SINGLE_CAMPUS)
        val singlePreview = buildPublicSubmissionPreview(singleDraft, authorNickname = "兜底昵称",
            selectedContactsByMerchantKey = singleDraft.merchants.mapValues { it.value.contacts.toSet() })
        assertThat(buildPublicSubmissionPreview(singleDraft).submission.merchants.single().contacts).isEmpty()
        val switched = buildPublicSubmissionPreview(singleDraft.copy(scopeKind = SCOPE_ANYWHERE)).submission
        assertThat(switched.school).isEmpty()
        assertThat(switched.campus).isEmpty()
        val singleJson = Json.encodeToJsonElement(singlePreview.submission).toString()

        assertThat(singlePreview.strippedChannelCount).isEqualTo(1)
        assertThat(singlePreview.strippedQrCount).isEqualTo(1)
        assertThat(singlePreview.strippedPrivateLinkCount).isEqualTo(1)
        assertThat(singlePreview.sourceOriginText).contains("城南早餐原单")
        assertThat(singlePreview.sourceOriginText).contains("原作者甲")
        assertThat(singlePreview.submission.minScopeVersion).isNull()

        // 严格剥离私人群聊、二维码、私有回链 ID 与私人分区
        listOf(
            "内部私密群",
            "secret-group-id",
            "私密群名",
            "iVBORw0KGgo",
            "private-menu-99",
            "private-place-77",
            "私人分区草稿",
        ).forEach { forbidden ->
            assertThat(singleJson).doesNotContain(forbidden)
        }
        assertThat(singleJson).contains("bakery_wx")
        assertThat(singleJson).contains("东区门口")

        // 多校区
        val multiDraft = sampleDraft(
            scopeKind = SCOPE_MULTI_CAMPUS,
            school = "",
            campus = "",
            scopeTargets = listOf(
                CampusScopeTarget("中山大学", "大学城校区"),
                CampusScopeTarget("华南理工大学", "大学城校区"),
            ),
        )
        val multiPreview = buildPublicSubmissionPreview(multiDraft)
        assertThat(multiPreview.submission.scopeKind).isEqualTo(SCOPE_MULTI_CAMPUS)
        assertThat(multiPreview.submission.scopeTargets).hasSize(2)
        assertThat(multiPreview.submission.minScopeVersion).isEqualTo(SCOPE_VERSION)

        // 地域
        val regionDraft = sampleDraft(
            scopeKind = SCOPE_REGION,
            school = "",
            campus = "",
            region = REGION_GZ_UNIVERSITY_TOWN,
        )
        val regionPreview = buildPublicSubmissionPreview(regionDraft)
        assertThat(regionPreview.submission.scopeKind).isEqualTo(SCOPE_REGION)
        assertThat(regionPreview.submission.region).isEqualTo(REGION_GZ_UNIVERSITY_TOWN)
        assertThat(regionPreview.submission.minScopeVersion).isEqualTo(SCOPE_VERSION)

        // 不限地点
        val anywhereDraft = sampleDraft(
            scopeKind = SCOPE_ANYWHERE,
            school = "",
            campus = "",
        )
        val anywherePreview = buildPublicSubmissionPreview(anywhereDraft)
        assertThat(anywherePreview.submission.scopeKind).isEqualTo(SCOPE_ANYWHERE)
        assertThat(anywherePreview.submission.minScopeVersion).isEqualTo(SCOPE_VERSION)
    }

    @Test
    fun checklistFlagsOrdinaryMissingItemsWithoutBlockingAndNeverBypassesDisabledContact() {
        val m1 = RulePackMerchant(
            name = "早茶铺",
            supplyMode = "CAMPUS_GROUP_MEAL",
            pickupPoints = emptyList(),
            contacts = listOf(RulePackContact(wechatId = "secret_disabled_wx")),
        )
        val m2 = RulePackMerchant(
            name = "早茶铺", // 重复商家
            supplyMode = "CAMPUS_GROUP_MEAL",
            pickupPoints = emptyList(),
            contacts = emptyList(),
        )
        val draft = CampusListDraft(
            id = "d-check",
            name = "早餐单",
            author = "作者",
            note = "说明",
            merchants = linkedMapOf("k1" to m1, "k2" to m2),
            school = "中山大学",
            campus = "大学城校区",
            workId = "work-9",
            baseVersion = 1,
            entryIds = mapOf("k1" to "e1", "k2" to "e2"),
            recommendations = listOf(
                ListRecommendation(id = "r1", name = "肠粉", merchantName = "早茶铺"),
                ListRecommendation(id = "r2", name = "肠粉", merchantName = "早茶铺"),
            ),
        )
        val baseWork = AuthorWork(
            id = "work-9",
            status = "published",
            reason = "",
            contentVersion = 1,
            content = draft.copy(note = "旧说明").forReview("作者"),
            entryIds = listOf("e1", "e2"),
        )
        val feedback = listOf(
            FeedbackItem(
                id = "fb-1",
                workId = "work-9",
                entryId = "e1",
                message = "周末不开团",
                status = "open",
                merchantName = "早茶铺",
            ),
        )

        // 1. 仅存在常规缺失、重复、待处理反馈、本地差异：均提醒且带跳转 ID，但绝不阻断投稿！
        val reminderReport = evaluatePublishChecklist(
            draft = draft,
            existingWork = baseWork,
            pendingFeedback = feedback,
            contactRestrictions = emptyList(),
        )
        assertThat(reminderReport.canSubmit).isTrue()
        assertThat(reminderReport.blockers).isEmpty()
        val kinds = reminderReport.reminders.map { it.kind }.toSet()
        assertThat(kinds).containsAtLeast(
            PublishCheckKind.DUPLICATE_RECOMMENDATION,
            PublishCheckKind.MISSING_PICKUP_POINTS,
            PublishCheckKind.MISSING_CONTACTS,
            PublishCheckKind.PENDING_FEEDBACK,
            PublishCheckKind.LOCAL_DIFFS,
        )
        assertThat(reminderReport.reminders.all { it.jumpTargetId.isNotBlank() }).isTrue()

        // 2. 存在已停用的联系方式：必须阻断，不可绕过！
        val restriction = ContactRestriction(
            workId = "work-9",
            workName = "早餐单",
            merchantName = "早茶铺",
            entryId = "e1",
            field = "wechatId",
            ref = "ref-1",
            maskedValue = "se***wx",
            reason = "商家申请停用个人微信号",
            nextStep = "请取消勾选或更换为商家号",
        )
        val blockedReport = evaluatePublishChecklist(
            draft = draft,
            selectedContactsByMerchantKey = mapOf("k1" to m1.contacts.toSet()),
            existingWork = baseWork,
            pendingFeedback = feedback,
            contactRestrictions = listOf(restriction),
        )
        val phone = restriction.copy(field = "phone", maskedValue = "138****11")
        assertThat(matchesDisabledContact(RulePackContact(phone = "138 0000 1111"), phone)).isTrue()
        assertThat(matchesDisabledContact(RulePackContact(phone = "138 0000 1122"), phone)).isFalse()
        assertThat(blockedReport.canSubmit).isFalse()
        assertThat(blockedReport.hasDisabledContactConflict).isTrue()
        assertThat(blockedReport.blockers.single().jumpTargetId).isEqualTo("contact:k1:wechatId")

        // 3. 删除该停用联系方式后，阻断解除
        val unblockedReport = evaluatePublishChecklist(
            draft = draft,
            selectedContactsByMerchantKey = mapOf("k1" to emptySet(), "k2" to emptySet()),
            existingWork = baseWork,
            pendingFeedback = feedback,
            contactRestrictions = listOf(restriction),
        )
        assertThat(unblockedReport.canSubmit).isTrue()
        assertThat(unblockedReport.hasDisabledContactConflict).isFalse()
    }

    @Test
    fun loginThenPublishImmediatelyAndOpenPublishedVersion() {
        val state = LoopbackCampusState()
        val server = startLoopbackServer(state)
        val baseUrl = "http://127.0.0.1:${server.localPort}/v1"
        val account = AuthorAccount(HttpCampusListService(baseUrl), FakeSecretStore())

        val initialDraft = sampleDraft(id = "draft-loopback-1")
        val savedDrafts = mutableListOf(initialDraft)
        var privateShareTriggered = false
        var backupExportTriggered = false

        compose.setThemedContent {
            PublishFoodListScreen(
                initialDraft = initialDraft,
                managedContacts = initialDraft.merchants.mapValues { it.value.contacts },
                account = account,
                onBack = {},
                onUpdateDraft = { updated -> savedDrafts += updated },
                onPrivateShare = { privateShareTriggered = true },
                onBackupExport = { backupExportTriggered = true },
                onResumeEdit = {},
            )
        }

        // 1. 私下分享与备份导出无需登录，不触发 auth/ 或 works/
        compose.waitForTag("publish_private_share_btn").performClick()
        compose.waitForIdle()
        assertThat(privateShareTriggered).isTrue()
        compose.onNodeWithTag("publish_backup_export_btn").performClick()
        compose.waitForIdle()
        assertThat(backupExportTriggered).isTrue()
        assertThat(state.calledPaths).isEmpty()

        compose.onNodeWithText("审核", substring = true).assertDoesNotExist()

        scrollToTag("publish_contact_local-m1_0")
        compose.onNodeWithTag("publish_contact_local-m1_0").assertIsDisplayed()

        // 3. 公开投稿触发邮箱登录门禁；取消登录不丢草稿、不调用提交接口
        scrollToTag("publish_submit_btn")
        compose.onNodeWithTag("publish_save_draft_btn").assertDoesNotExist()
        compose.onNodeWithText("存草稿").assertDoesNotExist()
        compose.onNodeWithTag("publish_submit_btn").assertIsEnabled().performClick()
        compose.waitForTag("publish_login_dialog").assertIsDisplayed()
        compose.onNodeWithTag("publish_login_cancel").performClick()
        compose.waitForIdle()
        assertThat(state.submissions).isEmpty()
        assertThat(savedDrafts.last().id).isEqualTo("draft-loopback-1")
        assertThat(savedDrafts.last().name).isEqualTo("大学城面包食单")

        // 4. 登录后核对，再明确提交首稿至本地 loopback 服务
        scrollToTag("publish_submit_btn")
        compose.onNodeWithTag("publish_submit_btn").performClick()
        compose.waitForTag("publish_login_dialog").assertIsDisplayed()
        compose.onNodeWithTag("publish_login_email").performTextInput("author@example.org")
        compose.onNodeWithTag("publish_login_send_code").performClick()
        compose.waitForText("验证码已发送，10 分钟内有效。")
        compose.onNodeWithTag("publish_login_code").performTextInput("654321")
        compose.onNodeWithTag("publish_login_confirm").performClick()

        compose.waitForText("已登录，请核对公开内容后确认发布。")
        assertThat(state.submissions).isEmpty()
        scrollToTag("publish_submit_btn")
        compose.onNodeWithTag("publish_submit_btn").performClick()
        compose.waitForText("已发布 · 第 1 版").assertIsDisplayed()
        compose.onNodeWithText("审核", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("publish_refresh_status_btn").assertDoesNotExist()
        assertThat(state.submissions).hasSize(1)
        val firstPayload = state.submissions.first().toString()
        assertThat(firstPayload).doesNotContain("内部私密群")
        assertThat(firstPayload).doesNotContain("iVBORw0KGgo")
        assertThat(firstPayload).doesNotContain("private-menu-99")
        assertThat(firstPayload).contains("bakery_wx")

        scrollToTag("publish_view_published_btn")
        compose.waitForTag("publish_view_published_btn").assertIsDisplayed()
        compose.onNodeWithTag("publish_view_published_btn").performClick()
        compose.waitForTag("publish_published_viewer").assertIsDisplayed()
        compose.onNodeWithText("已发布作品 · 第 1 版").assertIsDisplayed()
        compose.onNodeWithTag("publish_published_viewer_close").performClick()
    }

    @Test
    fun restoredVersionPublishesWithoutReviewFlag() = verifyDirectRepublish(restoring = true)

    @Test
    fun authorTakedownCanBeRepublished() = verifyDirectRepublish(restoring = false)

    private fun verifyDirectRepublish(restoring: Boolean) {
        val state = LoopbackCampusState().apply { contentVersion = 2 }
        val server = startLoopbackServer(state)
        val account = AuthorAccount(HttpCampusListService("http://127.0.0.1:${server.localPort}/v1"), FakeSecretStore())
        runBlocking { account.login("author@example.org", "123456") }
        val draft = sampleDraft().copy(
            workId = "work-loopback-1", baseVersion = 2, owner = "author-loopback",
            restoredFromVersion = if (restoring) 1 else null, entryIds = mapOf("local-m1" to "entry-loopback-1"),
        )
        val work = AuthorWork("work-loopback-1", if (restoring) "published" else "removed", "", 2,
            draft.forReview("作者"), listOf("entry-loopback-1"), removedBy = if (restoring) null else "author_takedown")
        compose.setThemedContent {
            PublishFoodListScreen(initialDraft = draft, initialWork = work, account = account, onBack = {},
                onUpdateDraft = {}, onPrivateShare = {}, onBackupExport = {}, onResumeEdit = {})
        }
        scrollToTag("publish_submit_btn")
        compose.onNodeWithText(if (restoring) "确认发布恢复版本" else "重新发布").performClick()
        compose.waitForText("已发布 · 第 3 版").assertIsDisplayed()
        val request = state.submissions.single()
        assertThat(request.keys).doesNotContain("requireReview")
        assertThat(request.getValue("id").jsonPrimitive.content).isEqualTo("work-loopback-1")
    }

    @Test
    fun publishingShowsRateLimitAndBanDetailsWithoutLosingDraft() {
        var attempt = 0
        val account = AuthorAccount(CampusListService { path, _, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "author")
                    put("nickname", "作者")
                    put("token", "test")
                }
                "works/contact-restrictions" -> buildJsonObject {
                    put("emailNotifications", false)
                    put("restrictions", JsonArray(emptyList()))
                }
                "works/feedback" -> buildJsonObject { put("feedback", JsonArray(emptyList())) }
                "works/submit" -> {
                    if (++attempt == 1) throw CampusServiceError(429, "rate_limited", detail = "每小时最多发布 5 次")
                    throw CampusServiceError(403, "author_banned", detail = "重复违规，已限制发布")
                }
                else -> error(path)
            }
        }, FakeSecretStore())
        runBlocking { account.login("author@example.org", "123456") }
        val draft = sampleDraft()
        var saved: CampusListDraft? = null
        compose.setThemedContent {
            PublishFoodListScreen(initialDraft = draft, account = account, onBack = {},
                onUpdateDraft = { saved = it }, onPrivateShare = {}, onBackupExport = {}, onResumeEdit = {})
        }
        listOf("每小时最多发布 5 次", "重复违规，已限制发布").forEach { message ->
            scrollToTag("publish_submit_btn")
            compose.onNodeWithTag("publish_submit_btn").performClick()
            compose.waitForText(message).assertIsDisplayed()
            assertThat(saved?.id).isEqualTo(draft.id)
        }
    }

    @Test
    fun publishErrorsUseServerDetailsOrActionableDefaults() {
        assertThat(CampusServiceError(429, "rate_limited").publishMessage).isEqualTo("发布过于频繁，请稍后再试")
        assertThat(CampusServiceError(403, "author_banned", detail = " ").publishMessage).isEqualTo("当前账号已被限制发布")
        assertThat(CampusServiceError(429, "rate_limited", detail = "每小时最多发布 5 次").publishMessage)
            .isEqualTo("每小时最多发布 5 次")
        assertThat(CampusServiceError(403, "author_banned", detail = "重复违规").publishMessage).isEqualTo("重复违规")
    }

    @Test
    fun adminTakedownShowsReasonAndBlocksPublishing() {
        val draft = sampleDraft(id = "removed").copy(workId = "work", baseVersion = 1)
        val work = AuthorWork("work", "removed", "", 1, draft.forReview("作者"), listOf("e"),
            removedBy = "admin_takedown", removalReason = "违规广告")
        val account = AuthorAccount(CampusListService { path, _, _ -> error(path) }, FakeSecretStore())
        compose.setThemedContent {
            PublishFoodListScreen(initialDraft = draft, initialWork = work, account = account, onBack = {},
                onUpdateDraft = {}, onPrivateShare = {}, onBackupExport = {}, onResumeEdit = {})
        }
        scrollToTag("publish_return_reason")
        compose.onNodeWithText("下架原因：违规广告").assertIsDisplayed()
        scrollToTag("publish_submit_btn")
        compose.onNodeWithTag("publish_submit_btn").assertIsNotEnabled()
        compose.onNodeWithText("重新发布").assertDoesNotExist()
    }

    @Test
    fun offlineSubmissionFailurePreservesDraftWithoutDataLoss() {
        val account = AuthorAccount(CampusListService { path, _, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "author-offline")
                    put("nickname", "离线测试")
                    put("token", "tok-off")
                }
                else -> throw java.io.IOException("network offline")
            }
        }, FakeSecretStore())
        runBlocking { account.login("off@example.org", "123456") }

        val draft = sampleDraft(id = "draft-offline-safe")
        val saved = mutableListOf(draft)
        compose.setThemedContent {
            PublishFoodListScreen(
                initialDraft = draft,
                account = account,
                onBack = {},
                onUpdateDraft = { saved += it },
                onPrivateShare = {},
                onBackupExport = {},
                onResumeEdit = {},
            )
        }

        scrollToTag("publish_submit_btn")
        compose.onNodeWithTag("publish_submit_btn").performClick()
        compose.waitForTag("publish_submit_error").assertIsDisplayed()
        assertThat(saved.last().id).isEqualTo("draft-offline-safe")
        assertThat(saved.last().merchants).hasSize(1)
    }

    @Test
    fun scopeSelectorSupportsAllFourScopesAndDisabledContactDisablesSubmitButton() {
        val restrictedDraft = sampleDraft(id = "draft-scope-test", wechatId = "raw_secret_wx")
            .copy(workId = "work-r1", entryIds = mapOf("local-m1" to "entry-1"))
        val account = AuthorAccount(CampusListService { path, _, _ ->
            when (path) {
                "auth/login" -> buildJsonObject {
                    put("id", "a1")
                    put("nickname", "作者")
                    put("token", "tok-1")
                }
                "works/mine" -> buildJsonObject { put("works", JsonArray(emptyList())) }
                "works/feedback" -> buildJsonObject { put("feedback", JsonArray(emptyList())) }
                "works/contact-restrictions" -> buildJsonObject {
                    put("emailNotifications", true)
                    put(
                        "restrictions",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("workId", "work-r1")
                                    put("workName", "大学城面包食单")
                                    put("merchantName", "麦香面包")
                                    put("entryId", "entry-1")
                                    put("field", "wechatId")
                                    put("ref", "ref-disabled")
                                    put("maskedValue", "ra***wx")
                                    put("reason", "商家要求停用")
                                    put("nextStep", "请取消勾选该微信号")
                                },
                            )
                        },
                    )
                }
                else -> buildJsonObject {}
            }
        }, FakeSecretStore())
        runBlocking { account.login("a@example.org", "123456") }

        var latestDraft = restrictedDraft
        compose.setThemedContent {
            PublishFoodListScreen(
                initialDraft = restrictedDraft,
                managedContacts = restrictedDraft.merchants.mapValues { it.value.contacts },
                account = account,
                onBack = {},
                onUpdateDraft = { latestDraft = it },
                onPrivateShare = {},
                onBackupExport = {},
                onResumeEdit = {},
            )
        }

        // 自动带入停用联系方式后，投稿按钮被阻断
        scrollToTag("publish_contact_local-m1_0")
        compose.onNodeWithTag("publish_contact_local-m1_0").assertIsDisplayed()
        scrollToTag("publish_submit_btn")
        compose.waitForIdle()
        compose.onNodeWithTag("publish_submit_btn").assertIsNotEnabled()

        // 切换 4 种适用范围：不限地点 -> 地域 -> 多校区
        scrollToTag("publish_scope_ANYWHERE")
        compose.onNodeWithTag("publish_scope_ANYWHERE").performClick()
        compose.waitForIdle()
        assertThat(latestDraft.scopeKind).isEqualTo(SCOPE_ANYWHERE)

        compose.onNodeWithTag("publish_scope_REGION").performClick()
        compose.waitForIdle()
        assertThat(latestDraft.scopeKind).isEqualTo(SCOPE_REGION)
        assertThat(latestDraft.region).isEqualTo(REGION_GZ_UNIVERSITY_TOWN)

        compose.onNodeWithTag("publish_scope_MULTI_CAMPUS").performClick()
        scrollToTag("publish_multi_quick_ut")
        compose.waitForTag("publish_multi_quick_ut").performClick()
        compose.waitForIdle()
        assertThat(latestDraft.scopeKind).isEqualTo(SCOPE_MULTI_CAMPUS)
        assertThat(latestDraft.scopeTargets).hasSize(2)

        // 切换范围不能绕过停用限制。
        scrollToTag("publish_submit_btn")
        compose.onNodeWithTag("publish_submit_btn").assertIsNotEnabled()
    }

    @Test
    fun myFoodListsStatusActionMountsPublishScreenFromCampusListsHost() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.register(db, scope)
        val prefsDir = temp.newFolder("c05_host_prefs")
        val dataStore = TestFixtures.newTestDataStore(prefsDir, scope)
        val returnedWork = AuthorWork(
            id = "work-ret-1",
            status = "returned",
            reason = "请核对营业时间",
            contentVersion = 0,
            content = Submission(
                school = "广东工业大学",
                campus = "大学城校区",
                name = "夜宵食单",
                author = "测试作者",
                note = "夜宵推荐",
                merchants = listOf(RulePackMerchant("烤串店", "CAMPUS_GROUP_MEAL")),
                schemaVersion = RULE_PACK_VERSION,
                senderAppVersion = AppVersion.current,
            ),
            entryIds = listOf("e-ret-1"),
        )
        val service = CampusListService { path, _, _ ->
            when (path) {
                "auth/me" -> buildJsonObject {
                    put("id", "author-host")
                    put("nickname", "测试作者")
                }
                "works/mine" -> buildJsonObject {
                    put("works", Json.encodeToJsonElement(listOf(returnedWork)))
                }
                "works/contact-restrictions" -> buildJsonObject {
                    put("restrictions", JsonArray(emptyList()))
                    put("emailNotifications", true)
                }
                "works/feedback" -> buildJsonObject {
                    put("feedback", JsonArray(emptyList()))
                }
                "catalog" -> buildJsonObject { put("works", JsonArray(emptyList())) }
                "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
                else -> buildJsonObject {}
            }
        }
        val container = AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            authorTokenStore = FakeSecretStore("tok-host"),
            campusDraftsDir = temp.newFolder("c05_host_drafts"),
            campusSyncDir = temp.newFolder("c05_host_sync"),
        )
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }

        compose.setThemedContent {
            CampusListsHost(
                container = container,
                startInCreator = true,
                onMerchant = {},
                onUpdate = {},
                onBack = {},
                onMessage = {},
            )
        }

        compose.waitForTag("my_food_list_status_work:work-ret-1").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForTag("publish_food_list_screen").assertIsDisplayed()
        scrollToTag("publish_return_reason")
        compose.waitForTag("publish_return_reason").assertIsDisplayed()
        compose.onNodeWithText("退回原因：请核对营业时间").assertIsDisplayed()
    }

    private class LoopbackCampusState {
        val calledPaths = CopyOnWriteArrayList<String>()
        val submissions = CopyOnWriteArrayList<JsonObject>()
        @Volatile var workStatus: String = "published"
        @Volatile var returnReason: String = ""
        @Volatile var contentVersion: Int = 0
        @Volatile var lastContent: JsonObject? = null
    }

    private fun startLoopbackServer(state: LoopbackCampusState): ServerSocket {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        servers += server
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serverScopes += scope
        scope.launch {
            while (!server.isClosed) {
                try {
                    server.accept().use { respond(it, state) }
                } catch (failure: SocketException) {
                    if (!server.isClosed) throw failure
                }
            }
        }
        return server
    }

    private fun respond(socket: Socket, state: LoopbackCampusState) {
        socket.soTimeout = 10_000
        // 同 AuthorAccountTest，先按字节计数，再解码含中文的 UTF-8 投稿内容。
        val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val path = input.readLine().split(' ')[1].removePrefix("/v1/")
        state.calledPaths += path
        val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val payload = ByteArray(headers.getValue("content-length").toInt()) { input.read().toByte() }
        val body = Json.parseToJsonElement(payload.decodeToString()).jsonObject
        val responseJson = when (path) {
            "auth/code" -> buildJsonObject { put("ok", true) }
            "auth/login" -> buildJsonObject {
                put("id", "author-loopback")
                put("nickname", "回环作者")
                put("token", "loopback-token")
            }
            "auth/me" -> buildJsonObject {
                put("id", "author-loopback")
                put("nickname", "回环作者")
            }
            "works/submit" -> {
                state.submissions += body
                state.contentVersion++
                state.returnReason = ""
                state.lastContent = body.getValue("content").jsonObject
                buildWorkJson(state)
            }
            "works/mine" -> buildJsonObject {
                val items = if (state.lastContent != null) listOf(buildWorkJson(state)) else emptyList()
                put("works", JsonArray(items))
            }
            "works/contact-restrictions" -> buildJsonObject {
                put("emailNotifications", true)
                put("restrictions", JsonArray(emptyList()))
            }
            "works/feedback" -> buildJsonObject {
                put("feedback", JsonArray(emptyList()))
            }
            else -> buildJsonObject {}
        }
        val bytes = responseJson.toString().toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().write(head.toByteArray() + bytes)
    }

    private fun buildWorkJson(state: LoopbackCampusState): JsonObject = buildJsonObject {
        put("id", "work-loopback-1")
        put("status", state.workStatus)
        put("reason", state.returnReason)
        put("contentVersion", state.contentVersion)
        put("content", state.lastContent ?: buildJsonObject {})
        put("entryIds", JsonArray(listOf(JsonPrimitive("entry-loopback-1"))))
    }
}
