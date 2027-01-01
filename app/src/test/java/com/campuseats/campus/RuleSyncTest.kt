package com.campuseats.campus

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.SourceSmartConfigApplier
import com.campuseats.capture.SourceSmartConfigPlan
import com.campuseats.capture.SourceSuggestion
import com.campuseats.core.AppContainer
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.SuspectedRuleCandidate
import com.campuseats.storage.SuspectedRuleCategory
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
class RuleSyncTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var container: AppContainer
    private lateinit var fakeService: FakeAuthorWorksService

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
        fakeService = FakeAuthorWorksService()
        container = AppContainer(
            clock = clock,
            database = db,
            preferencesRepository = prefs,
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = fakeService,
            authorTokenStore = FakeSecretStore(),
            campusDraftsDir = tempFolder.newFolder("drafts"),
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
    fun allShareableFieldsProduceDiffsWhilePrivateBindingAndAiAuthAreExcluded() = runBlocking {
        val north = container.pickupPointRepository.upsert(PickupPointDraft(name = "北门"))
        val south = container.pickupPointRepository.upsert(PickupPointDraft(name = "南门"))
        val created = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "老张轻食",
                aliases = listOf("老张"),
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                ruleNote = "工作日开团",
                bookingWindowRules = listOf(lunchRule(cutoffMinute = 11 * 60)),
                channels = emptyList(),
            ),
        )
        val merchantId = created.merchant.id
        container.merchantRepository.replaceDefaultPickupPointIds(merchantId, listOf(north.id))
        val source = container.watchSourceRepository.save(
            merchantId = merchantId,
            sourceName = "东区团餐一群",
            sourceType = WatchSourceType.GROUP_CHAT,
        )
        val contact = MerchantContact(merchantId = merchantId, wechatId = "laozhang_v1", joinInstructions = "备注东区")
        container.merchantContactRepository.save(contact)

        val publishedWork = publishWorkFromLocal("东区午餐清单", listOf(merchantId), includeContacts = true)
        assertThat(container.campusRuleSyncService.pendingDiffs(OWNER_ID)).isEmpty()

        // 1. Non-shareable edits: private note, stance, archive, AI auth, actual group name, sender list,
        // binding another default group without custom rules, and suspected rules must produce ZERO diffs & ZERO hints.
        val currentProfile = container.merchantRepository.getMerchant(merchantId)!!
        container.merchantRepository.updateMerchant(
            MerchantDraft(
                id = merchantId,
                name = currentProfile.merchant.name,
                aliases = currentProfile.merchant.aliases,
                supplyMode = currentProfile.merchant.supplyMode,
                stance = MerchantStance.FAVORITE,
                notes = "我个人觉得鸡胸肉偏咸",
                noteUrl = "https://private.example/note",
                ruleNote = currentProfile.merchant.ruleNote,
                bookingWindowRules = currentProfile.merchant.bookingWindowRules,
                channels = emptyList(),
            ),
        )
        container.watchSourceRepository.updateTriggerConfig(
            id = source.id,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.AI_HOSTED,
            triggerAtAll = false,
            triggerSenders = listOf("群主小王"),
            triggerAttachments = emptyList(),
            triggerKeywords = emptyList(),
        )
        container.watchSourceRepository.save(
            merchantId = merchantId,
            sourceName = "东区团餐二群",
            sourceType = WatchSourceType.GROUP_CHAT,
        )
        container.merchantSuspectedRuleRepository.mergeCandidates(
            merchantId,
            listOf(SuspectedRuleCandidate(SuspectedRuleCategory.OPEN_CUTOFF_PACE, "周五常休")),
        )

        assertThat(container.campusRuleSyncService.evaluateLocalChanges(OWNER_ID)).isNull()
        assertThat(container.campusRuleSyncService.pendingDiffs(OWNER_ID)).isEmpty()

        // 2. Shareable edits across every required category:
        // booking window, pickup points, ruleNote, open/stop/block keywords, triggers, contacts.
        container.merchantRepository.updateBookingWindowRules(merchantId, listOf(lunchRule(cutoffMinute = 10 * 60 + 30)))
        container.merchantRepository.replaceDefaultPickupPointIds(merchantId, listOf(north.id, south.id))
        container.merchantRepository.updateRuleNote(merchantId, "周二至周五开团")
        val resolvedWords = container.watchSourceRepository.listForMerchant(merchantId)
            .first { it.id == source.id }.keywordList
            .addWord(LocalKeywordCategory.OPEN, "今日接龙")
            .addWord(LocalKeywordCategory.STOP, "满单啦")
            .addWord(LocalKeywordCategory.BLOCK, "拼单广告")
        container.watchSourceRepository.updateKeywordList(source.id, resolvedWords)
        container.watchSourceRepository.updateTriggerConfig(
            id = source.id,
            triggerMode = TriggerMode.CONDITIONAL,
            parseMode = ParseMode.AI_HOSTED,
            triggerAtAll = true,
            triggerSenders = listOf("群主小王"),
            triggerAttachments = listOf(TriggerAttachmentKind.MINI_PROGRAM),
            triggerKeywords = resolvedWords.open,
        )
        container.merchantContactRepository.save(contact.copy(wechatId = "laozhang_v2"))

        val hint = container.campusRuleSyncService.evaluateLocalChanges(OWNER_ID)
        assertThat(hint).isNotNull()
        assertThat(hint!!.affectedWorkCount).isEqualTo(1)

        val diffs = container.campusRuleSyncService.pendingDiffs(OWNER_ID)
        assertThat(diffs).hasSize(1)
        assertThat(diffs.single().work.id).isEqualTo(publishedWork.id)
        val fieldDiffs = diffs.single().merchants.single().fields.associateBy { it.field }
        assertThat(fieldDiffs.keys).containsAtLeast(
            ShareableField.BOOKING_WINDOWS,
            ShareableField.PICKUP_POINTS,
            ShareableField.RULE_NOTE,
            ShareableField.OPEN_KEYWORDS,
            ShareableField.STOP_KEYWORDS,
            ShareableField.BLOCK_KEYWORDS,
            ShareableField.TRIGGER_CONDITIONS,
            ShareableField.CONTACTS,
        )
        assertThat(fieldDiffs.getValue(ShareableField.BOOKING_WINDOWS).originalValue).contains("11:00")
        assertThat(fieldDiffs.getValue(ShareableField.BOOKING_WINDOWS).currentValue).contains("10:30")
        assertThat(fieldDiffs.getValue(ShareableField.PICKUP_POINTS).originalValue).contains("北门")
        assertThat(fieldDiffs.getValue(ShareableField.PICKUP_POINTS).currentValue).contains("南门")
        assertThat(fieldDiffs.getValue(ShareableField.RULE_NOTE).originalValue).isEqualTo("工作日开团")
        assertThat(fieldDiffs.getValue(ShareableField.RULE_NOTE).currentValue).isEqualTo("周二至周五开团")
        assertThat(fieldDiffs.getValue(ShareableField.OPEN_KEYWORDS).currentValue).contains("今日接龙")
        assertThat(fieldDiffs.getValue(ShareableField.STOP_KEYWORDS).currentValue).contains("满单啦")
        assertThat(fieldDiffs.getValue(ShareableField.BLOCK_KEYWORDS).currentValue).contains("拼单广告")
        assertThat(fieldDiffs.getValue(ShareableField.TRIGGER_CONDITIONS).currentValue).contains("@所有人")
        assertThat(fieldDiffs.getValue(ShareableField.TRIGGER_CONDITIONS).currentValue).contains("小程序")
        assertThat(fieldDiffs.getValue(ShareableField.CONTACTS).originalValue).contains("laozhang_v1")
        assertThat(fieldDiffs.getValue(ShareableField.CONTACTS).currentValue).contains("laozhang_v2")
    }

    @Test
    fun confirmedSmartConfigProducesDiffWhileAiModeOnlyAdoptionDoesNot(): Unit = runBlocking {
        val created = container.merchantRepository.createMerchant(
            MerchantDraft(name = "阿明便当", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        )
        val merchantId = created.merchant.id
        val source = container.watchSourceRepository.save(
            merchantId = merchantId,
            sourceName = "阿明便当群",
            sourceType = WatchSourceType.GROUP_CHAT,
        )
        publishWorkFromLocal("便当清单", listOf(merchantId))

        // Adopting ONLY parseMode = AI_HOSTED and sender restriction must NOT trigger sync diff.
        val aiOnlyPlan = SourceSmartConfigPlan(
            merchant = container.merchantRepository.getMerchant(merchantId)!!.merchant,
            source = container.watchSourceRepository.listForMerchant(merchantId).single(),
            bookingWindows = emptyList(),
            ruleNote = null,
            sourceSuggestion = SourceSuggestion(
                triggerMode = TriggerMode.ANY_NOTIFICATION,
                parseMode = ParseMode.AI_HOSTED,
                triggerAtAll = false,
                reason = "测试 AI 授权",
            ),
            addOpenKeywords = emptyList(),
            addBlockKeywords = emptyList(),
            addTriggerAttachments = emptyList(),
            addTriggerSenders = listOf("老板阿明"),
        )
        container.sourceSmartConfigApplier.apply(aiOnlyPlan, setOf("source", "sender:老板阿明"), aiConsent = true)
        assertThat(container.campusRuleSyncService.evaluateLocalChanges(OWNER_ID)).isNull()
        assertThat(container.campusRuleSyncService.pendingDiffs(OWNER_ID)).isEmpty()

        // Adopting shareable smart config (booking window + ruleNote + open/block keywords + @all + image) DOES trigger diff.
        val smartWindow = lunchRule(id = "smart-lunch", cutoffMinute = 10 * 60 + 20)
        val shareablePlan = SourceSmartConfigPlan(
            merchant = container.merchantRepository.getMerchant(merchantId)!!.merchant,
            source = container.watchSourceRepository.listForMerchant(merchantId).single(),
            bookingWindows = listOf(smartWindow),
            ruleNote = "十点二十截单",
            sourceSuggestion = SourceSuggestion(
                triggerMode = TriggerMode.CONDITIONAL,
                parseMode = ParseMode.AI_HOSTED,
                triggerAtAll = true,
                reason = "群内 @所有人 发团",
            ),
            addOpenKeywords = listOf("开团接龙"),
            addBlockKeywords = listOf("闲聊"),
            addTriggerAttachments = listOf(TriggerAttachmentKind.IMAGE),
            addTriggerSenders = emptyList(),
        )
        container.sourceSmartConfigApplier.apply(
            shareablePlan,
            setOf("smart-lunch", "note", "source", "open:开团接龙", "block:闲聊", "attach:IMAGE"),
            aiConsent = true,
        )

        val hint = container.campusRuleSyncService.evaluateLocalChanges(OWNER_ID)
        assertThat(hint?.affectedWorkCount).isEqualTo(1)
        val fields = container.campusRuleSyncService.pendingDiffs(OWNER_ID)
            .single().merchants.single().fields.map { it.field }
        assertThat(fields).containsAtLeast(
            ShareableField.BOOKING_WINDOWS,
            ShareableField.RULE_NOTE,
            ShareableField.OPEN_KEYWORDS,
            ShareableField.BLOCK_KEYWORDS,
            ShareableField.TRIGGER_CONDITIONS,
        )
    }

    @Test
    fun repeatedEditsShowNetEffectiveDiffAndRevertingClearsDiff() = runBlocking {
        val created = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "南门沙拉",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                bookingWindowRules = listOf(lunchRule(cutoffMinute = 11 * 60)),
                channels = emptyList(),
            ),
        )
        val merchantId = created.merchant.id
        publishWorkFromLocal("轻食清单", listOf(merchantId))

        // Repeated edits: 11:00 -> 10:50 -> 10:25
        container.merchantRepository.updateBookingWindowRules(merchantId, listOf(lunchRule(cutoffMinute = 10 * 60 + 50)))
        assertThat(container.campusRuleSyncService.evaluateLocalChanges(OWNER_ID)?.affectedWorkCount).isEqualTo(1)
        container.merchantRepository.updateBookingWindowRules(merchantId, listOf(lunchRule(cutoffMinute = 10 * 60 + 25)))
        assertThat(container.campusRuleSyncService.evaluateLocalChanges(OWNER_ID)?.affectedWorkCount).isEqualTo(1)

        val diffs = container.campusRuleSyncService.pendingDiffs(OWNER_ID)
        val windowDiff = diffs.single().merchants.single().fields.single()
        assertThat(windowDiff.field).isEqualTo(ShareableField.BOOKING_WINDOWS)
        assertThat(windowDiff.originalValue).contains("11:00")
        assertThat(windowDiff.currentValue).contains("10:25")
        assertThat(windowDiff.currentValue).doesNotContain("10:50")

        // Reverting back to 11:00 clears the diff completely.
        container.merchantRepository.updateBookingWindowRules(merchantId, listOf(lunchRule(cutoffMinute = 11 * 60)))
        assertThat(container.campusRuleSyncService.pendingDiffs(OWNER_ID)).isEmpty()
    }

    @Test
    fun twentyMerchantsAndThreeWorksSelectiveFieldSyncPreservesUnselectedAndOnlineVersions() = runBlocking {
        val merchantIds = (1..20).map { index ->
            val created = container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "商家$index",
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    bookingWindowRules = listOf(lunchRule(cutoffMinute = 11 * 60)),
                    channels = emptyList(),
                ),
            )
            container.watchSourceRepository.save(
                merchantId = created.merchant.id,
                sourceName = "群$index",
                sourceType = WatchSourceType.GROUP_CHAT,
            )
            created.merchant.id
        }
        val sharedMerchantId = merchantIds.first()
        val work1 = publishWorkFromLocal("东区清单", listOf(sharedMerchantId) + merchantIds.subList(1, 10))
        val work2 = publishWorkFromLocal("午餐合集", listOf(sharedMerchantId) + merchantIds.subList(10, 15))
        val work3 = publishWorkFromLocal("全校清单", listOf(sharedMerchantId) + merchantIds.subList(15, 20))

        // Edit all 20 merchants consecutively: change cutoff to 10:30 and add block keywords.
        for ((index, merchantId) in merchantIds.withIndex()) {
            container.merchantRepository.updateBookingWindowRules(
                merchantId,
                listOf(lunchRule(cutoffMinute = 10 * 60 + 30)),
            )
            val source = container.watchSourceRepository.listForMerchant(merchantId).single()
            val updatedWords = source.keywordList.addWord(LocalKeywordCategory.BLOCK, "广告$index")
            container.watchSourceRepository.updateKeywordList(source.id, updatedWords)
            val hint = container.campusRuleSyncService.evaluateLocalChanges(OWNER_ID)
            assertThat(hint).isNotNull()
            assertThat(hint!!.affectedWorkCount).isEqualTo(if (merchantId == sharedMerchantId) 3 else 1)
        }

        // Before explicit submission, all 3 online works must remain at v1 with original 11:00 cutoff.
        assertThat(fakeService.currentVersion(work1.id)).isEqualTo(1)
        assertThat(fakeService.currentVersion(work2.id)).isEqualTo(1)
        assertThat(fakeService.currentVersion(work3.id)).isEqualTo(1)

        val pending = container.campusRuleSyncService.pendingDiffs(OWNER_ID).associateBy { it.work.id }
        assertThat(pending.keys).containsExactly(work1.id, work2.id, work3.id)

        val entry1 = pending.getValue(work1.id).merchants.first { it.localMerchantId == sharedMerchantId }.entryId
        val entry2 = pending.getValue(work2.id).merchants.first { it.localMerchantId == sharedMerchantId }.entryId
        val entry3 = pending.getValue(work3.id).merchants.first { it.localMerchantId == sharedMerchantId }.entryId

        // Stage ONLY sharedMerchant's BOOKING_WINDOWS into work1 and work2 (leave keywords & work3 unselected).
        val stagedDrafts = container.campusRuleSyncService.stageIntoDrafts(
            OWNER_ID,
            setOf(
                SyncSelectionKey(work1.id, entry1, ShareableField.BOOKING_WINDOWS),
                SyncSelectionKey(work2.id, entry2, ShareableField.BOOKING_WINDOWS),
            ),
        )
        assertThat(stagedDrafts).hasSize(2)
        // Staging into drafts must NOT publish online!
        assertThat(fakeService.currentVersion(work1.id)).isEqualTo(1)
        assertThat(fakeService.currentVersion(work2.id)).isEqualTo(1)
        assertThat(fakeService.currentVersion(work3.id)).isEqualTo(1)

        // Review staged works and submit both explicitly.
        val reviews = container.campusRuleSyncService.stagedWorkReviews(OWNER_ID)
        assertThat(reviews).hasSize(2)
        assertThat(reviews.all { !it.requiresManualReview && it.canSubmitNow }).isTrue()

        val results = container.campusRuleSyncService.submitStagedWorks(
            owner = OWNER_ID,
            nickname = "作者甲",
            draftIds = reviews.map { it.draft.id }.toSet(),
        )
        assertThat(results.map { it.outcome }).containsExactly(
            BatchSubmitItemResult.Outcome.PUBLISHED,
            BatchSubmitItemResult.Outcome.PUBLISHED,
        )

        // Work 1 & Work 2 updated to v2 with 10:30 cutoff, but NO block keywords added!
        for (id in listOf(work1.id, work2.id)) {
            assertThat(fakeService.currentVersion(id)).isEqualTo(2)
            val publishedShared = fakeService.liveWork(id).content.merchants.first()
            assertThat(publishedShared.bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(10 * 60 + 30)
            assertThat(publishedShared.groupTemplates.flatMap { it.block }).isEmpty()
        }
        // Work 3 untouched at v1 with original 11:00 cutoff and empty block keywords!
        assertThat(fakeService.currentVersion(work3.id)).isEqualTo(1)
        val work3Shared = fakeService.liveWork(work3.id).content.merchants.first()
        assertThat(work3Shared.bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(11 * 60)
        assertThat(work3Shared.groupTemplates.flatMap { it.block }).isEmpty()

        // Skip work3's cutoff diff -> local merchant still keeps 10:30, work3 stays v1, skipped diff disappears.
        container.campusRuleSyncService.skipDiffs(
            OWNER_ID,
            setOf(SyncSelectionKey(work3.id, entry3, ShareableField.BOOKING_WINDOWS)),
        )
        assertThat(
            container.merchantRepository.getMerchant(sharedMerchantId)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay,
        ).isEqualTo(10 * 60 + 30)
        val afterSkip = container.campusRuleSyncService.pendingDiffs(OWNER_ID).associateBy { it.work.id }
        val work3SharedFields = afterSkip.getValue(work3.id).merchants
            .first { it.localMerchantId == sharedMerchantId }.fields.map { it.field }
        assertThat(work3SharedFields).doesNotContain(ShareableField.BOOKING_WINDOWS)
        assertThat(work3SharedFields).contains(ShareableField.BLOCK_KEYWORDS)
    }

    @Test
    fun batchSubmissionRespectsPerWorkReviewRulesAndPreservesUnchangedPublishedContacts(): Unit = runBlocking {
        val m1 = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "早点铺",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                bookingWindowRules = listOf(lunchRule(cutoffMinute = 11 * 60)),
                channels = emptyList(),
            ),
        ).merchant.id
        val existingContact = MerchantContact(merchantId = m1, wechatId = "boss_keep")
        container.merchantContactRepository.save(existingContact)

        val workOrdinary = publishWorkFromLocal("普通修订清单", listOf(m1), includeContacts = true)
        val workContact = publishWorkFromLocal("联系方式变动清单", listOf(m1), includeContacts = true)

        // Update both cutoff time and contact.
        container.merchantRepository.updateBookingWindowRules(m1, listOf(lunchRule(cutoffMinute = 10 * 60 + 40)))
        val newContact = MerchantContact(merchantId = m1, wechatId = "boss_new")
        container.merchantContactRepository.save(newContact)

        val pending = container.campusRuleSyncService.pendingDiffs(OWNER_ID).associateBy { it.work.id }
        val entryOrd = pending.getValue(workOrdinary.id).merchants.single().entryId
        val entryCon = pending.getValue(workContact.id).merchants.single().entryId

        // Stage ONLY booking window for workOrdinary; stage BOTH booking window and contacts for workContact.
        container.campusRuleSyncService.stageIntoDrafts(
            OWNER_ID,
            setOf(
                SyncSelectionKey(workOrdinary.id, entryOrd, ShareableField.BOOKING_WINDOWS),
                SyncSelectionKey(workContact.id, entryCon, ShareableField.BOOKING_WINDOWS),
                SyncSelectionKey(workContact.id, entryCon, ShareableField.CONTACTS),
            ),
        )
        val reviews = container.campusRuleSyncService.stagedWorkReviews(OWNER_ID).associateBy { it.work.id }
        assertThat(reviews.getValue(workOrdinary.id).requiresManualReview).isFalse()
        assertThat(reviews.getValue(workContact.id).requiresManualReview).isTrue()

        val contactDraft = reviews.getValue(workContact.id).draft
        val confirmed = mapOf(
            contactDraft.id to mapOf(
                0 to setOf(
                    RulePackContact(wechatId = "boss_keep"),
                    RulePackContact(wechatId = "boss_new"),
                ),
            ),
        )
        val results = container.campusRuleSyncService.submitStagedWorks(
            owner = OWNER_ID,
            nickname = "作者甲",
            draftIds = reviews.values.map { it.draft.id }.toSet(),
            confirmedContacts = confirmed,
        ).associateBy { it.workId }

        // workOrdinary auto-published v2 AND preserved its existing boss_keep contact!
        assertThat(results.getValue(workOrdinary.id).outcome).isEqualTo(BatchSubmitItemResult.Outcome.PUBLISHED)
        assertThat(fakeService.currentVersion(workOrdinary.id)).isEqualTo(2)
        assertThat(fakeService.liveWork(workOrdinary.id).content.merchants.single().contacts)
            .containsExactly(RulePackContact(wechatId = "boss_keep"))

        // workContact entered manual review (pending), keeping its online release at v1!
        assertThat(results.getValue(workContact.id).outcome).isEqualTo(BatchSubmitItemResult.Outcome.PENDING_REVIEW)
        assertThat(fakeService.currentVersion(workContact.id)).isEqualTo(1)
        assertThat(fakeService.latestWork(workContact.id).status).isEqualTo("pending")
        assertThat(fakeService.latestWork(workContact.id).content.merchants.single().contacts)
            .containsExactly(RulePackContact(wechatId = "boss_keep"), RulePackContact(wechatId = "boss_new"))
    }

    @Test
    fun omittedContactsRemainInRebasedDraftUntilConfirmed(): Unit = runBlocking {
        val id = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "小店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                bookingWindowRules = listOf(lunchRule(cutoffMinute = 660)), channels = emptyList(),
            ),
        ).merchant.id
        val work = publishWorkFromLocal("午餐", listOf(id))
        val entry = work.entryIds.single()
        val sync = container.campusRuleSyncService
        container.merchantRepository.updateBookingWindowRules(id, listOf(lunchRule(cutoffMinute = 620)))
        container.merchantContactRepository.save(MerchantContact(merchantId = id, wechatId = "boss_new"))
        val draft = sync.stageIntoDrafts(OWNER_ID, setOf(
            SyncSelectionKey(work.id, entry, ShareableField.BOOKING_WINDOWS),
            SyncSelectionKey(work.id, entry, ShareableField.CONTACTS),
        )).single()
        val result = sync.submitStagedWorks(OWNER_ID, "作者甲", setOf(draft.id)).single()
        assertThat(result.outcome).isEqualTo(BatchSubmitItemResult.Outcome.PUBLISHED)
        val live = fakeService.liveWork(work.id)
        assertThat(live.content.merchants.single().contacts).isEmpty()
        assertThat(live.content.merchants.single().bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(620)
        val disk = com.campuseats.storage.backup.CampusListDraftStore(java.io.File(tempFolder.root, "drafts"))
        val reopened = disk.list().single()
        val contact = RulePackContact(wechatId = "boss_new")
        assertThat(reopened.id).isEqualTo(draft.id)
        assertThat(reopened.baseVersion).isEqualTo(2)
        assertThat(reopened.entryIds[id]).isEqualTo(entry)
        assertThat(reopened.merchants.getValue(id).contacts).containsExactly(contact)
        assertThat(sync.stagedWorkReviews(OWNER_ID).single().canSubmitNow).isTrue()
        val confirmed = sync.submitStagedWorks(
            OWNER_ID, "作者甲", setOf(draft.id), mapOf(draft.id to mapOf(0 to setOf(contact))),
        ).single()
        assertThat(confirmed.outcome).isEqualTo(BatchSubmitItemResult.Outcome.PENDING_REVIEW)
        assertThat(disk.list()).isEmpty()
    }

    @Test
    fun rejectedSubmissionReportsServerFieldAndDetail() = runBlocking {
        val merchantId = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "早茶",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        ).merchant.id
        val work = publishWorkFromLocal("校验清单", listOf(merchantId))
        container.merchantRepository.updateRuleNote(merchantId, "下午出摊")

        val pending = container.campusRuleSyncService.pendingDiffs(OWNER_ID).associateBy { it.work.id }
        val entry = pending.getValue(work.id).merchants.single().entryId
        container.campusRuleSyncService.stageIntoDrafts(
            OWNER_ID,
            setOf(SyncSelectionKey(work.id, entry, ShareableField.RULE_NOTE)),
        )
        val reviews = container.campusRuleSyncService.stagedWorkReviews(OWNER_ID)

        fakeService.rejectSubmit = CampusServiceError(
            400, "invalid_content", "merchants[0].ruleNote", "contact_or_link",
        )
        val results = container.campusRuleSyncService.submitStagedWorks(
            OWNER_ID, "作者甲", reviews.map { it.draft.id }.toSet(),
        )

        val result = results.single()
        assertThat(result.outcome).isEqualTo(BatchSubmitItemResult.Outcome.FAILED)
        assertThat(result.message).contains("「早茶」的发团规律说明")
        assertThat(result.message).contains("包含疑似联系方式、群号或外链字样")
    }

    @Test
    fun syncingOneCutoffKeepsTheSameCompleteWorkAsOrdinaryRevision() = runBlocking {
        val ids = listOf("甲", "乙").map { name ->
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = name, supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
                    bookingWindowRules = listOf(lunchRule(cutoffMinute = 660)),
                ),
            ).merchant.id
        }
        val draft = CampusListDraft(
            java.util.UUID.randomUUID().toString(), "午餐", "作者甲", "周一",
            ids.zip(listOf("甲", "乙")).associate { (id, name) ->
                id to RulePackMerchant(name, "CAMPUS_GROUP_MEAL",
                    bookingWindowRules = listOf(lunchRule(cutoffMinute = 660)))
            }, "示例大学", "北区", owner = OWNER_ID,
            themes = listOf("午餐"), cover = ListCover("ILLUSTRATION", "rice"),
            sourceWorkId = "origin", sourceVersion = 1, sourceAuthor = "林", sourceName = "出处",
            sourceEntryIds = mapOf(ids.first() to "source"),
            recommendations = listOf(
                ListRecommendation(name = "豆花", reason = "少糖"),
                ListRecommendation(name = "二食堂", kind = "PLACE"),
            ),
        )
        val submitted = container.authorAccount.submit(OWNER_ID, draft, draft.forReview("作者甲"))
        val work = fakeService.approvePending(submitted.id)
        val sync = container.campusRuleSyncService
        sync.recordSubmittedWork(OWNER_ID, draft, work)
        container.merchantRepository.updateBookingWindowRules(ids.first(), listOf(lunchRule(cutoffMinute = 630)))
        val staged = sync.stageIntoDrafts(
            OWNER_ID, setOf(SyncSelectionKey(work.id, work.entryIds.first(), ShareableField.BOOKING_WINDOWS)),
        ).single()
        val ordinary = work.correction(OWNER_ID)
        val changed = ordinary.copy(merchants = ordinary.merchants.mapValues { (id, merchant) ->
            if (id == work.entryIds.first()) merchant.copy(bookingWindowRules = listOf(lunchRule(cutoffMinute = 630)))
            else merchant
        })
        assertThat(staged.forReview("作者甲")).isEqualTo(changed.forReview("作者甲"))
        sync.submitStagedWorks(OWNER_ID, "作者甲", setOf(staged.id))
        assertThat(fakeService.liveWork(work.id).content).isEqualTo(changed.forReview("作者甲"))
    }

    @Test
    fun ordinaryAndBatchReviewsAgreeOnItemOnlyDraftChangesAndStaleBase() = runBlocking {
        val item = ListRecommendation(name = "豆花")
        val place = ListRecommendation(name = "食堂", kind = "PLACE")
        val original = CampusListDraft(
            java.util.UUID.randomUUID().toString(), "午餐", "作者甲", "", emptyMap(),
            "示例大学", "北区", recommendations = listOf(item, place),
        )
        val submitted = container.authorAccount.submit(OWNER_ID, original, original.forReview("作者甲"))
        val work = fakeService.approvePending(submitted.id)
        val sync = container.campusRuleSyncService
        sync.recordSubmittedWork(OWNER_ID, original, work)
        val draft = work.correction(OWNER_ID).copy(
            recommendations = listOf(item.copy(reason = "少糖"), ListRecommendation(name = "年糕")),
        )
        container.campusListDraftStore.save(draft)
        val review = sync.stagedWorkReviews(OWNER_ID).single()
        assertThat(review).isEqualTo(draft.revisionReview(work))
        assertThat(review.changedMerchantCount).isEqualTo(0)
        assertThat(review.changeSummary).isEqualTo("新增 1 项 · 修改 1 项 · 移除 1 项")
        sync.syncWorks(OWNER_ID, listOf(work.copy(contentVersion = 2)))
        assertThat(sync.stagedWorkReviews(OWNER_ID).single().canSubmitNow).isFalse()
        val result = sync.submitStagedWorks(OWNER_ID, "作者甲", setOf(draft.id)).single()
        assertThat(result.outcome).isEqualTo(BatchSubmitItemResult.Outcome.FAILED)
        assertThat(container.campusListDraftStore.list().single()).isEqualTo(draft)
    }

    @Test
    fun automaticSyncPublishesOnlyLinkedRulesAndRebasesLocalEdits() = runBlocking {
        val merchantId = container.merchantRepository.createMerchant(
            MerchantDraft(name = "测试面馆", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        val work = publishWorkFromLocal("面食", listOf(merchantId))
        val second = publishWorkFromLocal("大学城", listOf(merchantId))
        val revision = work.correction(OWNER_ID).copy(
            name = "本机标题",
            note = "未发布介绍",
            merchants = work.correction(OWNER_ID).merchants.mapValues { (_, merchant) ->
                merchant.copy(ruleNote = "作者单独修改")
            },
        )
        container.campusListDraftStore.save(revision)
        container.merchantContactRepository.save(MerchantContact(merchantId = merchantId, wechatId = "private_contact", sourceLabel = "其他食单"))
        container.merchantRepository.updateRuleNote(merchantId, "周末休息")
        container.watchSourceRepository.save(
            merchantId, "不公开的来源", WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(open = listOf("面条开团"), followsGlobal = emptySet()),
            triggerAtAll = true, triggerSenders = listOf("不公开的成员"),
        )
        val sync = container.campusRuleSyncService
        assertThat(sync.syncPublished("another-owner")).isEqualTo(0)
        assertThat(sync.syncPublished(OWNER_ID)).isEqualTo(2)
        for (base in listOf(work, second)) {
            val published = fakeService.liveWork(base.id)
            assertThat(published.contentVersion).isEqualTo(base.contentVersion + 1)
            assertThat(published.content.name).isEqualTo(base.content.name)
            assertThat(published.content.note).isEqualTo(base.content.note)
            val merchant = published.content.merchants.single()
            assertThat(merchant.ruleNote).isEqualTo("周末休息")
            assertThat(merchant.contacts).isEmpty()
            val template = merchant.groupTemplates.single()
            assertThat(template.triggerAtAll).isTrue()
            assertThat(template.open).contains("面条开团")
            assertThat(template.referenceName).doesNotContain("不公开")
        }
        val saved = container.campusListDraftStore.list().single()
        assertThat(saved.id).isEqualTo(revision.id)
        assertThat(saved.name).isEqualTo(revision.name)
        assertThat(saved.baseVersion).isEqualTo(work.contentVersion + 1)
        assertThat(saved.merchants.values.single().ruleNote).isEqualTo("作者单独修改")
        assertThat(saved.merchants.values.single().groupTemplates.single().triggerAtAll).isTrue()
        sync.syncWorks(OWNER_ID, listOf(work, second))
        assertThat(sync.syncPublished(OWNER_ID)).isEqualTo(0)
        container.merchantContactRepository.save(MerchantContact(merchantId = merchantId, wechatId = "private_changed", sourceLabel = "其他食单"))
        assertThat(sync.syncPublished(OWNER_ID)).isEqualTo(0)
    }

    @Test
    fun automaticSyncRetriesFailuresAndDoesNotInferLinksFromNames() = runBlocking {
        val merchantId = container.merchantRepository.createMerchant(
            MerchantDraft(name = "同名餐厅", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        val work = publishWorkFromLocal("本人食单", listOf(merchantId))
        val sync = container.campusRuleSyncService
        val sameName = work.copy(id = "other", entryIds = listOf("unlinked"))
        sync.syncWorks(OWNER_ID, listOf(work, sameName))
        container.merchantRepository.updateRuleNote(merchantId, "周一营业")
        assertThat(sync.pendingDiffs(OWNER_ID).map { it.work.id }).containsExactly(work.id)
        fakeService.rejectSubmit = CampusServiceError(503, "offline")
        assertThat(sync.syncPublished(OWNER_ID)).isEqualTo(0)
        assertThat(fakeService.currentVersion(work.id)).isEqualTo(work.contentVersion)
        fakeService.rejectSubmit = null
        assertThat(sync.syncPublished(OWNER_ID)).isEqualTo(1)
        assertThat(fakeService.liveWork(work.id).content.merchants.single().ruleNote).isEqualTo("周一营业")
        assertThat(sync.syncPublished(OWNER_ID)).isEqualTo(0)
        container.merchantRepository.updateRuleNote(merchantId, null)
        assertThat(sync.syncPublished(OWNER_ID)).isEqualTo(1)
        assertThat(fakeService.liveWork(work.id).content.merchants.single().ruleNote).isNull()
    }

    private suspend fun publishWorkFromLocal(
        name: String,
        merchantIds: List<String>,
        includeContacts: Boolean = false,
    ): AuthorWork {
        val catalog = container.backupService.rulePackCatalog()
        val chosen = merchantIds.toSet()
        val points = catalog.choices.filter { it.id in chosen }.associate { it.id to it.availablePoints.toSet() }
        val contacts = if (includeContacts) {
            catalog.choices.filter { it.id in chosen }.associate { it.id to it.availableContacts.toSet() }
        } else {
            emptyMap()
        }
        val selected = catalog.selectedMerchants(chosen, points, emptyMap(), contacts)
        val draft = CampusListDraft(
            id = java.util.UUID.randomUUID().toString(),
            name = name,
            author = "作者甲",
            note = "测试清单",
            merchants = selected,
            school = "测试大学",
            campus = "东校区",
            owner = OWNER_ID,
        )
        val selectedByIndex = if (includeContacts) {
            selected.values.mapIndexed { idx, m -> idx to m.contacts.toSet() }.toMap()
        } else {
            emptyMap()
        }
        val submitted = container.authorAccount.submit(OWNER_ID, draft, draft.forReview("作者甲", selectedByIndex))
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

private class FakeAuthorWorksService : CampusListService {
    private val wire = Json { ignoreUnknownKeys = true }
    private var nextId = 1
    private val latest = linkedMapOf<String, AuthorWork>()
    private val published = linkedMapOf<String, AuthorWork>()
    var rejectSubmit: CampusServiceError? = null

    fun approvePending(workId: String): AuthorWork {
        val current = latest.getValue(workId)
        val next = current.copy(status = "published", contentVersion = current.contentVersion + 1)
        latest[workId] = next
        published[workId] = next
        return next
    }

    fun currentVersion(workId: String): Int = published.getValue(workId).contentVersion
    fun liveWork(workId: String): AuthorWork = published.getValue(workId)
    fun latestWork(workId: String): AuthorWork = latest.getValue(workId)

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
                val id = "work-${nextId++}"
                val entries = content.merchants.indices.map { "${id}_e$it" }
                AuthorWork(id, "pending", "", 0, content, entries).also { latest[id] = it }
            } else {
                val existing = latest.getValue(workId)
                val base = published[workId]
                val incomingEntries = body["entryIds"]?.jsonArray?.mapIndexed { idx, el ->
                    if (el is JsonPrimitive && el.isString) el.content else "${workId}_new_$idx"
                } ?: existing.entryIds
                if (base == null) {
                    existing.copy(status = "pending", content = content, entryIds = incomingEntries).also { latest[workId] = it }
                } else {
                    if (body["baseVersion"]?.jsonPrimitive?.int != existing.contentVersion || existing.status !in setOf("published", "returned")) {
                        throw CampusServiceError(409, "stale")
                    }
                    val needsReview = requiresReview(base, content, incomingEntries)
                    if (needsReview) {
                        existing.copy(status = "pending", content = content, entryIds = incomingEntries).also { latest[workId] = it }
                    } else {
                        val next = existing.copy(
                            status = "published",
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
            previous.content.note != content.note
    }
}
