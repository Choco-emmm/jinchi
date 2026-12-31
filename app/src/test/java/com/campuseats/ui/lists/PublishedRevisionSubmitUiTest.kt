package com.campuseats.ui.lists

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.ui.settings.CampusListsHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.JsonArray
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.campuseats.campus.AuthorAccount
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CampusListService
import com.campuseats.campus.CampusServiceError
import com.campuseats.campus.PartialMetadataField
import com.campuseats.campus.PartialSubmissionSelection
import com.campuseats.campus.PartialSubmitOutcome
import com.campuseats.campus.Submission
import com.campuseats.campus.computePartialRevisionDiff
import com.campuseats.campus.rebuiltRevisionDraftAfterDiscard
import com.campuseats.campus.submitPartialRevision
import com.campuseats.campus.recoverRevision
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForTag
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class PublishedRevisionSubmitUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()

    @get:Rule
    val rules = uiTestRuleChain(resources, compose, temp)

    private fun work(count: Int, status: String = "published", reason: String = ""): AuthorWork {
        val merchants = (0 until count).map {
            RulePackMerchant(name = "店$it", supplyMode = "ON_SITE", pickupPoints = listOf("北门"), ruleNote = "旧规则")
        }
        return AuthorWork(
            id = "w1",
            status = status,
            reason = reason,
            contentVersion = 3,
            content = Submission(
                school = "示例大学", campus = "北区", name = "午餐清单", author = "甲", note = "说明",
                merchants = merchants, schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion(1, "1"),
            ),
            entryIds = (0 until count).map { "e$it" },
        )
    }

    private fun editedDraft(base: AuthorWork, editCount: Int, contacts: Boolean = false, rename: Boolean = false) =
        base.correction("o1").let { d ->
            val keys = d.merchants.keys.toList()
            d.copy(
                name = if (rename) "新名称" else d.name,
                merchants = d.merchants.mapValues { (k, m) ->
                    if (keys.indexOf(k) < editCount) {
                        m.copy(
                            ruleNote = "新规则",
                            contacts = if (contacts) listOf(RulePackContact(wechatId = "wx_new")) else m.contacts,
                        )
                    } else {
                        m
                    }
                },
            )
        }

    @Test
    fun nineAndTenMerchantsBothPublishDirectly() {
        val w = work(10)
        val nine = computePartialRevisionDiff(w, editedDraft(w, 9))
        val ten = computePartialRevisionDiff(w, editedDraft(w, 10))
        val p9 = planRevisionAction(nine, nine.allSelection())
        val p10 = planRevisionAction(ten, ten.allSelection())
        assertThat(p9.actionLabel).isEqualTo(REVISION_ACTION_PUBLISH)
        assertThat(p10.actionLabel).isEqualTo(REVISION_ACTION_PUBLISH)
        assertThat(p10.reasonText).contains("10")
    }

    @Test
    fun contactAndMetadataChangesPublishDirectlyWithSummary() {
        val w = work(3)
        val contact = computePartialRevisionDiff(w, editedDraft(w, 1, contacts = true))
        assertThat(planRevisionAction(contact, contact.allSelection()).reasonText).contains("联系方式")
        val meta = computePartialRevisionDiff(w, editedDraft(w, 0, rename = true))
        val plan = planRevisionAction(meta, meta.allSelection())
        assertThat(plan.actionLabel).isEqualTo(REVISION_ACTION_PUBLISH)
        assertThat(plan.reasonText).contains("名称")
        assertThat(planRevisionAction(contact, contact.allSelection()).actionLabel).isEqualTo(REVISION_ACTION_PUBLISH)
        val scope = computePartialRevisionDiff(w, editedDraft(w, 0).copy(campus = "南区"))
        val scopePlan = planRevisionAction(scope, scope.allSelection())
        assertThat(scopePlan.actionLabel).isEqualTo(REVISION_ACTION_PUBLISH)
        assertThat(scopePlan.reasonText).contains("适用范围")
    }

    @Test
    fun contactChangePublishesDirectlyAndEmptySelectionDisablesSubmit() {
        val w = work(3)
        val draft = editedDraft(w, 1, contacts = true)
        compose.setThemedContent {
            PublishedRevisionSubmitScreen(
                baseWork = w, draft = draft,
                onSubmit = { _, _ -> PartialSubmitOutcome.Failed("x", draft) },
                onBack = {}, onResumeEdit = {}, onViewStatus = {},
            )
        }
        compose.waitForTag("revision_live_card").assertIsDisplayed()
        compose.onNodeWithTag("revision_local_card").assertIsDisplayed()
        compose.onNodeWithTag("revision_contact_merchant:mod:e0").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("revision_plan_label").performScrollTo().assertTextContains(REVISION_ACTION_PUBLISH, substring = true)
        compose.onNodeWithTag("revision_submit").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("revision_check_merchant:mod:e0").performScrollTo().performClick()
        compose.onNodeWithTag("revision_submit").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun editableNoteCanBeClearedAndRegenerated() {
        val w = work(3)
        val draft = editedDraft(w, 2)
        compose.setThemedContent {
            PublishedRevisionSubmitScreen(
                baseWork = w, draft = draft,
                onSubmit = { _, _ -> PartialSubmitOutcome.Failed("x", draft) },
                onBack = {}, onResumeEdit = {}, onViewStatus = {},
            )
        }
        compose.waitForTag("revision_note").performScrollTo().assertTextContains("修改 2 项", substring = true)
        compose.onNodeWithTag("revision_note").performTextReplacement("自定义更新说明")
        compose.onNodeWithTag("revision_note").assertTextContains("自定义更新说明", substring = true)
        compose.onNodeWithTag("revision_note_clear").performScrollTo().performClick()
        compose.onNodeWithTag("revision_note_regen").performScrollTo().performClick()
        compose.onNodeWithTag("revision_note").assertTextContains("修改 2 项", substring = true)
    }

    @Test
    fun twoSequentialPartialSubmissionsRebaseAndClearDraft() {
        val store = CampusListDraftStore(temp.newFolder("seq_drafts"))
        val initialWork = work(3)
        val service = FakeRevisionService(initialWork)
        val account = AuthorAccount(service, FakeSecretStore())
        runBlocking { account.login("author@example.org", "123456") }

        val initialDraft = editedDraft(initialWork, 2)
        runBlocking { store.save(initialDraft) }

        compose.setThemedContent {
            var currentWork by remember { mutableStateOf(initialWork) }
            var currentDraft by remember { mutableStateOf(initialDraft) }
            PublishedRevisionSubmitScreen(
                baseWork = currentWork,
                draft = currentDraft,
                onSubmit = { sel, _ ->
                    val outcome = submitPartialRevision(
                        authorAccount = account,
                        draftStore = store,
                        owner = "o1",
                        nickname = "甲",
                        baseWork = currentWork,
                        draft = currentDraft,
                        selection = sel,
                    )
                    if (outcome is PartialSubmitOutcome.Published) {
                        currentWork = outcome.updatedWork
                        currentDraft = outcome.rebase.remainingDraft ?: outcome.updatedWork.correction("o1")
                    }
                    outcome
                },
                onBack = {},
                onResumeEdit = {},
                onViewStatus = {},
            )
        }

        // First partial submission: uncheck e1, submit only e0
        compose.waitForTag("revision_submit_screen").performScrollToNode(hasTestTag("revision_check_merchant:mod:e1"))
        compose.onNodeWithTag("revision_check_merchant:mod:e1").performClick()
        compose.onNodeWithTag("revision_submit_screen").performScrollToNode(hasTestTag("revision_submit"))
        compose.onNodeWithTag("revision_submit").performClick()
        compose.waitUntil(10_000L) {
            runBlocking { service.live.contentVersion == 4 && store.list().singleOrNull()?.baseVersion == 4 }
        }
        compose.waitForIdle()
        compose.waitForTag("revision_banner").performScrollTo().assertTextContains("其余 1 项改动保留在草稿中", substring = true)
        assertThat(service.live.contentVersion).isEqualTo(4)
        assertThat(service.live.content.merchants[0].ruleNote).isEqualTo("新规则")
        assertThat(service.live.content.merchants[1].ruleNote).isEqualTo("旧规则")
        assertThat(runBlocking { store.list() }.single().baseVersion).isEqualTo(4)

        // Second partial submission: submit remaining e1
        compose.onNodeWithTag("revision_submit_screen").performScrollToNode(hasTestTag("revision_submit"))
        compose.onNodeWithTag("revision_submit").performClick()
        compose.waitUntil(10_000L) {
            runBlocking { service.live.contentVersion == 5 && store.list().isEmpty() }
        }
        compose.waitForIdle()
        compose.waitForTag("revision_banner").performScrollTo().assertTextContains("草稿已清理", substring = true)
        assertThat(service.live.contentVersion).isEqualTo(5)
        assertThat(service.live.content.merchants[1].ruleNote).isEqualTo("新规则")
        assertThat(runBlocking { store.list() }).isEmpty()
    }

    @Test
    fun returnedDraftShowsReasonAndAllowsResubmission() {
        val store = CampusListDraftStore(temp.newFolder("ret_drafts"))
        val returnedWork = work(2, status = "returned", reason = "请补充微信号核验说明")
        val service = FakeRevisionService(returnedWork)
        val account = AuthorAccount(service, FakeSecretStore())
        runBlocking { account.login("author@example.org", "123456") }

        val draft = editedDraft(returnedWork, 1)
        runBlocking { store.save(draft) }

        compose.setThemedContent {
            PublishedRevisionSubmitScreen(
                baseWork = returnedWork,
                draft = draft,
                onSubmit = { sel, _ ->
                    submitPartialRevision(
                        authorAccount = account,
                        draftStore = store,
                        owner = "o1",
                        nickname = "甲",
                        baseWork = returnedWork,
                        draft = draft,
                        selection = sel,
                    )
                },
                onBack = {},
                onResumeEdit = {},
                onViewStatus = {},
            )
        }

        compose.waitForTag("revision_return_reason").assertTextContains("请补充微信号核验说明", substring = true)
        compose.onNodeWithTag("revision_submit").performScrollTo().performClick()
        compose.waitForTag("revision_banner").assertTextContains("已发布更新", substring = true)
        assertThat(service.live.status).isEqualTo("published")
        assertThat(service.live.contentVersion).isEqualTo(4)
    }

    @Test
    fun conflictFailureKeepsDraftAndShowsBanner() {
        val w = work(2)
        val draft = editedDraft(w, 1)
        var submitted: PartialSubmissionSelection? = null
        compose.setThemedContent {
            PublishedRevisionSubmitScreen(
                baseWork = w, draft = draft,
                onSubmit = { sel, _ -> submitted = sel; PartialSubmitOutcome.Conflict("线上版本已变化", draft) },
                onBack = {}, onResumeEdit = {}, onViewStatus = {},
            )
        }
        compose.waitForTag("revision_submit").performScrollTo().performClick()
        compose.waitForTag("revision_banner").assertIsDisplayed()
        assertThat(submitted?.modifiedKeys).containsExactly("merchant:mod:e0")
        compose.onNodeWithTag("revision_resume_edit").performScrollTo().assertIsEnabled()
    }

    @Test
    fun recommendationOnlyChangeAndOrganizationAreListedInPlanSummary() {
        val w = work(2)
        val draft = editedDraft(w, 0).let {
            it.copy(recommendations = it.recommendations + ListRecommendation(name = "回味", merchantName = "店0"))
        }
        val diff = computePartialRevisionDiff(w, draft)
        val plan = planRevisionAction(diff, diff.allSelection())
        assertThat(plan.reasonText).contains("单品推荐")
        assertThat(plan.reasonText).doesNotContain("未选择改动")
        val organization = planRevisionAction(diff, PartialSubmissionSelection(metadataFields = setOf(PartialMetadataField.ORGANIZATION)))
        assertThat(organization.reasonText).isEqualTo("调整了章节与推荐排序")
    }

    @Test
    fun staleBaselineDiscardRebuildsDraftFromLatestVersion() {
        val latest = work(3).let { w ->
            w.copy(content = w.content.copy(merchants = w.content.merchants.map { it.copy(ruleNote = "线上第3版规则") }))
        }
        val stale = editedDraft(work(3).copy(contentVersion = 2), 2).copy(
            createdAtEpochMillis = 111L,
            updatedAtEpochMillis = 222L,
        )
        val fresh = latest.rebuiltRevisionDraftAfterDiscard(stale, "o1", 999L)
        assertThat(fresh.id).isEqualTo(stale.id)
        assertThat(fresh.workId).isEqualTo(latest.id)
        assertThat(fresh.baseVersion).isEqualTo(3)
        assertThat(fresh.createdAtEpochMillis).isEqualTo(111L)
        assertThat(fresh.updatedAtEpochMillis).isEqualTo(999L)
        assertThat(fresh.merchants.values.map { it.ruleNote }).containsExactly("线上第3版规则", "线上第3版规则", "线上第3版规则")
        assertThat(computePartialRevisionDiff(latest, fresh).isEmpty).isTrue()
    }

    @Test
    fun recoveryDoesNotReplaceANewerDraftOrAnotherAuthorsWork() {
        val latest = work(3)
        val stale = editedDraft(latest.copy(contentVersion = 2), 1)
        val chosen = computePartialRevisionDiff(latest, stale).allSelection()
        assertThat(runCatching { latest.recoverRevision(stale, "other", chosen, 10) }.isFailure).isTrue()
        val next = latest.recoverRevision(stale, "o1", chosen, 10)
        val store = CampusListDraftStore(temp.newFolder("collision"))
        runBlocking {
            val changed = stale.copy(note = "其他窗口已编辑")
            store.save(changed)
            assertThat(runCatching { store.saveRecoveredRevision(stale, next) }.isFailure).isTrue()
            assertThat(store.list()).containsExactly(changed)
            store.save(stale)
            val concurrent = latest.correction("o1")
            store.save(concurrent)
            assertThat(runCatching { store.saveRecoveredRevision(stale, next) }.isFailure).isTrue()
            assertThat(store.list()).containsExactly(stale, concurrent)
        }
    }

    @Test
    fun recoverOnlyChosenChangesThenPublishWithoutLosingOnlineAdditions() {
        val latest = work(25)
        val stale = editedDraft(work(24).copy(contentVersion = 2), 2)
        val service = FakeRevisionService(latest)
        val db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext<Context>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.register(db, scope)
        val container = AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder("prefs"), scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            authorTokenStore = FakeSecretStore("tok-host"),
            campusDraftsDir = temp.newFolder("recover"),
            campusSyncDir = temp.newFolder("sync"),
        )
        val store = container.campusListDraftStore
        runBlocking {
            container.preferencesRepository.completeMealPlanningOnboarding()
            store.save(stale)
        }
        compose.setThemedContent {
            CampusListsHost(
                container = container, startInCreator = true,
                onMerchant = {}, onUpdate = {}, onBack = {}, onMessage = {},
            )
        }
        fun scroll(tag: String) {
            compose.waitForTag("revision_submit_screen").performScrollToNode(hasTestTag(tag))
        }
        compose.waitForTag("my_food_list_item_work:w1").performScrollTo().performClick()
        compose.waitForTag("food_list_editor_share_publish").performClick()
        scroll("revision_recover")
        compose.onNodeWithTag("revision_recover").performClick()
        scroll("revision_save_recovered")
        compose.onNodeWithTag("revision_save_recovered").assertIsNotEnabled()
        scroll("revision_check_merchant:mod:e0")
        compose.onNodeWithTag("revision_check_merchant:mod:e0").performClick()
        scroll("revision_save_recovered")
        compose.onNodeWithTag("revision_save_recovered").performClick()
        compose.waitForTag("revision_submit").assertIsEnabled()
        compose.waitForIdle()
        val saved = runBlocking { store.list() }
        assertThat(saved.single { it.isPrivateList }.merchants).isEqualTo(stale.merchants)
        assertThat(saved.single { it.isRevisionDraft }.merchants).hasSize(25)
        assertThat(service.live.contentVersion).isEqualTo(3)
        scroll("revision_submit")
        compose.onNodeWithTag("revision_submit").performClick()
        compose.waitForTag("revision_banner").assertTextContains("草稿已清理", substring = true)
        compose.waitForTag("revision_empty").performScrollTo().assertIsDisplayed()
        assertThat(service.live.contentVersion).isEqualTo(4)
        assertThat(service.live.content.merchants.first().ruleNote).isEqualTo("新规则")
        assertThat(service.live.content.merchants[1].ruleNote).isEqualTo("旧规则")
        assertThat(service.live.entryIds).containsExactlyElementsIn(latest.entryIds).inOrder()
        scroll("revision_back")
        compose.onNodeWithTag("revision_back").performClick()
        compose.waitForTag("food_list_editor_share_publish").performClick()
        compose.waitForTag("revision_empty").assertIsDisplayed()
        compose.onNodeWithTag("revision_stale_card").assertDoesNotExist()
        assertThat(runBlocking { store.list() }.single().isPrivateList).isTrue()
    }

    @Test
    fun staleDraftOffersAbandonThenRebuildsFromLatestAfterConfirm() {
        val latest = work(3)
        val stale = editedDraft(latest.copy(contentVersion = 2), 2)
        var abandoned = 0
        compose.setThemedContent {
            var currentDraft by remember { mutableStateOf(stale) }
            PublishedRevisionSubmitScreen(
                baseWork = latest,
                draft = currentDraft,
                onSubmit = { _, _ -> PartialSubmitOutcome.Failed("旧草稿不应提交", currentDraft) },
                onBack = {}, onResumeEdit = {}, onViewStatus = {},
                onAbandonStaleDraft = {
                    abandoned++
                    currentDraft = latest.rebuiltRevisionDraftAfterDiscard(currentDraft, "o1", 1000L)
                },
            )
        }
        compose.waitForTag("revision_stale_card").assertIsDisplayed()
        compose.onNodeWithTag("revision_submit").assertDoesNotExist()
        compose.onNodeWithTag("revision_abandon_stale").performScrollTo().assertTextContains("放弃旧草稿，从第 3 版重新编辑").performClick()
        compose.waitForTag("revision_abandon_cancel").performClick()
        compose.waitForIdle()
        assertThat(abandoned).isEqualTo(0)
        compose.onNodeWithTag("revision_stale_card").assertIsDisplayed()

        compose.onNodeWithTag("revision_abandon_stale").performScrollTo().performClick()
        compose.waitForTag("revision_abandon_confirm").performClick()
        compose.waitUntil(5_000L) { abandoned == 1 }
        compose.waitForTag("revision_empty").assertIsDisplayed()
        compose.onNodeWithTag("revision_stale_card").assertDoesNotExist()
        compose.onNodeWithTag("revision_plan_reason").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun quickCreateDialogSupportsSkipNameToOpenEditorDirectly() {
        var openedEditor = false
        compose.setThemedContent {
            MyFoodListsScreen(
                items = emptyList(),
                searchQuery = "",
                onSearchQueryChange = {},
                listState = rememberScrollState(),
                busy = false,
                onCreateQuickDraft = {},
                onOpenFullEditor = { openedEditor = true },
                onOpenItem = {},
                onOpenMerge = { _, _ -> },
                onOpenImported = {},
                onOpenPending = {},
                onOpenUpdates = {},
                onOpenBackup = {},
            )
        }
        compose.waitForTag("my_food_lists_create").performClick()
        compose.waitForTag("my_food_lists_quick_create_skip").performClick()
        assertThat(openedEditor).isTrue()
    }
}

private class FakeRevisionService(initial: AuthorWork) : CampusListService {
    private val wire = Json { ignoreUnknownKeys = true }
    var live: AuthorWork = initial

    override suspend fun post(path: String, body: JsonObject, token: String?): JsonObject = when (path) {
        "works/mine" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(live))) }
        "works/feedback" -> buildJsonObject { put("feedback", JsonArray(emptyList())) }
        "works/contact-restrictions" -> buildJsonObject { put("restrictions", JsonArray(emptyList())) }
        "auth/me", "auth/login" -> buildJsonObject {
            put("token", "t")
            put("id", "o1")
            put("nickname", "甲")
        }
        "works/submit" -> {
            if (body["baseVersion"]?.jsonPrimitive?.int != live.contentVersion ||
                live.status !in setOf("published", "returned")
            ) {
                throw CampusServiceError(409, "stale", "")
            }
            val content = wire.decodeFromJsonElement(Submission.serializer(), body.getValue("content").jsonObject)
            val entries = body.getValue("entryIds").jsonArray.mapIndexed { idx, el ->
                (el as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "new_$idx"
            }
            live = live.copy(
                status = "published",
                reason = "",
                contentVersion = live.contentVersion + 1,
                content = content,
                entryIds = entries,
            )
            wire.encodeToJsonElement(live).jsonObject
        }
        else -> error("unexpected $path")
    }
}
