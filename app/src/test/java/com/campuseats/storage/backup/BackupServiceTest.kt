package com.campuseats.storage.backup

import com.campuseats.foodart.FoodArtSource
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.BuildConfig
import com.campuseats.foodart.FoodArtChoice
import com.campuseats.foodart.FoodArtChoices
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.FoodArtTarget
import com.campuseats.foodart.artTarget
import com.campuseats.delivery.DeliveryClassification
import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryMessageMode
import com.campuseats.delivery.DeliveryPointMatch
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.MerchantSuspectedRuleRepository
import com.campuseats.storage.SuspectedRuleCategory
import com.campuseats.storage.SuspectedRuleCandidate
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingState
import com.campuseats.storage.ActivityCustomEntry
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.ChangeEvidenceSource
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MealBookingWindow
import com.campuseats.storage.OnlineRepeat
import com.campuseats.storage.OnlineScheduleRule
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.DEFAULT_ADVICE_DAILY_HOUR
import com.campuseats.storage.DEFAULT_ADVICE_DAILY_MINUTE
import com.campuseats.storage.CourierType
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.GroupBuyOrderRepository
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.TakeoutOrderRepository
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealRecordRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantContactRepository
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryRepository
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.PantrySpaceStatus
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PriceCheckPlanDraft
import com.campuseats.storage.PriceCheckPlanRepository
import com.campuseats.storage.TrackedItemDraft
import com.campuseats.storage.TrackedItemRepository
import com.campuseats.storage.TrackedItemTag
import com.campuseats.storage.TimeSource
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.AiInferredProfile
import com.campuseats.storage.AiInferredTag
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TasteProfile
import com.campuseats.storage.TasteProfileRepository
import com.campuseats.storage.TemporaryStatus
import com.campuseats.storage.UserLockedProfile
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertThrows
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
class BackupServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var meals: MealRecordRepository
    private lateinit var plans: PriceCheckPlanRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var profiles: TasteProfileRepository
    private lateinit var pantry: PantryRepository
    private lateinit var tracked: TrackedItemRepository
    private lateinit var pickup: PickupPointRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var takeout: TakeoutOrderRepository
    private lateinit var service: BackupService
    private lateinit var store: DirectoryBackupFileStore
    private val keywordStore = InMemoryLocalKeywordStore()
    private val prefsStore = InMemoryPersonalPreferencesBackupStore()

    @Before
    fun setUp() {
        database = newInMemoryDb()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        meals = MealRecordRepository(database, clock)
        plans = PriceCheckPlanRepository(database, clock)
        groupBuys = GroupBuyRepository(database, clock)
        profiles = TasteProfileRepository(database, clock)
        pantry = PantryRepository(database, clock)
        tracked = TrackedItemRepository(database, clock)
        pickup = PickupPointRepository(database, clock)
        watchSources = WatchSourceRepository(database, clock)
        takeout = TakeoutOrderRepository(database, clock)
        service = BackupService(
            database,
            clock,
            merchants = merchants,
            profiles = profiles,
            keywords = keywordStore,
            preferences = prefsStore,
        )
        store = DirectoryBackupFileStore(File(tempFolder.root, "snapshots"))
    }

    @Test
    fun standalonePurchaseBackupPreservesPartialReceiptAndDoesNotDuplicateOnMerge() = runTest {
        val stock = PantryRepository(database, clock)
        val purchase = stock.buy("面包店", listOf(com.campuseats.storage.DirectPurchaseLine("贝果", 3)), 2700L, false)
        val partial = stock.receive(purchase, listOf(2))
        val text = service.encode(service.exportFull())
        assertThat(service.exportTemplate().purchases).isEmpty()
        val db = newInMemoryDb()
        try {
            val target = BackupService(db, clock, MerchantRepository(db, clock))
            val snapshots = DirectoryBackupFileStore(File(tempFolder.root, "purchase-snapshot"))
            target.importFull(target.decode(text), FullImportMode.RESTORE, snapshots)
            target.importFull(target.decode(text), FullImportMode.MERGE, snapshots)
            val restored = PantryRepository(db, clock)
            assertThat(restored.observePurchases().first().single()).isEqualTo(partial)
            assertThat(restored.observeAll().first().single().quantity).isEqualTo(2)
            restored.undoReceipt(partial)
            assertThat(restored.observeAll().first()).isEmpty()
        } finally {
            db.close()
        }
    }

    @Test
    fun contactsOnlySuggestLocalTargetsForConfirmedRowsAndNeverChooseForUser() = runTest {
        val id = merchants.createMerchant(
            MerchantDraft(name = "东苑", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        MerchantContactRepository(database).save(MerchantContact(id, wechatId = "wx_owner"))
        val row = RulePackMerchant("西苑", "DELIVERY", contacts = listOf(RulePackContact("WX_OWNER")), pickupPoints = listOf("西门"))
        val pack = service.rulePackCatalog().preview(setOf(id)).copy(merchants = listOf(row, row.copy(name = "南苑")))
        val first = service.previewTemplate(pack.encode().toByteArray())
        assertThat(first.merchants.all { it.candidates.isEmpty() }).isTrue()
        val ids = setOf("0")
        val review = service.reviewTemplate(first, ids)
        assertThat(review.merchants.first().candidates.single().id).isEqualTo(id)
        assertThat(review.merchants.last().candidates).isEmpty()
        assertThat(runCatching { service.confirmTemplate(review, ids) }.isFailure).isTrue()
        assertThat(service.exportFull().groups).isEmpty()
        val merge = service.reviewTemplate(review, ids, mapOf("0" to MatchDecision.Merge(id)))
        assertThat(service.confirmTemplate(merge, ids).localMerchantIds).containsEntry("0", id)
        assertThat(service.exportFull().merchants.single().name).isEqualTo("东苑")
        // Same WeChat ID differing only in case does not insert a duplicate contact on merge.
        assertThat(MerchantContactRepository(database).listForMerchant(id)).hasSize(1)
    }

    @Test
    fun catalogImportOutcomeCountsRealMerchantsRulesAndContactableOnly() = runTest {
        val pack = RulePack(
            type = RULE_PACK_TYPE,
            schemaVersion = RULE_PACK_VERSION,
            updatedAtEpochMillis = 1,
            merchants = listOf(
                RulePackMerchant(
                    name = "煲仔饭",
                    supplyMode = "DELIVERY",
                    ruleNote = "11 点前下单",
                    bookingWindowRules = listOf(
                        BookingWindowRule(
                            id = "r1",
                            slot = CampusMealSlot.LUNCH,
                            openMinuteOfDay = 660,
                            cutoffMinuteOfDay = 720,
                        ),
                    ),
                    groupTemplates = listOf(GroupRuleTemplate(referenceName = "午餐团模板")),
                    contacts = listOf(RulePackContact(wechatId = "wx_owner")),
                ),
                RulePackMerchant(name = "糖水铺", supplyMode = "DELIVERY"),
            ),
            senderAppVersion = AppVersion.current,
            contentVersion = 1,
        )
        val preview = service.previewTemplate(pack.encode().toByteArray())
        val reviewed = service.reviewTemplate(preview, preview.merchants.map { it.sourceId }.toSet())
        val summary = service.confirmTemplate(reviewed, checkNotNull(reviewed.reviewedIds))

        val outcome = buildCatalogImportOutcome(reviewed, summary)
        assertThat(outcome.merchantCount).isEqualTo(2)
        assertThat(outcome.ruleCount).isEqualTo(3)
        assertThat(outcome.contactableMerchants).containsExactly("煲仔饭")
    }

    @Test
    fun roundOneMatchesNameAliasAndCampusOnlyNeverMergingByGroupNumberExternalIdOrPinyin() = runTest {
        val local = merchants.createMerchant(
            MerchantDraft(
                name = "轻食", aliases = listOf("群8", "五群"),
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
            ),
        ).merchant.id
        val pack = RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, 1, listOf(
            RulePackMerchant("qingshi", "DELIVERY"),
            RulePackMerchant("青石", "DELIVERY"),
            RulePackMerchant("别家轻食", "DELIVERY", aliases = listOf("群8", "第八群")),
        ))
        val preview = service.previewTemplate(pack.encode().toByteArray(), MatchCampus("甲校", "东区"), mapOf(local to setOf(MatchCampus("甲校", "东区"))))
        assertThat(preview.merchants.map { it.status }).containsExactly(
            TemplateDiffStatus.ADD, TemplateDiffStatus.ADD, TemplateDiffStatus.ADD,
        ).inOrder()
        assertThat(preview.merchants.all { it.candidates.isEmpty() }).isTrue()
    }

    @Test
    fun catalogReuseDeliversContactsOnlyForSelectedRowsAndHandlesMultiMatch() = runTest {
        val east = merchants.createMerchant(
            MerchantDraft(name = "老张轻食", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(), ruleNote = "我的备注"),
        ).merchant.id
        val west = merchants.createMerchant(
            MerchantDraft(name = "西苑沙拉", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        MerchantContactRepository(database).save(MerchantContact(east, wechatId = "wx_zhang", phone = "13800001234"))
        MerchantContactRepository(database).save(MerchantContact(west, wechatId = "wx_zhang"))
        val overview = RulePack(
            type = RULE_PACK_TYPE, schemaVersion = RULE_PACK_VERSION, updatedAtEpochMillis = 1,
            merchants = listOf(
                RulePackMerchant("老张轻食（东区）", "DELIVERY", pickupPoints = listOf("东门")),
                RulePackMerchant("老张轻食", "DELIVERY", ruleNote = "作者备注", pickupPoints = listOf("南门")),
                RulePackMerchant("未选商家", "DELIVERY"),
            ),
            senderAppVersion = AppVersion.current, contentVersion = 1,
        )
        val campus = MatchCampus("sch-1", "cmp-east", "示例大学 · 东校区")
        val localCampuses = mapOf(
            east to setOf(MatchCampus("sch-1", "cmp-east", "示例大学 · 东校区")),
            west to setOf(MatchCampus("sch-1", "cmp-west", "示例大学 · 西校区")),
        )
        val first = service.previewTemplate(overview, campus, localCampuses)
        assertThat(first.merchants[0].status).isEqualTo(TemplateDiffStatus.ADD)
        assertThat(first.merchants[1].status).isEqualTo(TemplateDiffStatus.FILL)
        assertThat(first.merchants[2].status).isEqualTo(TemplateDiffStatus.ADD)

        val selected = setOf("0", "1")
        // Delivered contacts for unselected rows must be rejected.
        assertThat(runCatching {
            service.reviewTemplate(first, selected, deliveredContacts = mapOf("2" to listOf(RulePackContact("wx_zhang"))))
        }.isFailure).isTrue()

        val delivered = mapOf(
            "0" to listOf(RulePackContact("WX_ZHANG", phone = "138-0000-1234")),
            "1" to listOf(RulePackContact("wx_zhang")),
        )
        val reviewed = service.reviewTemplate(first, selected, deliveredContacts = delivered)
        // Both selected rows hit two local merchants sharing wx_zhang -> both require explicit decision.
        assertThat(reviewed.needsDecision).isTrue()
        assertThat(reviewed.merchants[0].status).isEqualTo(TemplateDiffStatus.AMBIGUOUS)
        assertThat(reviewed.merchants[0].candidates.map { it.id }).containsExactly(east, west)
        assertThat(reviewed.merchants[1].status).isEqualTo(TemplateDiffStatus.AMBIGUOUS)
        assertThat(reviewed.merchants[1].candidates.map { it.id }).containsExactly(east, west)
        assertThat(reviewed.merchants[2].candidates).isEmpty()

        val decided = service.reviewTemplate(
            reviewed, selected,
            decisions = mapOf("0" to MatchDecision.Separate, "1" to MatchDecision.Merge(east)),
        )
        assertThat(decided.needsDecision).isFalse()
        val summary = service.confirmTemplate(decided, selected)
        assertThat(summary.merchantsAdded).isEqualTo(1)
        assertThat(summary.merchantsFilled).isEqualTo(1)
        assertThat(summary.skipped).isEqualTo(1)
        val saved = service.exportFull()
        assertThat(saved.merchants.map { it.name }).containsExactly("老张轻食", "西苑沙拉", "老张轻食（东区）")
        assertThat(saved.merchants.single { it.id == east }.ruleNote).isEqualTo("我的备注")
        assertThat(saved.groups).isEmpty()
        assertThat(MerchantContactRepository(database).listForMerchant(east)).hasSize(1)
    }

    @Test
    fun mergeTwoIncomingRowsIntoSameLocalMerchantRecomputesDuplicateGapsAccurately() = runTest {
        val localId = merchants.createMerchant(
            MerchantDraft(name = "东苑", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        MerchantContactRepository(database).save(MerchantContact(localId, wechatId = "wx_shared"))
        val pack = RulePack(
            type = RULE_PACK_TYPE, schemaVersion = RULE_PACK_VERSION, updatedAtEpochMillis = 1,
            merchants = listOf(
                RulePackMerchant("东苑A", "DELIVERY", pickupPoints = listOf("北门"), contacts = listOf(RulePackContact("wx_shared"))),
                RulePackMerchant("东苑B", "DELIVERY", pickupPoints = listOf("北门"), contacts = listOf(RulePackContact("wx_shared"))),
            ),
            senderAppVersion = AppVersion.current, contentVersion = 1,
        )
        val ids = setOf("0", "1")
        val reviewed = service.reviewTemplate(service.previewTemplate(pack), ids)
        assertThat(reviewed.needsDecision).isTrue()
        val decided = service.reviewTemplate(
            reviewed, ids, mapOf("0" to MatchDecision.Merge(localId), "1" to MatchDecision.Merge(localId)),
        )
        val summary = service.confirmTemplate(decided, ids)
        assertThat(summary.merchantsAdded).isEqualTo(0)
        assertThat(summary.merchantsFilled).isEqualTo(1)
        assertThat(summary.skipped).isEqualTo(1)
        assertThat(service.exportFull().pickupPoints.map { it.name }).containsExactly("北门")
    }

    @Test
    fun campusConflictRequiresChoiceAndMergePreservesDifferentRulesAndPickupPointsOnRepeat() = runTest {
        val east = RulePackMerchant("轻食", "DELIVERY", ruleNote = "自定", pickupPoints = listOf("东门"),
            groupTemplates = listOf(GroupRuleTemplate("午餐", open = listOf("东区"))))
        val pack = RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, 1, listOf(east))
        val ids = setOf("0")
        val id = service.confirmTemplate(service.previewTemplate(pack.encode().toByteArray()), ids).localMerchantIds.getValue("0")
        val west = east.copy(ruleNote = "外部", pickupPoints = listOf("西门"),
            groupTemplates = listOf(GroupRuleTemplate("午餐", open = listOf("西区"))))
        suspend fun preview() = service.previewTemplate(
            pack.copy(merchants = listOf(west)).encode().toByteArray(), MatchCampus("乙"), mapOf(id to setOf(MatchCampus("甲"))),
        )
        assertThat(preview().merchants.single().status).isEqualTo(TemplateDiffStatus.AMBIGUOUS)
        suspend fun choose(choice: MatchDecision) = service.reviewTemplate(preview(), ids, mapOf("0" to choice))
        service.confirmTemplate(choose(MatchDecision.Skip), ids)
        assertThat(service.exportFull().pickupPoints).hasSize(1)
        service.confirmTemplate(choose(MatchDecision.Merge(id)), ids)
        assertThat(choose(MatchDecision.Merge(id)).merchants.single().status).isEqualTo(TemplateDiffStatus.SKIP)
        val stored = service.exportFull()
        assertThat(stored.merchants.single().ruleNote).isEqualTo("自定")
        assertThat(stored.merchants.single().defaultPickupPointIds).hasSize(2)
        assertThat(service.rulePackCatalog().preview(setOf(id)).merchants.single().groupTemplates).hasSize(2)
        service.confirmTemplate(choose(MatchDecision.Separate), ids)
        assertThat(service.exportFull().merchants).hasSize(2)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun privateListFileImportsOnlySelectedContactsAfterConfirmation() = runTest {
        suspend fun shop(name: String) = merchants.createMerchant(
            MerchantDraft(name = name, supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        val a = shop("东苑餐盒")
        val b = shop("西苑甜品")
        val qr = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val local = MerchantContactRepository(database)
        val owner = MerchantContact(a, wechatId = "wx_owner", phone = "5551234", joinInstructions = "请拉我进群")
        local.save(owner)
        local.save(MerchantContact(a, phone = "5559999"))
        local.save(MerchantContact(b, wechatId = "wx_dessert"))
        val catalog = service.rulePackCatalog()
        assertThat(catalog.preview(setOf(a, b)).encode()).doesNotContain("wx_owner")
        val pack = catalog.preview(setOf(a, b), contacts = mapOf(
            a to setOf(RulePackContact("wx_owner", "5551234", "", "请拉我进群")),
            b to setOf(RulePackContact(wechatId = "wx_dessert")),
        ))
        assertThat(pack.encode()).doesNotContain("bGVnYWN5LXFy")
        val file = tempFolder.newFile("private.json")
        AndroidBackupDocumentStore(ApplicationProvider.getApplicationContext<Context>())
            .writeRulePack(android.net.Uri.fromFile(file).toString(), pack)
        assertThat(file.readText()).doesNotContain(owner.id)
        assertThat(file.readText()).doesNotContain("5559999")
        assertThat(file.readText()).contains("wx_dessert")
        val target = newInMemoryDb()
        try {
            val receiver = BackupService(target, clock, MerchantRepository(target, clock))
            val imported = MerchantContactRepository(target)
            val preview = receiver.previewTemplate(file.readBytes())
            assertThat(imported.listAll()).isEmpty()
            val selected = preview.merchants.single { it.incoming.name == "东苑餐盒" }.sourceId
            receiver.confirmTemplate(receiver.reviewTemplate(preview, setOf(selected)), setOf(selected))
            val saved = imported.listAll().single()
            assertThat(saved.id).isNotEqualTo(owner.id)
            assertThat(saved).isEqualTo(owner.copy(merchantId = saved.merchantId, id = saved.id))
            assertThat(saved.qrBase64).isEmpty()
            val repeat = receiver.previewTemplate(file.readBytes())
            val repeatReviewed = receiver.reviewTemplate(repeat, setOf(selected))
            assertThat(repeatReviewed.needsDecision).isFalse()
            assertThat(repeatReviewed.merchants.single { it.sourceId == selected }.status).isEqualTo(TemplateDiffStatus.SKIP)
            val repeatSummary = receiver.confirmTemplate(repeatReviewed, setOf(selected))
            assertThat(repeatSummary.merchantsAdded).isEqualTo(0)
            assertThat(repeatSummary.merchantsFilled).isEqualTo(0)
            assertThat(imported.listAll()).containsExactly(saved)
        } finally {
            target.close()
        }
    }

    @Test
    fun personalBackupPreservesContactsAndBoundSourceWithoutSharingThemInLegacyTemplate() = runTest {
        val id = merchants.createMerchant(
            MerchantDraft(
                name = "东苑餐盒", ruleNote = "12 点截单",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
            ),
        ).merchant.id
        watchSources.save(id, "自用群", WatchSourceType.GROUP_CHAT, parseMode = ParseMode.LOCAL_ONLY)
        val contacts = MerchantContactRepository(database)
        val first = MerchantContact(merchantId = id, wechatId = "wx_synthetic", joinInstructions = "备注宿舍区")
        val second = MerchantContact(merchantId = id, phone = "5551234", qrBase64 = "c3ludGhldGlj")
        contacts.save(first)
        contacts.save(second)
        val secondTextOnly = second.copy(qrBase64 = "")
        val template = service.encode(service.exportTemplate())
        assertThat(template).doesNotContain("wx_synthetic")
        assertThat(template).doesNotContain("c3ludGhldGlj")
        val archive = service.exportFullArchive()
        val personalJson = service.encode(service.exportFull())
        assertThat(personalJson).doesNotContain("c3ludGhldGlj")

        val local = first.copy(wechatId = "wx_changed")
        contacts.save(local)
        contacts.remove(id, second.id)
        service.importFull(service.decode(personalJson), FullImportMode.MERGE, store)
        assertThat(contacts.listForMerchant(id)).containsExactly(local, secondTextOnly)

        service.clearAllData(store)
        assertThat(contacts.listAll()).isEmpty()
        service.importFullArchive(archive.bytes, FullImportMode.RESTORE, store)
        assertThat(contacts.listForMerchant(id)).containsExactly(first, secondTextOnly)
        assertThat(watchSources.observeAll().first().single().sourceName).isEqualTo("自用群")
        assertThat(merchants.observeMerchant(id).first()?.merchant?.ruleNote).isEqualTo("12 点截单")
    }

    @Test
    fun personalBackup_preservesSourceParseModeButOmitsAiConfigAndModelCredentials() = runTest {
        val id = merchants.createMerchant(
            MerchantDraft(
                name = "东苑餐盒", ruleNote = "12 点截单",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
            ),
        ).merchant.id
        watchSources.save(id, "AI 托管群", WatchSourceType.GROUP_CHAT, parseMode = ParseMode.AI_HOSTED)
        watchSources.save(id, "本地规则群", WatchSourceType.GROUP_CHAT, parseMode = ParseMode.LOCAL_ONLY)

        val personalJson = service.encode(service.exportFull())

        // 来源解析方式随全量备份往返，不被静默重置为纯本地。
        // 纯本地为 DTO 默认值，序列化时省略该字段；恢复侧缺省即按纯本地处理，往返结果见导入断言。
        assertThat(personalJson).contains("AI_GROUP_HOSTED")

        // AI 能力开关、模型配置与脱敏偏好不进入个人备份 JSON。
        listOf(
            "ai_vision_enabled", "ai_text_parse_enabled", "ai_group_message_enabled",
            "ai_hosting_enabled", "ai_vision_entry_dismissed", "ai_redact_before_send",
            "ai_include_merchant_notes", "l2_base_url", "l2_model_name",
        ).forEach { assertThat(personalJson).doesNotContain(it) }

        val targetDb = newInMemoryDb()
        val targetPrefs = InMemoryPersonalPreferencesBackupStore()
        val targetService = BackupService(
            targetDb, clock, MerchantRepository(targetDb, clock), preferences = targetPrefs,
        )
        targetService.importFull(
            targetService.decode(personalJson), FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-b37")),
        )

        val targetSources = WatchSourceRepository(targetDb, clock)
        val restored = targetSources.observeAll().first().associateBy { it.sourceName }
        assertThat(restored.getValue("AI 托管群").parseMode).isEqualTo(ParseMode.AI_HOSTED)
        assertThat(restored.getValue("本地规则群").parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        targetDb.close()
    }

    private fun newInMemoryDb(): CampusEatsDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    /** 既有历史场次（含不支持开团的形态）直接走 DAO 播种，绕过新建拦截；供备份读写校验复用。 */
    private suspend fun insertLegacyActivity(merchantId: String, summary: String): String {
        val nowMillis = clock.nowEpochMillis()
        val id = "legacy-$merchantId"
        database.groupBuyActivityDao().insertActivity(
            com.campuseats.storage.db.GroupBuyActivityEntity(
                id = id,
                merchantId = merchantId,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                channelEntryId = null,
                openAtEpochMillis = nowMillis - 3_600_000L,
                cutoffAtEpochMillis = null,
                cutoffIsEstimated = false,
                pickupAtEpochMillis = null,
                summary = summary,
                isClosed = false,
                disposition = GroupBuyDisposition.PENDING,
                manuallyEdited = false,
                openLeadMinutesOverride = null,
                cutoffLeadMinutesOverride = null,
                calendarEventId = null,
                timeSource = TimeSource.MANUAL,
                mealDateEpochDay = null,
                mealSlot = null,
                bookingKey = null,
                bookingState = BookingState.ACCEPTING,
                followed = false,
                reminderAtEpochMillis = null,
                createdAtEpochMillis = nowMillis,
                updatedAtEpochMillis = nowMillis,
            )
        )
        return id
    }

    @Test
    fun rulePackContainsOnlySelectedPublicDataAndOptedInPointNames() = runTest {
        seedSampleData()
        val group = merchants.createGroup("私有甲")
        val other = merchants.createGroup("私有乙")
        val id = merchants.createMerchant(
            MerchantDraft(
                name = "示例包子铺", aliases = listOf("示例早点"), supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                notes = "私有备注", noteUrl = "https://example.com/私有", stance = MerchantStance.FAVORITE,
                groupIds = setOf(group.id, other.id), ruleNote = "每天六点发团",
                bookingWindowRules = listOf(
                    BookingWindowRule("私有标识", CampusMealSlot.BREAKFAST, openMinuteOfDay = 360),
                ),
                channels = listOf(
                    ChannelEntryDraft(platform = ChannelPlatform.WEIDIAN, rawTarget = "https://example.com/shop"),
                    ChannelEntryDraft(platform = ChannelPlatform.CUSTOM_LINK, rawTarget = "https://example.com/私有外链"),
                ),
            ),
        ).merchant.id
        val gate = pickup.upsert(PickupPointDraft(name = "东门", aliases = listOf("私有别名")))
        val home = pickup.upsert(PickupPointDraft(name = "私有住址"))
        watchSources.save(id, "私有客服", WatchSourceType.MERCHANT_DM)
        watchSources.save(
            id, "示例五群", WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(
                open = listOf("出炉"), block = listOf("水群"), followsGlobal = emptySet(),
            ),
            pickupPointIds = listOf(gate.id, home.id), triggerMode = TriggerMode.CONDITIONAL,
            triggerSenders = listOf("私有昵称"), parseMode = ParseMode.AI_HOSTED,
        )
        val catalog = service.rulePackCatalog()
        assertThat(runCatching { catalog.preview(emptySet()) }.isFailure).isTrue()
        val anonymous = catalog.preview(setOf(id)).encode()
        assertThat(anonymous).doesNotContain("东门")
        assertThat(anonymous).doesNotContain("author")
        val preview = catalog.preview(
            setOf(id), mapOf(id to setOf("东门", "无关地点")), name = "早饭指南", author = "笔名", note = "供参考",
        )
        assertThat(preview.merchants).hasSize(1)
        assertThat(preview.updatedAtEpochMillis).isEqualTo(clock.nowEpochMillis())
        val json = preview.encode()
        listOf("CAMPUS_RULE_PACK", "schemaVersion", "早饭指南", "笔名", "供参考", "示例包子铺", "示例早点",
            "https://example.com/shop", "每天六点发团", "BREAKFAST", "示例五群", "出炉", "水群", "东门")
            .forEach { assertThat(json).contains(it) }
        listOf("私有", "groups", other.id, "无关地点", "午饭", "同校甜品店", "shared-a", "triggerSenders", "parseMode",
            "AI_HOSTED", "trackedItems", "stance", "isPreferred", "isArchived", "meals", id, group.id, gate.id)
            .forEach { assertThat(json).doesNotContain(it) }
    }

    @Test
    fun newlyMadeRulePackNamesItsAppAndFirstRevisionInAFormatRejectedByV1Readers() = runTest {
        seedSampleData()
        val json = service.rulePackCatalog().preview(setOf("merchant-shared-1")).encode()
        val file = backupJson.parseToJsonElement(json).jsonObject
        assertThat(file.getValue("schemaVersion").jsonPrimitive.content).isEqualTo("2")
        assertThat(file.getValue("contentVersion").jsonPrimitive.content).isEqualTo("1")
        val sender = file.getValue("senderAppVersion").jsonObject
        assertThat(sender.getValue("name").jsonPrimitive.content).isEqualTo(BuildConfig.VERSION_NAME)
        assertThat(sender.getValue("code").jsonPrimitive.content).isEqualTo(BuildConfig.VERSION_CODE.toString())
    }

    @Test
    fun receivingAndForwardingTheSamePackComparesCodesOnlyBeforePreviewAndCommit() = runTest {
        seedSampleData()
        val sender = BackupService(database, clock, merchants, currentVersion = AppVersion(42, "2.1"))
        val pack = sender.rulePackCatalog().preview(setOf("merchant-shared-1")).copy(contentVersion = 84)
        val bytes = pack.encode().toByteArray()
        val db = newInMemoryDb()
        try {
            fun receiver(code: Int, name: String) =
                BackupService(db, clock, MerchantRepository(db, clock), currentVersion = AppVersion(code, name))
            val old = receiver(41, "3.0")
            val before = old.exportFull()
            val error = runCatching { old.previewTemplate(bytes) }.exceptionOrNull()
            assertThat(error).hasMessageThat().contains("2.1")
            assertThat(error).hasMessageThat().contains("3.0")
            val same = receiver(42, "2.1.1")
            val preview = same.previewTemplate(bytes)
            assertThat(preview.selectableIds).hasSize(1)
            assertThat(runCatching { old.confirmTemplate(preview, preview.selectableIds) }.isFailure).isTrue()
            assertThat(old.exportFull()).isEqualTo(before)
            val higher = receiver(43, "1.0")
            val forwarded = higher.previewTemplate(bytes).pack.encode()
            assertThat(same.previewTemplate(forwarded.toByteArray()).pack.senderAppVersion).isEqualTo(AppVersion(42, "2.1"))
            assertThat(preview.pack.contentVersion).isEqualTo(84)
            assertThat(same.confirmTemplate(preview, preview.selectableIds).merchantsAdded).isEqualTo(1)
        } finally {
            db.close()
        }
    }

    @Test
    fun malformedVersionsAndDisguisedBackupsNeverUseLegacyCompatibility() = runTest {
        seedSampleData()
        val before = service.exportFull()
        val pack = service.rulePackCatalog().preview(setOf("merchant-shared-1"))
        val sender = requireNotNull(pack.senderAppVersion)
        val broken = listOf(
            pack.copy(senderAppVersion = null),
            pack.copy(senderAppVersion = sender.copy(name = " ")),
            pack.copy(senderAppVersion = sender.copy(code = 0)),
            pack.copy(contentVersion = null),
            pack.copy(contentVersion = 0),
            pack.copy(schemaVersion = 1),
        )
        for (input in broken) {
            val error = runCatching { service.previewTemplate(input.encode().toByteArray()) }.exceptionOrNull()
            assertThat(error).hasMessageThat().contains("损坏")
        }
        val future = pack.copy(schemaVersion = 99)
        val unsupported = runCatching { service.previewTemplate(future.encode().toByteArray()) }.exceptionOrNull()
        assertThat(unsupported).hasMessageThat().contains("格式")
        val header = backupJson.parseToJsonElement(pack.encode()).jsonObject - "merchants"
        val backup = backupJson.parseToJsonElement(service.encode(before)).jsonObject
        val disguised = JsonObject(backup - "mode" + header).toString()
        val personal = runCatching { service.previewTemplate(disguised.toByteArray()) }.exceptionOrNull()
        assertThat(personal).hasMessageThat().contains("个人备份")
        assertThat(service.exportFull()).isEqualTo(before)
    }

    @Test
    fun rulePackKeepsLocalTriggersButNeverSharesTheAuthorsAiMode() = runTest {
        val id = merchants.createMerchant(
            MerchantDraft(name = "晚餐", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        listOf(ParseMode.AI_ENHANCED, ParseMode.AI_HOSTED).forEachIndexed { index, mode ->
            watchSources.save(
                id, "示例群$index", WatchSourceType.GROUP_CHAT,
                keywordList = StoredKeywordList(open = listOf("开始报餐"), followsGlobal = emptySet()),
                triggerAtAll = true, parseMode = mode,
            )
        }
        val pack = service.rulePackCatalog().preview(setOf(id))
        val templates = pack.merchants.single().groupTemplates
        assertThat(templates).hasSize(2)
        templates.forEach {
            assertThat(it.open).contains("开始报餐")
            assertThat(it.triggerAtAll).isTrue()
        }
        val json = pack.encode()
        listOf("parseMode", "AI_ENHANCED", "AI_HOSTED", "AI_GROUP_HOSTED", "triggerSenders").forEach {
            assertThat(json).doesNotContain(it)
        }
    }

    @Test
    fun rulePackOmitsInheritedGlobalWordsButKeepsGroupOverrides() = runTest {
        seedSampleData()
        val global = StoredKeywordList(open = listOf("全局开团"), stop = listOf("全局停接"), block = listOf("全局屏蔽"))
        val sources = WatchSourceRepository(database, clock, flowOf(global))
        sources.save(
            "merchant-shared-1", "示例群", WatchSourceType.GROUP_CHAT,
            keywordList = global.copy(stop = listOf("本群收摊")),
        )
        val json = service.rulePackCatalog().preview(setOf("merchant-shared-1")).encode()
        assertThat(json).contains("本群收摊")
        assertThat(json).doesNotContain("全局")
    }

    @Test
    fun rulePackCatalogExposesLocalFilterMetadataWithoutSerializingIt() = runTest {
        seedSampleData()
        val before = service.rulePackCatalog()
        val choice = before.choices.single()
        assertThat(choice.stance).isEqualTo(MerchantStance.FAVORITE)
        assertThat(choice.isArchived).isFalse()
        assertThat(before.filterChoices(RulePackFilter(stance = MerchantStance.FAVORITE)).map { it.id })
            .containsExactly(choice.id)

        merchants.setArchived(choice.id, true)
        val archived = service.rulePackCatalog()
        assertThat(archived.choices.single().isArchived).isTrue()
        assertThat(archived.filterChoices(RulePackFilter())).isEmpty()
        assertThat(archived.filterChoices(RulePackFilter(includeArchived = true)).map { it.id })
            .containsExactly(choice.id)
        val json = archived.preview(setOf(choice.id)).encode()
        assertThat(json).doesNotContain("stance")
        assertThat(json).doesNotContain("isArchived")
    }

    @Test
    fun rulePackOmitsKeywordWordsWhenLegacyProvenanceIsUnknown() = runTest {
        seedSampleData()
        val sources = WatchSourceRepository(database, clock)
        sources.save(
            "merchant-shared-1", "旧版群", WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(open = listOf("旧版全局开团"), stop = listOf("旧版全局停接")),
        )

        val json = service.rulePackCatalog().preview(setOf("merchant-shared-1")).encode()

        assertThat(json).contains("旧版群")
        assertThat(json).doesNotContain("旧版全局")
    }

    @Test
    fun publicGroupTemplatesStayUnboundOnImportAndApplyOnlyAfterExplicitBindingChoice() = runTest {
        seedSampleData()
        val sourceRepository = WatchSourceRepository(database, clock, flowOf(StoredKeywordList.seed()))
        sourceRepository.save(
            "merchant-shared-1", "实际来源五群", WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(
                open = listOf("本地开团词"), stop = listOf("本地停接词"), block = listOf("本地屏蔽词"),
                followsGlobal = emptySet(),
            ),
            triggerKeywords = listOf("明确触发条件"),
        )
        val exported = service.rulePackCatalog().preview(setOf("merchant-shared-1"))
        assertThat(exported.merchants.single().groupTemplates).hasSize(1)
        assertThat(exported.encode()).doesNotContain("triggerSenders")
        assertThat(exported.encode()).doesNotContain("AI_HOSTED")

        val target = newInMemoryDb()
        try {
            val targetService = BackupService(target, clock, MerchantRepository(target, clock))
            val preview = targetService.previewTemplate(exported.encode().toByteArray())
            targetService.confirmTemplate(preview, preview.selectableIds)
            val targetMerchant = target.merchantDao().getAllMerchants().single()
            val templates = target.publicGroupTemplateDao().listForMerchant(targetMerchant.id)
            assertThat(templates).hasSize(1)
            assertThat(target.watchSourceDao().getAll()).isEmpty()
            assertThat(target.watchSourceDao().getAll().map { it.sourceName }).doesNotContain("实际来源五群")

            val global = StoredKeywordList(open = listOf("后来全局开团词"), stop = listOf("后来全局停接词"))
            val targetSources = WatchSourceRepository(target, clock, flowOf(global))
            val ordinary = targetSources.bindGroupListSources(
                listOf(com.campuseats.storage.GroupListSourceDraft(targetMerchant.id, "实际新第六群")), global,
            ).single()
            assertThat(ordinary.sourceName).isEqualTo("实际新第六群")
            assertThat(ordinary.keywordList.open).containsExactly("后来全局开团词")
            assertThat(ordinary.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
            assertThat(ordinary.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)

            val optedIn = targetSources.bindGroupListSources(
                listOf(
                    com.campuseats.storage.GroupListSourceDraft(
                        targetMerchant.id, "我选的第六群", templates.single().id,
                    ),
                ),
                global,
            ).single()
            assertThat(optedIn.keywordList.open).containsExactly("后来全局开团词", "本地开团词").inOrder()
            assertThat(optedIn.keywordList.stop).containsExactly("后来全局停接词", "本地停接词").inOrder()
            assertThat(optedIn.keywordList.block).containsExactly("本地屏蔽词")
        assertThat(optedIn.triggerKeywords).contains("本地开团词")
            assertThat(optedIn.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
            assertThat(optedIn.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
            assertThat(target.watchSourceDao().getAll().map { it.sourceName }).containsExactly(
                "实际新第六群", "我选的第六群",
            ).inOrder()

            val repeatedPreview = targetService.previewTemplate(exported.encode().toByteArray())
            assertThat(repeatedPreview.selectableIds).isEmpty()
        } finally {
            target.close()
        }
    }

    private suspend fun seedSampleData() {
        val group = merchants.createGroup("午饭")
        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "merchant-shared-1",
                name = "同校甜品店",
                aliases = listOf("甜品店A"),
                supplyMode = SupplyMode.DELIVERY,
                stance = MerchantStance.FAVORITE,
                noteUrl = "https://example.com/private-notes",
                groupIds = setOf(group.id),
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.MEITUAN,
                        label = "美团主店",
                        rawTarget = "https://dpurl.cn/shared-a",
                        isPreferred = true,
                    )
                ),
            )
        )
        meals.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("招牌菜A"),
                paidPriceCents = 1250,
                couponNote = "神券¥5",
                reviewNote = "分量足的私人短评",
                photoPaths = listOf("/data/data/com.campuseats/files/meal_photos/meal_a.jpg"),
            )
        )
        plans.upsert(
            PriceCheckPlanDraft(
                name = "午饭比价",
                triggerMinuteOfDay = 720,
                groupId = group.id,
            )
        )
        insertLegacyActivity(merchant.merchant.id, "本周面包开团")
    }

    @Test
    fun templatePreview_requiresConfirmationAndDeselectingLeavesDatabaseUntouched() = runTest {
        val pack = RulePack(
            type = RULE_PACK_TYPE,
            schemaVersion = LEGACY_RULE_PACK_VERSION,
            updatedAtEpochMillis = clock.nowEpochMillis(),
            merchants = listOf(RulePackMerchant("新商家", SupplyMode.DELIVERY.code)),
        )
        val preview = service.previewTemplate(pack.encode().toByteArray())
        assertThat(database.merchantDao().getAllMerchants()).isEmpty()
        assertThat(preview.merchants.single().status).isEqualTo(TemplateDiffStatus.ADD)
        service.confirmTemplate(preview, emptySet())
        assertThat(database.merchantDao().getAllMerchants()).isEmpty()
        val summary = service.confirmTemplate(preview, setOf(preview.merchants.single().sourceId))
        assertThat(summary.merchantsAdded).isEqualTo(1)
        assertThat(database.merchantDao().getAllMerchants()).hasSize(1)
    }

    @Test
    fun templatePreviewMatchesAliasesAndMarksCollisionsForReview() = runTest {
        seedSampleData()
        val pack = RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, clock.nowEpochMillis(), listOf(
            RulePackMerchant("新显示名", SupplyMode.DELIVERY.code, aliases = listOf("甜品店A")),
        ))
        val preview = service.previewTemplate(pack.encode().toByteArray())
        assertThat(preview.merchants.single().status).isEqualTo(TemplateDiffStatus.SKIP)
        merchants.createMerchant(MerchantDraft(name = "别的店", aliases = listOf("甜品店A"), supplyMode = SupplyMode.DELIVERY, channels = emptyList()))
        val collision = service.previewTemplate(pack.encode().toByteArray())
        assertThat(collision.merchants.single().status).isEqualTo(TemplateDiffStatus.AMBIGUOUS)
    }

    @Test
    fun templatePreviewRejectsLocalChangesEvenWhenMatchAndStatusStayTheSame() = runTest {
        val draft = MerchantDraft(id = "local", name = "米饭", supplyMode = SupplyMode.DELIVERY, channels = emptyList())
        merchants.createMerchant(draft)
        val pack = RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, 1, listOf(
            RulePackMerchant("米 饭", SupplyMode.DELIVERY.code, pickupPoints = listOf("北门")),
        ))
        val preview = service.previewTemplate(pack.encode().toByteArray())
        assertThat(preview.merchants.single().status).isEqualTo(TemplateDiffStatus.FILL)
        merchants.updateMerchant(draft.copy(notes = "刚修改"))
        val result = runCatching { service.confirmTemplate(preview, setOf(preview.merchants.single().sourceId)) }
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("重新预览")
        assertThat(service.exportFull().groups).isEmpty()
        assertThat(service.exportFull().merchants.single().notes).isEqualTo("刚修改")
    }

    @Test
    fun b08_profileFields_roundtripBackupAndKeepPrivateOutOfSharedPack() = runTest {
        val id = merchants.createMerchant(
            MerchantDraft(
                name = "甜品屋",
                notes = "微辣就很辣",
                personalReview = "份量偏小，不值这个价",
                publicIntro = "手工现做，适合下午茶",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        ).merchant.id
        val contacts = MerchantContactRepository(database)
        contacts.save(MerchantContact(merchantId = id, wechatId = "sweet_home", sourceLabel = "甜品清单"))

        // 全量备份往返：私人备注 / 本人评价 / 可分享介绍 / 出处说明都随备份保留。
        val personalJson = service.encode(service.exportFull())
        service.clearAllData(store)
        assertThat(contacts.listAll()).isEmpty()
        service.importFull(service.decode(personalJson), FullImportMode.MERGE, store)

        val restored = merchants.observeMerchant(id).first()?.merchant
        assertThat(restored?.notes).isEqualTo("微辣就很辣")
        assertThat(restored?.personalReview).isEqualTo("份量偏小，不值这个价")
        assertThat(restored?.publicIntro).isEqualTo("手工现做，适合下午茶")
        assertThat(contacts.listForMerchant(id).single().sourceLabel).isEqualTo("甜品清单")

        // 对外清单只带可分享介绍；私人备注与本人评价不进入 RulePack 结构。
        val exported = service.rulePackCatalog().choices.single().merchant
        assertThat(exported.publicIntro).isEqualTo("手工现做，适合下午茶")
    }

    @Test
    fun publicPackRejectsInvalidTimesBeforeWritingAnyMerchants() = runTest {
        val rule = BookingWindowRule("b", CampusMealSlot.BREAKFAST, pickupMinuteOfDay = 450)
        for (invalid in listOf(
            rule.copy(pickupMinuteOfDay = 1440), rule.copy(cutoffMinuteOfDay = -1),
            rule.copy(cutoffMinuteOfDay = 600), rule.copy(openDayOffset = 15),
            rule.copy(repeat = BookingRepeat.WEEKLY, weekDays = listOf(8)),
            rule.copy(repeat = BookingRepeat.MONTHLY, monthDays = listOf(0)),
        )) {
            val pack = RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, 1, listOf(
                RulePackMerchant("早茶", SupplyMode.CAMPUS_GROUP_MEAL.code, bookingWindowRules = listOf(invalid)),
            ))
            val failure = runCatching { service.previewTemplate(pack.encode().toByteArray()) }.exceptionOrNull()
            assertThat(failure).hasMessageThat().contains("规则包内容损坏")
        }
        assertThat(service.exportFull().merchants).isEmpty()
    }

    @Test
    fun publicPackFillsMissingBreakfastAndKeepsLocalLunch() = runTest {
        val breakfast = BookingWindowRule(
            id = "private-id", slot = CampusMealSlot.BREAKFAST,
            repeat = BookingRepeat.WEEKLY, weekDays = listOf(1, 5),
            openMinuteOfDay = 1140, openDayOffset = 1, cutoffMinuteOfDay = 1320,
            cutoffDayOffset = 1, pickupMinuteOfDay = 450,
        )
        val lunch = BookingWindowRule("mine", CampusMealSlot.LUNCH, cutoffMinuteOfDay = 620)
        val draft = MerchantDraft(
            name = "早餐铺", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
            ruleNote = "周五提前备餐", bookingWindowRules = listOf(breakfast, lunch.copy(cutoffMinuteOfDay = 600)),
        )
        val sender = merchants.createMerchant(draft).merchant
        val pack = service.rulePackCatalog().preview(setOf(sender.id))
        assertThat(pack.encode()).doesNotContain("private-id")
        val bytes = pack.encode().toByteArray()
        val receiver = newInMemoryDb()
        try {
            val repository = MerchantRepository(receiver, clock)
            val target = BackupService(receiver, clock, repository)
            val local = repository.createMerchant(draft.copy(ruleNote = null, bookingWindowRules = listOf(lunch))).merchant
            val preview = target.previewTemplate(bytes)
            assertThat(preview.merchants.single().status).isEqualTo(TemplateDiffStatus.FILL)
            target.confirmTemplate(preview, preview.selectableIds)
            val result = repository.observeMerchant(local.id).first()!!.merchant
            assertThat(result.ruleNote).isEqualTo("周五提前备餐")
            val imported = result.bookingWindowRules.single { it.slot == CampusMealSlot.BREAKFAST }
            assertThat(imported.copy(id = breakfast.id)).isEqualTo(breakfast)
            assertThat(result.bookingWindowRules).containsExactly(lunch, imported)
            assertThat(target.previewTemplate(bytes).selectableIds).isEmpty()
        } finally {
            receiver.close()
        }
    }

    @Test
    fun templatePreviewNeverCrossesPersonalBackupBoundary() = runTest {
        seedSampleData()
        val full = service.exportFull()
        val legacy = service.exportTemplate()
        val bytes = service.encode(legacy).toByteArray()
        val public = RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, 1, listOf(RulePackMerchant("米饭", "DELIVERY")))
        val failures = listOf(
            service.encode(full).toByteArray() to "个人备份",
            BackupArchiveCodec.encodeArchive(service.encode(full), emptyMap()) to "个人备份",
            public.copy(schemaVersion = 99).encode().toByteArray() to "更新",
            service.encode(legacy.copy(schemaVersion = 99)).toByteArray() to "更新",
            "{private-value".toByteArray() to "重新获取",
        )
        failures.forEach { (input, hint) ->
            val error = runCatching { service.previewTemplate(input) }.exceptionOrNull()
            assertThat(error?.message).contains(hint)
            assertThat(error?.message).doesNotContain("private-value")
        }
        assertThat(service.previewTemplate(bytes).merchants.single().status).isEqualTo(TemplateDiffStatus.SKIP)
        assertThat(runCatching { service.importFullArchive(bytes, FullImportMode.RESTORE, store) }.isFailure).isTrue()
        assertThat(runCatching { service.importFull(legacy, FullImportMode.RESTORE, store) }.isFailure).isTrue()
        assertThat(service.exportFull()).isEqualTo(full)
        assertThat(service.listSnapshots(store)).isEmpty()
    }

    @Test
    fun legacyRulePackKeepsTwoLocalMembershipsAcrossReopen() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun open() = Room.databaseBuilder(context, CampusEatsDatabase::class.java, "private-groups.db")
            .allowMainThreadQueries().build()
        val legacy = """
            {"type":"CAMPUS_RULE_PACK","schemaVersion":1,"updatedAtEpochMillis":1,
             "merchants":[{"name":"早餐铺","supplyMode":"DELIVERY","ruleNote":"九点截单",
                           "groups":["外来甲","外来乙"],"groupIds":["old-id"]}]}
        """.trimIndent().toByteArray()
        val db = open()
        val before = try {
            val repo = MerchantRepository(db, clock)
            val backup = BackupService(db, clock, repo)
            val ids = listOf("私有乙", "私有甲").map { repo.createGroup(it).id }.toSet()
            repo.createMerchant(MerchantDraft(name = "早餐铺", supplyMode = SupplyMode.DELIVERY,
                groupIds = ids, channels = emptyList()))
            val personal = backup.decode(backup.encode(backup.exportFull()))
            assertThat(personal.merchants.single().groupIds).containsExactlyElementsIn(ids)
            val preview = backup.previewTemplate(legacy)
            backup.confirmTemplate(preview, preview.selectableIds)
            personal
        } finally {
            db.close()
        }
        val reopened = open()
        try {
            val backup = BackupService(reopened, clock, MerchantRepository(reopened, clock))
            val stored = backup.exportFull()
            assertThat(stored.groups).isEqualTo(before.groups)
            assertThat(stored.merchants.single().groupIds).isEqualTo(before.merchants.single().groupIds)
            assertThat(stored.merchants.single().ruleNote).isEqualTo("九点截单")
            assertThat(backup.previewTemplate(legacy).selectableIds).isEmpty()
        } finally {
            reopened.close()
        }
    }

    @Test
    fun templatePreviewRollsBackFailedBatchAndPersistsRetryWithoutDuplicates() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun open() = Room.databaseBuilder(context, CampusEatsDatabase::class.java, "rule-pack-reopen.db")
            .allowMainThreadQueries().build()
        val pack = RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, 1, listOf(
            RulePackMerchant("早餐", "DELIVERY", pickupPoints = listOf("东门")),
            RulePackMerchant("午餐", "DELIVERY", channels = listOf(
                RulePackChannel(ChannelPlatform.MEITUAN, "", "https://example.com/lunch"),
            )),
        )).encode().toByteArray()
        val receiver = open()
        try {
            val backup = BackupService(receiver, clock, MerchantRepository(receiver, clock))
            val preview = backup.previewTemplate(pack)
            receiver.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_channel BEFORE INSERT ON channel_entries BEGIN SELECT RAISE(ABORT,'test'); END",
            )
            assertThat(runCatching { backup.confirmTemplate(preview, preview.selectableIds) }.isFailure).isTrue()
            val rolledBack = backup.exportFull()
            assertThat(rolledBack.merchants).isEmpty()
            assertThat(rolledBack.groups).isEmpty()
            assertThat(rolledBack.pickupPoints).isEmpty()
            receiver.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_channel")
            backup.confirmTemplate(preview, preview.selectableIds)
            assertThat(runCatching { backup.confirmTemplate(preview, preview.selectableIds) }.isFailure).isTrue()
        } finally {
            receiver.close()
        }
        val reopened = open()
        try {
            val backup = BackupService(reopened, clock, MerchantRepository(reopened, clock))
            assertThat(backup.previewTemplate(pack).selectableIds).isEmpty()
            val stored = backup.exportFull()
            assertThat(stored.merchants).hasSize(2)
            val breakfast = stored.merchants.single { it.name == "早餐" }
            assertThat(breakfast.defaultPickupPointIds).containsExactly(stored.pickupPoints.single().id)
            assertThat(breakfast.groupIds).isEmpty()
            assertThat(stored.groups).isEmpty()
            assertThat(stored.channels.single().merchantId).isEqualTo(stored.merchants.single { it.name == "午餐" }.id)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun templatePreviewUsesNamesNotExternalIdsOrGroupNumbersAndIgnoresPrivateMemberships() = runTest {
        seedSampleData()
        val before = service.exportFull()
        val original = before.merchants.single()
        val group = before.groups.single()
        val incoming = before.copy(
            mode = BackupMode.TEMPLATE,
            merchants = listOf(original.copy(name = "不同商家", aliases = listOf("五群"), groupIds = listOf(group.id))),
            groups = listOf(group.copy(name = "早饭")),
        )
        val preview = service.previewTemplate(service.encode(incoming).toByteArray())
        assertThat(preview.merchants.single().status).isEqualTo(TemplateDiffStatus.ADD)
        service.confirmTemplate(preview, preview.selectableIds)
        val after = service.exportFull()
        assertThat(after.merchants).contains(original)
        val added = after.merchants.single { it.name == "不同商家" }
        assertThat(added.id).isNotEqualTo(original.id)
        assertThat(added.groupIds).isEmpty()
        assertThat(after.groups).isEqualTo(before.groups)
        assertThat(after.channels.map { it.merchantId }).containsExactly(added.id, original.id)

        val fill = RulePack(RULE_PACK_TYPE, LEGACY_RULE_PACK_VERSION, 1, listOf(
            RulePackMerchant("甜 品店a", "DELIVERY", pickupPoints = listOf("南门")),
            RulePackMerchant("又一家", "DELIVERY", aliases = listOf("五群")),
            RulePackMerchant("同名", "DELIVERY"),
            RulePackMerchant("同 名", "DELIVERY"),
        ))
        val diff = service.previewTemplate(fill.encode().toByteArray())
        assertThat(diff.merchants.map { it.status }).containsExactly(
            TemplateDiffStatus.FILL, TemplateDiffStatus.ADD, TemplateDiffStatus.AMBIGUOUS, TemplateDiffStatus.AMBIGUOUS,
        ).inOrder()
        assertThat(runCatching { service.confirmTemplate(diff, diff.merchants.map { it.sourceId }.toSet()) }.isFailure).isTrue()
        val summary = service.confirmTemplate(diff, setOf(diff.merchants.first().sourceId))
        assertThat(summary.groupsAdded).isEqualTo(0)
        val linked = service.exportFull()
        assertThat(linked.merchants).hasSize(2)
        assertThat(linked.merchants.single { it.id == original.id }.groupIds)
            .containsExactly(group.id)
    }

    private suspend fun seedPantryAndTracked(merchantId: String) {
        pantry.upsert(
            PantryItemDraft(
                merchantId = merchantId,
                itemName = "辛拉面",
                quantity = 3,
                unit = "包",
                storageType = PantryStorageType.FRIDGE,
                producedOnEpochDay = 20_000,
                expiresOnEpochDay = 20_010,
                referencePriceCents = 1500,
                note = "临期优先吃",
            ),
        )
        tracked.upsert(
            TrackedItemDraft(
                merchantId = merchantId,
                itemName = "生吐司",
                tag = TrackedItemTag.STAPLE,
                targetPriceNote = "20 元以内",
            ),
        )
    }

    // ---------------------------------------------------------------------
    // 验收 1：双模式导出脱敏边界
    // ---------------------------------------------------------------------

    @Test
    fun exportTemplate_stripsStanceNotesMealsAndPhotos() = runTest {
        seedSampleData()

        val file = service.exportTemplate()
        val text = service.encode(file)

        assertThat(text).doesNotContain("merchant-shared-1")
        assertThat(text).doesNotContain("午饭")
        assertThat(file.groups).isEmpty()
        assertThat(file.channels.single().merchantId).isEqualTo(file.merchants.single().id)
        assertThat(file.channels.single().id).isNotEqualTo(service.exportFull().channels.single().id)

        // 顶层契约
        assertThat(file.schemaVersion).isEqualTo(BACKUP_SCHEMA_VERSION)
        assertThat(file.mode).isEqualTo(BackupMode.TEMPLATE)
        assertThat(text).contains("\"schemaVersion\": $BACKUP_SCHEMA_VERSION")

        // 白名单内的基础字段仍在
        assertThat(text).contains("同校甜品店")
        assertThat(text).contains("https://dpurl.cn/shared-a")

        // 敏感 / 私人标记一律不得出现
        assertThat(text).doesNotContain("apiKey")
        assertThat(text).doesNotContain("sk-")
        assertThat(text).doesNotContain("content://")
        assertThat(text).doesNotContain(".jpg")
        assertThat(text).doesNotContain("photoPaths")
        assertThat(text).doesNotContain("stance")
        assertThat(text).doesNotContain("noteUrl")
        assertThat(text).doesNotContain("reviewNote")
        assertThat(text).doesNotContain("couponNote")
        assertThat(text).doesNotContain("分量足的私人短评")
        assertThat(text).doesNotContain("神券¥5")

        // 模板不含用餐记录 / 查价计划 / 开团活动
        assertThat(file.meals).isEmpty()
        assertThat(file.priceCheckPlans).isEmpty()
        assertThat(file.groupBuyActivities).isEmpty()
    }

    @Test
    fun exportFull_keepsStructuredRecordsButDropsLocalPhotosAndKeys() = runTest {
        seedSampleData()

        val file = service.exportFull()
        val text = service.encode(file)

        assertThat(file.mode).isEqualTo(BackupMode.FULL)
        assertThat(file.meals).hasSize(1)
        assertThat(file.priceCheckPlans).hasSize(1)
        assertThat(file.groupBuyActivities).hasSize(1)

        // 结构化文本保留
        assertThat(text).contains("招牌菜A")
        assertThat(text).contains("分量足的私人短评")

        // 本机配图路径与任何 Key 标记不得泄漏
        assertThat(text).doesNotContain("meal_a.jpg")
        assertThat(text).doesNotContain(".jpg")
        assertThat(text).doesNotContain("content://")
        assertThat(text).doesNotContain("photoPaths")
        assertThat(text).doesNotContain("apiKey")
        assertThat(text).doesNotContain("sk-")
    }

    @Test
    fun fullBackupRoundTripsActivityTags() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-tags",
                name = "标签店",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            )
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "面包饭团团",
                tags = listOf("面包", "饭团"),
            )
        )

        val file = service.exportFull()
        assertThat(file.groupBuyActivities.single().tags).containsExactly("面包", "饭团")
        val text = service.encode(file)
        assertThat(text).contains("面包")

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetStore = DirectoryBackupFileStore(File(tempFolder.root, "tags-target"))
        targetService.importFull(targetService.decode(text), FullImportMode.RESTORE, targetStore)

        val restored = GroupBuyRepository(targetDb, clock).getActivity(activity.id)!!
        assertThat(restored.tags).containsExactly("面包", "饭团")
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsMerchantLocationAndMealStall() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-location",
                name = "三饭",
                supplyMode = SupplyMode.ON_SITE,
                venueKind = OnSiteKind.CANTEEN,
                school = "广东工业大学",
                campus = "大学城校区",
                canteen = "三饭",
                floor = "二楼",
                stall = "泰岛蛋",
                channels = emptyList(),
            )
        )
        val meal = meals.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("泰式打抛饭"),
                stall = "泰岛蛋",
                paidPriceCents = 1200,
            )
        )

        val file = service.exportFull()
        val text = service.encode(file)

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetStore = DirectoryBackupFileStore(File(tempFolder.root, "location-target"))
        targetService.importFull(targetService.decode(text), FullImportMode.RESTORE, targetStore)

        val restoredMerchant = MerchantRepository(targetDb, clock).observeMerchant(merchant.merchant.id).first()!!
        assertThat(restoredMerchant.merchant.school).isEqualTo("广东工业大学")
        assertThat(restoredMerchant.merchant.campus).isEqualTo("大学城校区")
        assertThat(restoredMerchant.merchant.canteen).isEqualTo("三饭")
        assertThat(restoredMerchant.merchant.floor).isEqualTo("二楼")
        assertThat(restoredMerchant.merchant.stall).isEqualTo("泰岛蛋")
        assertThat(restoredMerchant.merchant.venueKind).isEqualTo(OnSiteKind.CANTEEN)

        val restoredMeal = MealRecordRepository(targetDb, clock).observeRecord(meal.id).first()!!
        assertThat(restoredMeal.stall).isEqualTo("泰岛蛋")
        targetDb.close()
    }

    @Test
    fun legacyBackupWithoutLocationFields_decodesToNullDefaults() = runTest {
        // 旧版备份 JSON 不含学校 / 校区 / 食堂 / 楼层 / 档口列：解析按 null 回退，不报错。
        val legacyJson = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {"id": "m-old", "name": "老食堂", "aliases": [], "supplyMode": "ON_SITE"}
              ],
              "channels": [],
              "groups": [],
              "meals": [
                {"id": "meal-old", "merchantId": "m-old", "itemNames": ["旧菜"]}
              ]
            }
        """.trimIndent()
        val file = service.decode(legacyJson)
        assertThat(file.merchants.single().school).isNull()
        assertThat(file.merchants.single().campus).isNull()
        assertThat(file.merchants.single().canteen).isNull()
        assertThat(file.merchants.single().floor).isNull()
        assertThat(file.merchants.single().stall).isNull()
        assertThat(file.meals.single().stall).isNull()

        service.importFull(file, FullImportMode.RESTORE, store)
        val restored = merchants.observeMerchant("m-old").first()!!
        assertThat(restored.merchant.school).isNull()
        assertThat(restored.merchant.stall).isNull()
        // 旧备份缺 venueKind：回落 GENERIC，不凭 canteen 字段猜子类型。
        assertThat(restored.merchant.venueKind).isEqualTo(OnSiteKind.GENERIC)
        val restoredMeal = meals.observeRecord("meal-old").first()
        assertThat(restoredMeal?.stall).isNull()
    }

    @Test
    fun fullBackupRoundTripsActivityChannelChoiceAllThreeStates() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-channel",
                name = "入口店",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = listOf(
                    ChannelEntryDraft(
                        id = "c-ref",
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/ref",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        val referenced = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                summary = "引用入口场次",
                channelEntryId = "c-ref",
            ),
        )
        val custom = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                summary = "专用入口场次",
                customEntry = ActivityCustomEntry(
                    platform = ChannelPlatform.MINI_PROGRAM,
                    label = "快团团",
                    rawTarget = "tt://group/456",
                ),
            ),
        )
        val none = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                summary = "无入口场次",
            ),
        )

        val file = service.exportFull()
        val text = service.encode(file)

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetStore = DirectoryBackupFileStore(File(tempFolder.root, "activity-channel-target"))
        targetService.importFull(targetService.decode(text), FullImportMode.RESTORE, targetStore)

        val restoredRepo = GroupBuyRepository(targetDb, clock)
        val restoredReferenced = restoredRepo.getActivity(referenced.id)!!
        assertThat(restoredReferenced.channelEntryId).isEqualTo("c-ref")
        assertThat(restoredReferenced.customEntry).isNull()

        val restoredCustom = restoredRepo.getActivity(custom.id)!!
        assertThat(restoredCustom.channelEntryId).isNull()
        assertThat(restoredCustom.customEntry?.platform).isEqualTo(ChannelPlatform.MINI_PROGRAM)
        assertThat(restoredCustom.customEntry?.label).isEqualTo("快团团")
        assertThat(restoredCustom.customEntry?.rawTarget).isEqualTo("tt://group/456")

        val restoredNone = restoredRepo.getActivity(none.id)!!
        assertThat(restoredNone.channelEntryId).isNull()
        assertThat(restoredNone.customEntry).isNull()
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsSessionIdentityAndBookingState() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-session",
                name = "场次店",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            )
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                summary = "备份场次",
                deliveryStartEpochMillis = 1_760_000_000_000L,
                deliveryEndEpochMillis = 1_760_002_000_000L,
                pickupAtEpochMillis = 1_760_002_400_000L,
                mealDateEpochDay = 20000,
                mealSlot = CampusMealSlot.LUNCH,
                bookingKey = "link-1",
                bookingState = BookingState.ACCEPTING,
            )
        )

        val file = service.exportFull()
        val dto = file.groupBuyActivities.single()
        assertThat(dto.mealDateEpochDay).isEqualTo(20000)
        assertThat(dto.mealSlot).isEqualTo("LUNCH")
        assertThat(dto.bookingKey).isEqualTo("link-1")
        assertThat(dto.bookingState).isEqualTo("ACCEPTING")

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetStore = DirectoryBackupFileStore(File(tempFolder.root, "session-target"))
        targetService.importFull(targetService.decode(service.encode(file)), FullImportMode.RESTORE, targetStore)

        val restored = GroupBuyRepository(targetDb, clock).getActivity(activity.id)!!
        assertThat(restored.deliveryEndEpochMillis).isEqualTo(1_760_002_000_000L)
        assertThat(restored.deliveryStartEpochMillis).isEqualTo(1_760_000_000_000L)
        assertThat(restored.pickupAtEpochMillis).isEqualTo(1_760_002_400_000L)
        assertThat(restored.cutoffAtEpochMillis).isNull()
        assertThat(restored.mealDateEpochDay).isEqualTo(20000)
        assertThat(restored.mealSlot).isEqualTo(CampusMealSlot.LUNCH)
        assertThat(restored.bookingKey).isEqualTo("link-1")
        assertThat(restored.bookingState).isEqualTo(BookingState.ACCEPTING)
        targetDb.close()
    }

    @Test
    fun importFull_legacyActivityWithoutSessionFields_restoresAmbiguousDefaults() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [{"id": "m-legacy", "name": "旧版小店", "aliases": [], "supplyMode": "DELIVERY", "channels": []}],
              "groupBuyActivities": [{"id": "a-legacy", "merchantId": "m-legacy", "summary": "旧团", "activityMode": "CAMPUS_GROUP_MEAL", "isClosed": false, "disposition": "PENDING", "createdAtEpochMillis": 1, "updatedAtEpochMillis": 1}]
            }
        """.trimIndent()

        service.importFull(service.decode(legacy), FullImportMode.MERGE, store)

        val restored = requireNotNull(groupBuys.getActivity("a-legacy"))
        assertThat(restored.mealDateEpochDay).isNull()
        assertThat(restored.mealSlot).isNull()
        assertThat(restored.bookingKey).isNull()
        assertThat(restored.bookingState).isEqualTo(BookingState.UNKNOWN)
    }

    @Test
    fun importFull_legacyActivityWithoutTags_restoresEmptyTagsAndDoesNotFail() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [{"id": "m-legacy", "name": "旧版小店", "aliases": [], "supplyMode": "DELIVERY", "channels": []}],
              "groupBuyActivities": [{"id": "a-legacy", "merchantId": "m-legacy", "summary": "旧团", "activityMode": "CAMPUS_GROUP_MEAL", "isClosed": false, "disposition": "PENDING", "createdAtEpochMillis": 1, "updatedAtEpochMillis": 1}]
            }
        """.trimIndent()

        service.importFull(service.decode(legacy), FullImportMode.MERGE, store)

        val restored = requireNotNull(groupBuys.getActivity("a-legacy"))
        assertThat(restored.tags).isEmpty()
    }

    @Test
    fun importFull_unknownSupplyModeCode_failsWithoutSilentFallback() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [{"id": "m-legacy", "name": "旧版小店", "aliases": [], "supplyMode": "NOT_A_REAL_MODE", "channels": []}],
              "groupBuyActivities": []
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                service.importFull(service.decode(legacy), FullImportMode.MERGE, store)
            }
        }
    }

    @Test
    fun importFull_unknownVenueKindCode_failsWithoutSilentFallback() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [{"id": "m-legacy", "name": "旧版小店", "aliases": [], "supplyMode": "ON_SITE", "venueKind": "NOT_A_REAL_VENUE_KIND", "channels": []}],
              "groupBuyActivities": []
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                service.importFull(service.decode(legacy), FullImportMode.MERGE, store)
            }
        }
    }

    // ---------------------------------------------------------------------
    // 验收：本地识别词表随个人全量备份往返，模板不导出
    // ---------------------------------------------------------------------

    @Test
    fun exportFull_carriesKeywordLexiconAndRestoresItOnImport() = runTest {
        val customization = LocalKeywordDto(
            open = listOf("出炉"),
            stop = listOf("关团"),
            block = listOf("广告"),
        )
        keywordStore.writeKeywords(customization)

        val file = service.exportFull()
        assertThat(file.localKeywords).isEqualTo(customization)
        val text = service.encode(file)
        assertThat(text).contains("localKeywords")
        assertThat(text).contains("出炉")

        val targetDb = newInMemoryDb()
        val targetKeywords = InMemoryLocalKeywordStore()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock), keywords = targetKeywords)
        val targetStore = DirectoryBackupFileStore(File(tempFolder.root, "target-snapshots"))

        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            targetStore,
        )

        assertThat(targetKeywords.readKeywords()).isEqualTo(customization)
        targetDb.close()
    }

    @Test
    fun exportFullRoundTripsAnExplicitlyClearedGlobalLexicon() = runTest {
        keywordStore.writeKeywords(LocalKeywordDto())
        val backup = service.encode(service.exportFull())
        keywordStore.writeKeywords(LocalKeywordDto(open = listOf("旧开团")))
        service.importFull(service.decode(backup), FullImportMode.RESTORE, store)
        assertThat(keywordStore.readKeywords()).isEqualTo(LocalKeywordDto())
    }

    @Test
    fun legacyMissingWordsDifferFromExplicitlyClearedWordsAndConfiguredWords() = runTest {
        seedSampleData()
        val source = WatchSourceDto(
            id = "old", merchantId = "merchant-shared-1", sourceName = "旧群",
            sourceType = WatchSourceType.GROUP_CHAT.name, enabled = true,
            triggerKeywords = listOf("旧触发词"), createdAtEpochMillis = 1L,
        )
        val file = service.exportFull().copy(watchSources = listOf(
            source,
            source.copy(id = "cleared", sourceName = "已清空", keywordList = StoredKeywordList(followsGlobal = emptySet())),
            source.copy(id = "custom", sourceName = "旧自定义", keywordList = StoredKeywordList(
                open = listOf("暗号"), stop = listOf("已满"), block = listOf("请勿打扰"),
            )),
        ))
        service.importFull(service.decode(service.encode(file)), FullImportMode.RESTORE, store)
        val global = StoredKeywordList(listOf("开团"), listOf("截单"), listOf("广告"))
        val repo = WatchSourceRepository(database, clock, flowOf(global))
        repo.prepareLegacyKeywordInheritance()
        val restored = repo.listEnabled().associateBy { it.id }
        assertThat(restored.getValue("old").unifiedTriggerKeywords).containsExactly("旧触发词")
        assertThat(restored.getValue("old").keywordList.stop).containsExactly("截单")
        assertThat(restored.getValue("old").keywordList.block).containsExactly("广告")
        assertThat(restored.getValue("cleared").hasEmptyCondition).isTrue()
        assertThat(restored.getValue("cleared").keywordList.totalCount()).isEqualTo(0)
        assertThat(restored.getValue("custom").unifiedTriggerKeywords).containsExactly("暗号")
        assertThat(restored.getValue("custom").keywordList.stop).containsExactly("已满")
        assertThat(restored.getValue("custom").keywordList.block).containsExactly("请勿打扰")
    }

    @Test
    fun exportTemplate_neverCarriesPersonalKeywordLexicon() = runTest {
        keywordStore.writeKeywords(LocalKeywordDto(open = listOf("出炉")))

        val file = service.exportTemplate()
        val text = service.encode(file)

        assertThat(file.localKeywords).isNull()
        assertThat(text).doesNotContain("localKeywords")
        assertThat(text).doesNotContain("出炉")
    }

    @Test
    fun importFull_legacyBackupWithoutKeywords_keepsLocalCustomization() = runTest {
        keywordStore.writeKeywords(
            LocalKeywordDto(open = listOf("出炉"), stop = listOf("截单"))
        )
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000
            }
        """.trimIndent()

        service.importFull(service.decode(legacy), FullImportMode.MERGE, store)

        val after = keywordStore.readKeywords()
        assertThat(after.open).containsExactly("出炉")
        assertThat(after.stop).containsExactly("截单")
    }

    @Test
    fun importFull_legacyMiniProgramPlatforms_mapToMiniProgramAndKeepAlias() = runTest {
        val legacy = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-legacy-1",
                    name = "接龙面包店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.ONLINE_BAKERY.code,
                    stance = null,
                )
            ),
            channels = listOf(
                ChannelDto(
                    id = "c-1",
                    merchantId = "m-legacy-1",
                    platform = "QUNJIELONG",
                    label = "群接龙",
                    rawTarget = "#小程序://群接龙/demoA",
                    isPreferred = true,
                ),
                ChannelDto(
                    id = "c-2",
                    merchantId = "m-legacy-1",
                    platform = "KUAITUANTUAN",
                    label = "快团团",
                    rawTarget = "#小程序://快团团/demoB",
                    isPreferred = false,
                ),
                ChannelDto(
                    id = "c-3",
                    merchantId = "m-legacy-1",
                    platform = "WECHAT_MINI_PROGRAM",
                    label = "小程序店",
                    rawTarget = "#小程序://面包店/demoC",
                    isPreferred = false,
                ),
            ),
        )

        service.importFull(legacy, FullImportMode.MERGE, store)

        val profile = merchants.observeMerchant("m-legacy-1").first()
        assertThat(profile).isNotNull()
        val channels = profile!!.channels
        assertThat(channels).hasSize(3)
        assertThat(channels.all { it.platform == ChannelPlatform.MINI_PROGRAM }).isTrue()
        val byId = channels.associateBy { it.id }
        assertThat(byId["c-1"]!!.label).isEqualTo("群接龙")
        assertThat(byId["c-1"]!!.rawTarget).isEqualTo("#小程序://群接龙/demoA")
        assertThat(byId["c-2"]!!.label).isEqualTo("快团团")
        assertThat(byId["c-3"]!!.label).isEqualTo("小程序店")
    }

    @Test
    fun importFull_legacyMiniProgramWithEmptyLabel_backfillsLegacyDisplayName() = runTest {
        val legacy = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-legacy-2",
                    name = "接龙面包店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.ONLINE_BAKERY.code,
                    stance = null,
                )
            ),
            channels = listOf(
                ChannelDto(
                    id = "c-4",
                    merchantId = "m-legacy-2",
                    platform = "QUNJIELONG",
                    label = "",
                    rawTarget = "#小程序://群接龙/demoD",
                    isPreferred = true,
                ),
                ChannelDto(
                    id = "c-5",
                    merchantId = "m-legacy-2",
                    platform = "KUAITUANTUAN",
                    label = "   ",
                    rawTarget = "#小程序://快团团/demoE",
                    isPreferred = false,
                ),
                ChannelDto(
                    id = "c-6",
                    merchantId = "m-legacy-2",
                    platform = "WECHAT_MINI_PROGRAM",
                    label = "",
                    rawTarget = "#小程序://面包店/demoF",
                    isPreferred = false,
                ),
            ),
        )

        service.importFull(legacy, FullImportMode.MERGE, store)

        val profile = requireNotNull(merchants.observeMerchant("m-legacy-2").first())
        val byId = profile.channels.associateBy { it.id }
        assertThat(byId["c-4"]!!.label).isEqualTo("群接龙")
        assertThat(byId["c-5"]!!.label).isEqualTo("快团团")
        assertThat(byId["c-6"]!!.label).isEqualTo("微信小程序")
        assertThat(profile.channels.all { it.platform == ChannelPlatform.MINI_PROGRAM }).isTrue()
    }

    @Test
    fun importFull_legacyMealWithoutSlotAndUntimedRoundTripsSafely() = runTest {
        val legacy = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-legacy-meal",
                    name = "旧版小馆",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.DELIVERY.code,
                    stance = "FAVORITE",
                )
            ),
            meals = listOf(
                MealDto(
                    id = "r-legacy",
                    merchantId = "m-legacy-meal",
                    channelEntryId = null,
                    eatenAtEpochMillis = null,
                    itemNames = listOf("双拼"),
                    paidPriceCents = 1200,
                    // 旧备份缺 mealSlot 字段，反序列化应为 null。
                )
            ),
        )

        service.importFull(legacy, FullImportMode.MERGE, store)

        val records = meals.observeRecords("m-legacy-meal").first()
        assertThat(records).hasSize(1)
        val restored = records.single()
        assertThat(restored.eatenAtEpochMillis).isNull()
        assertThat(restored.mealSlot).isNull()
        assertThat(restored.paidPriceCents).isEqualTo(1200L)

        val profile = merchants.observeMerchant("m-legacy-meal").first()
        assertThat(profile!!.merchant.stance).isEqualTo(MerchantStance.FAVORITE)

        // 全量导出回带餐段枚举名；带餐段的记录可再次往返。
        val withSlot = MealRecordDraft(
            merchantId = "m-legacy-meal",
            mealSlot = com.campuseats.storage.MealSlot.DINNER,
            itemNames = listOf("串"),
        )
        meals.upsert(withSlot)
        val text = service.encode(service.exportFull())
        assertThat(text).contains("DINNER")
    }

    @Test
    fun unassignedMeal_roundTripsSnapshotThroughFullBackup() = runTest {
        meals.upsert(
            MealRecordDraft(
                merchantId = null,
                merchantNameSnapshot = "校门口糖水铺",
                itemNames = listOf("绿豆沙"),
                paidPriceCents = 800,
            ),
        )

        val file = service.exportFull()
        val dto = file.meals.single()
        assertThat(dto.merchantId).isNull()
        assertThat(dto.merchantNameSnapshot).isEqualTo("校门口糖水铺")

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetMeals = MealRecordRepository(targetDb, clock)
        targetService.importFull(service.decode(service.encode(file)), FullImportMode.RESTORE, store)

        val restored = targetMeals.allRecords().single()
        assertThat(restored.merchantId).isNull()
        assertThat(restored.merchantNameSnapshot).isEqualTo("校门口糖水铺")
        assertThat(restored.itemNames).containsExactly("绿豆沙")
        targetDb.close()
    }

    // ---------------------------------------------------------------------
    // 验收 2：模板增量合并去重幂等、保留本地编辑
    // ---------------------------------------------------------------------
    @Test
    fun importTemplate_isIdempotentAndPreservesLocalEdits() = runTest {
        seedSampleData()
        val template = service.encode(service.exportTemplate())

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetMerchants = MerchantRepository(targetDb, clock)

        // 目标库已有同 UUID 商家，但立场 / 备注是本地编辑，导入不得覆盖。
        targetMerchants.createMerchant(
            MerchantDraft(
                id = "merchant-shared-1",
                name = "同校甜品店",
                supplyMode = SupplyMode.DELIVERY,
                stance = MerchantStance.AVOID,
                noteUrl = "本地私人备注",
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.MEITUAN,
                        label = "本地旧入口",
                        rawTarget = "https://local/old",
                        isPreferred = true,
                    )
                ),
            )
        )

        val first = targetService.importTemplate(targetService.decode(template))
        assertThat(first.merchantsAdded).isEqualTo(0)
        assertThat(first.groupsAdded).isEqualTo(0)
        assertThat(first.channelsAdded).isEqualTo(1)

        // 既有商家本地立场与备注保留
        val profile = targetMerchants.observeMerchant("merchant-shared-1").first()
        assertThat(profile!!.merchant.stance).isEqualTo(MerchantStance.AVOID)
        assertThat(profile.merchant.noteUrl).isEqualTo("本地私人备注")

        // 第二次导入：数量不变，幂等
        val second = targetService.importTemplate(targetService.decode(template))
        assertThat(second.merchantsAdded).isEqualTo(0)
        assertThat(second.groupsAdded).isEqualTo(0)
        assertThat(second.channelsAdded).isEqualTo(0)

        assertThat(targetDb.merchantDao().getAllMerchants()).hasSize(1)
        assertThat(targetDb.merchantDao().getAllChannels()).hasSize(2)
        assertThat(targetDb.customGroupDao().getAllGroups()).isEmpty()

        targetDb.close()
    }

    @Test
    fun importTemplate_keepsOnlyPublicLegacyDataAndPreservesLocalPreferences() = runTest {
        seedSampleData()
        val local = "merchant-shared-1"
        seedPantryAndTracked(local)
        watchSources.save(local, "本地群", WatchSourceType.GROUP_CHAT, parseMode = ParseMode.LOCAL_ONLY)
        val before = service.exportFull()
        val legacy = """
            {
              "schemaVersion": 1, "mode": "TEMPLATE", "exportedAtEpochMillis": 1,
              "merchants": [
                {"id":"merchant-shared-1","name":"同校甜品店","aliases":[],"supplyMode":"DELIVERY",
                 "stance":"AVOID","notes":"外来备注","noteUrl":"外来链接","isArchived":true},
                {"id":"new","name":"早餐铺","aliases":["早餐"],"supplyMode":"CAMPUS_GROUP_MEAL",
                 "groupIds":["g"],"stance":"FAVORITE","notes":"私人心得","noteUrl":"个人地址","isArchived":true}
              ],
              "groups":[{"id":"g","name":"早点","sortOrder":0}],
              "channels":[
                {"id":"public","merchantId":"new","platform":"QUNJIELONG","label":"接龙",
                 "rawTarget":"公开小程序","isPreferred":true},
                {"id":"group-name","merchantId":"new","platform":"WECHAT_GROUP","label":"微信群名",
                 "rawTarget":"校内拼单群","isPreferred":false},
                {"id":"group-invite","merchantId":"new","platform":"WECHAT_GROUP","label":"群入口",
                 "rawTarget":"https://private-invite.example/secret","isPreferred":true},
                {"id":"private","merchantId":"new","platform":"MERCHANT_DM","label":"客服私聊",
                 "rawTarget":"私人账号","isPreferred":true},
                {"id":"custom","merchantId":"new","platform":"CUSTOM_LINK","label":"私人地址",
                 "rawTarget":"家庭住址","isPreferred":true}
              ],
              "trackedItems":[
                {"id":"want","merchantId":"new","itemName":"私藏","tag":"WANT_TO_TRY",
                 "targetPriceNote":"目标价","createdAtEpochMillis":1,"updatedAtEpochMillis":1},
                {"id":"extra","merchantId":"merchant-shared-1","itemName":"外来偏好","tag":"AVOID",
                 "createdAtEpochMillis":1,"updatedAtEpochMillis":1}
              ],
              "watchSources":[
                {"id":"dm","merchantId":"new","sourceName":"客服私聊","sourceType":"MERCHANT_DM",
                 "enabled":true,"parseMode":"AI_HOSTED","createdAtEpochMillis":1},
                {"id":"other","merchantId":"merchant-shared-1","sourceName":"本地群","sourceType":"GROUP_CHAT",
                 "enabled":true,"parseMode":"AI_HOSTED","createdAtEpochMillis":1}
              ],
              "meals":[{"id":"meal","merchantId":"new","itemNames":["私人餐"]}],
              "apiKey":"private-key"
            }
        """.trimIndent()
        service.importTemplate(BackupArchiveCodec.decodeAuto(legacy.toByteArray(), service::decode).file)

        val after = service.exportFull()
        assertThat(after.trackedItems).isEqualTo(before.trackedItems)
        assertThat(after.watchSources).isEqualTo(before.watchSources)
        assertThat(after.meals).isEqualTo(before.meals)
        assertThat(after.merchants.single { it.id == local }).isEqualTo(before.merchants.single())
        val localId = after.merchants.single { it.name == "早餐铺" }.id
        assertThat(localId).isNotEqualTo("new")
        val added = requireNotNull(merchants.observeMerchant(localId).first())
        assertThat(added.merchant.name).isEqualTo("早餐铺")
        assertThat(added.merchant.aliases).containsExactly("早餐")
        assertThat(added.groups).isEmpty()
        assertThat(added.merchant.stance).isEqualTo(MerchantStance.TO_EXPLORE)
        assertThat(added.merchant.isArchived).isFalse()
        assertThat(added.merchant.notes).isNull()
        assertThat(added.merchant.noteUrl).isNull()
        assertThat(added.channels.map { it.rawTarget }).containsExactly("公开小程序", "校内拼单群", "")
        assertThat(added.channels.map { it.platform })
            .containsExactly(ChannelPlatform.MINI_PROGRAM, ChannelPlatform.WECHAT_GROUP, ChannelPlatform.WECHAT_GROUP)
        assertThat(added.channels.map { it.isPreferred }).containsExactly(false, false, false)
    }

    @Test
    fun importTemplate_fallbackMatchesByPlatformAndNormalizedName() = runTest {
        seedSampleData()
        val template = service.exportTemplate()
        // 退化情形：换一个新 UUID，仅靠平台 + 规范化名称匹配
        val rewritten = template.copy(
            merchants = template.merchants.map { it.copy(id = "merchant-new-uuid") },
            channels = template.channels.map { it.copy(merchantId = "merchant-new-uuid") },
        )

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetMerchants = MerchantRepository(targetDb, clock)
        targetMerchants.createMerchant(
            MerchantDraft(
                name = " 同校甜品店 ", // 带空格，规范化后应命中
                supplyMode = SupplyMode.DELIVERY,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.MEITUAN,
                        rawTarget = "https://dpurl.cn/shared-a",
                        isPreferred = true,
                    )
                ),
            )
        )

        val summary = targetService.importTemplate(rewritten)
        assertThat(summary.merchantsAdded).isEqualTo(0)
        assertThat(targetDb.merchantDao().getAllMerchants()).hasSize(1)

        targetDb.close()
    }

    // ---------------------------------------------------------------------
    // 验收 3：全量备份合并 / 清空恢复 + 回滚快照
    // ---------------------------------------------------------------------

    @Test
    fun importFull_merge_addsMissingRecordsWithoutOverwritingLocalEdits() = runTest {
        seedSampleData()
        val backup = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetMerchants = MerchantRepository(targetDb, clock)
        targetMerchants.createMerchant(
            MerchantDraft(
                id = "merchant-shared-1",
                name = "同校甜品店",
                supplyMode = SupplyMode.DELIVERY,
                stance = MerchantStance.AVOID,
                noteUrl = "本地私人备注",
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.MEITUAN,
                        rawTarget = "https://local/old",
                        isPreferred = true,
                    )
                ),
            )
        )

        val summary = targetService.importFull(
            targetService.decode(backup),
            FullImportMode.MERGE,
            store,
        )
        assertThat(summary.merchantsAdded).isEqualTo(0)
        assertThat(summary.mealsAdded).isEqualTo(1)
        assertThat(summary.plansAdded).isEqualTo(1)
        assertThat(summary.activitiesAdded).isEqualTo(1)

        // 增量合并执行前同样强制留存可读回的回滚快照（Spec #20）。
        assertThat(summary.snapshotName).isNotNull()
        assertThat(store.listSnapshots()).hasSize(1)
        val snapshotText = store.readSnapshot(summary.snapshotName!!)
        assertThat(snapshotText).isNotNull()
        val snapshot = targetService.decode(snapshotText!!)
        assertThat(snapshot.merchants.map { it.noteUrl }).contains("本地私人备注")

        val profile = targetMerchants.observeMerchant("merchant-shared-1").first()
        assertThat(profile!!.merchant.stance).isEqualTo(MerchantStance.AVOID)
        assertThat(profile.merchant.noteUrl).isEqualTo("本地私人备注")

        targetDb.close()
    }

    @Test
    fun restoreFull_writesReadableSnapshotBeforeClearingDatabase() = runTest {
        seedSampleData()
        val backup = service.encode(service.exportFull())

        // 目标库先放一批「本地」数据，清空恢复后应被备份内容替换
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetMerchants = MerchantRepository(targetDb, clock)
        targetMerchants.createMerchant(
            MerchantDraft(
                name = "即将被替换的本地店",
                supplyMode = SupplyMode.DELIVERY,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WEIDIAN,
                        rawTarget = "https://weidian.com/?userid=1",
                        isPreferred = true,
                    )
                ),
            )
        )

        val summary = targetService.importFull(
            targetService.decode(backup),
            FullImportMode.RESTORE,
            store,
        )

        // 回滚快照已落盘且可读回关键字数据
        assertThat(store.listSnapshots()).hasSize(1)
        assertThat(summary.snapshotName).isNotNull()
        val snapshotText = store.readSnapshot(summary.snapshotName!!)
        assertThat(snapshotText).isNotNull()
        val snapshot = targetService.decode(snapshotText!!)
        assertThat(snapshot.merchants.map { it.name }).contains("即将被替换的本地店")

        // 库内容已替换为备份内容
        val merchants = targetDb.merchantDao().getAllMerchants()
        assertThat(merchants.map { it.name }).containsExactly("同校甜品店")
        assertThat(targetDb.mealRecordDao().getAllRecords()).hasSize(1)
        assertThat(targetDb.priceCheckPlanDao().getAllPlans()).hasSize(1)
        assertThat(targetDb.groupBuyActivityDao().getAllActivities()).hasSize(1)

        targetDb.close()
    }

    @Test
    fun restoreFull_abortsWithoutClearingWhenSnapshotIsUnreadable() = runTest {
        seedSampleData()
        val backup = service.exportFull()

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val targetMerchants = MerchantRepository(targetDb, clock)
        targetMerchants.createMerchant(
            MerchantDraft(
                name = "必须保留的本地店",
                supplyMode = SupplyMode.DELIVERY,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WEIDIAN,
                        rawTarget = "https://weidian.com/?userid=2",
                        isPreferred = true,
                    )
                ),
            )
        )

        val failingStore = object : BackupFileStore {
            override suspend fun writeSnapshot(name: String, content: String): String = name
            override suspend fun readSnapshot(name: String): String? = null
            override suspend fun listSnapshots(): List<String> = emptyList()
        }

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                targetService.importFull(backup, FullImportMode.RESTORE, failingStore)
            }
        }

        // 快照不可读 → 不清库，本地数据原样保留
        assertThat(targetDb.merchantDao().getAllMerchants().map { it.name })
            .containsExactly("必须保留的本地店")

        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsMerchantNotesAndGroupBuyOrders() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "吐司专门店",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                notes = "微辣就很辣 / 周五不上新",
                menuText = "生吐司 ¥18\n海盐卷 ¥9",
                lunchBookingWindow = com.campuseats.storage.MealBookingWindow(
                    openMinuteOfDay = 19 * 60,
                    cutoffMinuteOfDay = 10 * 60 + 30,
                    openDayOffset = 1,
                ),
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WEIDIAN,
                        rawTarget = "https://weidian.com/?userid=toast",
                        isPreferred = true,
                    )
                ),
            )
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "周五吐司团",
                disposition = com.campuseats.storage.GroupBuyDisposition.JOINED,
            )
        )
        GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("生吐司", 2, 1800)),
                totalPaidCents = 3200,
                courier = CourierType.SF_EXPRESS_COLD,
                origin = "杭州",
                shipDateEpochDay = 20_000L,
                etaStartEpochDay = 20_005L,
                etaEndEpochDay = 20_006L,
                etaManuallyOverridden = true,
                notes = "切 6 片 / 放自提柜",
            )
        )

        val orderRepo = GroupBuyOrderRepository(database, clock)
        orderRepo.setReceived(orderRepo.getAllOrders().single().id, true)
        val file = service.exportFull()
        assertThat(file.merchants.single().notes).isEqualTo("微辣就很辣 / 周五不上新")
        assertThat(file.merchants.single().menuText).isEqualTo("生吐司 ¥18\n海盐卷 ¥9")
        assertThat(file.groupBuyOrders).hasSize(1)
        val text = service.encode(file)
        assertThat(text).contains("切 6 片 / 放自提柜")
        assertThat(text).doesNotContain("photoPaths")

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        val summary = targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-restored")),
        )

        assertThat(summary.ordersAdded).isEqualTo(1)
        assertThat(targetDb.merchantDao().getAllMerchants().single().notes)
            .isEqualTo("微辣就很辣 / 周五不上新")
        val restoredMerchant = MerchantRepository(targetDb, clock).observeMerchant(merchant.merchant.id).first()!!
        assertThat(restoredMerchant.merchant.menuText).isEqualTo("生吐司 ¥18\n海盐卷 ¥9")
        assertThat(restoredMerchant.merchant.lunchBookingWindow.cutoffMinuteOfDay).isEqualTo(10 * 60 + 30)
        assertThat(restoredMerchant.merchant.lunchBookingWindow.openDayOffset).isEqualTo(1)
        val restored = GroupBuyOrderRepository(targetDb, clock).observeOrders().first().single()
        assertThat(restored.received).isTrue()
        assertThat(restored.notes).isEqualTo("切 6 片 / 放自提柜")
        assertThat(restored.totalPaidCents).isEqualTo(3200)
        assertThat(restored.courier).isEqualTo(CourierType.SF_EXPRESS_COLD)
        assertThat(restored.etaStartEpochDay).isEqualTo(20_005L)
        assertThat(restored.etaEndEpochDay).isEqualTo(20_006L)
        assertThat(restored.etaManuallyOverridden).isTrue()
        assertThat(restored.shipDateEpochDay).isEqualTo(20_000L)
        targetDb.close()
    }

    @Test
    fun lockedPickupAndLearningHistorySurviveBothImportsButStayOutOfTemplates() = runTest {
        pickup.upsert(PickupPointDraft(id = "north", name = "北门"))
        val id = merchants.createMerchant(
            MerchantDraft(
                name = "午餐店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
                bookingWindowRules = listOf(
                    BookingWindowRule(id = "lunch", slot = CampusMealSlot.LUNCH, pickupMinuteOfDay = 720),
                ),
            ),
        ).merchant.id
        merchants.replaceDefaultPickupPointIds(id, listOf("north"))
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = id, summary = "午餐", providedPickupPointIds = listOf("north"),
                actualPickupPointId = "north", pickupNote = "取两份",
            ),
        )
        val rules = MerchantSuspectedRuleRepository(database, clock)
        val candidates = listOf(
            SuspectedRuleCandidate(SuspectedRuleCategory.WEEKDAY, "周三出摊"),
            SuspectedRuleCandidate(SuspectedRuleCategory.PICKUP_POINT, "北门"),
        )
        rules.mergeCandidates(id, candidates)
        rules.ignore(id, rules.listActive(id).single { it.text == "北门" }.id)
        val template = service.encode(service.exportTemplate())
        listOf("north", "周三出摊", "北门", "取两份", "pickupMinuteOfDay").forEach {
            assertThat(template).doesNotContain(it)
        }

        val text = service.encode(service.exportFull())
        for (mode in FullImportMode.entries) {
            val db = newInMemoryDb()
            val repo = MerchantRepository(db, clock)
            BackupService(db, clock, repo).importFull(service.decode(text), mode, store)
            val merchant = repo.getMerchant(id)!!.merchant
            assertThat(merchant.bookingWindowRules.single().pickupMinuteOfDay).isEqualTo(720)
            assertThat(merchant.defaultPickupPointIds).containsExactly("north")
            val activity = GroupBuyRepository(db, clock).observeActivities().first().single()
            assertThat(activity.actualPickupPointId).isEqualTo("north")
            assertThat(activity.pickupNote).isEqualTo("取两份")
            val restored = MerchantSuspectedRuleRepository(db, clock)
            assertThat(restored.listAll(id)).containsExactlyElementsIn(rules.listAll(id))
            assertThat(restored.mergeCandidates(id, candidates).map { it.text }).containsExactly("周三出摊")
            db.close()
        }
    }

    @Test
    fun fullBackupRoundTripsBookingWindowRules() = runTest {
        val breakfast = BookingWindowRule(
            id = "breakfast", slot = CampusMealSlot.BREAKFAST, openDayOffset = 2, cutoffDayOffset = 1,
            openMinuteOfDay = 1140, cutoffMinuteOfDay = 1320, pickupMinuteOfDay = 270,
            repeat = BookingRepeat.MONTHLY, monthDays = listOf(1, 15),
        )
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "规则窗口店",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                bookingWindowRules = listOf(
                    breakfast,
                    BookingWindowRule(
                        id = "rule-lunch",
                        slot = CampusMealSlot.LUNCH,
                        repeat = BookingRepeat.DAILY,
                        openMinuteOfDay = 11 * 60,
                        cutoffMinuteOfDay = 12 * 60 + 30,
                    ),
                    BookingWindowRule(
                        id = "rule-dinner",
                        slot = CampusMealSlot.DINNER,
                        repeat = BookingRepeat.WEEKLY,
                        weekDays = listOf(1, 3, 5),
                        openMinuteOfDay = 17 * 60 + 30,
                        cutoffMinuteOfDay = 19 * 60,
                        openDayOffset = 1,
                    ),
                ),
                channels = emptyList(),
            ),
        )

        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(merchantId = merchant.merchant.id, mealSlot = CampusMealSlot.BREAKFAST, mealDateEpochDay = 20000),
        )
        val file = service.exportFull()
        val text = service.encode(file)

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-rules")),
        )

        val restored = MerchantRepository(targetDb, clock).observeMerchant(merchant.merchant.id).first()!!
        val rules = restored.merchant.bookingWindowRules
        val restoredActivity = GroupBuyRepository(targetDb, clock).getActivity(activity.id)!!
        assertThat(restoredActivity.mealSlot).isEqualTo(CampusMealSlot.BREAKFAST)
        assertThat(restoredActivity.mealDateEpochDay).isEqualTo(20000)
        assertThat(rules).contains(breakfast)
        assertThat(rules).hasSize(3)
        val lunch = rules.single { it.slot == CampusMealSlot.LUNCH }
        assertThat(lunch.repeat).isEqualTo(BookingRepeat.DAILY)
        assertThat(lunch.openMinuteOfDay).isEqualTo(11 * 60)
        assertThat(lunch.cutoffMinuteOfDay).isEqualTo(12 * 60 + 30)
        val dinner = rules.single { it.slot == CampusMealSlot.DINNER }
        assertThat(dinner.repeat).isEqualTo(BookingRepeat.WEEKLY)
        assertThat(dinner.weekDays).containsExactly(1, 3, 5)
        assertThat(dinner.openDayOffset).isEqualTo(1)
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsOnlineScheduleRuleAndOldBackupDefaultsIrregular() = runTest {
        val onlineRule = OnlineScheduleRule(
            pattern = OnlineRepeat.WEEKLY,
            weekDays = listOf(2, 5),
            openMinuteOfDay = 10 * 60,
            cutoffMinuteOfDay = 12 * 60,
            shipDayOffset = 1,
        )
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "线上规律店",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        )
        merchants.updateOnlineScheduleRule(merchant.merchant.id, onlineRule)

        val text = service.encode(service.exportFull())
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-online-rule")),
        )

        val restored = MerchantRepository(targetDb, clock).observeMerchant(merchant.merchant.id).first()!!
        assertThat(restored.merchant.onlineScheduleRule).isEqualTo(onlineRule)
        targetDb.close()

        // 旧备份缺 onlineSchedule 字段：恢复为未配置（不定期），不生成预计场次。
        val legacy = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-legacy-online",
                    name = "旧线上店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.ONLINE_BAKERY.code,
                    stance = null,
                ),
            ),
        )
        service.importFull(legacy, FullImportMode.MERGE, store)
        val legacyProfile = merchants.observeMerchant("m-legacy-online").first()!!
        assertThat(legacyProfile.merchant.onlineScheduleRule.pattern).isEqualTo(OnlineRepeat.IRREGULAR)
        assertThat(legacyProfile.merchant.onlineScheduleRule.isConfigured).isFalse()
    }

    @Test
    fun importFull_legacyLunchDinnerWindows_convertedToDailyRules() = runTest {
        val legacyJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val legacy = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-legacy-window",
                    name = "旧窗口店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                    stance = null,
                    lunchBookingWindow = legacyJson.encodeToString(
                        MealBookingWindow(openMinuteOfDay = 11 * 60, cutoffMinuteOfDay = 12 * 60 + 30, openDayOffset = 1),
                    ),
                    dinnerBookingWindow = legacyJson.encodeToString(
                        MealBookingWindow(openMinuteOfDay = 17 * 60 + 30, cutoffMinuteOfDay = 19 * 60),
                    ),
                ),
            ),
        )

        service.importFull(legacy, FullImportMode.MERGE, store)

        val profile = merchants.observeMerchant("m-legacy-window").first()!!
        val rules = profile.merchant.bookingWindowRules
        assertThat(rules).hasSize(2)
        val lunch = rules.single { it.slot == CampusMealSlot.LUNCH }
        assertThat(lunch.repeat).isEqualTo(BookingRepeat.DAILY)
        assertThat(lunch.openMinuteOfDay).isEqualTo(11 * 60)
        assertThat(lunch.openDayOffset).isEqualTo(1)
        val dinner = rules.single { it.slot == CampusMealSlot.DINNER }
        assertThat(dinner.cutoffMinuteOfDay).isEqualTo(19 * 60)
        // 旧午 / 晚窗口投影仍可读，兼容既有展示。
        assertThat(profile.merchant.lunchBookingWindow.isConfigured).isTrue()
        assertThat(profile.merchant.dinnerBookingWindow.isConfigured).isTrue()
    }

    @Test
    fun fullBackupRoundTripsActivityOrderPickupPointAndSourceLastMemory() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(name = "吐司店", supplyMode = SupplyMode.ONLINE_BAKERY, channels = emptyList()),
        )
        pickup.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        val source = watchSources.save(
            merchantId = merchant.merchant.id,
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("pp-1"),
        )
        watchSources.setLastPickupPointId(source.id, "pp-1")
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "周五团",
                pickupPointId = "pp-1",
            ),
        )
        val orders = GroupBuyOrderRepository(database, clock)
        orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointId = "pp-1",
            ),
        )

        val file = service.exportFull()
        assertThat(file.groupBuyActivities.single().pickupPointId).isEqualTo("pp-1")
        assertThat(file.groupBuyOrders.single().pickupPointId).isEqualTo("pp-1")
        assertThat(file.watchSources.single().lastPickupPointId).isEqualTo("pp-1")

        val text = service.encode(file)
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snap-pickup-rt")),
        )

        val restoredActivity = GroupBuyRepository(targetDb, clock).observeActivities().first().single()
        val restoredOrder = GroupBuyOrderRepository(targetDb, clock).observeOrders().first().single()
        val restoredSource = WatchSourceRepository(targetDb, clock).observeAll().first().single()
        assertThat(restoredActivity.pickupPointId).isEqualTo("pp-1")
        assertThat(restoredOrder.pickupPointId).isEqualTo("pp-1")
        assertThat(restoredSource.lastPickupPointId).isEqualTo("pp-1")
        assertThat(targetDb.sourcePickupPointDao().listPointIdsForSource(source.id))
            .containsExactly("pp-1")
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsActivityProvidedPointsAndOrderActualPoint() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(name = "吐司店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        )
        pickup.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickup.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "周五团",
                pickupPointId = "pp-1",
                providedPickupPointIds = listOf("pp-1", "pp-2"),
            ),
        )
        GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointId = "pp-2",
            ),
        )

        val file = service.exportFull()
        assertThat(file.groupBuyActivities.single().providedPickupPointIds).containsExactly("pp-1", "pp-2")
        assertThat(file.groupBuyOrders.single().pickupPointId).isEqualTo("pp-2")

        val text = service.encode(file)
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snap-provided-rt")),
        )

        val restoredActivity = GroupBuyRepository(targetDb, clock).observeActivities().first().single()
        val restoredOrder = GroupBuyOrderRepository(targetDb, clock).observeOrders().first().single()
        assertThat(restoredActivity.providedPickupPointIds).containsExactly("pp-1", "pp-2")
        assertThat(restoredActivity.pickupPointId).isEqualTo("pp-1")
        assertThat(restoredOrder.pickupPointId).isEqualTo("pp-2")
        targetDb.close()
    }

    @Test
    fun legacyBackupWithoutProvidedField_restoresPrimaryAndRawWithoutCrash() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {"id": "m-legacy", "name": "旧版小店", "aliases": [], "supplyMode": "CAMPUS_GROUP_MEAL"}
              ],
              "pickupPoints": [
                {"id": "pp-1", "name": "三饭", "aliases": [], "sortOrder": 0, "createdAtEpochMillis": 1, "updatedAtEpochMillis": 1}
              ],
              "groupBuyActivities": [
                {
                  "id": "a-1",
                  "merchantId": "m-legacy",
                  "activityMode": "CAMPUS_GROUP_MEAL",
                  "summary": "旧团",
                  "isClosed": false,
                  "disposition": "PENDING",
                  "pickupPointId": "pp-1",
                  "pickupPointRaw": "三饭",
                  "createdAtEpochMillis": 1,
                  "updatedAtEpochMillis": 1
                }
              ],
              "groupBuyOrders": [
                {
                  "id": "o-1",
                  "activityId": "a-1",
                  "items": [{"name": "吐司", "quantity": 1, "unitPriceCents": 800}],
                  "totalPaidCents": 800,
                  "totalManuallyOverridden": false,
                  "pickupPointId": "pp-1",
                  "pickupPointRaw": "三饭",
                  "createdAtEpochMillis": 1,
                  "updatedAtEpochMillis": 1
                }
              ]
            }
        """.trimIndent()

        val file = service.decode(legacy)
        assertThat(file.groupBuyActivities.single().providedPickupPointIds).isEmpty()

        service.importFull(file, FullImportMode.MERGE, store)

        val restoredActivity = GroupBuyRepository(database, clock).observeActivities().first().single()
        assertThat(restoredActivity.pickupPointId).isEqualTo("pp-1")
        assertThat(restoredActivity.pickupPointRaw).isEqualTo("三饭")
        // 旧备份无多点字段：主点回填为唯一提供点，订单实际点原样接续。
        assertThat(restoredActivity.providedPickupPointIds).containsExactly("pp-1")
        val restoredOrder = GroupBuyOrderRepository(database, clock).observeOrders().first().single()
        assertThat(restoredOrder.pickupPointId).isEqualTo("pp-1")
    }

    @Test
    fun fullBackupRoundTripsRetailBrandAndNewPlatforms() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "农心",
                supplyMode = SupplyMode.RETAIL_BRAND,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.TAOBAO_TMALL,
                        rawTarget = "https://detail.tmall.com/item.htm?id=1",
                        isPreferred = true,
                    ),
                    ChannelEntryDraft(
                        platform = ChannelPlatform.JD,
                        rawTarget = "https://item.jd.com/10001.html",
                    ),
                    ChannelEntryDraft(
                        platform = ChannelPlatform.PDD,
                        rawTarget = "农心辛拉面五连包",
                    ),
                    ChannelEntryDraft(
                        platform = ChannelPlatform.OFFLINE_MARKET,
                        rawTarget = "学校南门商超",
                    ),
                ),
            )
        )

        val text = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-restored-retail")),
        )

        val restored = MerchantRepository(targetDb, clock).observeMerchant(merchant.merchant.id).first()
        assertThat(restored?.merchant?.supplyMode).isEqualTo(SupplyMode.RETAIL_BRAND)
        assertThat(restored?.channels?.map { it.platform })
            .containsExactly(
                ChannelPlatform.TAOBAO_TMALL,
                ChannelPlatform.JD,
                ChannelPlatform.PDD,
                ChannelPlatform.OFFLINE_MARKET,
            ).inOrder()
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsOnSiteMerchant() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "三饭",
                supplyMode = SupplyMode.ON_SITE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.OFFLINE_MARKET,
                        rawTarget = "学校第三食堂",
                        isPreferred = true,
                    ),
                ),
            ),
        )

        val text = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-restored-onsite")),
        )

        val restored = MerchantRepository(targetDb, clock).observeMerchant(merchant.merchant.id).first()
        assertThat(restored?.merchant?.supplyMode).isEqualTo(SupplyMode.ON_SITE)
        assertThat(restored?.channels?.single()?.rawTarget).isEqualTo("学校第三食堂")
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsPantryItemsAndTrackedItems() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "超市货架",
                supplyMode = SupplyMode.RETAIL_BRAND,
                channels = emptyList(),
            ),
        )
        seedPantryAndTracked(merchant.merchant.id)
        val seededTracked = tracked.observeAll().first().single()
        tracked.setLinkedOrder(seededTracked.id, "order-521")

        val text = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-pantry")),
        )

        val pantryRows = targetDb.pantryItemDao().getAll()
        assertThat(pantryRows).hasSize(1)
        val restoredPantry = pantryRows.single()
        assertThat(restoredPantry.itemName).isEqualTo("辛拉面")
        assertThat(restoredPantry.quantity).isEqualTo(3)
        assertThat(restoredPantry.unit).isEqualTo("包")
        assertThat(restoredPantry.storageType).isEqualTo(PantryStorageType.FRIDGE)
        assertThat(restoredPantry.expiresOnEpochDay).isEqualTo(20_010)
        assertThat(restoredPantry.note).isEqualTo("临期优先吃")

        val trackedRows = targetDb.trackedItemDao().getAll()
        assertThat(trackedRows).hasSize(1)
        val restoredTracked = trackedRows.single()
        assertThat(restoredTracked.itemName).isEqualTo("生吐司")
        assertThat(restoredTracked.tag).isEqualTo(TrackedItemTag.STAPLE)
        assertThat(restoredTracked.targetPriceNote).isEqualTo("20 元以内")
        assertThat(restoredTracked.linkedOrderId).isEqualTo("order-521")
        targetDb.close()
    }

    @Test
    fun pantryItemBackup_roundTripsUnsetStorageType() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "未归位店",
                supplyMode = SupplyMode.RETAIL_BRAND,
                channels = emptyList(),
            ),
        )
        pantry.upsert(
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "散装干货",
                quantity = 2,
                unit = "袋",
                storageType = PantryStorageType.UNSET,
            ),
        )

        val file = service.exportFull()
        val dto = file.pantryItems.single()
        assertThat(dto.storageType).isEqualTo(PantryStorageType.UNSET.name)

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(service.encode(file)),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-unset-zone")),
        )

        val restored = targetDb.pantryItemDao().getAll().single()
        assertThat(restored.storageType).isEqualTo(PantryStorageType.UNSET)
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsOrderReceiptAndPantryOrderLinkage() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "冷冻面包团",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "贝果可颂团",
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val orderRepo = GroupBuyOrderRepository(database, clock)
        val order = orderRepo.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1200),
                ),
            ),
        )
        orderRepo.setReceived(order.id, true)
        pantry.importOrderItems(
            sourceOrderId = order.id,
            drafts = order.items.map { item ->
                PantryItemDraft(
                    merchantId = merchant.merchant.id,
                    itemName = item.name,
                    quantity = item.quantity,
                    unit = "份",
                    storageType = PantryStorageType.FREEZER,
                    referencePriceCents = item.unitPriceCents,
                )
            },
        )

        val text = service.encode(service.exportFull())
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-linkage")),
        )

        val restoredOrder = GroupBuyOrderRepository(targetDb, clock).observeOrders().first().single()
        assertThat(restoredOrder.received).isTrue()
        val restoredPantry = targetDb.pantryItemDao().getAll()
        assertThat(restoredPantry).hasSize(2)
        assertThat(restoredPantry.map { it.sourceOrderId })
            .containsExactly(restoredOrder.id, restoredOrder.id)
        val restoredPantryRepo = PantryRepository(targetDb, clock)
        assertThat(restoredPantryRepo.observeImportedOrderIds().first()).containsExactly(restoredOrder.id)
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsPartialReceiptQuantities() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "冷冻面包团",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "贝果可颂团",
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val orderRepo = GroupBuyOrderRepository(database, clock)
        val order = orderRepo.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1200),
                ),
            ),
        )
        orderRepo.recordReceipt(order.id, listOf(2, 2))

        val text = service.encode(service.exportFull())
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-partial-receipt")),
        )

        val restoredOrder = GroupBuyOrderRepository(targetDb, clock).observeOrders().first().single()
        assertThat(restoredOrder.items.map { it.receivedQuantity }).containsExactly(2, 2)
        assertThat(restoredOrder.receivedCount).isEqualTo(4)
        assertThat(restoredOrder.remainingCount).isEqualTo(1)
        targetDb.close()
    }

    @Test
    fun legacyOrderBackupWithoutReceivedQuantity_decodesToZero() {
        val dto = GroupBuyOrderDto(
            id = "legacy-order",
            activityId = "activity",
            items = listOf(GroupBuyOrderItemDto("贝果", 3, 900)),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 2L,
        )
        val restored = decodeOrderDtoItems(dto)
        assertThat(restored.single().receivedQuantity).isEqualTo(0)
    }

    @Test
    fun exportTemplate_stripsPantryAndTrackedItemsIncludingTargetPrices() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "同校商超",
                supplyMode = SupplyMode.RETAIL_BRAND,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "微信群",
                        rawTarget = "同学拼单群",
                        isPreferred = true,
                    ),
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群邀请",
                        rawTarget = "https://private-invite.example/token",
                    ),
                    ChannelEntryDraft(
                        platform = ChannelPlatform.CUSTOM_LINK,
                        label = "私人链接",
                        rawTarget = "https://private.example/address",
                    ),
                ),
            ),
        )
        seedPantryAndTracked(merchant.merchant.id)
        tracked.upsert(
            TrackedItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "私藏零食",
                tag = TrackedItemTag.WANT_TO_TRY,
                targetPriceNote = "不超过7元",
            ),
        )

        val file = service.exportTemplate()
        val text = service.encode(file)

        assertThat(file.pantryItems).isEmpty()
        assertThat(file.channels.map { it.label to it.rawTarget }).containsExactly(
            "微信群" to "同学拼单群",
            "群邀请" to "",
        )
        assertThat(file.channels.map { it.isPreferred }).containsExactly(false, false)
        assertThat(text).contains("同校商超")
        assertThat(text).contains("同学拼单群")
        assertThat(text).doesNotContain("private-invite.example")
        assertThat(text).doesNotContain("private.example")
        assertThat(text).doesNotContain("trackedItems")
        assertThat(text).doesNotContain("生吐司")
        assertThat(text).doesNotContain("20 元以内")
        assertThat(text).doesNotContain("私藏零食")
        assertThat(text).doesNotContain("WANT_TO_TRY")
        assertThat(text).doesNotContain("不超过7元")
        assertThat(file.trackedItems).isEmpty()
        assertThat(text).doesNotContain("辛拉面")
        assertThat(text).doesNotContain("pantryItems")
        assertThat(text).doesNotContain("临期优先吃")
    }

    @Test
    fun decodeLegacyBackupWithoutPantryAndTrackedItems_keepsDefaultsAndImportsSafely() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {"id": "m-legacy-pantry", "name": "旧版小店", "aliases": [], "supplyMode": "DELIVERY"}
              ]
            }
        """.trimIndent()

        val file = service.decode(legacy)
        assertThat(file.pantryItems).isEmpty()
        assertThat(file.trackedItems).isEmpty()

        service.importFull(file, FullImportMode.MERGE, store)
        assertThat(requireNotNull(merchants.observeMerchant("m-legacy-pantry").first())).isNotNull()
    }

    @Test
    fun fullBackupStripsOrderScreenshotPathsButKeepsNotes() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "截图团",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WEIDIAN,
                        rawTarget = "https://weidian.com/?userid=shots",
                        isPreferred = true,
                    )
                ),
            )
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "截图团",
                disposition = com.campuseats.storage.GroupBuyDisposition.JOINED,
            )
        )
        GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("生吐司", 1, 1800)),
                notes = "照图切",
                orderImagePaths = listOf("/data/private/order-a.jpg", "/data/private/order-b.jpg"),
            )
        )

        val text = service.encode(service.exportFull())

        assertThat(text).contains("照图切")
        assertThat(text).doesNotContain("order-a.jpg")
        assertThat(text).doesNotContain("orderImagePaths")
        assertThat(text).doesNotContain("/data/private")

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-images")),
        )
        val restored = GroupBuyOrderRepository(targetDb, clock).observeOrders().first().single()
        assertThat(restored.notes).isEqualTo("照图切")
        assertThat(restored.orderImagePaths).isEmpty()
        targetDb.close()
    }

    @Test
    fun decodeLegacyBackupWithoutNotesAndOrdersKeepsDefaults() {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {
                  "id": "m-legacy",
                  "name": "旧版商家",
                  "aliases": [],
                  "supplyMode": "DELIVERY",
                  "stance": "TO_EXPLORE",
                  "noteUrl": null
                }
              ]
            }
        """.trimIndent()

        val file = service.decode(legacy)

        assertThat(file.merchants.single().notes).isNull()
        assertThat(file.groupBuyOrders).isEmpty()
    }

    // ---------------------------------------------------------------------
    // 验收：饮食偏好与排除标记随双模式备份导出 / 恢复 / 旧版兼容
    // ---------------------------------------------------------------------

    private suspend fun seedProfileAndExcludedMeal() {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "画像馆",
                supplyMode = SupplyMode.DELIVERY,
                channels = emptyList(),
            ),
        )
        profiles.persistRestored(
            TasteProfile(
                userLocked = UserLockedProfile(
                    hardTaboos = listOf("香菜"),
                    lockedLikes = listOf("清汤"),
                    temporaryStatuses = listOf(TemporaryStatus("t1", "最近减脂", expiresAtEpochMillis = null)),
                ),
                aiInferred = AiInferredProfile(
                    inferredLikes = listOf(AiInferredTag("米饭", evidenceCount = 3, lastSeenEpochMillis = 1)),
                    summary = "清淡口",
                ),
                suppressedTags = listOf("葱", "姜"),
                previousAiSnapshot = AiInferredProfile(summary = "旧快照"),
            ),
        )
        meals.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("火锅"),
                excludeFromTasteProfile = true,
            ),
        )
        meals.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("沙拉"),
                excludeFromTasteProfile = false,
            ),
        )
    }

    @Test
    fun exportTemplate_neverCarriesTasteProfile() = runTest {
        seedProfileAndExcludedMeal()

        val file = service.exportTemplate()
        val text = service.encode(file)

        assertThat(file.tasteProfile).isNull()
        assertThat(text).doesNotContain("tasteProfile")
        assertThat(text).doesNotContain("suppressedTags")
        assertThat(text).doesNotContain("previousAiSnapshot")
        // 个人忌口 / 偏好 / 临时状态文本不得随模板泄露
        assertThat(text).doesNotContain("香菜")
        assertThat(text).doesNotContain("清汤")
        assertThat(text).doesNotContain("最近减脂")
    }

    @Test
    fun exportFull_carriesProfileAndExclusionFlagsButDropsSnapshot() = runTest {
        seedProfileAndExcludedMeal()

        val file = service.exportFull()
        val text = service.encode(file)

        val dto = requireNotNull(file.tasteProfile)
        assertThat(dto.userLocked.hardTaboos).containsExactly("香菜")
        assertThat(dto.userLocked.lockedLikes).containsExactly("清汤")
        assertThat(dto.userLocked.temporaryStatuses.map { it.label }).containsExactly("最近减脂")
        assertThat(dto.aiInferred.inferredLikes.map { it.tag }).containsExactly("米饭")
        assertThat(dto.aiInferred.summary).isEqualTo("清淡口")
        assertThat(dto.suppressedTags).containsExactly("葱", "姜")

        // 单步回滚快照属临时状态，不进入备份文件
        assertThat(text).doesNotContain("previousAiSnapshot")
        assertThat(text).doesNotContain("旧快照")

        val records = file.meals
        assertThat(records).hasSize(2)
        assertThat(records.first { it.excludeFromTasteProfile }.itemNames).containsExactly("火锅")
        assertThat(records.count { !it.excludeFromTasteProfile }).isEqualTo(1)
    }

    @Test
    fun restoreFull_roundTripsProfileAndExclusionFlags() = runTest {
        seedProfileAndExcludedMeal()
        val backup = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetProfiles = TasteProfileRepository(targetDb, clock)
        val targetService = BackupService(
            targetDb,
            clock,
            MerchantRepository(targetDb, clock),
            profiles = targetProfiles,
        )
        targetService.importFull(
            targetService.decode(backup),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-profile")),
        )

        val restored = targetProfiles.profile()
        assertThat(restored.userLocked.hardTaboos).containsExactly("香菜")
        assertThat(restored.userLocked.lockedLikes).containsExactly("清汤")
        assertThat(restored.aiInferred.inferredLikes.map { it.tag }).containsExactly("米饭")
        assertThat(restored.suppressedTags).containsExactly("葱", "姜")
        assertThat(restored.previousAiSnapshot).isNull()

        val records = targetDb.mealRecordDao().getAllRecords()
        assertThat(records).hasSize(2)
        val excluded = records.first { it.excludeFromTasteProfile }
        val included = records.first { !it.excludeFromTasteProfile }
        assertThat(excluded.itemNames).containsExactly("火锅")
        assertThat(included.itemNames).containsExactly("沙拉")

        targetDb.close()
    }

    @Test
    fun importFull_legacyBackupWithoutProfileAndFlags_initializesSafely() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {
                  "id": "m-legacy-profile",
                  "name": "旧版小馆",
                  "aliases": [],
                  "supplyMode": "DELIVERY"
                }
              ],
              "meals": [
                {
                  "id": "r-legacy-profile",
                  "merchantId": "m-legacy-profile",
                  "itemNames": ["双拼"]
                }
              ]
            }
        """.trimIndent()

        service.importFull(service.decode(legacy), FullImportMode.RESTORE, store)

        val restoredProfile = profiles.profile()
        assertThat(restoredProfile.userLocked.hardTaboos).isEmpty()
        assertThat(restoredProfile.suppressedTags).isEmpty()

        val records = meals.observeRecords("m-legacy-profile").first()
        assertThat(records).hasSize(1)
        assertThat(records.single().excludeFromTasteProfile).isFalse()
    }

    @Test
    fun fullBackupRoundTripsPickupPoints() = runTest {
        pickup.upsert(PickupPointDraft(name = "三饭", aliases = listOf("三饭自提点")))
        pickup.upsert(PickupPointDraft(name = "南门", aliases = listOf("南区南门")))

        val file = service.exportFull()
        assertThat(file.pickupPoints).hasSize(2)
        val text = service.encode(file)
        assertThat(text).contains("三饭自提点")
        assertThat(text).contains("南区南门")

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-pickup")),
        )

        val restored = targetDb.pickupPointDao().getAll().map { it.toDomain() }
        assertThat(restored).hasSize(2)
        val byName = restored.associateBy { it.name }
        assertThat(byName["三饭"]!!.aliases).containsExactly("三饭自提点")
        assertThat(byName["南门"]!!.aliases).containsExactly("南区南门")
        targetDb.close()
    }

    @Test
    fun exportTemplate_stripsPersonalPickupPoints() = runTest {
        pickup.upsert(PickupPointDraft(name = "宿舍", aliases = listOf("宿舍楼下")))

        val file = service.exportTemplate()
        val text = service.encode(file)

        assertThat(file.pickupPoints).isEmpty()
        assertThat(text).doesNotContain("宿舍楼下")
    }

    @Test
    fun decodeLegacyBackupWithoutPickupPoints_defaultsEmptyAndImportsSafely() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {"id": "m-legacy-pickup", "name": "旧版小店", "aliases": [], "supplyMode": "DELIVERY"}
              ]
            }
        """.trimIndent()

        val file = service.decode(legacy)
        assertThat(file.pickupPoints).isEmpty()

        service.importFull(file, FullImportMode.MERGE, store)
        assertThat(pickup.observeAll().first()).isEmpty()
        assertThat(requireNotNull(merchants.observeMerchant("m-legacy-pickup").first())).isNotNull()
    }


    // ---------------------------------------------------------------------
    // 验收：三温区空间配置与 AI 采购建议自动生成偏好随全量备份往返，旧版安全回退
    // ---------------------------------------------------------------------

    @Test
    fun fullBackupRoundTripsPantrySpaceConfigsAndAdviceAutoGenerate() = runTest {
        prefsStore.writeSpaceConfigs(
            listOf(
                PantrySpaceConfigDto(
                    storageType = PantryStorageType.FRIDGE.name,
                    status = PantrySpaceStatus.PLENTY.name,
                    softItemCap = 6,
                    capacityNote = "两层搁架",
                ),
                PantrySpaceConfigDto(
                    storageType = PantryStorageType.FREEZER.name,
                    status = PantrySpaceStatus.FULL.name,
                    softItemCap = null,
                    capacityNote = null,
                ),
            )
        )
        prefsStore.writeAdviceAutoGenerate(
            AdviceAutoGenerateDto(
                autoGenerateEnabled = true,
                dailyHour = 21,
                dailyMinute = 30,
                notifyEnabled = false,
            )
        )

        val file = service.exportFull()
        val text = service.encode(file)

        assertThat(file.pantrySpaceConfigs).hasSize(2)
        val fridge = file.pantrySpaceConfigs.first { it.storageType == PantryStorageType.FRIDGE.name }
        assertThat(fridge.status).isEqualTo(PantrySpaceStatus.PLENTY.name)
        assertThat(fridge.softItemCap).isEqualTo(6)
        assertThat(fridge.capacityNote).isEqualTo("两层搁架")
        val advice = requireNotNull(file.adviceAutoGenerate)
        assertThat(advice.autoGenerateEnabled).isTrue()
        assertThat(advice.dailyHour).isEqualTo(21)
        assertThat(advice.dailyMinute).isEqualTo(30)
        assertThat(advice.notifyEnabled).isFalse()
        // 非默认时刻 21:30 必须真正落进备份 JSON，而不是被默认值顶替。
        assertThat(text).contains("\"dailyHour\": 21")
        assertThat(text).contains("\"dailyMinute\": 30")

        val targetDb = newInMemoryDb()
        val targetPrefs = InMemoryPersonalPreferencesBackupStore()
        val targetService = BackupService(
            targetDb,
            clock,
            MerchantRepository(targetDb, clock),
            preferences = targetPrefs,
        )
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-prefs")),
        )

        val restoredSpace = targetPrefs.readSpaceConfigs().associateBy { it.storageType }
        val restoredFridge = requireNotNull(restoredSpace[PantryStorageType.FRIDGE.name])
        assertThat(restoredFridge.status).isEqualTo(PantrySpaceStatus.PLENTY.name)
        assertThat(restoredFridge.softItemCap).isEqualTo(6)
        assertThat(restoredFridge.capacityNote).isEqualTo("两层搁架")
        val restoredFreezer = requireNotNull(restoredSpace[PantryStorageType.FREEZER.name])
        assertThat(restoredFreezer.status).isEqualTo(PantrySpaceStatus.FULL.name)
        assertThat(restoredFreezer.softItemCap).isNull()
        assertThat(restoredFreezer.capacityNote).isNull()
        assertThat(targetPrefs.readAdviceAutoGenerate()).isEqualTo(
            AdviceAutoGenerateDto(autoGenerateEnabled = true, dailyHour = 21, dailyMinute = 30, notifyEnabled = false)
        )
        targetDb.close()
    }

    @Test
    fun importFull_legacyBackupWithoutSpaceAndAdviceFallsBackToDefaults() = runTest {
        // 一份真实的旧版全量备份 JSON：不含空间配置与自动生成偏好字段。
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {"id": "m-legacy-prefs", "name": "旧版小店", "aliases": [], "supplyMode": "DELIVERY"}
              ]
            }
        """.trimIndent()

        val file = service.decode(legacy)
        assertThat(file.pantrySpaceConfigs).isEmpty()
        assertThat(file.adviceAutoGenerate).isNull()

        service.importFull(file, FullImportMode.MERGE, store)

        val afterSpace = prefsStore.readSpaceConfigs()
        assertThat(afterSpace).isEmpty()
        val afterAdvice = prefsStore.readAdviceAutoGenerate()
        assertThat(afterAdvice.autoGenerateEnabled).isFalse()
        assertThat(afterAdvice.dailyHour).isEqualTo(20)
        assertThat(afterAdvice.dailyMinute).isEqualTo(0)
        assertThat(afterAdvice.notifyEnabled).isTrue()
    }

    @Test
    fun importFull_legacyBackupResetsNonDefaultLocalPrefsToDefaults() = runTest {
        // 本机已有非默认空间配置与自动生成偏好；旧备份缺字段时必须回退出厂默认，而非保留本机值。
        prefsStore.writeSpaceConfigs(
            listOf(
                PantrySpaceConfigDto(
                    storageType = PantryStorageType.FRIDGE.name,
                    status = PantrySpaceStatus.UNAVAILABLE.name,
                    softItemCap = 2,
                    capacityNote = "不囤冷食",
                ),
            ),
        )
        prefsStore.writeAdviceAutoGenerate(
            AdviceAutoGenerateDto(
                autoGenerateEnabled = true,
                dailyHour = 18,
                dailyMinute = 30,
                notifyEnabled = false,
            ),
        )

        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {"id": "m-legacy-prefs", "name": "旧版小店", "aliases": [], "supplyMode": "DELIVERY"}
              ]
            }
        """.trimIndent()
        val file = service.decode(legacy)

        service.importFull(file, FullImportMode.RESTORE, store)

        val afterSpace = prefsStore.readSpaceConfigs()
        assertThat(afterSpace).isEmpty()
        val afterAdvice = prefsStore.readAdviceAutoGenerate()
        assertThat(afterAdvice.autoGenerateEnabled).isFalse()
        assertThat(afterAdvice.dailyHour).isEqualTo(20)
        assertThat(afterAdvice.dailyMinute).isEqualTo(0)
        assertThat(afterAdvice.notifyEnabled).isTrue()
    }

    @Test
    fun importFull_legacyBackupWithOnlyAutoGenerateEnabled_fallsBackToDefaultTime() = runTest {
        // 本机已是自定义 21:30；旧备份只写了总开关、缺时刻字段。
        // 解析不得崩溃，时刻按出厂默认 20:00 回落，而不是保留本机 21:30。
        prefsStore.writeAdviceAutoGenerate(
            AdviceAutoGenerateDto(
                autoGenerateEnabled = true,
                dailyHour = 21,
                dailyMinute = 30,
                notifyEnabled = false,
            )
        )
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "adviceAutoGenerate": {
                "autoGenerateEnabled": true
              }
            }
        """.trimIndent()

        val file = service.decode(legacy)
        service.importFull(file, FullImportMode.MERGE, store)

        val after = prefsStore.readAdviceAutoGenerate()
        assertThat(after.autoGenerateEnabled).isTrue()
        assertThat(after.dailyHour).isEqualTo(DEFAULT_ADVICE_DAILY_HOUR)
        assertThat(after.dailyMinute).isEqualTo(DEFAULT_ADVICE_DAILY_MINUTE)
        assertThat(after.notifyEnabled).isTrue()
    }

    // ---------------------------------------------------------------------
    // 验收：无商家私人来源囤货条目随全量备份往返，模板整段剥离（含私人来源条目）
    // ---------------------------------------------------------------------

    @Test
    fun fullBackupRoundTripsPrivateSourcePantryWithSourceLabel() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "超市货架",
                supplyMode = SupplyMode.RETAIL_BRAND,
                channels = emptyList(),
            ),
        )
        pantry.upsert(
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "辛拉面",
                quantity = 3,
                unit = "包",
                storageType = PantryStorageType.FRIDGE,
                referencePriceCents = 1500,
                note = "临期优先吃",
            ),
        )
        pantry.upsert(
            PantryItemDraft(
                merchantId = null,
                itemName = "家人寄的腊肠",
                quantity = 2,
                unit = "根",
                storageType = PantryStorageType.FREEZER,
                sourceLabel = "家人寄来",
            ),
        )

        val file = service.exportFull()
        assertThat(file.pantryItems).hasSize(2)
        val privateItem = file.pantryItems.first { it.merchantId == null }
        assertThat(privateItem.sourceLabel).isEqualTo("家人寄来")

        val text = service.encode(file)
        assertThat(text).contains("家人寄的腊肠")
        assertThat(text).contains("家人寄来")

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-private-pantry")),
        )

        val rows = targetDb.pantryItemDao().getAll()
        assertThat(rows).hasSize(2)
        val restoredPrivate = rows.first { it.merchantId == null }
        assertThat(restoredPrivate.itemName).isEqualTo("家人寄的腊肠")
        assertThat(restoredPrivate.sourceLabel).isEqualTo("家人寄来")
        val restoredBound = rows.first { it.merchantId != null }
        assertThat(restoredBound.itemName).isEqualTo("辛拉面")
        targetDb.close()
    }

    @Test
    fun exportTemplate_stripsSpaceConfigsAdviceAndAllPantryIncludingPrivateSource() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "同校商超",
                supplyMode = SupplyMode.RETAIL_BRAND,
                channels = emptyList(),
            ),
        )
        pantry.upsert(
            PantryItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "辛拉面",
                quantity = 3,
                unit = "包",
                storageType = PantryStorageType.FRIDGE,
                note = "临期优先吃",
            ),
        )
        pantry.upsert(
            PantryItemDraft(
                merchantId = null,
                itemName = "家人寄的腊肠",
                quantity = 2,
                unit = "根",
                storageType = PantryStorageType.FREEZER,
                sourceLabel = "家人寄来",
            ),
        )
        prefsStore.writeSpaceConfigs(
            listOf(
                PantrySpaceConfigDto(
                    storageType = PantryStorageType.FRIDGE.name,
                    status = PantrySpaceStatus.GETTING_FULL.name,
                    softItemCap = 5,
                    capacityNote = "两层",
                ),
            )
        )
        prefsStore.writeAdviceAutoGenerate(AdviceAutoGenerateDto(true, 21, 30, true))

        val file = service.exportTemplate()
        val text = service.encode(file)

        // 白名单式证明：模板导出不含任何囤货条目节点（含无商家私人来源条目）
        assertThat(file.pantryItems).isEmpty()
        assertThat(text).doesNotContain("pantryItems")
        assertThat(text).doesNotContain("辛拉面")
        assertThat(text).doesNotContain("家人寄的腊肠")
        assertThat(text).doesNotContain("家人寄来")
        assertThat(text).doesNotContain("sourceLabel")
        // 不含三温区空间配置
        assertThat(file.pantrySpaceConfigs).isEmpty()
        assertThat(text).doesNotContain("pantrySpaceConfigs")
        assertThat(text).doesNotContain("softItemCap")
        assertThat(text).doesNotContain("capacityNote")
        assertThat(text).doesNotContain("两层")
        // 不含 AI 采购建议自动生成偏好
        assertThat(file.adviceAutoGenerate).isNull()
        assertThat(text).doesNotContain("adviceAutoGenerate")
        assertThat(text).doesNotContain("autoGenerateEnabled")
        assertThat(text).doesNotContain("advice_daily_hour")
        assertThat(text).doesNotContain("advice_daily_minute")
    }


    @Test
    fun fullBackupRoundTripsWatchSourceSignalCreatesActivityFlag() = runTest {
        // 来源级「信号即开团」开关必须随全量备份往返：导出 1、恢复后仍为 1；缺字段的旧备份按 0（关）。
        merchants.createMerchant(
            MerchantDraft(
                id = "m-sig",
                name = "面包铺",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        )
        val on = watchSources.save(
            merchantId = "m-sig",
            sourceName = "开团信号群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(),
        )
        watchSources.setSignalCreatesActivity(on.id, true)
        val off = watchSources.save(
            merchantId = "m-sig",
            sourceName = "普通群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(),
        )

        val file = service.exportFull()
        // #236：原信号即开团开关已统一并入「收到即触发」；显式设关后切回按条件触发。
        assertThat(file.watchSources.first { it.id == on.id }.triggerMode).isEqualTo(TriggerMode.ANY_NOTIFICATION.name)
        assertThat(file.watchSources.first { it.id == off.id }.triggerMode).isEqualTo(TriggerMode.CONDITIONAL.name)

        val text = service.encode(file)
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-signal")),
        )

        assertThat(targetDb.watchSourceDao().get(on.id)?.triggerMode).isEqualTo(TriggerMode.ANY_NOTIFICATION)
        assertThat(targetDb.watchSourceDao().get(off.id)?.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsWatchSourcesWithSupportedPoints() = runTest {
        merchants.createMerchant(
            MerchantDraft(
                id = "m-ws",
                name = "团餐小馆",
                supplyMode = SupplyMode.DELIVERY,
                channels = emptyList(),
            ),
        )
        val pointA = pickup.upsert(PickupPointDraft(id = "pp-a", name = "三饭"))
        val pointB = pickup.upsert(PickupPointDraft(id = "pp-b", name = "南门"))

        val bound = watchSources.save(
            merchantId = "m-ws",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(
                block = listOf("广告"),
                followsGlobal = setOf(com.campuseats.parser.LocalKeywordCategory.OPEN),
                globalAdditions = com.campuseats.parser.KeywordCategoryOverrides(open = listOf("来源新增开团词")),
                globalExclusions = com.campuseats.parser.KeywordCategoryOverrides(open = listOf("旧开团词")),
            ),
            pickupPointIds = listOf(pointA.id, pointB.id),
        )
        watchSources.save(
            merchantId = "m-ws",
            sourceName = "晚团群",
            sourceType = WatchSourceType.MERCHANT_DM,
            keywordList = StoredKeywordList(),
            pickupPointIds = emptyList(),
        )
        val boundRow = requireNotNull(database.watchSourceDao().get(bound.id))
        database.watchSourceDao().upsert(boundRow.copy(ignoredKeywords = listOf("旧屏蔽词")))

        val file = service.exportFull()
        assertThat(file.watchSources).hasSize(2)
        val boundDto = file.watchSources.first { it.id == bound.id }
        assertThat(boundDto.supportedPickupPointIds).containsExactly(pointA.id, pointB.id)
        assertThat(boundDto.keywordList.block).containsExactly("广告")
        assertThat(boundDto.ignoredKeywords).containsExactly("旧屏蔽词")
        val emptyDto = file.watchSources.first { it.sourceName == "晚团群" }
        assertThat(emptyDto.supportedPickupPointIds).isEmpty()
        assertThat(emptyDto.keywordList.totalCount()).isEqualTo(0)

        val text = service.encode(file)
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-watch")),
        )

        assertThat(targetDb.watchSourceDao().get(bound.id)?.sourceName).isEqualTo("午团群")
        assertThat(targetDb.watchSourceDao().get(bound.id)?.keywordList?.block).containsExactly("广告")
        assertThat(targetDb.watchSourceDao().get(bound.id)?.ignoredKeywords).containsExactly("旧屏蔽词")
        val restoredGlobal = StoredKeywordList(open = listOf("开订", "旧开团词"), block = listOf("其他"))
        val restoredSources = WatchSourceRepository(targetDb, clock, kotlinx.coroutines.flow.flowOf(restoredGlobal))
        val restored = restoredSources.listEnabled().single { it.id == bound.id }
        assertThat(restored.unifiedTriggerKeywords).containsExactly("开订", "来源新增开团词").inOrder()
        assertThat(restored.keywordList.block).containsExactly("广告", "旧屏蔽词")
        assertThat(targetDb.sourcePickupPointDao().listPointIdsForSource(bound.id))
            .containsExactly(pointA.id, pointB.id)
        val restoredEmpty = targetDb.watchSourceDao().getAll().first { it.sourceName == "晚团群" }
        assertThat(targetDb.sourcePickupPointDao().listPointIdsForSource(restoredEmpty.id)).isEmpty()
        targetDb.close()
    }

    @Test
    fun publicRulePackExportsSourceAdditionsWithoutGlobalWordsOrExclusions() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-public-lexicon",
                name = "公开测试商家",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        val global = StoredKeywordList(
            open = listOf("全局开团词", "被本群排除词"),
            stop = listOf("全局停接词"),
            block = listOf("全局屏蔽词"),
        )
        val source = watchSources.save(
            merchant.merchant.id,
            "公开测试群",
            WatchSourceType.GROUP_CHAT,
            keywordList = global.copy(
                followsGlobal = com.campuseats.parser.LocalKeywordCategory.entries.toSet(),
                globalAdditions = com.campuseats.parser.KeywordCategoryOverrides(
                    open = listOf("本群新增词"),
                    stop = listOf("本群停接新增词"),
                    block = listOf("本群屏蔽新增词"),
                ),
                globalExclusions = com.campuseats.parser.KeywordCategoryOverrides(open = listOf("被本群排除词")),
            ),
        )
        database.watchSourceDao().upsert(
            requireNotNull(database.watchSourceDao().get(source.id)).copy(ignoredKeywords = listOf("历史屏蔽词")),
        )

        val template = service.rulePackCatalog().preview(setOf(merchant.merchant.id))
            .merchants.single().groupTemplates.single()

        assertThat(template.open).containsExactly("本群新增词")
        assertThat(template.triggerKeywords).containsExactly("本群新增词")
        assertThat(template.stop).containsExactly("本群停接新增词")
        assertThat(template.block).containsExactly("本群屏蔽新增词")
        val encoded = kotlinx.serialization.json.Json.encodeToString(template)
        assertThat(encoded).doesNotContain("全局开团词")
        assertThat(encoded).doesNotContain("被本群排除词")
        assertThat(encoded).doesNotContain("全局停接词")
        assertThat(encoded).doesNotContain("全局屏蔽词")
        assertThat(encoded).doesNotContain("历史屏蔽词")
    }

    @Test
    fun fullBackupRoundTripsWatchSourceTriggerAndParseConfig() = runTest {
        // AC7：触发方式、解析方式、屏蔽词与默认常用取餐点随全量备份往返，恢复后与导出时一致。
        merchants.createMerchant(
            MerchantDraft(
                id = "m-trig",
                name = "团餐小馆",
                supplyMode = SupplyMode.DELIVERY,
                channels = emptyList(),
            ),
        )
        val pointX = pickup.upsert(PickupPointDraft(id = "pp-x", name = "三饭"))
        val configured = watchSources.save(
            merchantId = "m-trig",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(block = listOf("广告")),
            pickupPointIds = listOf(pointX.id),
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = true,
            triggerSenders = listOf("客服小王"),
            triggerAttachments = listOf(TriggerAttachmentKind.MINI_PROGRAM, TriggerAttachmentKind.IMAGE),
            triggerKeywords = listOf("接龙"),
            parseMode = ParseMode.AI_HOSTED,
        )
        val plain = watchSources.save(
            merchantId = "m-trig",
            sourceName = "晚团群",
            sourceType = WatchSourceType.MERCHANT_DM,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.LOCAL_ONLY,
        )

        val file = service.exportFull()
        val configuredDto = file.watchSources.first { it.id == configured.id }
        assertThat(configuredDto.triggerMode).isEqualTo("CONDITIONAL")
        assertThat(configuredDto.triggerAtAll).isTrue()
        assertThat(configuredDto.triggerSenders).containsExactly("客服小王")
        assertThat(configuredDto.triggerAttachments)
            .containsExactly(TriggerAttachmentKind.MINI_PROGRAM.name, TriggerAttachmentKind.IMAGE.name)
        assertThat(configuredDto.triggerKeywords).containsExactly("接龙")
        assertThat(configuredDto.parseMode).isEqualTo("AI_GROUP_HOSTED")
        assertThat(configuredDto.keywordList.block).containsExactly("广告")
        assertThat(configuredDto.supportedPickupPointIds).containsExactly(pointX.id)
        val plainDto = file.watchSources.first { it.id == plain.id }
        assertThat(plainDto.triggerMode).isEqualTo("ANY_NOTIFICATION")
        assertThat(plainDto.parseMode).isEqualTo("LOCAL_ONLY")

        val text = service.encode(file)
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-trigger")),
        )

        val restored = WatchSourceRepository(targetDb, clock).observeAll().first()
            .first { it.id == configured.id }
        assertThat(restored.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
        assertThat(restored.triggerAtAll).isTrue()
        assertThat(restored.triggerSenders).containsExactly("客服小王")
        assertThat(restored.triggerAttachments)
            .containsExactly(TriggerAttachmentKind.MINI_PROGRAM, TriggerAttachmentKind.IMAGE)
        assertThat(restored.triggerKeywords).containsExactly("接龙")
        assertThat(restored.parseMode).isEqualTo(ParseMode.AI_HOSTED)
        assertThat(restored.keywordList.block).containsExactly("广告")
        assertThat(targetDb.sourcePickupPointDao().listPointIdsForSource(configured.id))
            .containsExactly(pointX.id)
        val restoredPlain = WatchSourceRepository(targetDb, clock).observeAll().first()
            .first { it.id == plain.id }
        assertThat(restoredPlain.triggerMode).isEqualTo(TriggerMode.ANY_NOTIFICATION)
        assertThat(restoredPlain.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        targetDb.close()
    }

    @Test
    fun restoredLegacyAiKeepsConditionsAndPausesAllNotificationSources() = runTest {
        merchants.createMerchant(MerchantDraft(id = "legacy", name = "旧店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()))
        val source = WatchSourceDto(
            id = "old", merchantId = "legacy", sourceName = "旧群", sourceType = WatchSourceType.GROUP_CHAT.name,
            enabled = true, parseMode = "AI_HOSTED", triggerKeywords = listOf("报饭"), createdAtEpochMillis = 1L,
        )
        val file = service.exportFull().copy(watchSources = listOf(
            source,
            source.copy(id = "any", sourceName = "旧全量", triggerMode = "ANY_NOTIFICATION"),
            source.copy(id = "unknown", sourceName = "未知", parseMode = "FUTURE"),
        ))
        service.importFull(service.decode(service.encode(file)), FullImportMode.RESTORE, store)
        val restored = WatchSourceRepository(database, clock).listEnabled().associateBy { it.id }
        assertThat(restored.getValue("old").parseMode).isEqualTo(ParseMode.AI_ENHANCED)
        assertThat(restored.getValue("old").triggerKeywords).containsExactly("报饭")
        assertThat(restored.getValue("any").needsAiReview).isTrue()
        assertThat(restored.getValue("unknown").parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
    }

    @Test
    fun legacyWatchSourceDtoWithoutTriggerFields_defaultsToConditionalLocal() = runTest {
        // 旧备份缺触发 / 解析字段：回退「按条件触发 + 纯本地」，条件列表为空，零外发。
        val file = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-legacy",
                    name = "旧店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.ONLINE_BAKERY.code,
                    stance = null,
                ),
            ),
            watchSources = listOf(
                WatchSourceDto(
                    id = "ws-legacy",
                    merchantId = "m-legacy",
                    sourceName = "旧福利群",
                    sourceType = WatchSourceType.GROUP_CHAT.name,
                    enabled = true,
                    createdAtEpochMillis = 1,
                ),
            ),
        )

        service.importFull(file, FullImportMode.RESTORE, store)

        val restored = WatchSourceRepository(database, clock).observeAll().first().single()
        assertThat(restored.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
        assertThat(restored.triggerAtAll).isFalse()
        assertThat(restored.triggerSenders).isEmpty()
        assertThat(restored.triggerAttachments).isEmpty()
        assertThat(restored.triggerKeywords).isEmpty()
        assertThat(restored.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
    }

    @Test
    fun exportTemplate_stripsWatchSources() = runTest {
        merchants.createMerchant(
            MerchantDraft(
                id = "m-ws",
                name = "团餐小馆",
                supplyMode = SupplyMode.DELIVERY,
                channels = emptyList(),
            ),
        )
        watchSources.save(
            merchantId = "m-ws",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(),
            pickupPointIds = emptyList(),
        )

        val file = service.exportTemplate()
        val text = service.encode(file)
        assertThat(file.watchSources).isEmpty()
        assertThat(text).doesNotContain("午团群")
    }

    @Test
    fun decodeLegacyBackupWithoutWatchSources_defaultsEmptyAndImportsSafely() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {"id": "m-legacy-watch", "name": "旧版小店", "aliases": [], "supplyMode": "DELIVERY"}
              ]
            }
        """.trimIndent()

        val file = service.decode(legacy)
        assertThat(file.watchSources).isEmpty()

        service.importFull(file, FullImportMode.MERGE, store)
        assertThat(watchSources.observeAll().first()).isEmpty()
        assertThat(requireNotNull(merchants.observeMerchant("m-legacy-watch").first())).isNotNull()
    }

    // ---------------------------------------------------------------------
    // 验收：活动时间来源 / 取餐点原文、订单取餐点原文随全量备份往返
    // ---------------------------------------------------------------------

    @Test
    fun fullBackupRoundTripsActivityTimeSourceRawAndOrderRaw_restorePath() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(name = "吐司店", supplyMode = SupplyMode.ONLINE_BAKERY, channels = emptyList()),
        )
        val manualActivity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "人工团",
                timeSource = TimeSource.MANUAL,
                pickupPointRaw = null,
            ),
        )
        GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = manualActivity.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointRaw = null,
            ),
        )
        val aiActivity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "AI 识别团",
                timeSource = TimeSource.AI,
                pickupPointRaw = "七饭天台",
            ),
        )
        GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = aiActivity.id,
                items = listOf(GroupBuyOrderItem("贝果", 2, 1200)),
                pickupPointRaw = "三饭侧门",
            ),
        )

        val file = service.exportFull()
        val bySummary = file.groupBuyActivities.associateBy { it.summary }
        assertThat(bySummary["人工团"]!!.timeSource).isEqualTo("MANUAL")
        assertThat(bySummary["人工团"]!!.pickupPointRaw).isNull()
        assertThat(bySummary["AI 识别团"]!!.timeSource).isEqualTo("AI")
        assertThat(bySummary["AI 识别团"]!!.pickupPointRaw).isEqualTo("七饭天台")
        val rawOrderDtos = file.groupBuyOrders.map { it.pickupPointRaw }
        assertThat(rawOrderDtos).containsExactly(null, "三饭侧门")

        val text = service.encode(file)
        assertThat(text).contains("\"timeSource\": \"AI\"")
        assertThat(text).contains("七饭天台")
        assertThat(text).contains("三饭侧门")

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snap-raw-restore")),
        )

        val restoredActivities = GroupBuyRepository(targetDb, clock).observeActivities().first()
        val restoredManual = restoredActivities.first { it.summary == "人工团" }
        val restoredAi = restoredActivities.first { it.summary == "AI 识别团" }
        assertThat(restoredManual.timeSource).isEqualTo(TimeSource.MANUAL)
        assertThat(restoredManual.pickupPointRaw).isNull()
        assertThat(restoredAi.timeSource).isEqualTo(TimeSource.AI)
        assertThat(restoredAi.pickupPointRaw).isEqualTo("七饭天台")
        val restoredOrders = GroupBuyOrderRepository(targetDb, clock).observeOrders().first()
        assertThat(restoredOrders.map { it.pickupPointRaw }).containsExactly(null, "三饭侧门")
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsTimeSourceAndRaw_mergePath() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(name = "吐司店", supplyMode = SupplyMode.ONLINE_BAKERY, channels = emptyList()),
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "规则命中团",
                timeSource = TimeSource.LOCAL_RULE,
                pickupPointRaw = "南门驿站",
            ),
        )
        GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointRaw = "南门驿站",
            ),
        )

        val backup = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(backup),
            FullImportMode.MERGE,
            DirectoryBackupFileStore(File(tempFolder.root, "snap-raw-merge")),
        )

        val restoredActivity = GroupBuyRepository(targetDb, clock).observeActivities().first().single()
        assertThat(restoredActivity.timeSource).isEqualTo(TimeSource.LOCAL_RULE)
        assertThat(restoredActivity.pickupPointRaw).isEqualTo("南门驿站")
        val restoredOrder = GroupBuyOrderRepository(targetDb, clock).observeOrders().first().single()
        assertThat(restoredOrder.pickupPointRaw).isEqualTo("南门驿站")
        targetDb.close()
    }

    @Test
    fun legacyBackupWithoutTimeSourceAndRaw_fallsBackToManualAndNull() = runTest {
        val legacy = """
            {
              "schemaVersion": 1,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [
                {"id": "m-legacy-ts", "name": "旧版小店", "aliases": [], "supplyMode": "DELIVERY"}
              ],
              "groupBuyActivities": [
                {
                  "id": "a-legacy",
                  "merchantId": "m-legacy-ts",
                  "summary": "旧团",
                  "isClosed": false,
                  "disposition": "PENDING",
                  "createdAtEpochMillis": 1,
                  "updatedAtEpochMillis": 1
                }
              ],
              "groupBuyOrders": [
                {
                  "id": "o-legacy",
                  "activityId": "a-legacy",
                  "createdAtEpochMillis": 1,
                  "updatedAtEpochMillis": 1
                }
              ]
            }
        """.trimIndent()

        service.importFull(service.decode(legacy), FullImportMode.MERGE, store)

        val restoredActivity = GroupBuyRepository(database, clock).observeActivities().first().single()
        assertThat(restoredActivity.timeSource).isEqualTo(TimeSource.MANUAL)
        assertThat(restoredActivity.pickupPointRaw).isNull()
        val restoredOrder = GroupBuyOrderRepository(database, clock).observeOrders().first().single()
        assertThat(restoredOrder.pickupPointRaw).isNull()
    }

    @Test
    fun legacyBackupWithIllegalTimeSourceName_fallsBackToManual() = runTest {
        val legacy = BackupFile(
            schemaVersion = 1,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-bad-ts",
                    name = "旧版小店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.DELIVERY.code,
                ),
            ),
            groupBuyActivities = listOf(
                GroupBuyActivityDto(
                    id = "a-bad-ts",
                    merchantId = "m-bad-ts",
                    summary = "非法来源团",
                    isClosed = false,
                    disposition = GroupBuyDisposition.PENDING.name,
                    timeSource = "NOT_A_VALID_SOURCE",
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
            ),
        )

        service.importFull(legacy, FullImportMode.MERGE, store)

        val restored = GroupBuyRepository(database, clock).observeActivities().first().single()
        assertThat(restored.timeSource).isEqualTo(TimeSource.MANUAL)
    }

    @Test
    fun pickupPointRawEmptyOrBlank_normalizesToNullOnImport() = runTest {
        val legacy = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-raw-blank",
                    name = "空原文店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.DELIVERY.code,
                ),
            ),
            groupBuyActivities = listOf(
                GroupBuyActivityDto(
                    id = "a-raw-empty",
                    merchantId = "m-raw-blank",
                    summary = "空原文活动",
                    isClosed = false,
                    disposition = GroupBuyDisposition.PENDING.name,
                    pickupPointRaw = "",
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
                GroupBuyActivityDto(
                    id = "a-raw-blank",
                    merchantId = "m-raw-blank",
                    summary = "空白原文活动",
                    isClosed = false,
                    disposition = GroupBuyDisposition.PENDING.name,
                    pickupPointRaw = "   ",
                    createdAtEpochMillis = 2,
                    updatedAtEpochMillis = 2,
                ),
            ),
            groupBuyOrders = listOf(
                GroupBuyOrderDto(
                    id = "o-raw-empty",
                    activityId = "a-raw-empty",
                    pickupPointRaw = "",
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
                GroupBuyOrderDto(
                    id = "o-raw-blank",
                    activityId = "a-raw-blank",
                    pickupPointRaw = "  ",
                    createdAtEpochMillis = 2,
                    updatedAtEpochMillis = 2,
                ),
            ),
        )

        service.importFull(legacy, FullImportMode.MERGE, store)

        val restoredActivities = GroupBuyRepository(database, clock).observeActivities().first()
        assertThat(restoredActivities.all { it.pickupPointRaw == null }).isTrue()
        val restoredOrders = GroupBuyOrderRepository(database, clock).observeOrders().first()
        assertThat(restoredOrders.all { it.pickupPointRaw == null }).isTrue()
    }

    // ---------------------------------------------------------------------
    // 验收：备份版本门禁（接受 1 / 2，超版本明确拒绝并给可读原因）
    // ---------------------------------------------------------------------

    @Test
    fun importFull_rejectsFutureSchemaVersionWithReadableReason() = runTest {
        val future = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION + 1,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
        )

        val error = assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { service.importFull(future, FullImportMode.MERGE, store) }
        }
        // 错误信息必须带当前支持版本，便于用户判断是否需要升级应用。
        assertThat(error.message).contains(BACKUP_SCHEMA_VERSION.toString())
        assertThat(error.message).contains("备份")

        // 拒绝发生在写回滚快照与改库之前：本机快照目录保持为空。
        assertThat(store.listSnapshots()).isEmpty()
    }

    @Test
    fun importLegacySchemaVersion1_acceptedAndRestoresSafely() = runTest {
        val legacy = BackupFile(
            schemaVersion = 1,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-v1",
                    name = "v1 旧版店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.DELIVERY.code,
                ),
            ),
        )

        service.importFull(legacy, FullImportMode.MERGE, store)

        val profile = requireNotNull(merchants.observeMerchant("m-v1").first())
        assertThat(profile.merchant.name).isEqualTo("v1 旧版店")
    }

    // ---------------------------------------------------------------------
    // 验收：同校模板剥离私人取餐点、来源关联与时间来源 / 取餐点原文
    // ---------------------------------------------------------------------

    @Test
    fun exportTemplate_stripsTimeSourceRawAndSourcePickupLinks() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-tpl",
                name = "同校团餐",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        pickup.upsert(PickupPointDraft(id = "pp-tpl", name = "宿舍", aliases = listOf("宿舍楼下")))
        val source = watchSources.save(
            merchantId = "m-tpl",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("pp-tpl"),
        )
        watchSources.setLastPickupPointId(source.id, "pp-tpl")
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = "m-tpl",
                summary = "模板团",
                timeSource = TimeSource.AI,
                pickupPointId = "pp-tpl",
                pickupPointRaw = "宿舍楼下",
            ),
        )
        GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointRaw = "宿舍楼下",
            ),
        )

        val file = service.exportTemplate()
        val text = service.encode(file)

        assertThat(file.pickupPoints).isEmpty()
        assertThat(file.watchSources).isEmpty()
        assertThat(file.groupBuyActivities).isEmpty()
        assertThat(file.groupBuyOrders).isEmpty()
        assertThat(text).doesNotContain("宿舍")
        assertThat(text).doesNotContain("timeSource")
        assertThat(text).doesNotContain("pickupPointRaw")
        assertThat(text).doesNotContain("supportedPickupPointIds")
        assertThat(text).doesNotContain("lastPickupPointId")

        // 个人全量备份必须保留这些私人痕迹与字段名。
        val fullText = service.encode(service.exportFull())
        assertThat(fullText).contains("timeSource")
        assertThat(fullText).contains("pickupPointRaw")
        assertThat(fullText).contains("宿舍楼下")
    }

    // ---------------------------------------------------------------------
    // 验收：导入时悬空取餐点引用（活动 / 订单 / 来源记忆）按有效点集合过滤为 null
    // ---------------------------------------------------------------------

    @Test
    fun importFull_danglingPickupPointIdsAndLastMemory_areFilteredToNull() = runTest {
        val file = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-dangle",
                    name = "悬空店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.DELIVERY.code,
                ),
            ),
            watchSources = listOf(
                WatchSourceDto(
                    id = "ws-dangle",
                    merchantId = "m-dangle",
                    sourceName = "悬空群",
                    sourceType = WatchSourceType.GROUP_CHAT.name,
                    enabled = true,
                    supportedPickupPointIds = listOf("pp-missing"),
                    lastPickupPointId = "pp-missing",
                    createdAtEpochMillis = 1,
                ),
            ),
            groupBuyActivities = listOf(
                GroupBuyActivityDto(
                    id = "a-dangle",
                    merchantId = "m-dangle",
                    summary = "悬空团",
                    isClosed = false,
                    disposition = GroupBuyDisposition.PENDING.name,
                    pickupPointId = "pp-missing",
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
            ),
            groupBuyOrders = listOf(
                GroupBuyOrderDto(
                    id = "o-dangle",
                    activityId = "a-dangle",
                    pickupPointId = "pp-missing",
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
            ),
        )

        service.importFull(file, FullImportMode.RESTORE, store)

        val restoredActivity = GroupBuyRepository(database, clock).observeActivities().first().single()
        assertThat(restoredActivity.pickupPointId).isNull()
        val restoredOrder = GroupBuyOrderRepository(database, clock).observeOrders().first().single()
        assertThat(restoredOrder.pickupPointId).isNull()
        val restoredSource = WatchSourceRepository(database, clock).observeAll().first().single()
        assertThat(restoredSource.lastPickupPointId).isNull()
        assertThat(database.sourcePickupPointDao().listPointIdsForSource("ws-dangle")).isEmpty()
    }

    // ---------------------------------------------------------------------
    // 验收：归档商家随全量备份往返后仍是归档状态，不会回到默认列表
    // ---------------------------------------------------------------------

    private suspend fun seedArchivedAndActiveMerchants() {
        merchants.createMerchant(
            MerchantDraft(id = "m-archived", name = "误建小店", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
        )
        merchants.createMerchant(
            MerchantDraft(id = "m-active", name = "常吃小店", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
        )
        merchants.setArchived("m-archived", archived = true)
    }

    @Test
    fun archivedMerchant_staysArchivedAfterFullRestoreRoundTrip() = runTest {
        seedArchivedAndActiveMerchants()
        val text = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetMerchants = MerchantRepository(targetDb, clock)
        val targetService = BackupService(targetDb, clock, targetMerchants)
        targetService.importFull(targetService.decode(text), FullImportMode.RESTORE, store)

        assertThat(targetMerchants.observeMerchants().first().map { it.merchant.name })
            .containsExactly("常吃小店")
        val all = targetMerchants.observeMerchants(MerchantFilter(includeArchived = true)).first()
        assertThat(all.associate { it.merchant.name to it.merchant.isArchived })
            .containsExactly("误建小店", true, "常吃小店", false)
        targetDb.close()
    }

    @Test
    fun scheduleAndOpenMarkRoundTripThroughFullBackup() = runTest {
        val created = merchants.createMerchant(
            MerchantDraft(
                id = "m-schedule",
                name = "临时出摊点",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                schedule = MerchantSchedule.TEMPORARY,
                channels = emptyList(),
            )
        )
        merchants.markOpenToday(created.merchant.id)
        val todayEpochDay = clock.today().toEpochDay().toInt()

        val text = service.encode(service.exportFull())
        val targetDb = newInMemoryDb()
        val targetMerchants = MerchantRepository(targetDb, clock)
        val targetService = BackupService(targetDb, clock, targetMerchants)
        targetService.importFull(targetService.decode(text), FullImportMode.RESTORE, store)

        val restored = targetMerchants.observeMerchant("m-schedule").first()!!
        assertThat(restored.merchant.schedule).isEqualTo(MerchantSchedule.TEMPORARY)
        assertThat(restored.merchant.openOnEpochDay).isEqualTo(todayEpochDay)
        targetDb.close()
    }

    @Test
    fun archivedMerchant_staysArchivedAfterMergeIntoEmptyDevice() = runTest {
        seedArchivedAndActiveMerchants()
        val text = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetMerchants = MerchantRepository(targetDb, clock)
        val targetService = BackupService(targetDb, clock, targetMerchants)
        targetService.importFull(targetService.decode(text), FullImportMode.MERGE, store)

        assertThat(targetMerchants.observeMerchants().first().map { it.merchant.name })
            .containsExactly("常吃小店")
        targetDb.close()
    }

    @Test
    fun exportTemplate_doesNotCarryPersonalArchiveFlag() = runTest {
        seedArchivedAndActiveMerchants()

        val text = service.encode(service.exportTemplate())

        // 同校清单模板面向他人分享，不携带本机个人归档标记：DTO 该字段省略（null 不写键），
        // 导入方按未归档处理；归档状态只随个人全量备份往返。
        assertThat(text).doesNotContain("isArchived")
    }

    // ---------------------------------------------------------------------
    // 验收：导出概览条数、增量合并跳过 / 冲突计数、快照列表与回滚往返
    // ---------------------------------------------------------------------

    @Test
    fun exportFull_buildsOverviewCounts() = runTest {
        seedSampleData()
        seedPantryAndTracked("merchant-shared-1")

        val file = service.exportFull()
        val summary = ExportSummary.from(file)

        assertThat(summary.merchants).isEqualTo(1)
        assertThat(summary.channels).isEqualTo(1)
        assertThat(summary.groups).isEqualTo(1)
        assertThat(summary.meals).isEqualTo(1)
        assertThat(summary.plans).isEqualTo(1)
        assertThat(summary.activities).isEqualTo(1)
        assertThat(summary.orders).isEqualTo(0)
        assertThat(summary.pickupPoints).isEqualTo(0)
        assertThat(summary.watchSources).isEqualTo(0)
    }

    @Test
    fun mergeFull_countsSkippedForExistingAndConflictsForMissingParent() = runTest {
        merchants.createMerchant(
            MerchantDraft(id = "m-shared", name = "同校甜品店", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
        )

        val file = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-shared",
                    name = "同校甜品店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.DELIVERY.code,
                ),
            ),
            meals = listOf(
                MealDto(id = "meal-1", merchantId = "m-shared", itemNames = listOf("招牌菜A")),
                MealDto(id = "meal-2", merchantId = "m-ghost", itemNames = listOf("悬空餐")),
            ),
            groupBuyActivities = listOf(
                GroupBuyActivityDto(
                    id = "act-1",
                    merchantId = "m-ghost",
                    summary = "悬空团",
                    isClosed = false,
                    disposition = GroupBuyDisposition.PENDING.name,
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
            ),
            watchSources = listOf(
                WatchSourceDto(
                    id = "ws-1",
                    merchantId = "m-ghost",
                    sourceName = "悬空群",
                    sourceType = WatchSourceType.GROUP_CHAT.name,
                    enabled = true,
                    createdAtEpochMillis = 1,
                ),
            ),
        )

        val summary = service.importFull(file, FullImportMode.MERGE, store)

        // 本机已存在的商家记为跳过；父商家缺失的用餐记录 / 活动 / 来源记为冲突并放弃，避免外键悬空。
        assertThat(summary.merchantsAdded).isEqualTo(0)
        assertThat(summary.skipped).isEqualTo(1)
        assertThat(summary.conflicts).isEqualTo(3)
        assertThat(summary.mealsAdded).isEqualTo(1)
        assertThat(summary.activitiesAdded).isEqualTo(0)
    }

    @Test
    fun listSnapshots_returnsLocalSnapshotNamesLatestLast() = runTest {
        seedSampleData()
        val backup = service.encode(service.exportFull())

        val summary = service.importFull(service.decode(backup), FullImportMode.RESTORE, store)

        val snapshots = service.listSnapshots(store)
        assertThat(snapshots).containsExactly(summary.snapshotName)
        assertThat(store.listSnapshots()).isEqualTo(snapshots)
    }

    @Test
    fun restoreSnapshot_roundtripsActivityOrderPickupPointSourceAndBookingKey() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(name = "吐司店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        )
        pickup.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickup.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        val source = watchSources.save(
            merchantId = merchant.merchant.id,
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("pp-1"),
        )
        watchSources.setLastPickupPointId(source.id, "pp-1")
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "周五团",
                pickupPointId = "pp-1",
                providedPickupPointIds = listOf("pp-1", "pp-2"),
                bookingKey = "link-1",
                timeSource = TimeSource.MANUAL,
                mealDateEpochDay = 20_000,
                mealSlot = CampusMealSlot.LUNCH,
            ),
        )
        GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointId = "pp-2",
            ),
        )

        val snapshotText = service.encode(service.exportFull())
        val seedSnapshot = store.writeSnapshot("rollback-seed.json", snapshotText)

        // 回滚前库内再改动一份「当前状态」
        merchants.createMerchant(
            MerchantDraft(name = "回滚前新增店", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
        )

        val summary = service.restoreSnapshot(seedSnapshot, store)
        assertThat(summary.snapshotName).isNotNull()

        val restoredActivity = GroupBuyRepository(database, clock).observeActivities().first().single()
        val restoredOrder = GroupBuyOrderRepository(database, clock).observeOrders().first().single()
        val restoredSource = WatchSourceRepository(database, clock).observeAll().first().single()
        assertThat(restoredActivity.bookingKey).isEqualTo("link-1")
        assertThat(restoredActivity.timeSource).isEqualTo(TimeSource.MANUAL)
        assertThat(restoredActivity.providedPickupPointIds).containsExactly("pp-1", "pp-2")
        assertThat(restoredActivity.pickupPointId).isEqualTo("pp-1")
        assertThat(restoredOrder.pickupPointId).isEqualTo("pp-2")
        assertThat(restoredSource.lastPickupPointId).isEqualTo("pp-1")
        assertThat(database.sourcePickupPointDao().listPointIdsForSource(source.id)).containsExactly("pp-1")
        // 快照之后新增的店已被快照内容替换掉。
        assertThat(merchants.observeMerchants().first().map { it.merchant.name }).containsExactly("吐司店")
    }

    @Test
    fun restoreSnapshot_keepsExtraSafetySnapshotBeforeReplacingDatabase() = runTest {
        seedSampleData()
        val backupText = service.encode(service.exportFull())
        val seedSnapshot = store.writeSnapshot("rollback-seed.json", backupText)
        merchants.createMerchant(
            MerchantDraft(name = "回滚前新增店", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
        )

        assertThat(service.listSnapshots(store)).containsExactly(seedSnapshot)

        val summary = service.restoreSnapshot(seedSnapshot, store)

        // 回滚前自动再留一份当前状态快照：快照数 +1，且返回名是这份新退路快照。
        val after = service.listSnapshots(store)
        assertThat(after).hasSize(2)
        assertThat(summary.snapshotName).isNotNull()
        assertThat(summary.snapshotName).isNotEqualTo(seedSnapshot)
        assertThat(after).contains(seedSnapshot)
        assertThat(after).contains(summary.snapshotName)

        val safetyFile = service.decode(store.readSnapshot(summary.snapshotName!!)!!)
        assertThat(safetyFile.merchants.map { it.name }).contains("回滚前新增店")

        // 库内容已回到种子快照。
        assertThat(merchants.observeMerchants().first().map { it.merchant.name }).contains("同校甜品店")
    }

    @Test
    fun restoreSnapshot_abortsWithoutChangingDatabaseWhenSnapshotCorrupt() = runTest {
        seedSampleData()
        val corruptStore = object : BackupFileStore {
            override suspend fun writeSnapshot(name: String, content: String): String = name
            override suspend fun readSnapshot(name: String): String? = "{{not-json"
            override suspend fun listSnapshots(): List<String> = emptyList()
        }

        assertThrows(Exception::class.java) {
            kotlinx.coroutines.runBlocking {
                service.restoreSnapshot("rollback-seed.json", corruptStore)
            }
        }

        // 损坏快照解码失败：不留退路快照、不清库，本地数据原样保留。
        assertThat(database.merchantDao().getAllMerchants().map { it.name }).contains("同校甜品店")
    }

    @Test
    fun legacyBackupWithoutArchivedField_restoresAsUnarchivedWithoutCrash() = runTest {
        val legacy = BackupFile(
            schemaVersion = BACKUP_SCHEMA_MIN_SUPPORTED,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            merchants = listOf(
                MerchantDto(
                    id = "m-old",
                    name = "旧版小店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.DELIVERY.code,
                ),
            ),
        )

        service.importFull(legacy, FullImportMode.MERGE, store)

        val profile = requireNotNull(merchants.observeMerchant("m-old").first())
        assertThat(profile.merchant.isArchived).isFalse()
    }

    // ---------------------------------------------------------------------
    // 验收：带图 .zip 归档导出/导入、缺失跳过、增量护图、无损回滚与规则合并
    // ---------------------------------------------------------------------

    @Test
    fun exportFullArchive_andImportFullArchive_roundTripsMealAndOrderPhotos() = runTest {
        val sourcePhotoDir = File(tempFolder.root, "source-photos").apply { mkdirs() }
        val targetPhotoDir = File(tempFolder.root, "target-photos").apply { mkdirs() }
        val sourcePhotoPort = DirectoryBackupPhotoStore(sourcePhotoDir)
        val targetPhotoPort = DirectoryBackupPhotoStore(targetPhotoDir)
        val archiveService = BackupService(
            database = database,
            clock = clock,
            merchants = merchants,
            profiles = profiles,
            keywords = keywordStore,
            preferences = prefsStore,
            photoPort = sourcePhotoPort,
        )

        val mealBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val orderBytes = byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D)
        val mealPhotoFile = File(sourcePhotoDir, "meal_1.jpg").apply { writeBytes(mealBytes) }
        val orderPhotoFile = File(sourcePhotoDir, "order_1.png").apply { writeBytes(orderBytes) }

        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-zip",
                name = "带图团购店",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        )
        watchSources.save(
            merchantId = merchant.merchant.id,
            sourceName = "测试通知",
            sourceType = WatchSourceType.MERCHANT_DM,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerKeywords = listOf("吐司"),
            parseMode = ParseMode.LOCAL_ONLY,
        )
        val meal = meals.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("黄油吐司"),
                photoPaths = listOf(mealPhotoFile.absolutePath),
            ),
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                summary = "周末开团",
            ),
        )
        val order = GroupBuyOrderRepository(database, clock).upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("黄油吐司", 1, 2400)),
                orderImagePaths = listOf(orderPhotoFile.absolutePath),
            ),
        )
        val trackedItem = tracked.upsert(
            TrackedItemDraft(
                merchantId = merchant.merchant.id,
                itemName = "收藏吐司",
                tag = TrackedItemTag.WANT_TO_TRY,
                targetPriceNote = "目标价仅属个人偏好",
            ),
        )

        val art = FoodArtChoice(FoodArtTarget(merchant.merchant.id, "黄油吐司"), "food_g02_bowl")
        prefsStore.writeFoodArtChoices(listOf(art))
        val exported = archiveService.exportFullArchive()
        assertThat(BackupArchiveCodec.isZip(exported.bytes)).isTrue()
        assertThat(exported.summary.images).isEqualTo(2)
        val fullBackup = BackupArchiveCodec.decodeArchive(exported.bytes, archiveService::decode).file
        assertThat(fullBackup.trackedItems.single().itemName).isEqualTo(trackedItem.itemName)
        assertThat(fullBackup.trackedItems.single().targetPriceNote).isEqualTo(trackedItem.targetPriceNote)

        val decodedArchive = BackupArchiveCodec.decodeArchive(exported.bytes, archiveService::decode)
        assertThat(decodedArchive.file.meals.single().photoEntries)
            .containsExactly("photos/meals/${meal.id}_0.jpg")
        assertThat(decodedArchive.file.groupBuyOrders.single().orderImageEntries)
            .containsExactly("photos/orders/${order.id}_0.png")
        assertThat(decodedArchive.file.meals.single().localPhotoPaths).isNull()
        assertThat(decodedArchive.file.groupBuyOrders.single().localOrderImagePaths).isNull()

        val targetDb = newInMemoryDb()
        val targetService = BackupService(
            database = targetDb,
            clock = clock,
            merchants = MerchantRepository(targetDb, clock),
            preferences = InMemoryPersonalPreferencesBackupStore(),
            photoPort = targetPhotoPort,
        )
        val targetSnapshotStore = DirectoryBackupFileStore(File(tempFolder.root, "zip-target-snapshots"))
        targetService.importFullArchive(exported.bytes.copyOf(), FullImportMode.RESTORE, targetSnapshotStore)

        // 再次导出并读回，检查跨安装后是否仍可独立备份关联记录与图片。
        val readback = BackupArchiveCodec.decodeArchive(targetService.exportFullArchive().bytes, targetService::decode)
        assertThat(readback.file.foodArtChoices).containsExactly(art)
        assertThat(readback.file.merchants).isEqualTo(decodedArchive.file.merchants)
        assertThat(readback.file.groupBuyActivities).isEqualTo(decodedArchive.file.groupBuyActivities)
        assertThat(readback.file.groupBuyOrders).isEqualTo(decodedArchive.file.groupBuyOrders)
        assertThat(readback.file.meals).isEqualTo(decodedArchive.file.meals)
        assertThat(readback.file.watchSources).isEqualTo(decodedArchive.file.watchSources)
        assertThat(readback.images[readback.file.meals.single().photoEntries.single()]).isEqualTo(mealBytes)
        assertThat(readback.images[readback.file.groupBuyOrders.single().orderImageEntries.single()]).isEqualTo(orderBytes)

        val restoredMeal = MealRecordRepository(targetDb, clock).allRecords().single()
        assertThat(restoredMeal.photoPaths).hasSize(1)
        val restoredMealFile = File(restoredMeal.photoPaths.single())
        assertThat(restoredMealFile.isFile).isTrue()
        assertThat(restoredMealFile.parentFile!!.canonicalFile).isEqualTo(targetPhotoDir.canonicalFile)
        assertThat(restoredMealFile.readBytes()).isEqualTo(mealBytes)

        val restoredOrder = GroupBuyOrderRepository(targetDb, clock).getAllOrders().single()
        assertThat(restoredOrder.orderImagePaths).hasSize(1)
        val restoredOrderFile = File(restoredOrder.orderImagePaths.single())
        assertThat(restoredOrderFile.isFile).isTrue()
        assertThat(restoredOrderFile.parentFile!!.canonicalFile).isEqualTo(targetPhotoDir.canonicalFile)
        assertThat(restoredOrderFile.readBytes()).isEqualTo(orderBytes)
        assertThat(TrackedItemRepository(targetDb, clock).trackedItems())
            .containsExactly(trackedItem.copy(merchantId = "m-zip"))
        targetDb.close()
    }

    @Test
    fun exportFullArchive_skipsMissingImagesAndImportSkipsMissingZipEntries() = runTest {
        val photoDir = File(tempFolder.root, "partial-photos").apply { mkdirs() }
        val photoPort = DirectoryBackupPhotoStore(photoDir)
        val archiveService = BackupService(database, clock, merchants, photoPort = photoPort)

        val existingBytes = byteArrayOf(0x11, 0x22, 0x33)
        val existingFile = File(photoDir, "present.jpg").apply { writeBytes(existingBytes) }
        val missingFile = File(photoDir, "gone.jpg")

        val merchant = merchants.createMerchant(
            MerchantDraft(id = "m-missing", name = "缺图测试店", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
        )
        val meal = meals.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("煎饺"),
                photoPaths = listOf(existingFile.absolutePath, missingFile.absolutePath),
            ),
        )

        val exported = archiveService.exportFullArchive()
        assertThat(exported.summary.images).isEqualTo(1)
        val archive = BackupArchiveCodec.decodeArchive(exported.bytes, archiveService::decode)
        assertThat(archive.file.meals.single().photoEntries)
            .containsExactly("photos/meals/${meal.id}_0.jpg")

        // 构造 backup.json 声明了两张图但压缩包里缺其中一张的场景：导入应优雅跳过缺失条目。
        val tamperedFile = archive.file.copy(
            meals = listOf(
                archive.file.meals.single().copy(
                    photoEntries = listOf("photos/meals/${meal.id}_0.jpg", "photos/meals/missing_entry.jpg"),
                ),
            ),
        )
        val tamperedZip = BackupArchiveCodec.encodeArchive(archiveService.encode(tamperedFile), archive.images)

        val targetDb = newInMemoryDb()
        val targetPhotoDir = File(tempFolder.root, "partial-target-photos").apply { mkdirs() }
        val targetService = BackupService(
            targetDb,
            clock,
            MerchantRepository(targetDb, clock),
            photoPort = DirectoryBackupPhotoStore(targetPhotoDir),
        )
        val targetStore = DirectoryBackupFileStore(File(tempFolder.root, "partial-snapshots"))
        targetService.importFullArchive(tamperedZip, FullImportMode.RESTORE, targetStore)

        val restoredMeal = MealRecordRepository(targetDb, clock).allRecords().single()
        assertThat(restoredMeal.photoPaths).hasSize(1)
        assertThat(File(restoredMeal.photoPaths.single()).readBytes()).isEqualTo(existingBytes)
        targetDb.close()
    }

    @Test
    fun importFullArchive_autoDetectsLegacyJsonBytesAndStripsUntrustedLocalPaths() = runTest {
        val maliciousJson = """
            {
              "schemaVersion": $BACKUP_SCHEMA_VERSION,
              "mode": "FULL",
              "exportedAtEpochMillis": 1760000000000,
              "merchants": [{"id": "m-json", "name": "纯文本旧店", "aliases": [], "supplyMode": "DELIVERY", "channels": []}],
              "meals": [{"id": "meal-json", "merchantId": "m-json", "itemNames": ["面"], "localPhotoPaths": ["/etc/passwd"]}],
              "groupBuyActivities": [{"id": "act-json", "merchantId": "m-json", "summary": "团", "isClosed": false, "disposition": "PENDING", "createdAtEpochMillis": 1, "updatedAtEpochMillis": 1}],
              "groupBuyOrders": [{"id": "ord-json", "activityId": "act-json", "items": [{"name": "面", "quantity": 1, "unitPriceCents": 1000}], "localOrderImagePaths": ["/secret/order.jpg"], "createdAtEpochMillis": 1, "updatedAtEpochMillis": 1}]
            }
        """.trimIndent()

        service.importFullArchive(maliciousJson.toByteArray(Charsets.UTF_8), FullImportMode.MERGE, store)

        assertThat(merchants.getMerchant("m-json")?.merchant?.name).isEqualTo("纯文本旧店")
        assertThat(meals.allRecords().single().photoPaths).isEmpty()
        assertThat(GroupBuyOrderRepository(database, clock).getAllOrders().single().orderImagePaths).isEmpty()
    }

    @Test
    fun mergeFullArchive_preservesExistingLocalPhotosAndUnpacksNewRecords() = runTest {
        val targetPhotoDir = File(tempFolder.root, "merge-target-photos").apply { mkdirs() }
        val sourcePhotoDir = File(tempFolder.root, "merge-source-photos").apply { mkdirs() }
        val targetService = BackupService(
            database,
            clock,
            merchants,
            photoPort = DirectoryBackupPhotoStore(targetPhotoDir),
        )

        val localMealBytes = byteArrayOf(0x21, 0x22)
        val localOrderBytes = byteArrayOf(0x31, 0x32)
        val localMealFile = File(targetPhotoDir, "local_meal.jpg").apply { writeBytes(localMealBytes) }
        val localOrderFile = File(targetPhotoDir, "local_order.jpg").apply { writeBytes(localOrderBytes) }

        val merchant = merchants.createMerchant(
            MerchantDraft(id = "m-merge-img", name = "同店", supplyMode = SupplyMode.ONLINE_BAKERY, channels = emptyList()),
        )
        val existingMeal = meals.upsert(
            MealRecordDraft(
                merchantId = merchant.merchant.id,
                itemNames = listOf("旧餐"),
                photoPaths = listOf(localMealFile.absolutePath),
            ),
        )
        val existingActivity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                summary = "既定团",
            ),
        )
        val orderRepo = GroupBuyOrderRepository(database, clock)
        val existingOrder = orderRepo.upsert(
            GroupBuyOrderDraft(
                activityId = existingActivity.id,
                items = listOf(GroupBuyOrderItem("旧单", 1, 1000)),
                orderImagePaths = listOf(localOrderFile.absolutePath),
            ),
        )

        // 构造外部 .zip：含已有 existingMeal / existingOrder（不同图），以及新增 meal-new / ord-new。
        val incomingOverwriteBytes = byteArrayOf(0x7F, 0x7E)
        val newMealBytes = byteArrayOf(0x41, 0x42)
        val newOrderBytes = byteArrayOf(0x51, 0x52)
        val incomingFile = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = clock.nowEpochMillis(),
            merchants = listOf(
                MerchantDto(
                    id = "m-merge-img",
                    name = "同店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.ONLINE_BAKERY.code,
                ),
            ),
            meals = listOf(
                MealDto(
                    id = existingMeal.id,
                    merchantId = "m-merge-img",
                    itemNames = listOf("外部改餐"),
                    photoEntries = listOf("photos/meals/${existingMeal.id}_0.jpg"),
                ),
                MealDto(
                    id = "meal-new",
                    merchantId = "m-merge-img",
                    itemNames = listOf("新增餐"),
                    photoEntries = listOf("photos/meals/meal-new_0.jpg"),
                ),
            ),
            groupBuyActivities = listOf(
                GroupBuyActivityDto(
                    id = existingActivity.id,
                    merchantId = "m-merge-img",
                    activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY.name,
                    summary = "既定团",
                    isClosed = false,
                    disposition = GroupBuyDisposition.PENDING.name,
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
            ),
            groupBuyOrders = listOf(
                GroupBuyOrderDto(
                    id = existingOrder.id,
                    activityId = existingActivity.id,
                    items = listOf(GroupBuyOrderItemDto("外部改单", 1, 900)),
                    orderImageEntries = listOf("photos/orders/${existingOrder.id}_0.jpg"),
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
                GroupBuyOrderDto(
                    id = "ord-new",
                    activityId = existingActivity.id,
                    items = listOf(GroupBuyOrderItemDto("新增单", 1, 1500)),
                    orderImageEntries = listOf("photos/orders/ord-new_0.jpg"),
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
            ),
        )
        val zipBytes = BackupArchiveCodec.encodeArchive(
            targetService.encode(incomingFile),
            mapOf(
                "photos/meals/${existingMeal.id}_0.jpg" to incomingOverwriteBytes,
                "photos/meals/meal-new_0.jpg" to newMealBytes,
                "photos/orders/${existingOrder.id}_0.jpg" to incomingOverwriteBytes,
                "photos/orders/ord-new_0.jpg" to newOrderBytes,
            ),
        )

        targetService.importFullArchive(zipBytes, FullImportMode.MERGE, store)

        val allMeals = meals.allRecords().associateBy { it.id }
        assertThat(allMeals[existingMeal.id]!!.photoPaths).containsExactly(localMealFile.absolutePath)
        assertThat(localMealFile.readBytes()).isEqualTo(localMealBytes)
        assertThat(allMeals["meal-new"]!!.photoPaths).hasSize(1)
        assertThat(File(allMeals["meal-new"]!!.photoPaths.single()).readBytes()).isEqualTo(newMealBytes)

        val allOrders = orderRepo.getAllOrders().associateBy { it.id }
        assertThat(allOrders[existingOrder.id]!!.orderImagePaths).containsExactly(localOrderFile.absolutePath)
        assertThat(localOrderFile.readBytes()).isEqualTo(localOrderBytes)
        assertThat(allOrders["ord-new"]!!.orderImagePaths).hasSize(1)
        assertThat(File(allOrders["ord-new"]!!.orderImagePaths.single()).readBytes()).isEqualTo(newOrderBytes)
    }

    @Test
    fun restoreFullArchive_isNonDestructiveAndRollbackRestoresOldRecordsAndPhotos() = runTest {
        val localPhotoDir = File(tempFolder.root, "local-photos").apply { mkdirs() }
        val localPhotoPort = DirectoryBackupPhotoStore(localPhotoDir)
        val localService = BackupService(database, clock, merchants, photoPort = localPhotoPort)

        val oldMealBytes = byteArrayOf(0x01, 0x09, 0x08)
        val oldOrderBytes = byteArrayOf(0x02, 0x07, 0x06)
        val oldMealFile = File(localPhotoDir, "old_meal.jpg").apply { writeBytes(oldMealBytes) }
        val oldOrderFile = File(localPhotoDir, "old_order.jpg").apply { writeBytes(oldOrderBytes) }

        val oldMerchant = merchants.createMerchant(
            MerchantDraft(id = "m-old-state", name = "旧店", supplyMode = SupplyMode.ONLINE_BAKERY, channels = emptyList()),
        )
        val oldMeal = meals.upsert(
            MealRecordDraft(
                merchantId = oldMerchant.merchant.id,
                itemNames = listOf("旧菜"),
                photoPaths = listOf(oldMealFile.absolutePath),
            ),
        )
        val oldActivity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = oldMerchant.merchant.id,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                summary = "旧团",
            ),
        )
        val orderRepo = GroupBuyOrderRepository(database, clock)
        val oldOrder = orderRepo.upsert(
            GroupBuyOrderDraft(
                activityId = oldActivity.id,
                items = listOf(GroupBuyOrderItem("旧品", 1, 1200)),
                orderImagePaths = listOf(oldOrderFile.absolutePath),
            ),
        )

        // 准备另一份带图 .zip 用于清空恢复
        val incomingPhotoDir = File(tempFolder.root, "incoming-photos").apply { mkdirs() }
        val incomingDb = newInMemoryDb()
        val incomingMerchants = MerchantRepository(incomingDb, clock)
        val incomingMeals = MealRecordRepository(incomingDb, clock)
        val incomingGroupBuys = GroupBuyRepository(incomingDb, clock)
        val incomingOrders = GroupBuyOrderRepository(incomingDb, clock)
        val incomingService = BackupService(incomingDb, clock, incomingMerchants, photoPort = DirectoryBackupPhotoStore(incomingPhotoDir))

        val newMealBytes = byteArrayOf(0x61, 0x62)
        val newOrderBytes = byteArrayOf(0x63, 0x64)
        val newMealFile = File(incomingPhotoDir, "new_meal.jpg").apply { writeBytes(newMealBytes) }
        val newOrderFile = File(incomingPhotoDir, "new_order.jpg").apply { writeBytes(newOrderBytes) }

        incomingMerchants.createMerchant(
            MerchantDraft(id = "m-new-state", name = "新店", supplyMode = SupplyMode.ONLINE_BAKERY, channels = emptyList()),
        )
        incomingMeals.upsert(
            MealRecordDraft(merchantId = "m-new-state", itemNames = listOf("新菜"), photoPaths = listOf(newMealFile.absolutePath)),
        )
        val incomingAct = incomingGroupBuys.upsert(
            GroupBuyActivityDraft(merchantId = "m-new-state", activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY, summary = "新团"),
        )
        incomingOrders.upsert(
            GroupBuyOrderDraft(activityId = incomingAct.id, items = listOf(GroupBuyOrderItem("新品", 1, 2000)), orderImagePaths = listOf(newOrderFile.absolutePath)),
        )
        val incomingZip = incomingService.exportFullArchive().bytes
        incomingDb.close()

        val restoreSummary = localService.importFullArchive(incomingZip, FullImportMode.RESTORE, store)
        val snapshotName = requireNotNull(restoreSummary.snapshotName)

        // 恢复后库内为新数据，但旧图文件留在盘上未被删除。
        assertThat(merchants.observeMerchants().first().map { it.merchant.name }).containsExactly("新店")
        assertThat(File(meals.allRecords().single().photoPaths.single()).readBytes()).isEqualTo(newMealBytes)
        assertThat(oldMealFile.isFile).isTrue()
        assertThat(oldOrderFile.isFile).isTrue()

        // 无损回滚：恢复旧店、旧餐、旧单及其原有的本机图片引用与字节内容。
        localService.restoreSnapshot(snapshotName, store)

        assertThat(merchants.observeMerchants().first().map { it.merchant.name }).containsExactly("旧店")
        val rolledBackMeal = meals.allRecords().single()
        assertThat(rolledBackMeal.id).isEqualTo(oldMeal.id)
        assertThat(rolledBackMeal.photoPaths).containsExactly(oldMealFile.absolutePath)
        assertThat(File(rolledBackMeal.photoPaths.single()).readBytes()).isEqualTo(oldMealBytes)

        val rolledBackOrder = orderRepo.getAllOrders().single()
        assertThat(rolledBackOrder.id).isEqualTo(oldOrder.id)
        assertThat(rolledBackOrder.orderImagePaths).containsExactly(oldOrderFile.absolutePath)
        assertThat(File(rolledBackOrder.orderImagePaths.single()).readBytes()).isEqualTo(oldOrderBytes)
    }

    @Test
    fun mergeFull_preservesExistingMerchantDefaultsAndIgnoredRuleTombstones() = runTest {
        pickup.upsert(PickupPointDraft(id = "local-pp", name = "本地点"))
        pickup.upsert(PickupPointDraft(id = "remote-pp", name = "远端点"))
        val existingMerchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-existing",
                name = "既有老店",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        ).merchant.id
        merchants.replaceDefaultPickupPointIds(existingMerchant, listOf("local-pp"))

        val rulesRepo = MerchantSuspectedRuleRepository(database, clock)
        rulesRepo.mergeCandidates(existingMerchant, listOf(SuspectedRuleCandidate(SuspectedRuleCategory.WEEKDAY, "周三出摊")))
        val localRuleId = rulesRepo.listActive(existingMerchant).single().id
        rulesRepo.ignore(existingMerchant, localRuleId)

        val incoming = BackupFile(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = 1_760_000_000_000L,
            pickupPoints = listOf(
                PickupPointDto(
                    id = "remote-pp",
                    name = "远端点",
                    aliases = emptyList(),
                    sortOrder = 1,
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
            ),
            merchants = listOf(
                MerchantDto(
                    id = existingMerchant,
                    name = "既有老店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                    defaultPickupPointIds = listOf("remote-pp"),
                ),
                MerchantDto(
                    id = "m-brand-new",
                    name = "新增新店",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                    defaultPickupPointIds = listOf("remote-pp"),
                ),
            ),
            merchantSuspectedRules = listOf(
                MerchantSuspectedRuleDto(
                    id = "remote-rule-revive",
                    merchantId = existingMerchant,
                    category = SuspectedRuleCategory.WEEKDAY.code,
                    text = "  周三出摊  ",
                    status = "ACTIVE",
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
                MerchantSuspectedRuleDto(
                    id = "remote-rule-new",
                    merchantId = "m-brand-new",
                    category = SuspectedRuleCategory.WEEKDAY.code,
                    text = "周五出摊",
                    status = "ACTIVE",
                    createdAtEpochMillis = 1,
                    updatedAtEpochMillis = 1,
                ),
            ),
        )

        service.importFull(incoming, FullImportMode.MERGE, store)

        assertThat(merchants.getMerchant(existingMerchant)!!.merchant.defaultPickupPointIds)
            .containsExactly("local-pp")
        assertThat(merchants.getMerchant("m-brand-new")!!.merchant.defaultPickupPointIds)
            .containsExactly("remote-pp")

        val existingRules = rulesRepo.listAll(existingMerchant)
        assertThat(existingRules).hasSize(1)
        assertThat(existingRules.single().status.name).isEqualTo("IGNORED")
        assertThat(rulesRepo.listActive("m-brand-new").map { it.text }).containsExactly("周五出摊")
    }

    @Test
    fun personalArchiveRestoresIndependentFoodArtAfterReopen() = runTest {
        seedSampleData()
        merchants.createMerchant(
            MerchantDraft(id = "other", name = "另一家", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
        )
        val batch = pantry.upsert(
            PantryItemDraft(
                merchantId = null, itemName = "111", quantity = 1, unit = "个",
                recognizedSpec = "蓝莓贝果", sourceScreenshotHash = "a".repeat(64),
                storageType = PantryStorageType.FREEZER, sourceLabel = "家人寄来",
            ),
        )
        val session = SupervisorJob(backgroundScope.coroutineContext.job)
        val scope = CoroutineScope(backgroundScope.coroutineContext + session)
        val prefs = UserPreferencesRepository(TestFixtures.newTestDataStore(tempFolder.root, scope), clock)
        val backup = BackupService(database, clock, merchants, preferences = prefs)
        val shop = FoodArtInput(merchantId = "merchant-shared-1", merchantView = true)
        val item = FoodArtInput(merchantId = shop.merchantId, item = "蓝莓贝果")
        val other = item.copy(merchantId = "other")
        val gift = FoodArtInput(item = "111", recognizedSpec = "蓝莓贝果", pantryId = batch.id)
        prefs.setFoodArtChoice(requireNotNull(gift.artTarget()), "food_b05_ciabatta")
        prefs.setFoodArtChoice(requireNotNull(shop.artTarget()), "food_b05_ciabatta")
        prefs.setFoodArtChoice(requireNotNull(item.artTarget()), "food_g02_bowl")
        prefs.setFoodArtChoice(requireNotNull(other.artTarget()), "food_b05_ciabatta")
        prefs.setFoodArtChoice(requireNotNull(other.artTarget()), null)

        assertThat(backup.encode(backup.exportTemplate())).doesNotContain("foodArtChoices")
        val archive = backup.exportFullArchive()
        assertThat(archive.summary.images).isEqualTo(0)
        prefs.writeFoodArtChoices(emptyList())
        prefs.setFoodArtChoice(requireNotNull(other.artTarget()), "food_g02_bowl")
        backup.importFullArchive(archive.bytes, FullImportMode.RESTORE, store)
        session.cancelAndJoin()
        val reopened = UserPreferencesRepository(TestFixtures.newTestDataStore(tempFolder.root, backgroundScope), clock)
        val restored = FoodArtChoices(reopened.readFoodArtChoices())
        val restoredBatch = pantry.observeStock().first().single { it.id == batch.id }
        assertThat(restoredBatch.itemName).isEqualTo("111")
        assertThat(restoredBatch.recognizedSpec).isEqualTo("蓝莓贝果")
        assertThat(restoredBatch.sourceScreenshotHash).isEqualTo("a".repeat(64))
        assertThat(restored.resolve(gift).id).isEqualTo("food_b05_ciabatta")
        assertThat(restored.resolve(gift.copy(pantryId = "another")).source).isEqualTo(FoodArtSource.RECOGNIZED_SPEC)
        assertThat(restored.resolve(shop).id).isEqualTo("food_b05_ciabatta")
        assertThat(restored.resolve(item.copy(item = "蓝莓 贝果")).id).isEqualTo("food_g02_bowl")
        assertThat(restored.resolve(item.copy(item = "红豆贝果")).source).isEqualTo(FoodArtSource.ITEM)
        assertThat(restored.resolve(other).source).isEqualTo(FoodArtSource.ITEM)
    }

    @Test
    fun legacyRestoreClearsChoicesAndRollbackRecoversOnlyValidOwnersAndKeys() = runTest {
        seedSampleData()
        val legacy = service.encode(service.exportFull())
        assertThat(legacy).doesNotContain("foodArtChoices")
        val shop = FoodArtTarget("merchant-shared-1")
        val confirmed = FoodArtChoice(shop, "food_b05_ciabatta")
        prefsStore.writeFoodArtChoices(listOf(confirmed, FoodArtChoice(FoodArtTarget("deleted"), "food_g02_bowl")))
        val text = service.encode(service.exportFull())
        assertThat(text).contains("food_b05_ciabatta")
        assertThat(text).doesNotContain("food_g02_bowl")
        val result = service.importFullArchive(legacy.toByteArray(), FullImportMode.RESTORE, store)
        assertThat(prefsStore.readFoodArtChoices()).isEmpty()
        service.restoreSnapshot(requireNotNull(result.snapshotName), store)
        assertThat(prefsStore.readFoodArtChoices()).containsExactly(confirmed)

        val item = FoodArtInput(merchantId = shop.merchantId, item = "蓝莓贝果")
        val expired = FoodArtChoice(requireNotNull(item.artTarget()), "retired_picture")
        val file = service.decode(text).copy(foodArtChoices = listOf(confirmed, expired))
        service.importFull(file, FullImportMode.RESTORE, store)
        assertThat(prefsStore.readFoodArtChoices()).containsExactly(confirmed)
        assertThat(FoodArtChoices(prefsStore.readFoodArtChoices()).resolve(item).source).isEqualTo(FoodArtSource.ITEM)
        assertThat(meals.allRecords().single().itemNames).containsExactly("招牌菜A")
    }

    @Test
    fun mergeRemapsFoodArtToMatchedMerchantWithoutOverwritingLocalChoice() = runTest {
        merchants.createMerchant(
            MerchantDraft(id = "local", name = "面包店", supplyMode = SupplyMode.DELIVERY, channels = emptyList()),
        )
        val local = FoodArtChoice(FoodArtTarget("local"), "food_g02_bowl")
        prefsStore.writeFoodArtChoices(listOf(local))
        val base = service.exportFull()
        val product = FoodArtChoice(FoodArtTarget("remote", "吐司"), "food_b05_ciabatta")
        val incoming = base.copy(
            merchants = listOf(base.merchants.single().copy(id = "remote")),
            pantryItems = listOf(
                PantryItemDto(
                    id = "batch", merchantId = "remote", itemName = "吐司", quantity = 1,
                    unit = "袋", storageType = "FREEZER", createdAtEpochMillis = 1, updatedAtEpochMillis = 1,
                ),
            ),
            foodArtChoices = listOf(product, FoodArtChoice(FoodArtTarget("remote"), "food_b05_ciabatta")),
        )
        repeat(2) { service.importFull(incoming, FullImportMode.MERGE, store) }
        assertThat(prefsStore.readFoodArtChoices()).containsExactly(
            local, product.copy(target = FoodArtTarget("local", "吐司")),
        )
        val batch = pantry.observeStock().first().single()
        assertThat(batch.merchantId).isEqualTo("local")
        val choices = FoodArtChoices(prefsStore.readFoodArtChoices())
        assertThat(choices.resolve(FoodArtInput(item = batch.itemName, merchantId = batch.merchantId)).id)
            .isEqualTo("food_b05_ciabatta")
    }

    @Test
    fun mealAlternativesSurviveRestartAndPersonalRestoreOnly() = runTest {
        val data = com.campuseats.testutil.TestFixtures.newTestDataStore(tempFolder.root, backgroundScope)
        fun reopen() = com.campuseats.storage.UserPreferencesRepository(data, clock)
        val prefs = reopen()
        val backup = BackupService(database, clock, merchants, preferences = prefs)
        val day = clock.today().toEpochDay()
        val lunch = com.campuseats.storage.MealSlot.LUNCH
        val dinner = com.campuseats.storage.MealSlot.DINNER
        prefs.keepAlternative(day, lunch, "store", "first")
        prefs.keepAlternative(day, lunch, "store", "second")
        prefs.keepAlternative(day, lunch, "store", "first")
        prefs.keepAlternative(day, dinner, "store", "evening")
        prefs.keepAlternative(day + 1, lunch, "other", null)
        val saved = reopen().readMealAlternatives()
        assertThat(saved).hasSize(4)
        assertThat(saved.filter { it.day == day && it.slot == lunch }.map { it.activityId })
            .containsExactly("first", "second")
        assertThat(backup.encode(backup.exportTemplate())).doesNotContain("evening")
        val full = backup.decode(backup.encode(backup.exportFull()))
        prefs.writeMealAlternatives(emptyList())
        backup.importFull(full, FullImportMode.RESTORE, store)
        assertThat(reopen().readMealAlternatives()).containsExactlyElementsIn(saved)
    }

    @Test
    fun dishAlternativesSurvivePersonalRestoreAndLegacyBackupDefaultsEmpty() = runTest {
        val data = com.campuseats.testutil.TestFixtures.newTestDataStore(tempFolder.root, backgroundScope)
        fun reopen() = com.campuseats.storage.UserPreferencesRepository(data, clock)
        val prefs = reopen()
        val backup = BackupService(database, clock, merchants, preferences = prefs)
        val day = clock.today().toEpochDay()
        val dish = DishAlternative(
            day = day + 1,
            slot = com.campuseats.storage.MealSlot.DINNER,
            dishName = "泰式打抛饭",
            merchantName = "泰岛蛋",
            canteen = "三饭",
            floor = "二楼",
            stall = "泰岛蛋",
            referencePriceCents = 1800,
            sourceLabel = "同校清单《广工食堂攻略》 · 小明",
            createdAtEpochMillis = 10,
        )
        prefs.addDishAlternative(dish)
        prefs.addDishAlternative(dish) // 重复添加去重

        val saved = backup.encode(backup.exportFull())
        assertThat(saved).contains("泰式打抛饭")
        // 模板导出不携带个人备选。
        assertThat(backup.encode(backup.exportTemplate())).doesNotContain("泰式打抛饭")

        // 旧备份缺 dishAlternatives 字段：恢复后按空列表处理，不崩不残留。
        prefs.addDishAlternative(dish.copy(slot = com.campuseats.storage.MealSlot.LUNCH))
        val json = Json.parseToJsonElement(saved) as JsonObject
        val legacy = JsonObject(json - "dishAlternatives").toString()
        backup.importFull(backup.decode(legacy), FullImportMode.RESTORE, store)
        assertThat(reopen().readDishAlternatives()).isEmpty()

        // 全量个人恢复带回单品备选，重复恢复仍去重。
        backup.importFull(backup.decode(saved), FullImportMode.RESTORE, store)
        backup.importFull(backup.decode(saved), FullImportMode.RESTORE, store)
        assertThat(reopen().readDishAlternatives()).containsExactly(dish)

        // 清空全部数据同时清空单品备选。
        backup.clearAllData(store)
        assertThat(reopen().readDishAlternatives()).isEmpty()
    }

    @Test
    fun personalRestoreRecoversMealPlanningButTemplatesAndLegacyFilesLeaveItPrivate() = runTest {
        val data = com.campuseats.testutil.TestFixtures.newTestDataStore(tempFolder.root, backgroundScope)
        val prefs = com.campuseats.storage.UserPreferencesRepository(data, clock)
        val backup = BackupService(database, clock, merchants, preferences = prefs)
        val original = com.campuseats.storage.MealPlanningPreferences(
            homeSectionOrder = com.campuseats.storage.MealHomeSection.entries.reversed(),
            smartHomeOrder = false,
            flipCardsPinned = true,
            usualMealSlots = setOf(com.campuseats.storage.MealSlot.DINNER),
            decisionTimes = mapOf(com.campuseats.storage.MealSlot.DINNER to "15:43"),
            preferredSources = setOf(com.campuseats.storage.MealPlanningSource.DELIVERY),
        )
        prefs.updateMealPlanningPreferences(original)
        val saved = backup.encode(backup.exportFull())
        assertThat(backup.encode(backup.exportTemplate())).doesNotContain("15:43")
        val local = com.campuseats.storage.MealPlanningPreferences()
        prefs.updateMealPlanningPreferences(local)
        backup.importFull(backup.decode(saved), FullImportMode.RESTORE, store)
        assertThat(prefs.observePreferences().first().mealPlanning).isEqualTo(original)
        val json = kotlinx.serialization.json.Json
        val fields = json.parseToJsonElement(saved) as kotlinx.serialization.json.JsonObject
        val legacy = kotlinx.serialization.json.JsonObject(fields - "mealPlanning").toString()
        prefs.updateMealPlanningPreferences(local)
        backup.importFull(backup.decode(legacy), FullImportMode.RESTORE, store)
        assertThat(prefs.observePreferences().first().mealPlanning).isEqualTo(local)
    }

    @Test
    fun mealTargetSurvivesPersonalBackupRoundTripAndLegacyFileKeepsLocalTarget() = runTest {
        val data = com.campuseats.testutil.TestFixtures.newTestDataStore(tempFolder.root, backgroundScope)
        fun reopen() = com.campuseats.storage.UserPreferencesRepository(data, clock)
        val prefs = reopen()
        val backup = BackupService(database, clock, merchants, preferences = prefs)
        val day = clock.today().toEpochDay() + 2
        val lateNight = com.campuseats.storage.MealSlot.LATE_NIGHT
        prefs.setMealTarget(day, lateNight)

        val saved = backup.encode(backup.exportFull())
        assertThat(backup.encode(backup.exportTemplate())).doesNotContain("LATE_NIGHT")

        prefs.setMealTarget(null, null)
        backup.importFull(backup.decode(saved), FullImportMode.RESTORE, store)
        assertThat(reopen().readMealTarget())
            .isEqualTo(com.campuseats.storage.StoredMealTarget(day, lateNight))

        // 旧备份缺 mealTarget 字段：保留本机现有目标，不清空。
        val json = Json.parseToJsonElement(saved) as JsonObject
        val legacy = JsonObject(json - "mealTarget").toString()
        prefs.setMealTarget(day + 1, com.campuseats.storage.MealSlot.DINNER)
        backup.importFull(backup.decode(legacy), FullImportMode.RESTORE, store)
        assertThat(reopen().readMealTarget())
            .isEqualTo(com.campuseats.storage.StoredMealTarget(day + 1, com.campuseats.storage.MealSlot.DINNER))
    }

    @Test
    fun oneTentativePerMealSurvivesReopenAndRepeatedPersonalRestore() = runTest {
        val data = com.campuseats.testutil.TestFixtures.newTestDataStore(tempFolder.root, backgroundScope)
        fun reopen() = com.campuseats.storage.UserPreferencesRepository(data, clock)
        val prefs = reopen()
        val backup = BackupService(database, clock, merchants, preferences = prefs)
        val day = clock.today().toEpochDay()
        val lunch = com.campuseats.storage.MealSlot.LUNCH
        val dinner = com.campuseats.storage.MealSlot.DINNER
        val a = com.campuseats.storage.TentativeMeal(day, lunch, "a", "private-session")
        val b = a.copy(merchantId = "b", activityId = null)
        prefs.planMeal(a)
        prefs.planMeal(a.copy(slot = dinner, activityId = "evening"))
        prefs.planMeal(b)
        prefs.planMeal(a.copy(day = day + 1))
        val expected = listOf(b, a.copy(slot = dinner, activityId = "evening"), a.copy(day = day + 1))
        assertThat(reopen().readTentativeMeals()).containsExactlyElementsIn(expected)
        assertThat(prefs.readMealAlternatives()).isEmpty()
        assertThat(backup.encode(backup.exportTemplate())).doesNotContain("private-session")
        val saved = backup.decode(backup.encode(backup.exportFull()))
        prefs.cancelMeal(a.copy(day = day + 1))
        assertThat(prefs.readTentativeMeals()).hasSize(2)
        repeat(2) { backup.importFull(saved, FullImportMode.RESTORE, store) }
        assertThat(reopen().readTentativeMeals()).containsExactlyElementsIn(expected)
        prefs.cancelMeal(a)
        assertThat(prefs.readTentativeMeals()).contains(b)
    }

    @Test
    fun pantryAdjustReasonAndPendingSnapshotSurvivePersonalRestore() = runTest {
        val milk = pantry.importPantryItems(
            listOf(
                PantryItemDraft(
                    itemName = "牛奶", quantity = 4, unit = "盒",
                    storageType = PantryStorageType.FRIDGE, reminderDaysBefore = 2,
                ),
            ),
        ).first()
        pantry.consumeOne(milk.id)
        val milkCurrent = pantry.observeStock().first().single { it.id == milk.id }
        pantry.adjustQuantity(milkCurrent, 2, com.campuseats.storage.PantryConsumeReason.GIFTED)

        val bread = pantry.importPantryItems(
            listOf(
                PantryItemDraft(
                    itemName = "面包", quantity = 3, unit = "袋",
                    storageType = PantryStorageType.FRIDGE, reminderDaysBefore = 2,
                ),
            ),
        ).first()
        pantry.consumeOne(bread.id)

        val text = service.encode(service.exportFull())
        val db = newInMemoryDb()
        try {
            val target = BackupService(db, clock, MerchantRepository(db, clock))
            target.importFull(
                target.decode(text),
                FullImportMode.RESTORE,
                DirectoryBackupFileStore(File(tempFolder.root, "reason-snapshot")),
            )
            val restored = PantryRepository(db, clock)
            val all = restored.observeAll().first()
            val milkRow = all.single { it.itemName == "牛奶" }
            assertThat(milkRow.lastAdjustReason).isEqualTo(com.campuseats.storage.PantryConsumeReason.GIFTED)
            assertThat(milkRow.quantity).isEqualTo(2)

            val breadRow = all.single { it.itemName == "面包" }
            // 待撤销快照随全量备份恢复：整组撤销仍可回到扣减前基线。
            assertThat(restored.undoPantryGroup(breadRow.id)).isTrue()
            val afterUndo = restored.observeAll().first().single { it.itemName == "面包" }
            assertThat(afterUndo.quantity).isEqualTo(3)
        } finally {
            db.close()
        }
    }

    @Test
    fun privateBatchSurvivesPersonalRestore() = runTest {
        val row = PantryItemDraft(
            itemName = "苹果", quantity = 3, purchasedQuantity = 5, allocatedPaidCents = 4000, referencePriceCents = 800, unit = "袋", storageType = PantryStorageType.FRIDGE,
            sourceLabel = "家里寄来", reminderDaysBefore = 2, note = "先吃", expiresOnEpochDay = 20001,
        )
        val apple = pantry.importPantryItems(listOf(row, row.copy(itemName = "梨"))).first()
        pantry.consumeOne(apple.id)
        val current = pantry.observeStock().first().single { it.id == apple.id }
        pantry.editStock(current, row.copy(id = apple.id, quantity = 3))
        val text = service.encode(service.exportFull())
        val db = newInMemoryDb()
        try {
            val target = BackupService(db, clock, MerchantRepository(db, clock))
            target.importFull(target.decode(text), FullImportMode.RESTORE, DirectoryBackupFileStore(File(tempFolder.root, "private-batch")))
            val restored = PantryRepository(db, clock).observeAll().first()
            assertThat(restored.map { it.itemName }).containsExactly("苹果", "梨")
            assertThat(restored.single { it.id == apple.id }.consumedQuantity).isEqualTo(1L)
            restored.forEach {
                assertThat(it.merchantId).isNull()
                assertThat(it.purchasedQuantity).isEqualTo(5)
                assertThat(it.initialStockQuantity).isEqualTo(3)
                assertThat(it.allocatedPaidCents).isEqualTo(4000L)
                assertThat(it.referencePriceCents).isEqualTo(800L)
                assertThat(it.sourceLabel).isEqualTo("家里寄来")
                assertThat(it.note).isEqualTo("先吃")
                assertThat(it.reminderDaysBefore).isEqualTo(2)
                assertThat(it.expiresOnEpochDay).isEqualTo(20001)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun clearAllData_wipesTablesAndLeavesRecoverableRollbackSnapshot() = runTest {
        seedSampleData()
        assertThat(merchants.observeAllMerchants().first()).isNotEmpty()

        val snapshotName = service.clearAllData(store)
        assertThat(snapshotName).startsWith("rollback-")
        assertThat(merchants.observeAllMerchants().first()).isEmpty()
        assertThat(database.groupBuyActivityDao().getAllActivities()).isEmpty()
        assertThat(database.mealRecordDao().getAllRecords()).isEmpty()

        // 误清空后可通过自动留存的本地快照完整恢复。
        service.restoreSnapshot(snapshotName, store)
        assertThat(merchants.observeAllMerchants().first()).isNotEmpty()
    }

    @Test
    fun fullBackupRoundTripsTakeoutOrdersAndMergeImportIsIdempotent() = runTest {
        takeout.applySignal(
            com.campuseats.takeout.TakeoutParsedSignal(
                com.campuseats.takeout.TakeoutSignalKind.ORDER_ACCEPTED,
                platformOrderId = "12345678",
                merchantName = "东门轻食",
            ),
        )
        takeout.applySignal(
            com.campuseats.takeout.TakeoutParsedSignal(
                com.campuseats.takeout.TakeoutSignalKind.DROPPED_AT_PICKUP,
                "12345678", "东门轻食", "南门外卖柜",
            ),
        )

        val text = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-takeout")),
        )

        val rows = targetDb.takeoutOrderDao().getAll()
        assertThat(rows).hasSize(1)
        val restored = rows.single()
        assertThat(restored.platformOrderId).isEqualTo("12345678")
        assertThat(restored.merchantName).isEqualTo("东门轻食")
        assertThat(restored.pickupPointRaw).isEqualTo("南门外卖柜")
        assertThat(restored.status)
            .isEqualTo(com.campuseats.takeout.TakeoutOrderStatus.AWAITING_PICKUP.name)

        // 再次 MERGE 导入不产生重复行。
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.MERGE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-takeout-merge")),
        )
        assertThat(targetDb.takeoutOrderDao().getAll()).hasSize(1)
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsTakeoutMealLinkageAndRole() = runTest {
        val manual = takeout.createManual(
            com.campuseats.storage.ChannelPlatform.MEITUAN,
            "77777777",
            "人工店",
            listOf(com.campuseats.takeout.TakeoutOrderItem("手工意面", 1)),
            10_000L,
            com.campuseats.storage.MealSlot.LUNCH,
        )
        takeout.confirmOwnMeal(manual.id, 10_000L, com.campuseats.storage.MealSlot.LUNCH)

        val text = service.encode(service.exportFull())

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-takeout-meal")),
        )

        val restored = targetDb.takeoutOrderDao().getAll().single()
        assertThat(restored.manual).isTrue()
        assertThat(restored.mealDateEpochDay).isEqualTo(10_000L)
        assertThat(restored.mealSlot).isEqualTo("LUNCH")
        assertThat(restored.mealConfirmed).isTrue()
        assertThat(restored.role).isEqualTo("OWN_MEAL")
        targetDb.close()
    }

    @Test
    fun legacyBackupWithoutTakeoutOrders_decodesToEmptyAndImportsSafely() = runTest {
        val legacy = BackupFile(
            schemaVersion = 1,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = clock.nowEpochMillis(),
        )
        val text = service.encode(legacy)
        val decoded = service.decode(text)
        assertThat(decoded.takeoutOrders).isEmpty()

        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            decoded,
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-legacy-takeout")),
        )
        assertThat(targetDb.takeoutOrderDao().getAll()).isEmpty()
        targetDb.close()
    }

    @Test
    fun fullBackupRoundTripsActivityChangeEvents() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                id = "m-changes",
                name = "变动校园馆",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "变动团",
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
            ),
        )
        groupBuys.joinCampusActivity(activity.id, null, null)
        groupBuys.completeCampusActivity(activity.id)

        val file = service.exportFull()
        val dtoChanges = file.groupBuyActivities.single().changes
        assertThat(dtoChanges.map { it.kind }).containsAtLeast(
            "JOINED",
            "COMPLETED",
        )

        val text = service.encode(file)
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snapshots-activity-changes")),
        )

        val restored = GroupBuyRepository(targetDb, clock).listActivityChanges(activity.id)
        assertThat(restored.map { it.kind.name }).containsAtLeast("JOINED", "COMPLETED")
        assertThat(restored.first { it.kind == ActivityChangeKind.JOINED }.evidenceSource)
            .isEqualTo(ChangeEvidenceSource.MANUAL)
        targetDb.close()
    }

    @Test
    fun legacyBackupWithoutActivityChanges_restoresEmptyListSafely() = runTest {
        val legacy = BackupFile(
            schemaVersion = 1,
            mode = BackupMode.FULL,
            exportedAtEpochMillis = clock.nowEpochMillis(),
        )
        val decoded = service.decode(service.encode(legacy))
        assertThat(decoded.groupBuyActivities.flatMap { it.changes }).isEmpty()
    }

    @Test
    fun fullBackupRoundTripsDeliveryConventionAndDeliveryEvents() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(name = "配送馆", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        )
        pickup.upsert(PickupPointDraft(id = "pp-1", name = "二饭"))
        val source = watchSources.save(
            merchantId = merchant.merchant.id,
            sourceName = "配送群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("pp-1"),
        )
        watchSources.setDeliveryConvention(source.id, DeliveryMessageMode.IMAGE_WITH_TEXT, "送餐员阿强")

        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "今日团",
                providedPickupPointIds = listOf("pp-1"),
            ),
        )
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)
        val classification = DeliveryClassification(
            stage = DeliveryStage.ARRIVED,
            pointMatch = DeliveryPointMatch.OWN_POINT,
            matchedPointId = "pp-1",
            matchedAlias = "二饭",
            evidenceKind = DeliveryEvidenceKind.TEXT,
            remindUser = true,
            preserveOriginal = false,
            reason = "已到本人点位",
        )
        groupBuys.recordDeliveryEvent(activity.id, classification, sourceKey = source.id, senderName = "送餐员阿强", detail = "二饭已到")

        val file = service.exportFull()
        val sourceDto = file.watchSources.single { it.id == source.id }
        assertThat(sourceDto.deliveryMessageMode).isEqualTo(DeliveryMessageMode.IMAGE_WITH_TEXT.name)
        assertThat(sourceDto.deliveryCourier).isEqualTo("送餐员阿强")
        val activityDto = file.groupBuyActivities.single { it.id == activity.id }
        assertThat(activityDto.deliveryEvents).hasSize(1)
        assertThat(activityDto.deliveryEvents.single().stage).isEqualTo(DeliveryStage.ARRIVED.name)

        val text = service.encode(file)
        val targetDb = newInMemoryDb()
        val targetService = BackupService(targetDb, clock, MerchantRepository(targetDb, clock))
        targetService.importFull(
            targetService.decode(text),
            FullImportMode.RESTORE,
            DirectoryBackupFileStore(File(tempFolder.root, "snap-delivery-rt")),
        )

        val restoredSources = WatchSourceRepository(targetDb, clock).observeAll().first().single()
        assertThat(restoredSources.deliveryMessageMode).isEqualTo(DeliveryMessageMode.IMAGE_WITH_TEXT)
        assertThat(restoredSources.deliveryCourier).isEqualTo("送餐员阿强")
        val restoredRepo = GroupBuyRepository(targetDb, clock)
        val restoredEvents = restoredRepo.listDeliveryEvents(activity.id)
        assertThat(restoredEvents).hasSize(1)
        assertThat(restoredEvents.single().stage).isEqualTo(DeliveryStage.ARRIVED)
        assertThat(restoredEvents.single().pointId).isEqualTo("pp-1")
        targetDb.close()
    }
}
