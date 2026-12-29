package com.campuseats.ui.merchant

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CampusListService
import com.campuseats.campus.FeedbackItem
import com.campuseats.campus.adoptFeedback
import com.campuseats.campus.forReview
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.waitForNode
import com.campuseats.ui.settings.PendingRuleSyncSection
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantChangeSyncPromptUiTest {
    private val compose = createComposeRule()
    private val temp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var app: AppContainer
    private lateinit var id: String
    private val owner = "author-1"
    private val initial = MerchantDraft(
        name = "小食堂",
        supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
        channels = emptyList(),
    )

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(temp).around(object : ExternalResource() {
        override fun after() {
            scope.cancel()
            if (::app.isInitialized) app.database.close()
        }
    }).around(compose)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clock = FakeClock(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS)
        app = AppContainer(
            clock = clock,
            database = TestFixtures.newInMemoryDb(context),
            preferencesRepository = UserPreferencesRepository(
                TestFixtures.newTestDataStore(temp.newFolder("ds"), scope), clock,
            ),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = CampusListService { path, _, _ ->
                check(path == "auth/login" || path == "auth/logout")
                buildJsonObject {
                    put("id", owner)
                    put("nickname", "作者甲")
                    put("token", "fake")
                }
            },
            authorTokenStore = FakeSecretStore(),
            campusDraftsDir = temp.newFolder("drafts"),
            campusSyncDir = temp.newFolder("sync"),
        )
        runBlocking {
            app.authorAccount.login("author@example.org", "123456")
            id = app.merchantRepository.createMerchant(initial).merchant.id
        }
    }

    private suspend fun link(key: String): AuthorWork {
        val merchants = app.backupService.rulePackCatalog()
            .selectedMerchants(setOf(id), emptyMap(), emptyMap(), emptyMap())
        val draft = CampusListDraft(
            id = "draft-$key", name = "午餐$key", author = "作者甲", note = "说明",
            school = "测试大学", campus = "东校区", owner = owner, merchants = merchants,
        )
        val work = AuthorWork(key, "published", "", 1, draft.forReview("作者甲"), listOf("entry"))
        app.campusRuleSyncService.recordSubmittedWork(owner, draft, work)
        return work
    }

    private suspend fun save(name: String, notes: String? = null): Int {
        val before = app.captureMerchantForSync(id)
        app.merchantRepository.updateMerchant(initial.copy(id = id, name = name, notes = notes))
        return app.affectedFoodListCount(before)
    }

    private fun showManagement(count: Int = 0, host: SnackbarHostState = SnackbarHostState()) {
        val manage = mutableStateOf(count == 0)
        compose.setContent {
            CampusEatsTheme {
                if (manage.value) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        PendingRuleSyncSection(app.authorAccount, app.campusRuleSyncService, 0, {}, {}, { error(it) })
                    }
                } else {
                    SwipeDismissSnackbarHost(host)
                    LaunchedEffect(host) {
                        host.showMerchantSyncPrompt(count) { error("关闭不应触发同步") }
                        manage.value = true
                    }
                }
            }
        }
    }

    private fun click(tag: String) {
        compose.waitForNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    @Test
    fun onlyNewShareableChangesWhileSignedInPrompt() = runBlocking {
        link("a")
        assertThat(save(initial.name, "私人备注")).isEqualTo(0)
        assertThat(save("新食堂")).isEqualTo(1)
        assertThat(save("新食堂", "仍有旧差异")).isEqualTo(0)
        assertThat(save(initial.name)).isEqualTo(0)
        app.authorAccount.logout()
        assertThat(save("另一家")).isEqualTo(0)
    }

    @Test
    fun dismissedPromptLeavesBothWorksAvailable() = runBlocking {
        link("a")
        link("b")
        val host = SnackbarHostState()
        showManagement(save("新食堂"), host)
        compose.waitForNode(hasText("商家资料已保存，涉及 2 份食单"))
        compose.waitForNode(hasText("同步修改"))
        compose.runOnIdle {
            val data = checkNotNull(host.currentSnackbarData)
            assertThat(data.visuals.withDismissAction).isTrue()
            data.dismiss()
        }
        compose.waitForNode(hasTestTag("sync_work_card_a"))
        compose.waitForNode(hasTestTag("sync_work_card_b"))
        assertThat(app.campusListDraftStore.list()).isEmpty()
    }

    @Test
    fun syncActionOpensReviewWithoutWritingDrafts() = runBlocking {
        link("a")
        val count = save("新食堂")
        val host = SnackbarHostState()
        val opened = mutableStateOf(false)
        compose.setContent {
            CampusEatsTheme {
                SwipeDismissSnackbarHost(host)
                LaunchedEffect(host) { host.showMerchantSyncPrompt(count) { opened.value = true } }
            }
        }
        compose.waitForNode(hasText("同步修改"))
        compose.onNode(hasText("同步修改")).performClick()
        compose.runOnIdle { assertThat(opened.value).isTrue() }
        assertThat(app.campusListDraftStore.list()).isEmpty()
    }

    @Test
    fun selectingOneWorkPreservesFeedbackAndOtherDraft(): Unit = runBlocking {
        val a = link("a").correction(owner).adoptFeedback(FeedbackItem("f", "a", "entry", message = "提前截单"))
        val b = link("b").correction(owner)
        app.campusListDraftStore.save(a)
        app.campusListDraftStore.save(b)
        assertThat(app.campusRuleSyncService.pendingDiffs(owner)).isEmpty()
        assertThat(save("新食堂")).isEqualTo(2)
        showManagement()
        compose.waitForNode(hasText("本机商家待更新 · 2 份食单 · 2 项", substring = true))
        click("sync_work_toggle_a")
        click("sync_stage_drafts")
        compose.waitForNode(hasText("本机商家待更新 · 1 份食单 · 1 项", substring = true))
        val drafts = app.campusListDraftStore.list()
        val expected = a.copy(merchants = a.merchants.mapValues { it.value.copy(name = "新食堂") })
        assertThat(drafts).containsExactly(expected, b)
    }

    @Test
    fun bulkSelectionDoesNotAuthorizeLocalContacts() = runBlocking {
        link("a")
        save("新食堂")
        app.merchantContactRepository.save(MerchantContact(merchantId = id, wechatId = "private_contact"))
        showManagement()
        compose.waitForNode(hasTestTag("sync_diff_a_entry_CONTACTS"))
        click("sync_work_toggle_a")
        click("sync_stage_drafts")
        compose.waitForNode(hasText("本机商家待更新 · 1 份食单 · 1 项", substring = true))
        val merchant = app.campusListDraftStore.list().single().merchants.values.single()
        assertThat(merchant.name).isEqualTo("新食堂")
        assertThat(merchant.contacts).isEmpty()
    }

    @Test
    fun cancelKeepsDraftAndPendingChange() = runBlocking {
        val draft = link("a").correction(owner)
        app.campusListDraftStore.save(draft)
        save("新食堂")
        showManagement()
        click("sync_diff_a_entry_BASIC_INFO")
        click("sync_cancel_selection")
        compose.onNodeWithTag("sync_stage_drafts").assertIsNotEnabled()
        assertThat(app.campusListDraftStore.list()).containsExactly(draft)
        assertThat(app.campusRuleSyncService.pendingDiffs(owner)).hasSize(1)
    }

    @Test
    fun conflictingDraftRequiresManualReview(): Unit = runBlocking {
        val draft = link("a").correction(owner)
        val edited = draft.copy(merchants = draft.merchants.mapValues { it.value.copy(name = "草稿名") })
        app.campusListDraftStore.save(edited)
        save("新食堂")
        showManagement()
        compose.waitForNode(hasText("草稿已有修改：草稿名", substring = true))
        compose.onNodeWithTag("sync_diff_a_entry_BASIC_INFO").assertIsNotEnabled()
        assertThat(app.campusListDraftStore.list()).containsExactly(edited)
    }
}
