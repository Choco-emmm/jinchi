package com.campuseats.ui.merchant

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.CampusListService
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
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

    private suspend fun create(key: String, listOwner: String? = null, local: String = id): CampusListDraft {
        val merchant = app.backupService.rulePackCatalog().choices.single { it.id == id }.merchant
        return CampusListDraft(
            id = java.util.UUID.randomUUID().toString(), name = key, author = "作者甲", note = "我的说明",
            school = "测试大学", campus = "东校区", owner = listOwner,
            merchants = mapOf(local to merchant.copy(publicIntro = "保留介绍", section = "第一章")),
        ).also { app.campusListDraftStore.save(it) }
    }

    @Test
    fun updatesAllLocalLinksButNotNamesakesOrOtherAccounts(): Unit = runBlocking {
        create("本人", owner)
        create("本机")
        val other = create("他人", "author-2")
        val unlinked = create("同名", local = "different")
        app.merchantRepository.updateMerchant(initial.copy(id = id, name = "新食堂", notes = "私人备注"))
        assertThat(app.linkedListSync.syncLocal()).isEqualTo(2)
        assertThat(app.linkedListSync.syncLocal()).isEqualTo(0)
        val lists = app.campusListDraftStore.list()
        assertThat(lists).containsAtLeast(other, unlinked)
        lists.filter { it.name in setOf("本人", "本机") }.forEach {
            val shop = it.merchants.getValue(id)
            assertThat(shop.name).isEqualTo("新食堂")
            assertThat(shop.publicIntro).isEqualTo("保留介绍")
            assertThat(shop.section).isEqualTo("第一章")
            assertThat(shop.toString()).doesNotContain("私人备注")
        }
    }

    @Test
    fun customNoteSurvivesWhileNameAndRulesStillFollowMerchant(): Unit = runBlocking {
        val list = create("自定义")
        val entries = list.merchants.mapValues { it.value.copy(ruleNote = "周三截单") }
        val overrides = com.campuseats.campus.localOverrides(app.backupService.rulePackCatalog(), entries)
        app.campusListDraftStore.save(list.copy(merchants = entries, localOverrides = overrides))
        app.merchantRepository.updateMerchant(initial.copy(id = id, name = "改名后"))
        app.linkedListSync.onMerchantSaved()
        val saved = app.campusListDraftStore.list().single().merchants.getValue(id)
        assertThat(saved.name).isEqualTo("改名后")
        assertThat(saved.ruleNote).isEqualTo("周三截单")
    }

    @Test
    fun guestSyncNeedsNoAccountAndDoesNotRecreateDeletedLists(): Unit = runBlocking {
        app.authorAccount.logout()
        create("本机")
        val deleted = create("已删除")
        app.campusListDraftStore.delete(deleted.id)
        app.merchantRepository.updateMerchant(initial.copy(id = id, name = "食堂二楼"))
        app.linkedListSync.onMerchantSaved()
        val list = app.campusListDraftStore.list().single()
        assertThat(list.merchants.getValue(id).name).isEqualTo("食堂二楼")
    }
}
