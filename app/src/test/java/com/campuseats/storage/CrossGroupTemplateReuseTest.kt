package com.campuseats.storage

import android.content.Context
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.DurableInboxConsumerService
import com.campuseats.capture.FakeInboxScheduler
import com.campuseats.capture.GroupBuyCaptureService
import com.campuseats.notify.NotificationCaptureOrchestrator
import com.campuseats.notify.NotificationSnapshot
import com.campuseats.parser.KeywordCategoryOverrides
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.backup.BackupService
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeOcrEngine
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CrossGroupTemplateReuseTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var globalKeywords: MutableStateFlow<StoredKeywordList?>
    private lateinit var merchants: MerchantRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var pickupPoints: PickupPointRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var leads: CaptureLeadRepository
    private lateinit var auditRepository: CaptureAuditLogRepository
    private lateinit var prefsScope: CoroutineScope
    private lateinit var preferences: UserPreferencesRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        globalKeywords = MutableStateFlow(
            StoredKeywordList(
                open = listOf("开团", "接龙"),
                stop = listOf("截单", "停接"),
                block = listOf("广告"),
            ),
        )
        merchants = MerchantRepository(database, clock)
        watchSources = WatchSourceRepository(database, clock, globalKeywords)
        pickupPoints = PickupPointRepository(database, clock)
        groupBuys = GroupBuyRepository(database, clock)
        leads = CaptureLeadRepository(database, clock, groupBuys)
        auditRepository = CaptureAuditLogRepository(database, clock)
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("cross_group_prefs")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = prefsScope,
        )
        preferences = UserPreferencesRepository(dataStore, clock)
    }

    @After
    fun tearDown() {
        prefsScope.cancel()
        database.close()
    }

    private suspend fun seedMerchant(id: String, name: String): String {
        merchants.createMerchant(
            MerchantDraft(
                id = id,
                name = name,
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        return id
    }

    private suspend fun seedTemplate(
        id: String,
        merchantId: String,
        referenceName: String,
        open: List<String> = emptyList(),
        stop: List<String> = emptyList(),
        block: List<String> = emptyList(),
        triggerAtAll: Boolean = false,
        triggerAttachments: List<TriggerAttachmentKind> = emptyList(),
    ): PublicGroupTemplateEntity {
        val entity = PublicGroupTemplateEntity(
            id = id,
            merchantId = merchantId,
            referenceName = referenceName,
            referenceKey = referenceName.lowercase(),
            triggerAtAll = triggerAtAll,
            triggerAttachments = triggerAttachments.map { it.name },
            triggerKeywords = open,
            keywordList = StoredKeywordList(
                open = open,
                stop = stop,
                block = block,
                followsGlobal = emptySet(),
            ),
        )
        database.publicGroupTemplateDao().upsertAll(listOf(entity))
        return entity
    }

    private fun snap(
        title: String,
        text: String,
        id: Int,
    ) = NotificationSnapshot(
        packageName = "com.tencent.mm",
        channelId = "message_channel_1751631527047",
        category = "msg",
        title = title,
        text = text,
        expandedText = null,
        key = "0|com.tencent.mm|$id|null|10001",
        tag = null,
        id = id,
        postTimeMillis = clock.nowEpochMillis(),
    )

    @Test
    fun referenceTemplate_neverCreatesWatchSource_andRejectsOtherMerchant() = runTest {
        val merchantA = seedMerchant("m-a", "老张轻食")
        val merchantB = seedMerchant("m-b", "老李沙拉")
        val templateA = seedTemplate(
            id = "tpl-a-1",
            merchantId = merchantA,
            referenceName = "老张轻食一群",
            open = listOf("秘制出锅"),
        )

        assertThat(watchSources.observeAll().first()).isEmpty()
        assertThat(watchSources.observePublicGroupTemplates(merchantA).first()).containsExactly(templateA)
        assertThat(watchSources.observePublicGroupTemplates(merchantB).first()).isEmpty()

        val sourceB = watchSources.save(merchantB, "老李八群", WatchSourceType.GROUP_CHAT)
        val applyFailure = runCatching {
            watchSources.applyPublicTemplate(sourceB.id, templateA.id, confirmTriggerExpansion = true)
        }
        assertThat(applyFailure.exceptionOrNull()).hasMessageThat().contains("不属于当前商家")

        val saveFailure = runCatching {
            watchSources.save(
                merchantId = merchantB,
                sourceName = "老李九群",
                sourceType = WatchSourceType.GROUP_CHAT,
                publicTemplateId = templateA.id,
                confirmTriggerExpansion = true,
            )
        }
        assertThat(saveFailure.exceptionOrNull()).hasMessageThat().contains("不属于所选商家")
        assertThat(watchSources.observeAll().first().map { it.sourceName }).containsExactly("老李八群")
    }

    @Test
    fun previewAndApplyToExistingGroup_preservesExclusionsSendersParseModeAndRequiresConfirmationForTriggerExpansion() = runTest {
        val merchantId = seedMerchant("m-1", "老张轻食")
        val global = StoredKeywordList(
            open = listOf("开团", "被排除开团"),
            stop = listOf("截单", "被排除停接"),
            block = listOf("广告", "被排除屏蔽"),
        )
        globalKeywords.value = global
        val groupEight = watchSources.save(
            merchantId = merchantId,
            sourceName = "老张轻食八群",
            sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = false,
            triggerSenders = listOf("八群团长"),
            triggerAttachments = emptyList(),
            parseMode = ParseMode.AI_ENHANCED,
        )
        watchSources.updateKeywordList(
            groupEight.id,
            groupEight.keywordList.copy(
                open = listOf("开团"),
                stop = listOf("截单"),
                block = listOf("广告"),
                globalExclusions = KeywordCategoryOverrides(
                    open = listOf("被排除开团"),
                    stop = listOf("被排除停接"),
                    block = listOf("被排除屏蔽"),
                ),
            ),
        )
        val template = seedTemplate(
            id = "tpl-1",
            merchantId = merchantId,
            referenceName = "老张轻食一群",
            open = listOf("被排除开团", "秘制出锅"),
            stop = listOf("被排除停接", "今日售罄"),
            block = listOf("被排除屏蔽", "集赞抽奖"),
            triggerAtAll = true,
            triggerAttachments = listOf(TriggerAttachmentKind.MINI_PROGRAM, TriggerAttachmentKind.IMAGE),
        )

        val preview = watchSources.previewPublicTemplateForSource(groupEight.id, template.id, global)
        assertThat(preview.openAdditions).containsExactly("秘制出锅")
        assertThat(preview.stopAdditions).containsExactly("今日售罄")
        assertThat(preview.blockAdditions).containsExactly("集赞抽奖")
        assertThat(preview.enablesTriggerAtAll).isTrue()
        assertThat(preview.attachmentAdditions).containsExactly(
            TriggerAttachmentKind.MINI_PROGRAM,
            TriggerAttachmentKind.IMAGE,
        )
        assertThat(preview.preservedExcludedWords).containsExactly("被排除开团", "被排除停接", "被排除屏蔽")
        assertThat(preview.preservedTriggerSenders).containsExactly("八群团长")
        assertThat(preview.resultingParseMode).isEqualTo(ParseMode.AI_ENHANCED)
        assertThat(preview.expandsTriggerScope).isTrue()

        val unconfirmed = runCatching {
            watchSources.applyPublicTemplate(groupEight.id, template.id, global, confirmTriggerExpansion = false)
        }
        assertThat(unconfirmed.exceptionOrNull()).hasMessageThat().contains("扩大")
        val unchanged = watchSources.listForMerchant(merchantId).single()
        assertThat(unchanged.keywordList.open).containsExactly("开团")
        assertThat(unchanged.triggerAtAll).isFalse()
        assertThat(unchanged.triggerAttachments).isEmpty()

        val applied = watchSources.applyPublicTemplate(groupEight.id, template.id, global, confirmTriggerExpansion = true)
        assertThat(applied.sourceName).isEqualTo("老张轻食八群")
        assertThat(applied.keywordList.open).containsExactly("开团", "秘制出锅").inOrder()
        assertThat(applied.keywordList.stop).containsExactly("截单", "今日售罄").inOrder()
        assertThat(applied.keywordList.block).containsExactly("广告", "集赞抽奖").inOrder()
        assertThat(applied.triggerAtAll).isTrue()
        assertThat(applied.triggerAttachments).containsExactly(
            TriggerAttachmentKind.MINI_PROGRAM,
            TriggerAttachmentKind.IMAGE,
        )
        assertThat(applied.triggerSenders).containsExactly("八群团长")
        assertThat(applied.parseMode).isEqualTo(ParseMode.AI_ENHANCED)
        assertThat(applied.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)

        val secondPreview = watchSources.previewPublicTemplateForSource(groupEight.id, template.id, global)
        assertThat(secondPreview.hasChanges).isFalse()
        assertThat(secondPreview.expandsTriggerScope).isFalse()

        val reapplied = watchSources.applyPublicTemplate(groupEight.id, template.id, global, confirmTriggerExpansion = false)
        assertThat(reapplied.keywordList.open).containsExactly("开团", "秘制出锅").inOrder()
        assertThat(reapplied.keywordList.stop).containsExactly("截单", "今日售罄").inOrder()
        assertThat(reapplied.keywordList.block).containsExactly("广告", "集赞抽奖").inOrder()
        assertThat(reapplied.triggerAttachments).containsExactly(
            TriggerAttachmentKind.MINI_PROGRAM,
            TriggerAttachmentKind.IMAGE,
        )
        assertThat(watchSources.listForMerchant(merchantId)).hasSize(1)
    }

    @Test
    fun applyStopAndBlockOnlyTemplate_doesNotExpandTriggerScope_andAppliesWithoutExpansionConfirm() = runTest {
        val merchantId = seedMerchant("m-1", "老张轻食")
        val source = watchSources.save(merchantId, "老张轻食八群", WatchSourceType.GROUP_CHAT)
        val template = seedTemplate(
            id = "tpl-narrow",
            merchantId = merchantId,
            referenceName = "老张轻食一群",
            stop = listOf("今日售罄"),
            block = listOf("集赞抽奖"),
        )

        val preview = watchSources.previewPublicTemplateForSource(source.id, template.id)
        assertThat(preview.expandsTriggerScope).isFalse()
        assertThat(preview.hasChanges).isTrue()

        val applied = watchSources.applyPublicTemplate(source.id, template.id, confirmTriggerExpansion = false)
        assertThat(applied.keywordList.stop).contains("今日售罄")
        assertThat(applied.keywordList.block).contains("集赞抽奖")
        assertThat(applied.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
    }

    @Test
    fun newGroupBinding_startsLocalOnly_preservesPickupPoints_andRequiresConfirmWhenExpanding() = runTest {
        val merchantId = seedMerchant("m-1", "老张轻食")
        pickupPoints.upsert(PickupPointDraft(id = "pt-1", name = "三饭南门"))
        val template = seedTemplate(
            id = "tpl-1",
            merchantId = merchantId,
            referenceName = "老张轻食一群",
            open = listOf("秘制出锅"),
            stop = listOf("今日售罄"),
            block = listOf("集赞抽奖"),
            triggerAtAll = true,
            triggerAttachments = listOf(TriggerAttachmentKind.LINK),
        )

        val rejected = runCatching {
            watchSources.save(
                merchantId = merchantId,
                sourceName = "老张轻食八群",
                sourceType = WatchSourceType.GROUP_CHAT,
                pickupPointIds = listOf("pt-1"),
                publicTemplateId = template.id,
                confirmTriggerExpansion = false,
            )
        }
        assertThat(rejected.exceptionOrNull()).hasMessageThat().contains("扩大")
        assertThat(watchSources.listForMerchant(merchantId)).isEmpty()

        val bound = watchSources.save(
            merchantId = merchantId,
            sourceName = "老张轻食八群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("pt-1"),
            publicTemplateId = template.id,
            confirmTriggerExpansion = true,
        )
        assertThat(bound.sourceName).isEqualTo("老张轻食八群")
        assertThat(bound.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(bound.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
        assertThat(bound.triggerAtAll).isTrue()
        assertThat(bound.triggerAttachments).containsExactly(TriggerAttachmentKind.LINK)
        assertThat(bound.keywordList.open).contains("秘制出锅")
        assertThat(bound.keywordList.stop).contains("今日售罄")
        assertThat(bound.keywordList.block).contains("集赞抽奖")
        assertThat(bound.pickupPointIds).containsExactly("pt-1")
        assertThat(watchSources.listForMerchant(merchantId).map { it.sourceName }).containsExactly("老张轻食八群")
    }

    @Test
    fun independentKeywordCategory_doesNotPullGlobalWordsWhenTemplateApplied() = runTest {
        val merchantId = seedMerchant("m-1", "老张轻食")
        val global = StoredKeywordList(
            open = listOf("全局开团", "多余全局词"),
            stop = listOf("全局停接"),
            block = listOf("全局屏蔽"),
        )
        globalKeywords.value = global
        val source = watchSources.save(
            merchantId = merchantId,
            sourceName = "老张轻食八群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(
                open = listOf("本群专用"),
                stop = listOf("本群停接"),
                block = emptyList(),
                followsGlobal = emptySet(),
            ),
        )
        val template = seedTemplate(
            id = "tpl-1",
            merchantId = merchantId,
            referenceName = "老张轻食一群",
            open = listOf("秘制出锅"),
        )

        val applied = watchSources.applyPublicTemplate(source.id, template.id, global, confirmTriggerExpansion = true)
        assertThat(applied.keywordList.open).containsExactly("本群专用", "秘制出锅").inOrder()
        assertThat(applied.keywordList.open).doesNotContain("多余全局词")
        assertThat(applied.keywordList.followsGlobal).isEmpty()
    }

    @Test
    fun syntheticNotifications_authorGroupOne_receiverGroupEight_endToEnd() = runTest {
        val authorDb = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val authorMerchants = MerchantRepository(authorDb, clock)
            val authorGlobal = StoredKeywordList(open = listOf("开团", "接龙"), stop = listOf("截单"), block = listOf("广告"))
            val authorSources = WatchSourceRepository(authorDb, clock, flowOf(authorGlobal))
            val authorMerchant = authorMerchants.createMerchant(
                MerchantDraft(
                    id = "author-m1",
                    name = "老张轻食",
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    channels = emptyList(),
                ),
            )
            authorSources.save(
                merchantId = authorMerchant.merchant.id,
                sourceName = "老张轻食一群",
                sourceType = WatchSourceType.GROUP_CHAT,
                keywordList = StoredKeywordList(
                    open = listOf("接龙", "秘制出锅"),
                    stop = listOf("售罄"),
                    block = listOf("集赞抽奖"),
                    followsGlobal = emptySet(),
                ),
                triggerMode = TriggerMode.ANY_NOTIFICATION,
                triggerAtAll = true,
                triggerSenders = listOf("一群老板"),
                triggerAttachments = listOf(TriggerAttachmentKind.MINI_PROGRAM),
                parseMode = ParseMode.AI_HOSTED,
            )
            val exported = BackupService(authorDb, clock, authorMerchants)
                .rulePackCatalog()
                .preview(setOf(authorMerchant.merchant.id))
                .encode()
                .toByteArray()

            // Receiver imports the campus list.
            val receiverGlobal = StoredKeywordList(
                open = listOf("开团", "接龙"),
                stop = listOf("截单"),
                block = listOf("广告"),
            )
            globalKeywords.value = receiverGlobal
            preferences.setGlobalKeywords(LocalKeywordCategory.OPEN, receiverGlobal.open)
            preferences.setGlobalKeywords(LocalKeywordCategory.STOP, receiverGlobal.stop)
            preferences.setGlobalKeywords(LocalKeywordCategory.BLOCK, receiverGlobal.block)

            val receiverBackup = BackupService(database, clock, merchants)
            val importPreview = receiverBackup.previewTemplate(exported)
            receiverBackup.confirmTemplate(importPreview, importPreview.selectableIds)

            val receiverMerchant = merchants.observeMerchants().first().single()
            val importedTemplate = watchSources.publicGroupTemplates(receiverMerchant.merchant.id).single()
            assertThat(importedTemplate.referenceName).isEqualTo("老张轻食一群")
            assertThat(watchSources.observeAll().first()).isEmpty()

            val l2 = FakeL2ParserClient(
                Result.success("""{"actions":[{"action":"CREATE","summary":"AI误调"}]}"""),
            )
            val capture = GroupBuyCaptureService(
                ocrEngine = FakeOcrEngine(),
                merchants = merchants,
                leadRepository = leads,
                groupBuyRepository = groupBuys,
                clock = clock,
                globalKeywordsProvider = { receiverGlobal },
                watchSources = watchSources,
                l2Client = l2,
            )
            val consumer = DurableInboxConsumerService(
                DurableInboxRepository(database, clock),
                capture,
                FakeInboxScheduler(),
                clock,
                auditRepository,
                watchSources,
            )
            val orchestrator = NotificationCaptureOrchestrator(
                sink = capture,
                auditRepository = auditRepository,
                preferences = preferences,
                inboxEnqueuer = consumer,
            )

            // Phase 1: Before binding, neither 一群 nor 八群 consumes template-only open words.
            orchestrator.handle(snap(title = "老张轻食一群", text = "秘制出锅 明天午餐 11:30 取餐", id = 1))
            clock.advanceByMillis(1000)
            orchestrator.handle(snap(title = "老张轻食八群", text = "秘制出锅 明天午餐 11:30 取餐", id = 2))
            consumer.processDue()

            assertThat(groupBuys.observeActivities().first()).isEmpty()
            assertThat(leads.observePendingLeads().first()).isEmpty()
            assertThat(l2.callCount).isEqualTo(0)

            // Phase 2: Receiver binds 八群 and selects the imported template from 一群.
            val boundEight = watchSources.save(
                merchantId = receiverMerchant.merchant.id,
                sourceName = "老张轻食八群",
                sourceType = WatchSourceType.GROUP_CHAT,
                publicTemplateId = importedTemplate.id,
                confirmTriggerExpansion = true,
            )
            assertThat(boundEight.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
            assertThat(boundEight.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
            assertThat(boundEight.triggerSenders).isEmpty()
            assertThat(watchSources.observeAll().first().map { it.sourceName }).containsExactly("老张轻食八群")

            // Notification in 一群 is still never bound or promoted to an activity.
            clock.advanceByMillis(60_000)
            orchestrator.handle(snap(title = "老张轻食一群", text = "秘制出锅 明天午餐 11:30 取餐", id = 3))
            consumer.processDue()
            assertThat(groupBuys.observeActivities().first()).isEmpty()
            assertThat(leads.observePendingLeads().first()).isEmpty()
            assertThat(l2.callCount).isEqualTo(0)

            // Notification in 八群 with template block word is ignored.
            clock.advanceByMillis(60_000)
            orchestrator.handle(snap(title = "老张轻食八群", text = "秘制出锅 集赞抽奖 明天午餐 11:30 取餐", id = 4))
            consumer.processDue()
            assertThat(groupBuys.observeActivities().first()).isEmpty()
            assertThat(l2.callCount).isEqualTo(0)

            // Notification in 八群 with template open word creates activity locally with zero AI calls.
            clock.advanceByMillis(60_000)
            orchestrator.handle(snap(title = "老张轻食八群", text = "秘制出锅 明天午餐 11:30 取餐", id = 5))
            consumer.processDue()
            val opened = groupBuys.listActivitiesForMerchant(receiverMerchant.merchant.id)
            assertThat(opened).hasSize(1)
            assertThat(opened.single().bookingState).isEqualTo(BookingState.ACCEPTING)
            assertThat(l2.callCount).isEqualTo(0)

            // Notification in 八群 with template stop word closes the active activity.
            clock.advanceByMillis(60_000)
            orchestrator.handle(snap(title = "老张轻食八群", text = "明天午餐 售罄", id = 6))
            consumer.processDue()
            val closed = groupBuys.listActivitiesForMerchant(receiverMerchant.merchant.id).single()
            assertThat(closed.bookingState).isEqualTo(BookingState.CLOSED)
            assertThat(l2.callCount).isEqualTo(0)

            // Phase 3: Explicitly excluding "接龙" and restricting sender survives re-applying the template.
            watchSources.updateTriggerConfig(
                id = boundEight.id,
                triggerMode = TriggerMode.CONDITIONAL,
                parseMode = ParseMode.LOCAL_ONLY,
                triggerAtAll = false,
                triggerSenders = listOf("八群团长"),
                triggerAttachments = emptyList(),
                triggerKeywords = listOf("开团", "秘制出锅"),
            )
            val beforeReapply = watchSources.listForMerchant(receiverMerchant.merchant.id).single()
            assertThat(beforeReapply.keywordList.globalExclusions.open).contains("接龙")

            val reapplied = watchSources.applyPublicTemplate(
                sourceId = boundEight.id,
                templateId = importedTemplate.id,
                globalKeywords = receiverGlobal,
                confirmTriggerExpansion = true,
            )
            assertThat(reapplied.keywordList.open).doesNotContain("接龙")
            assertThat(reapplied.keywordList.open.count { it == "秘制出锅" }).isEqualTo(1)
            assertThat(reapplied.triggerSenders).containsExactly("八群团长")
            assertThat(reapplied.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
            assertThat(reapplied.triggerAtAll).isTrue()
            assertThat(reapplied.triggerAttachments).containsExactly(TriggerAttachmentKind.MINI_PROGRAM)

            // Re-applying again is idempotent with no duplicate entries.
            val idempotent = watchSources.applyPublicTemplate(
                sourceId = boundEight.id,
                templateId = importedTemplate.id,
                globalKeywords = receiverGlobal,
                confirmTriggerExpansion = false,
            )
            assertThat(idempotent.keywordList.open).isEqualTo(reapplied.keywordList.open)
            assertThat(idempotent.keywordList.stop).isEqualTo(reapplied.keywordList.stop)
            assertThat(idempotent.keywordList.block).isEqualTo(reapplied.keywordList.block)
            assertThat(idempotent.triggerAttachments).isEqualTo(reapplied.triggerAttachments)
            assertThat(l2.callCount).isEqualTo(0)
        } finally {
            authorDb.close()
        }
    }
}
