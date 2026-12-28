package com.campuseats.campus

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PartialRevisionTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var container: AppContainer
    private lateinit var fakeService: InMemoryPartialWorksService
    private lateinit var draftsDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val clock = FakeClock(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS)
        val db = TestFixtures.newInMemoryDb(context)
        val prefs = UserPreferencesRepository(
            TestFixtures.newTestDataStore(tempFolder.newFolder("ds"), scope),
            clock,
        )
        draftsDir = tempFolder.newFolder("drafts")
        fakeService = InMemoryPartialWorksService()
        container = AppContainer(
            clock = clock,
            database = db,
            preferencesRepository = prefs,
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = fakeService,
            authorTokenStore = FakeSecretStore(),
            campusDraftsDir = draftsDir,
            campusSyncDir = tempFolder.newFolder("sync"),
        )
        runBlocking {
            container.authorAccount.login("author@example.org", "123456")
        }
    }

    @After
    fun tearDown() {
        container.database.close()
        scope.cancel()
    }

    @Test
    fun singleRevisionDraftIsReusedAcrossRegularEditAndBatchRuleSyncAndIsolatedAcrossAuthorsAndWorks(): Unit = runBlocking {
        val north = container.pickupPointRepository.upsert(PickupPointDraft(name = "北门"))
        val south = container.pickupPointRepository.upsert(PickupPointDraft(name = "南门"))
        val m1 = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "饭团铺",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                ruleNote = "11点截单",
                bookingWindowRules = listOf(lunchRule(cutoffMinute = 11 * 60)),
                channels = emptyList(),
            ),
        ).merchant.id
        container.merchantRepository.replaceDefaultPickupPointIds(m1, listOf(north.id))

        val work1 = publishWork("北区午餐清单", listOf(m1))
        val work2 = publishWork("南区晚餐清单", listOf(m1))

        // Regular edit opens a revision draft and makes a note edit
        val regularDraft = openOrReuseRevisionDraft(container.campusListDraftStore, OWNER_ID, work1)
        val editedDraft = regularDraft.copy(note = "常规编辑修改了说明")
        container.campusListDraftStore.save(editedDraft)

        // Local merchant pickup points change -> batch rule-sync stages into the EXACT SAME draft
        container.merchantRepository.replaceDefaultPickupPointIds(m1, listOf(north.id, south.id))
        val staged = container.campusRuleSyncService.stageIntoDrafts(
            OWNER_ID,
            setOf(SyncSelectionKey(work1.id, work1.entryIds.first(), ShareableField.PICKUP_POINTS)),
        ).single()

        assertThat(staged.id).isEqualTo(regularDraft.id)
        assertThat(staged.note).isEqualTo("常规编辑修改了说明")
        assertThat(staged.merchants.values.single().pickupPoints).containsExactly("北门", "南门")
        assertThat(container.campusListDraftStore.list().filter { it.workId == work1.id }).hasSize(1)

        // Re-opening from regular edit reuses the same draft again
        val reopened = openOrReuseRevisionDraft(container.campusListDraftStore, OWNER_ID, work1)
        assertThat(reopened.id).isEqualTo(regularDraft.id)
        assertThat(reopened.merchants.values.single().pickupPoints).containsExactly("北门", "南门")

        // Different author or different work NEVER reuses work1's draft
        val otherAuthorDraft = openOrReuseRevisionDraft(container.campusListDraftStore, "author-2", work1)
        assertThat(otherAuthorDraft.id).isNotEqualTo(regularDraft.id)
        assertThat(otherAuthorDraft.owner).isEqualTo("author-2")
        assertThat(otherAuthorDraft.note).isEqualTo(work1.content.note)

        val otherWorkDraft = openOrReuseRevisionDraft(container.campusListDraftStore, OWNER_ID, work2)
        assertThat(otherWorkDraft.id).isNotEqualTo(regularDraft.id)
        assertThat(otherWorkDraft.workId).isEqualTo(work2.id)
    }

    @Test
    fun deterministicDiffCoversEntriesRecommendationsAndMetadataWithExactCounts(): Unit = runBlocking {
        val work = publishSampleThreeShopWork()
        val e0 = work.entryIds[0]
        val e1 = work.entryIds[1]
        val e2 = work.entryIds[2]

        val draft = work.correction(OWNER_ID).let { base ->
            val updatedMerchants = linkedMapOf<String, RulePackMerchant>()
            updatedMerchants[e0] = base.merchants.getValue(e0).copy(ruleNote = "改到11点半")
            updatedMerchants[e1] = base.merchants.getValue(e1)
            // Remove e2, add new shop
            updatedMerchants["local-new-shop"] = RulePackMerchant(
                name = "新开糖水铺",
                supplyMode = SupplyMode.ON_SITE.code,
                pickupPoints = listOf("西门"),
                ruleNote = "下午营业",
            )
            val updatedEntryIds = base.entryIds - e2
            base.copy(
                name = "北区午餐清单（秋季）",
                note = "更新了秋季时间",
                themes = listOf("快餐", "糖水"),
                cover = ListCover(kind = "ILLUSTRATION", illustration = "noodle"),
                scopeKind = SCOPE_ANYWHERE,
                school = "",
                campus = "",
                merchants = updatedMerchants,
                entryIds = updatedEntryIds,
                recommendations = listOf(
                    ListRecommendation(id = "rec-1", name = "招牌豆花", reason = "改为半糖"),
                    ListRecommendation(id = "rec-2", name = "桂花年糕", reason = "新增推荐"),
                ),
            )
        }

        val diff1 = computePartialRevisionDiff(work, draft)
        val diff2 = computePartialRevisionDiff(work, draft)
        assertThat(diff1).isEqualTo(diff2)

        assertThat(diff1.addedCount).isEqualTo(2) // local-new-shop + rec-2
        assertThat(diff1.modifiedCount).isEqualTo(2) // e0 + rec-1
        assertThat(diff1.removedCount).isEqualTo(1) // e2
        assertThat(diff1.metadataChangeCount).isEqualTo(5) // name, note, themes, cover, scope
        assertThat(diff1.totalChangeCount).isEqualTo(10)
        assertThat(diff1.added.map { it.changeKey }).containsExactly(
            PartialChangeKeys.merchantAdded("local-new-shop"),
            PartialChangeKeys.recommendationAdded("rec-2"),
        ).inOrder()
        assertThat(diff1.modified.map { it.changeKey }).containsExactly(
            PartialChangeKeys.merchantModified(e0),
            PartialChangeKeys.recommendationModified("rec-1"),
        ).inOrder()
        assertThat(diff1.removed.map { it.changeKey }).containsExactly(
            PartialChangeKeys.merchantRemoved(e2),
        ).inOrder()
        assertThat(diff1.metadataChanges.map { it.field }).containsExactly(
            PartialMetadataField.NAME,
            PartialMetadataField.NOTE,
            PartialMetadataField.THEMES,
            PartialMetadataField.COVER,
            PartialMetadataField.SCOPE,
        ).inOrder()
    }

    @Test
    fun editOneShopWhileKeepingOtherShopAndStandaloneRecommendationInDraft(): Unit = runBlocking {
        val v1 = publishSampleThreeShopWork()
        val e0 = v1.entryIds[0]
        val e1 = v1.entryIds[1]

        val draft = openOrReuseRevisionDraft(container.campusListDraftStore, OWNER_ID, v1).let { base ->
            val next = base.copy(
                merchants = base.merchants + mapOf(
                    e0 to base.merchants.getValue(e0).copy(ruleNote = "11点半截单"),
                    e1 to base.merchants.getValue(e1).copy(ruleNote = "暂留在草稿里的修改"),
                ),
                recommendations = base.recommendations + ListRecommendation(
                    id = "rec-draft",
                    name = "桂花年糕",
                    reason = "先留着不发",
                ),
            )
            container.campusListDraftStore.save(next)
            next
        }

        // Submit ONLY shop 0
        val selection = PartialSubmissionSelection(
            modifiedKeys = setOf(PartialChangeKeys.merchantModified(e0)),
        )
        val outcome = submitPartialRevision(
            authorAccount = container.authorAccount,
            draftStore = container.campusListDraftStore,
            owner = OWNER_ID,
            nickname = "作者甲",
            baseWork = v1,
            draft = draft,
            selection = selection,
        )
        assertThat(outcome).isInstanceOf(PartialSubmitOutcome.Published::class.java)
        val published = outcome as PartialSubmitOutcome.Published
        val v2 = published.updatedWork
        assertThat(v2.contentVersion).isEqualTo(2)

        // Public v2 contains ONLY shop 0's edit; shop 1 & rec-draft NEVER leaked!
        assertThat(v2.content.merchants[0].ruleNote).isEqualTo("11点半截单")
        assertThat(v2.content.merchants[1].ruleNote).isEqualTo("10点半截单")
        assertThat(v2.content.recommendations.map { it.id }).containsExactly("rec-1")

        // Remaining draft is rebased onto v2 with ONLY shop 1 & rec-draft remaining
        val storedDraft = container.campusListDraftStore.list().single { it.id == draft.id }
        assertThat(storedDraft.baseVersion).isEqualTo(2)
        val remainingDiff = computePartialRevisionDiff(v2, storedDraft)
        assertThat(remainingDiff.modified.map { it.changeKey }).containsExactly(PartialChangeKeys.merchantModified(e1))
        assertThat(remainingDiff.added.map { it.changeKey }).containsExactly(PartialChangeKeys.recommendationAdded("rec-draft"))
        assertThat(remainingDiff.removed).isEmpty()
        assertThat(remainingDiff.metadataChanges).isEmpty()
    }

    @Test
    fun removeOneItemInSeparatePartialSubmission(): Unit = runBlocking {
        val v1 = publishSampleThreeShopWork()
        val e0 = v1.entryIds[0]
        val e1 = v1.entryIds[1]
        val e2 = v1.entryIds[2]

        val draft = openOrReuseRevisionDraft(container.campusListDraftStore, OWNER_ID, v1).let { base ->
            val next = base.copy(
                merchants = (base.merchants - e2) + (e0 to base.merchants.getValue(e0).copy(ruleNote = "保留在草稿")),
                entryIds = base.entryIds - e2,
            )
            container.campusListDraftStore.save(next)
            next
        }

        // Submit ONLY the removal of e2
        val selection = PartialSubmissionSelection(
            removedKeys = setOf(PartialChangeKeys.merchantRemoved(e2)),
        )
        val outcome = submitPartialRevision(
            authorAccount = container.authorAccount,
            draftStore = container.campusListDraftStore,
            owner = OWNER_ID,
            nickname = "作者甲",
            baseWork = v1,
            draft = draft,
            selection = selection,
        ) as PartialSubmitOutcome.Published

        val v2 = outcome.updatedWork
        assertThat(v2.contentVersion).isEqualTo(2)
        assertThat(v2.entryIds).containsExactly(e0, e1).inOrder()
        assertThat(v2.content.merchants[0].ruleNote).isEqualTo("11点截单")

        val storedDraft = container.campusListDraftStore.list().single { it.id == draft.id }
        assertThat(storedDraft.baseVersion).isEqualTo(2)
        val remainingDiff = computePartialRevisionDiff(v2, storedDraft)
        assertThat(remainingDiff.removed).isEmpty()
        assertThat(remainingDiff.modified.map { it.changeKey }).containsExactly(PartialChangeKeys.merchantModified(e0))
    }

    @Test
    fun twoSequentialPartialSubmissionsWithMidwayReloadVerifyPublicVsRemainingDraft(): Unit = runBlocking {
        val v1 = publishSampleThreeShopWork()
        val e0 = v1.entryIds[0]

        val draft = openOrReuseRevisionDraft(container.campusListDraftStore, OWNER_ID, v1).let { base ->
            val next = base.copy(
                merchants = base.merchants + mapOf(
                    e0 to base.merchants.getValue(e0).copy(ruleNote = "第一批改动"),
                    "local-added-shop" to RulePackMerchant(
                        name = "新开粉店",
                        supplyMode = SupplyMode.ON_SITE.code,
                        pickupPoints = listOf("南门"),
                        ruleNote = "现煮",
                    ),
                ),
                recommendations = base.recommendations + ListRecommendation(
                    id = "rec-2",
                    kind = "PLACE",
                    name = "三食堂",
                    reason = "干净",
                ),
            )
            container.campusListDraftStore.save(next)
            next
        }

        // Partial submit #1: submit shop 0 edit + added shop (keep rec-2 in draft)
        val sel1 = PartialSubmissionSelection(
            addedKeys = setOf(PartialChangeKeys.merchantAdded("local-added-shop")),
            modifiedKeys = setOf(PartialChangeKeys.merchantModified(e0)),
        )
        val firstOutcome = submitPartialRevision(
            authorAccount = container.authorAccount,
            draftStore = container.campusListDraftStore,
            owner = OWNER_ID,
            nickname = "作者甲",
            baseWork = v1,
            draft = draft,
            selection = sel1,
        ) as PartialSubmitOutcome.Published
        assertThat(firstOutcome.updatedWork.contentVersion).isEqualTo(2)
        assertThat(firstOutcome.updatedWork.entryIds).hasSize(4)
        assertThat(firstOutcome.updatedWork.content.recommendations.map { it.id }).containsExactly("rec-1")

        // Simulate app restart / reload with a fresh CampusListDraftStore pointing to the same directory
        val reloadedDraftStore = CampusListDraftStore(draftsDir)
        val reloadedV2 = container.authorAccount.works(OWNER_ID).single { it.id == v1.id }
        val reloadedDraft = findRevisionDraft(reloadedDraftStore.list(), OWNER_ID, v1.id, reloadedV2.contentVersion)
        assertThat(reloadedDraft).isNotNull()
        assertThat(reloadedDraft!!.id).isEqualTo(draft.id)
        // Newly added shop now has its server-assigned entryId and is NOT re-applied
        val assignedNewEntryId = reloadedV2.entryIds[3]
        assertThat(reloadedDraft.entryIds["local-added-shop"]).isEqualTo(assignedNewEntryId)

        val midwayDiff = computePartialRevisionDiff(reloadedV2, reloadedDraft)
        assertThat(midwayDiff.totalChangeCount).isEqualTo(1)
        assertThat(midwayDiff.added.map { it.changeKey }).containsExactly(PartialChangeKeys.recommendationAdded("rec-2"))

        // Partial submit #2: submit remaining rec-2 -> draft clears completely
        val sel2 = PartialSubmissionSelection(
            addedKeys = setOf(PartialChangeKeys.recommendationAdded("rec-2")),
        )
        val secondOutcome = submitPartialRevision(
            authorAccount = container.authorAccount,
            draftStore = reloadedDraftStore,
            owner = OWNER_ID,
            nickname = "作者甲",
            baseWork = reloadedV2,
            draft = reloadedDraft,
            selection = sel2,
        ) as PartialSubmitOutcome.Published

        assertThat(secondOutcome.updatedWork.contentVersion).isEqualTo(3)
        assertThat(secondOutcome.updatedWork.content.recommendations.map { it.id }).containsExactly("rec-1", "rec-2")
        assertThat(secondOutcome.rebase.draftCleared).isTrue()
        assertThat(reloadedDraftStore.list().filter { it.id == draft.id }).isEmpty()
    }

    @Test
    fun safetyOnFailureCancelReviewRejectionAndBaseVersionConflictPreservesDraftAndLiveVersion(): Unit = runBlocking {
        val v1 = publishSampleThreeShopWork()
        val e0 = v1.entryIds[0]
        val e1 = v1.entryIds[1]

        val draft = openOrReuseRevisionDraft(container.campusListDraftStore, OWNER_ID, v1).let { base ->
            val next = base.copy(
                name = "改名触发审核",
                merchants = base.merchants + (e0 to base.merchants.getValue(e0).copy(ruleNote = "草稿修改")),
            )
            container.campusListDraftStore.save(next)
            next
        }

        // 1. Failure (400 validation error) keeps both local draft and live v1 intact
        fakeService.rejectSubmit = CampusServiceError(400, "invalid_content", "note", "contact_or_link")
        val failOutcome = submitPartialRevision(
            authorAccount = container.authorAccount,
            draftStore = container.campusListDraftStore,
            owner = OWNER_ID,
            nickname = "作者甲",
            baseWork = v1,
            draft = draft,
            selection = PartialSubmissionSelection(modifiedKeys = setOf(PartialChangeKeys.merchantModified(e0))),
        )
        assertThat(failOutcome).isInstanceOf(PartialSubmitOutcome.Failed::class.java)
        assertThat(container.campusListDraftStore.list().single { it.id == draft.id }).isEqualTo(draft)
        assertThat(fakeService.liveWork(v1.id).contentVersion).isEqualTo(1)
        fakeService.rejectSubmit = null

        // 2. Review rejection: metadata change goes pending -> returned; live v1 AND local draft stay intact
        val pendingOutcome = submitPartialRevision(
            authorAccount = container.authorAccount,
            draftStore = container.campusListDraftStore,
            owner = OWNER_ID,
            nickname = "作者甲",
            baseWork = v1,
            draft = draft,
            selection = PartialSubmissionSelection(metadataFields = setOf(PartialMetadataField.NAME)),
        )
        assertThat(pendingOutcome).isInstanceOf(PartialSubmitOutcome.PendingReview::class.java)
        assertThat(container.campusListDraftStore.list().single { it.id == draft.id }).isEqualTo(draft)

        fakeService.returnPending(v1.id, "标题需更具体")
        assertThat(fakeService.liveWork(v1.id).content.name).isEqualTo("北区午餐清单")
        assertThat(container.campusListDraftStore.list().single { it.id == draft.id }).isEqualTo(draft)

        // 3. Base-version conflict: remote advances to v2, stale v1 draft must NOT silently overwrite
        val freshDraft = v1.correction(OWNER_ID).let { base ->
            base.copy(merchants = base.merchants + (e1 to base.merchants.getValue(e1).copy(ruleNote = "线上新版本")))
        }
        val v2 = container.authorAccount.submitPartial(
            OWNER_ID,
            buildPartialSubmission(
                v1,
                freshDraft,
                PartialSubmissionSelection(modifiedKeys = setOf(PartialChangeKeys.merchantModified(e1))),
            ),
        )
        assertThat(v2.contentVersion).isEqualTo(2)

        // Client-side stale base check
        val conflict1 = submitPartialRevision(
            authorAccount = container.authorAccount,
            draftStore = container.campusListDraftStore,
            owner = OWNER_ID,
            nickname = "作者甲",
            baseWork = v2,
            draft = draft,
            selection = PartialSubmissionSelection(modifiedKeys = setOf(PartialChangeKeys.merchantModified(e0))),
        )
        assertThat(conflict1).isInstanceOf(PartialSubmitOutcome.Conflict::class.java)
        assertThat(container.campusListDraftStore.list().single { it.id == draft.id }).isEqualTo(draft)
        assertThat(fakeService.liveWork(v1.id).content.merchants[1].ruleNote).isEqualTo("线上新版本")

        // Server-side 409 stale rejection (when caller still holds stale v1 object)
        val conflict2 = submitPartialRevision(
            authorAccount = container.authorAccount,
            draftStore = container.campusListDraftStore,
            owner = OWNER_ID,
            nickname = "作者甲",
            baseWork = v1,
            draft = draft,
            selection = PartialSubmissionSelection(modifiedKeys = setOf(PartialChangeKeys.merchantModified(e0))),
        )
        assertThat(conflict2).isInstanceOf(PartialSubmitOutcome.Conflict::class.java)
        assertThat(container.campusListDraftStore.list().single { it.id == draft.id }).isEqualTo(draft)
        assertThat(fakeService.liveWork(v1.id).contentVersion).isEqualTo(2)
    }

    private suspend fun publishSampleThreeShopWork(): AuthorWork {
        val draft = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "北区午餐清单",
            author = "作者甲",
            note = "工作日更新",
            merchants = linkedMapOf(
                "m0" to RulePackMerchant(
                    name = "饭团铺",
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                    pickupPoints = listOf("北门"),
                    ruleNote = "11点截单",
                ),
                "m1" to RulePackMerchant(
                    name = "轻食屋",
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                    pickupPoints = listOf("东门"),
                    ruleNote = "10点半截单",
                ),
                "m2" to RulePackMerchant(
                    name = "老面馆",
                    supplyMode = SupplyMode.ON_SITE.code,
                    pickupPoints = listOf("二食堂"),
                    ruleNote = "午市营业",
                ),
            ),
            school = "示例大学",
            campus = "北区",
            owner = OWNER_ID,
            themes = listOf("快餐"),
            recommendations = listOf(ListRecommendation(id = "rec-1", name = "招牌豆花", reason = "微甜")),
            hasRevisionDetails = true,
        )
        val submitted = container.authorAccount.submit(OWNER_ID, draft, draft.forReview("作者甲"))
        val approved = fakeService.approvePending(submitted.id)
        container.campusRuleSyncService.recordSubmittedWork(OWNER_ID, draft, approved)
        return approved
    }

    private suspend fun publishWork(name: String, merchantIds: List<String>): AuthorWork {
        val catalog = container.backupService.rulePackCatalog()
        val chosen = merchantIds.toSet()
        val points = catalog.choices.filter { it.id in chosen }.associate { it.id to it.availablePoints.toSet() }
        val selected = catalog.selectedMerchants(chosen, points, emptyMap(), emptyMap())
        val draft = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = name,
            author = "作者甲",
            note = "测试清单",
            merchants = selected,
            school = "测试大学",
            campus = "东校区",
            owner = OWNER_ID,
            hasRevisionDetails = true,
        )
        val submitted = container.authorAccount.submit(OWNER_ID, draft, draft.forReview("作者甲"))
        val approved = fakeService.approvePending(submitted.id)
        container.campusRuleSyncService.recordSubmittedWork(OWNER_ID, draft, approved)
        return approved
    }

    private fun lunchRule(id: String = "w-lunch", cutoffMinute: Int) = BookingWindowRule(
        id = id,
        slot = CampusMealSlot.LUNCH,
        repeat = BookingRepeat.DAILY,
        openMinuteOfDay = 9 * 60,
        cutoffMinuteOfDay = cutoffMinute,
        pickupMinuteOfDay = 12 * 60,
    )

    companion object {
        private const val OWNER_ID = "author-1"
    }
}

private class InMemoryPartialWorksService : CampusListService {
    private val wire = Json { ignoreUnknownKeys = true }
    private var nextWorkId = 1
    private var nextEntrySeq = 1
    private val latest = linkedMapOf<String, AuthorWork>()
    private val published = linkedMapOf<String, AuthorWork>()
    var rejectSubmit: CampusServiceError? = null

    fun approvePending(workId: String): AuthorWork {
        val current = latest.getValue(workId)
        val next = current.copy(status = "published", reason = "", contentVersion = current.contentVersion + 1)
        latest[workId] = next
        published[workId] = next
        return next
    }

    fun returnPending(workId: String, reason: String): AuthorWork {
        val current = latest.getValue(workId)
        val next = current.copy(status = "returned", reason = reason)
        latest[workId] = next
        return next
    }

    fun liveWork(workId: String): AuthorWork = published.getValue(workId)

    override suspend fun post(path: String, body: JsonObject, token: String?): JsonObject = when (path) {
        "auth/login" -> buildJsonObject {
            put("id", "author-1")
            put("nickname", "作者甲")
            put("token", "tok-1")
        }
        "works/mine" -> buildJsonObject {
            put("works", wire.encodeToJsonElement(latest.values.toList()))
        }
        "works/submit" -> {
            rejectSubmit?.let { throw it }
            val content = wire.decodeFromJsonElement(Submission.serializer(), body.getValue("content"))
            val workId = body["id"]?.jsonPrimitive?.content
            val result = if (workId == null) {
                val id = "work-${nextWorkId++}"
                val entries = content.merchants.indices.map { "${id}_e${nextEntrySeq++}" }
                AuthorWork(id, "pending", "", 0, content, entries).also { latest[id] = it }
            } else {
                val existing = latest.getValue(workId)
                val base = published[workId]
                val incomingEntries = body["entryIds"]?.jsonArray?.map { el ->
                    if (el is JsonPrimitive && el.isString) el.content else "${workId}_new_${nextEntrySeq++}"
                } ?: existing.entryIds
                if (base == null) {
                    existing.copy(status = "pending", content = content, entryIds = incomingEntries).also { latest[workId] = it }
                } else {
                    if (body["baseVersion"]?.jsonPrimitive?.int != existing.contentVersion || existing.status !in setOf("published", "returned")) {
                        throw CampusServiceError(409, "stale")
                    }
                    val needsReview = requiresReview(base, content, incomingEntries)
                    if (needsReview) {
                        existing.copy(status = "pending", reason = "", content = content, entryIds = incomingEntries)
                            .also { latest[workId] = it }
                    } else {
                        val next = existing.copy(
                            status = "published",
                            reason = "",
                            contentVersion = existing.contentVersion + 1,
                            content = content,
                            entryIds = incomingEntries,
                        )
                        latest[workId] = next
                        published[workId] = next
                        next
                    }
                }
            }
            wire.encodeToJsonElement(result).jsonObject
        }
        else -> error("Unexpected path: $path")
    }

    private fun requiresReview(previous: AuthorWork, content: Submission, entryIds: List<String>): Boolean {
        val before = previous.entryIds.zip(previous.content.merchants).toMap()
        val after = entryIds.zip(content.merchants).toMap()
        if (after.any { (key, merchant) -> merchant.contacts != before[key]?.contacts.orEmpty() }) return true
        val changed = (before.keys + after.keys).count { key -> before[key] != after[key] }
        return changed >= 10 ||
            previous.content.school != content.school ||
            previous.content.campus != content.campus ||
            previous.content.name != content.name ||
            previous.content.author != content.author ||
            previous.content.note != content.note ||
            previous.content.scopeKind != content.scopeKind ||
            previous.content.scopeTargets != content.scopeTargets ||
            previous.content.region != content.region
    }
}
