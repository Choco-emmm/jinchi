package com.campuseats.campus

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.db.CatalogImport
import com.campuseats.testutil.*
import com.campuseats.ui.settings.CampusListsHost
import com.campuseats.ui.settings.CatalogUpdateDialog
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #670 已导入食单与更新处理：
 * - 从我的食单可达已导入与待处理更新；仅导入不提醒但仍可找回；
 * - 采纳全部无冲突项 / 按商家与字段部分采纳 / 稍后 / 跳过本版；
 * - 冲突不自动覆盖、重复新增不自动关联；
 * - 只追甲不打扰乙、纯排版变化不发普通提醒；
 * - 作者下架与本机已导入分开、接受一项后重开仍能处理余项。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class ImportedListPartialUpdateUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, compose, temp)

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private var seq = 0

    private fun newContainer(
        service: CampusListService = CampusListService { path, _, _ -> error("unexpected path $path") },
        followsDir: java.io.File? = null,
    ): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.register(db, scope)
        val clock = FakeClock(1_760_000_000_000L)
        return AppContainer(
            clock = clock,
            database = db,
            preferencesRepository = UserPreferencesRepository(
                TestFixtures.newTestDataStore(temp.newFolder("prefs-${seq++}"), scope), clock,
            ),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            pendingImportsDir = temp.root.resolve("pending-${seq++}"),
            campusDraftsDir = temp.newFolder("drafts-${seq++}"),
            campusFollowsDir = followsDir ?: temp.newFolder("follows-${seq++}"),
            currentVersion = AppVersion.current,
        )
    }

    private fun catalogService(
        works: () -> List<CatalogWork>,
        deliveries: () -> Map<String, CatalogDelivery>,
    ): CampusListService = CampusListService { path, body, _ ->
        when (path) {
            "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(works())) }
            "catalog/select" -> {
                val id = body.getValue("id").jsonPrimitive.content
                val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                val full = deliveries().getValue(id)
                val merchants = ids.map { entryId ->
                    full.content.merchants[full.entryIds.indexOf(entryId)]
                }
                Json.encodeToJsonElement(
                    full.copy(
                        entryIds = ids,
                        content = full.content.copy(merchants = merchants),
                        contactStates = full.contactStates.filterKeys { it in ids },
                        confirmToken = "proof",
                    ),
                ).jsonObject
            }
            "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
            "shares/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
            else -> error("unexpected path $path")
        }
    }

    private fun lunchRule(cutoffMinute: Int = 11 * 60) = BookingWindowRule(
        id = "r-lunch",
        slot = CampusMealSlot.LUNCH,
        repeat = BookingRepeat.DAILY,
        openMinuteOfDay = 9 * 60,
        cutoffMinuteOfDay = cutoffMinute,
        pickupMinuteOfDay = 12 * 60,
    )

    private fun merchant(
        name: String,
        ruleNote: String = "第8版规则",
        cutoffMinute: Int = 11 * 60,
    ) = RulePackMerchant(
        name = name,
        supplyMode = "CAMPUS_GROUP_MEAL",
        ruleNote = ruleNote,
        bookingWindowRules = listOf(lunchRule(cutoffMinute)),
    )

    private fun catalogWork(
        version: Int,
        merchants: List<Pair<String, String>>,
        id: String = "work-updates",
        name: String = "午餐合集",
        author: String = "作者甲",
        note: String = "说明",
    ) = CatalogWork(
        id = id, school = "大学", campus = "东区", name = name, author = author,
        note = note, contentVersion = version, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
        merchants = merchants.map { (entryId, merchantName) -> CatalogMerchant(entryId, merchantName) },
    )

    private fun catalogDelivery(
        work: CatalogWork,
        merchants: List<Pair<String, RulePackMerchant>>,
        contactStates: Map<String, CatalogContactState> = emptyMap(),
    ) = CatalogDelivery(
        id = work.id,
        contentVersion = work.contentVersion,
        updated = work.updated,
        entryIds = merchants.map { it.first },
        content = Submission(
            school = work.school, campus = work.campus, name = work.name, author = work.author,
            note = work.note, merchants = merchants.map { it.second },
            schemaVersion = work.schemaVersion, senderAppVersion = work.senderAppVersion,
        ),
        contactStates = contactStates,
    )

    private suspend fun importAndFollow(
        container: AppContainer,
        work: CatalogWork,
        delivery: CatalogDelivery,
        mode: FollowMode = FollowMode.FOLLOW_AND_IMPORT,
        scope: FollowScope = FollowScope(),
    ): List<CatalogImport> {
        val committed = container.commitCatalog(delivery, container.previewCatalog(delivery))
        container.campusFollowStore.follow(work, delivery, 1_760_000_000_000L, mode, scope)
        return committed.rows
    }

    private fun mountLists(
        container: AppContainer,
        messages: MutableList<String> = mutableListOf(),
        startSection: String? = null,
    ) {
        compose.setThemedContent {
            CampusListsHost(
                container = container,
                startInCreator = startSection == "create",
                startSection = startSection ?: "discover",
                onMerchant = {},
                onUpdate = {},
                onBack = {},
                onMessage = { messages += it },
            )
        }
    }

    @Test
    fun partialAdoptionKeepsRemainingItemsPendingAcrossReopen() = runBlocking {
        val followsDir = temp.newFolder("follows-partial")
        val container = newContainer(followsDir = followsDir)
        val v8 = catalogWork(8, listOf("e1" to "老张轻食", "e2" to "第二家"))
        val v8Delivery = catalogDelivery(v8, listOf(
            "e1" to merchant("老张轻食", "第8版规则", 11 * 60),
            "e2" to merchant("第二家", "第8版规则", 11 * 60),
        ))
        val rows = importAndFollow(container, v8, v8Delivery)
        val local1 = rows.single { it.entryId == "e1" }.merchantId
        val local2 = rows.single { it.entryId == "e2" }.merchantId

        val v9 = catalogWork(9, listOf("e1" to "老张轻食", "e2" to "第二家", "e3" to "新店"))
        val v9Delivery = catalogDelivery(v9, listOf(
            "e1" to merchant("老张轻食", "第9版规则", 10 * 60),
            "e2" to merchant("第二家", "第9版规则", 11 * 60),
            "e3" to RulePackMerchant(name = "新店", supplyMode = "CAMPUS_GROUP_MEAL", ruleNote = "第9版新增"),
        ))

        val followed = container.campusFollowStore.get(v8.id)!!
        val preview = container.campusCatalogUpdateService.preview(followed, v9, v9Delivery)
        assertThat(preview.added.map { it.first }).containsExactly("e3")
        assertThat(preview.updated.single { it.entryId == "e1" }.cleanChanges.map { it.field })
            .containsExactly(ShareableField.RULE_NOTE, ShareableField.BOOKING_WINDOWS)
        assertThat(preview.updated.single { it.entryId == "e2" }.cleanChanges.map { it.field })
            .containsExactly(ShareableField.RULE_NOTE)

        // 只采纳老张轻食的规则说明，保留同一条目的预订窗口与下一家待办。
        val first = container.campusCatalogUpdateService.apply(
            v9, v9Delivery, CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.RULE_NOTE))),
        )
        assertThat(first.result.updated).containsExactly("老张轻食")
        assertThat(first.result.added).isEmpty()
        assertThat(first.followed.adoptedVersion).isEqualTo(9)
        assertThat(first.followed.pendingChanges).isTrue()
        var profile = container.merchantRepository.getMerchant(local1)!!.merchant
        assertThat(profile.ruleNote).isEqualTo("第9版规则")
        assertThat(profile.bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(11 * 60)
        assertThat(container.merchantRepository.getMerchant(local2)!!.merchant.ruleNote).isEqualTo("第8版规则")

        // 重新打开关注文件后仍能继续处理余项。
        val reopened = CampusFollowStore(followsDir).get(v8.id)!!
        assertThat(reopened.pendingChanges).isTrue()
        val remaining = container.campusCatalogUpdateService.preview(reopened, v9, v9Delivery)
        assertThat(remaining.added.map { it.first }).containsExactly("e3")
        assertThat(remaining.updated.single { it.entryId == "e1" }.cleanChanges.map { it.field })
            .containsExactly(ShareableField.BOOKING_WINDOWS)
        assertThat(remaining.updated.single { it.entryId == "e2" }.cleanChanges.map { it.field })
            .containsExactly(ShareableField.RULE_NOTE)

        val second = container.campusCatalogUpdateService.apply(
            v9, v9Delivery,
            CatalogUpdateSelection(
                addedEntryIds = setOf("e3"),
                updatedFields = mapOf(
                    "e1" to setOf(ShareableField.BOOKING_WINDOWS),
                    "e2" to setOf(ShareableField.RULE_NOTE),
                ),
            ),
        )
        assertThat(second.result.added).containsExactly("新店")
        assertThat(second.result.updated).containsExactly("老张轻食", "第二家")
        assertThat(second.followed.pendingChanges).isFalse()
        assertThat(second.followed.adoptedVersion).isEqualTo(9)
        profile = container.merchantRepository.getMerchant(local1)!!.merchant
        assertThat(profile.bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(10 * 60)
        assertThat(container.merchantRepository.getMerchant(local2)!!.merchant.ruleNote).isEqualTo("第9版规则")
        assertThat(container.database.catalogImportDao().forWork(v8.id).map { it.entryId })
            .containsExactly("e1", "e2", "e3")
        assertThat(CampusFollowStore(followsDir).get(v8.id)!!.pendingChanges).isFalse()
        Unit
    }

    @Test
    fun conflictsArePreviewedWithLocalValueAndNeverAutoSelectedOrOverwritten() = runBlocking {
        val container = newContainer()
        val v8 = catalogWork(8, listOf("e1" to "老张轻食"))
        val v8Delivery = catalogDelivery(v8, listOf("e1" to merchant("老张轻食", "第8版规则", 11 * 60 + 15)))
        val localId = importAndFollow(container, v8, v8Delivery).single().merchantId

        // 本机人工修改预订窗口，偏离已采纳基线。
        container.merchantRepository.updateBookingWindowRules(localId, listOf(lunchRule(10 * 60 + 30)))
        val v9 = catalogWork(9, listOf("e1" to "老张轻食"))
        val v9Delivery = catalogDelivery(v9, listOf("e1" to merchant("老张轻食", "第9版规则", 10 * 60)))

        val followed = container.campusFollowStore.get(v8.id)!!
        val preview = container.campusCatalogUpdateService.preview(followed, v9, v9Delivery)
        val entry = preview.updated.single()
        assertThat(entry.conflictFields.map { it.field }).containsExactly(ShareableField.BOOKING_WINDOWS)
        assertThat(entry.cleanChanges.map { it.field }).containsExactly(ShareableField.RULE_NOTE)
        val conflict = entry.conflictFields.single()
        assertThat(conflict.localValue).isNotNull()
        assertThat(conflict.localValue).isNotEmpty()
        assertThat(conflict.localValue).isNotEqualTo(conflict.newValue)

        val safe = preview.safeSelection()
        assertThat(safe.updatedFields.keys).containsExactly("e1")
        assertThat(safe.updatedFields["e1"].orEmpty()).containsExactly(ShareableField.RULE_NOTE)

        container.campusCatalogUpdateService.apply(v9, v9Delivery, safe)
        assertThat(container.merchantRepository.getMerchant(localId)!!.merchant.ruleNote).isEqualTo("第9版规则")
        assertThat(container.merchantRepository.getMerchant(localId)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(10 * 60 + 30)

        // 即使显式尝试采纳冲突字段，也必须保留本机人工修改。
        val remaining = container.campusCatalogUpdateService.preview(
            container.campusFollowStore.get(v8.id)!!, v9, v9Delivery,
        )
        assertThat(remaining.updated.single().conflictFields.map { it.field })
            .containsExactly(ShareableField.BOOKING_WINDOWS)
        val attempt = container.campusCatalogUpdateService.apply(
            v9, v9Delivery, CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.BOOKING_WINDOWS))),
        )
        assertThat(attempt.result.updated).isEmpty()
        assertThat(attempt.result.skippedConflicts.single()).contains("保留本机")
        assertThat(container.merchantRepository.getMerchant(localId)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(10 * 60 + 30)
        Unit
    }

    @Test
    fun acceptAllSafeAppliesAdditionsUpdatesAndEndsRemovedFollowWhileKeepingLocalData() = runBlocking {
        val container = newContainer()
        val v8 = catalogWork(8, listOf("e1" to "老张轻食", "e2" to "被移除商家"))
        val v8Delivery = catalogDelivery(v8, listOf(
            "e1" to merchant("老张轻食", "第8版规则"),
            "e2" to merchant("被移除商家", "第8版规则"),
        ))
        val rows = importAndFollow(container, v8, v8Delivery)
        val local1 = rows.single { it.entryId == "e1" }.merchantId
        val local2 = rows.single { it.entryId == "e2" }.merchantId
        val source = container.watchSourceRepository.save(
            merchantId = local2,
            sourceName = "被移除商家群",
            sourceType = WatchSourceType.GROUP_CHAT,
        )

        val v9 = catalogWork(9, listOf("e1" to "老张轻食", "e3" to "新店"))
        val v9Delivery = catalogDelivery(v9, listOf(
            "e1" to merchant("老张轻食", "第9版规则"),
            "e3" to RulePackMerchant(name = "新店", supplyMode = "CAMPUS_GROUP_MEAL", ruleNote = "第9版新增"),
        ))
        val followed = container.campusFollowStore.get(v8.id)!!
        val preview = container.campusCatalogUpdateService.preview(followed, v9, v9Delivery)
        assertThat(preview.added.map { it.first }).containsExactly("e3")
        assertThat(preview.updated.single().cleanChanges.map { it.field }).containsExactly(ShareableField.RULE_NOTE)
        assertThat(preview.removed.map { it.entryId }).containsExactly("e2")
        assertThat(preview.blockedAdditions).isEmpty()

        val safe = preview.safeSelection()
        assertThat(safe.addedEntryIds).containsExactly("e3")
        assertThat(safe.updatedFields.keys).containsExactly("e1")
        assertThat(safe.updatedFields["e1"].orEmpty()).containsExactly(ShareableField.RULE_NOTE)
        assertThat(safe.removedEntryIds).containsExactly("e2")

        val outcome = container.campusCatalogUpdateService.apply(v9, v9Delivery, safe)
        assertThat(outcome.result.added).containsExactly("新店")
        assertThat(outcome.result.updated).containsExactly("老张轻食")
        assertThat(outcome.result.removed).containsExactly("被移除商家")
        assertThat(outcome.result.skippedConflicts).isEmpty()
        assertThat(outcome.followed.adoptedVersion).isEqualTo(9)
        assertThat(outcome.followed.pendingChanges).isFalse()
        assertThat(outcome.followed.endedEntries).containsExactly("e2")

        // 作者下架只结束追更，不删除本机商家、绑定或导入出处。
        assertThat(container.merchantRepository.getMerchant(local2)).isNotNull()
        assertThat(container.watchSourceRepository.listForMerchant(local2).map { it.id }).contains(source.id)
        assertThat(container.merchantRepository.getMerchant(local1)!!.merchant.ruleNote).isEqualTo("第9版规则")
        val imports = container.database.catalogImportDao().forWork(v8.id)
        assertThat(imports.map { it.entryId }).containsExactly("e1", "e2", "e3")
        val newRow = imports.single { it.entryId == "e3" }
        assertThat(container.merchantRepository.getMerchant(newRow.merchantId)).isNotNull()
        Unit
    }

    @Test
    fun duplicateLocalMerchantAdditionIsBlockedFromSafeSelectionAndNotAutoLinked() = runBlocking {
        val container = newContainer()
        val existingId = container.merchantRepository.createMerchant(
            MerchantDraft(name = "重复店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
        ).merchant.id
        val v8 = catalogWork(8, listOf("e1" to "老张轻食"))
        val v8Delivery = catalogDelivery(v8, listOf("e1" to merchant("老张轻食", "第8版规则")))
        importAndFollow(container, v8, v8Delivery)

        val v9 = catalogWork(9, listOf("e1" to "老张轻食", "e3" to "重复店"))
        val v9Delivery = catalogDelivery(v9, listOf(
            "e1" to merchant("老张轻食", "第8版规则"),
            "e3" to RulePackMerchant(name = "重复店", supplyMode = "CAMPUS_GROUP_MEAL", ruleNote = "第9版新增"),
        ))
        val preview = container.campusCatalogUpdateService.preview(
            container.campusFollowStore.get(v8.id)!!, v9, v9Delivery,
        )
        assertThat(preview.added.map { it.first }).containsExactly("e3")
        assertThat(preview.blockedAdditions).containsExactly("e3")
        assertThat(preview.safeSelection().addedEntryIds).isEmpty()

        // 显式勾选也不会自动合并或覆盖本机同名商家。
        val outcome = container.campusCatalogUpdateService.apply(
            v9, v9Delivery, CatalogUpdateSelection(addedEntryIds = setOf("e3")),
        )
        assertThat(outcome.result.added).isEmpty()
        assertThat(outcome.result.skippedConflicts.single()).contains("未自动关联")
        assertThat(container.database.catalogImportDao().forWork(v8.id).map { it.entryId })
            .containsExactly("e1")
        assertThat(container.merchantRepository.getMerchant(existingId)!!.merchant.ruleNote)
            .isNotEqualTo("第9版新增")
        Unit
    }

    @Test
    fun followingOneWorkOrOneShopDoesNotDisturbOtherImports() = runBlocking {
        val workA = catalogWork(1, listOf("e1" to "甲店"), id = "work-a", name = "甲合集", author = "甲")
        val deliveryA1 = catalogDelivery(workA, listOf("e1" to merchant("甲店", "第1版规则")))
        val workB = catalogWork(1, listOf("e1" to "乙店"), id = "work-b", name = "乙合集", author = "乙")
        val deliveryB1 = catalogDelivery(workB, listOf("e1" to merchant("乙店", "第1版规则")))
        val workC = catalogWork(1, listOf("c1" to "丙一店", "c2" to "丙二店"), id = "work-c", name = "丙合集", author = "丙")
        val deliveryC1 = catalogDelivery(workC, listOf(
            "c1" to merchant("丙一店", "第1版规则"),
            "c2" to merchant("丙二店", "第1版规则"),
        ))
        var works = listOf(workA, workB, workC)
        var deliveries = mapOf("work-a" to deliveryA1, "work-b" to deliveryB1, "work-c" to deliveryC1)
        val container = newContainer(service = catalogService({ works }, { deliveries }))
        val localA = importAndFollow(container, workA, deliveryA1).single().merchantId
        val localB = importAndFollow(container, workB, deliveryB1, FollowMode.IMPORT_ONLY).single().merchantId
        importAndFollow(
            container, workC, deliveryC1, FollowMode.FOLLOW_AND_IMPORT,
            FollowScope(FollowScopeKind.SELECTED_ENTRIES, listOf("c1")),
        )

        // 第2版：甲、乙都改了，丙只改了未关注的 c2。
        works = listOf(
            workA.copy(contentVersion = 2),
            workB.copy(contentVersion = 2),
            workC.copy(contentVersion = 2),
        )
        deliveries = mapOf(
            "work-a" to catalogDelivery(works[0], listOf("e1" to merchant("甲店", "第2版规则"))),
            "work-b" to catalogDelivery(works[1], listOf("e1" to merchant("乙店", "第2版规则"))),
            "work-c" to catalogDelivery(works[2], listOf(
                "c1" to merchant("丙一店", "第1版规则"),
                "c2" to merchant("丙二店", "第2版规则"),
            )),
        )
        val outcome = container.catalogFollowCheckService.check(force = true) as CatalogCheckOutcome.Checked
        assertThat(outcome.notices.map { it.workId }).containsExactly("work-a")

        // 丙第3版改了 c1：只提醒被关注的 c1。
        works = works.map { if (it.id == "work-c") it.copy(contentVersion = 3) else it }
        deliveries = deliveries + ("work-c" to catalogDelivery(works.single { it.id == "work-c" }, listOf(
            "c1" to merchant("丙一店", "第3版规则"),
            "c2" to merchant("丙二店", "第2版规则"),
        )))
        val next = container.catalogFollowCheckService.check(force = true) as CatalogCheckOutcome.Checked
        assertThat(next.notices.map { it.workId }).containsExactly("work-a", "work-c")
        assertThat(next.notices.single { it.workId == "work-c" }.entryId).isEqualTo("c1")
        assertThat(container.campusFollowStore.get("work-b")!!.mode).isEqualTo(FollowMode.IMPORT_ONLY)
        assertThat(container.merchantRepository.getMerchant(localB)!!.merchant.ruleNote).isEqualTo("第1版规则")
        assertThat(container.merchantRepository.getMerchant(localA)!!.merchant.ruleNote).isEqualTo("第1版规则")
        Unit
    }

    @Test
    fun editorialOrOrderOnlyVersionBumpSendsNoNoticeAndShowsNoChanges() = runBlocking {
        val v1 = catalogWork(1, listOf("e1" to "甲店", "e2" to "乙店"))
        val d1 = catalogDelivery(v1, listOf(
            "e1" to merchant("甲店", "第1版规则"),
            "e2" to merchant("乙店", "第1版规则"),
        ))
        var works = listOf(v1)
        var deliveries = mapOf(v1.id to d1)
        val container = newContainer(service = catalogService({ works }, { deliveries }))
        importAndFollow(container, v1, d1)

        // 第2版只改说明与商家顺序，商家字段完全一致。
        val v2 = catalogWork(2, listOf("e2" to "乙店", "e1" to "甲店"), note = "仅调整说明和排版")
        val d2 = catalogDelivery(v2, listOf(
            "e2" to merchant("乙店", "第1版规则"),
            "e1" to merchant("甲店", "第1版规则"),
        ))
        works = listOf(v2)
        deliveries = mapOf(v2.id to d2)

        val outcome = container.catalogFollowCheckService.check(force = true) as CatalogCheckOutcome.Checked
        assertThat(outcome.notices).isEmpty()
        val preview = container.campusCatalogUpdateService.preview(
            container.campusFollowStore.get(v1.id)!!, v2, d2,
        )
        assertThat(preview.hasChanges).isFalse()
        assertThat(preview.safeSelection().isEmpty).isTrue()
        Unit
    }

    @Test
    fun myListsShortcutReachesPendingUpdateAndAdoptsAllSafeAfterLater() {
        val v1 = catalogWork(1, listOf("e1" to "老张轻食"))
        val v1Delivery = catalogDelivery(v1, listOf("e1" to merchant("老张轻食", "第1版规则")))
        val v2 = catalogWork(2, listOf("e1" to "老张轻食"))
        val v2Delivery = catalogDelivery(v2, listOf("e1" to merchant("老张轻食", "第2版规则")))
        val service = catalogService({ listOf(v2) }, { mapOf(v2.id to v2Delivery) })
        val container = newContainer(service)
        val localId = runBlocking { importAndFollow(container, v1, v1Delivery).single().merchantId }
        val messages = mutableListOf<String>()
        mountLists(container, messages, startSection = "create")

        compose.waitForTag("my_food_lists_more").performClick()
        compose.waitForTag("my_food_lists_menu_imported").performClick()

        compose.waitForText("作者甲 · 整份食单")
        compose.onNodeWithText("第 2 版").assertExists()
        compose.onAllNodesWithText("午餐合集")[0].assertExists()
        compose.waitForNode(hasText("查看变化") and isEnabled())
        compose.onNodeWithText("查看变化").performScrollTo().performClick()
        compose.waitForText("《午餐合集》· 作者甲 · 第1版 → 第2版")
        compose.waitForNode(hasText("采纳全部无冲突项（选中后确认）") and isEnabled())
        compose.waitForText("稍后").assertExists()
        compose.waitForText("跳过本版").assertExists()

        compose.onNodeWithText("稍后").performScrollTo().performClick()
        compose.waitForCondition("dialog closed after later") {
            runCatching { compose.onNodeWithText("采纳全部无冲突项（选中后确认）").assertDoesNotExist() }.isSuccess
        }
        runBlocking {
            val afterLater = container.campusFollowStore.get(v1.id)!!
            assertThat(afterLater.adoptedVersion).isEqualTo(1)
            assertThat(container.merchantRepository.getMerchant(localId)!!.merchant.ruleNote).isEqualTo("第1版规则")
        }

        // 稍后不丢待办：再次进入仍可采纳全部无冲突项。
        compose.waitForNode(hasText("查看变化") and isEnabled())
        compose.onNodeWithText("查看变化").performScrollTo().performClick()
        compose.waitForNode(hasText("采纳全部无冲突项（选中后确认）") and isEnabled())
        compose.onNodeWithText("采纳全部无冲突项（选中后确认）").performScrollTo().performClick()
        compose.waitForNode(hasText("采纳所选更新") and isEnabled())
        compose.onNodeWithText("采纳所选更新").performScrollTo().performClick()
        compose.waitForCondition("update applied and dialog closed") {
            runCatching { compose.onNodeWithText("采纳全部无冲突项（选中后确认）").assertDoesNotExist() }.isSuccess &&
                messages.any { it.contains("已采纳《午餐合集》第2版更新") }
        }
        compose.waitForText("老张轻食 · 第2版")
        runBlocking {
            val afterApply = container.campusFollowStore.get(v1.id)!!
            assertThat(afterApply.adoptedVersion).isEqualTo(2)
            assertThat(afterApply.pendingChanges).isFalse()
            assertThat(container.merchantRepository.getMerchant(localId)!!.merchant.ruleNote).isEqualTo("第2版规则")
            assertThat(container.database.catalogImportDao().forWork(v1.id).single().contentVersion).isEqualTo(2)
        }
    }

    @Test
    fun skipVersionClosesDialogMarksSkippedAndDoesNotOverwriteLocal() {
        val v1 = catalogWork(1, listOf("e1" to "老张轻食"))
        val v1Delivery = catalogDelivery(v1, listOf("e1" to merchant("老张轻食", "第1版规则")))
        val v2 = catalogWork(2, listOf("e1" to "老张轻食"))
        val v2Delivery = catalogDelivery(v2, listOf("e1" to merchant("老张轻食", "第2版规则")))
        val service = catalogService({ listOf(v2) }, { mapOf(v2.id to v2Delivery) })
        val container = newContainer(service)
        val localId = runBlocking { importAndFollow(container, v1, v1Delivery).single().merchantId }
        mountLists(container, startSection = "create")

        compose.waitForTag("my_food_lists_more").performClick()
        compose.waitForTag("my_food_lists_menu_imported").performClick()
        compose.waitForNode(hasText("查看变化") and isEnabled())
        compose.onNodeWithText("查看变化").performScrollTo().performClick()
        compose.waitForNode(hasText("跳过本版") and isEnabled())
        compose.onNodeWithText("跳过本版").performScrollTo().performClick()
        compose.waitForCondition("skip dialog closed and pending row cleared") {
            runCatching { compose.onNodeWithText("跳过本版").assertDoesNotExist() }.isSuccess &&
                runCatching { compose.onNodeWithText("查看变化").assertDoesNotExist() }.isSuccess
        }
        runBlocking {
            val afterSkip = container.campusFollowStore.get(v1.id)!!
            assertThat(afterSkip.adoptedVersion).isEqualTo(1)
            assertThat(afterSkip.skippedVersions).containsExactly(2)
            assertThat(container.merchantRepository.getMerchant(localId)!!.merchant.ruleNote).isEqualTo("第1版规则")
        }
    }

    @Test
    fun importOnlyAndTakedownStayListedSeparatelyAndRemainFindable() {
        val goneWork = catalogWork(1, listOf("e1" to "本机老店"), id = "work-gone", name = "已下架合集", author = "甲")
        val goneDelivery = catalogDelivery(goneWork, listOf("e1" to merchant("本机老店", "第1版规则")))
        val onlyV2 = catalogWork(2, listOf("e1" to "本机二店"), id = "work-only", name = "仅导入合集", author = "乙")
        val onlyV2Delivery = catalogDelivery(onlyV2, listOf("e1" to merchant("本机二店", "第2版规则")))
        val onlyV3 = catalogWork(3, listOf("e1" to "本机二店"), id = "work-only", name = "仅导入合集", author = "乙")
        val onlyV3Delivery = catalogDelivery(onlyV3, listOf("e1" to merchant("本机二店", "第3版规则")))
        val service = catalogService({ listOf(onlyV3) }, { mapOf("work-only" to onlyV3Delivery) })
        val container = newContainer(service)
        runBlocking {
            val localGone = container.merchantRepository.createMerchant(
                MerchantDraft(name = "本机老店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            ).merchant.id
            container.database.catalogImportDao().save(listOf(
                CatalogImport("work-gone", "e1", localGone, 1, "大学", "东区", "已下架合集", "甲", "{}"),
            ))
            container.campusFollowStore.follow(goneWork, goneDelivery, 1L, FollowMode.FOLLOW_AND_IMPORT)
            val localOnly = container.merchantRepository.createMerchant(
                MerchantDraft(name = "本机二店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            ).merchant.id
            container.database.catalogImportDao().save(listOf(
                CatalogImport("work-only", "e1", localOnly, 2, "大学", "东区", "仅导入合集", "乙", "{}"),
            ))
            container.campusFollowStore.follow(onlyV2, onlyV2Delivery, 1L, FollowMode.IMPORT_ONLY)
        }
        mountLists(container, startSection = "imported")

        compose.waitForText("已导入食单")
        compose.waitForText("已下架合集")
        compose.waitForText("甲 · 大学 东区")
        compose.waitForText("仅导入合集")
        compose.waitForText("乙 · 大学 东区")
        compose.onNodeWithText("原作已下架或不可见 · 本机已导入资料仍保留").performScrollTo().assertExists()
        compose.onNodeWithText("仅导入 · 不提醒更新").performScrollTo().assertExists()
        compose.onNodeWithText("本机老店 · 第1版").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("本机二店 · 第2版").performScrollTo().assertIsDisplayed()
        // 仅导入不产生更新入口；下架原作不抹掉本机已导入条目。
        assertThat(compose.onAllNodesWithText("查看变化").fetchSemanticsNodes()).isEmpty()
        assertThat(compose.onAllNodesWithText("查看更新").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun updateDialogSeparatesSafeFieldsConflictsBlockedAdditionsAndSupportsLaterAndSkip() {
        val work = catalogWork(2, listOf("e1" to "甲店", "e2" to "乙店"))
        val latest = catalogDelivery(work, listOf(
            "e2" to merchant("乙店", "第2版规则"),
            "e1" to merchant("甲店", "第2版规则"),
        ))
        val old1 = merchant("甲店", "第1版规则")
        val new1 = merchant("甲店", "第2版规则")
        val old2 = merchant("乙店", "第1版规则")
        val new2 = merchant("乙店", "第2版规则")
        val conflictWindow = CatalogFieldChange(
            field = ShareableField.BOOKING_WINDOWS,
            oldValue = "旧窗口",
            newValue = "新窗口",
            localValue = "本机手动窗口",
        )
        val preview = CatalogUpdatePreview(
            work = work,
            baselineVersion = 1,
            latest = latest,
            added = listOf(
                "e3" to RulePackMerchant(name = "新店", supplyMode = "CAMPUS_GROUP_MEAL"),
                "e4" to RulePackMerchant(name = "重复店", supplyMode = "CAMPUS_GROUP_MEAL"),
            ),
            updated = listOf(
                CatalogUpdatedEntry(
                    entryId = "e1", name = "甲店", old = old1, new = new1,
                    changes = listOf(
                        CatalogFieldChange(ShareableField.RULE_NOTE, "第1版规则", "第2版规则"),
                        conflictWindow,
                        CatalogFieldChange(ShareableField.PICKUP_POINTS, "旧取餐点", "新取餐点"),
                    ),
                    conflictFields = listOf(conflictWindow),
                ),
                CatalogUpdatedEntry(
                    entryId = "e2", name = "乙店", old = old2, new = new2,
                    changes = listOf(
                        CatalogFieldChange(ShareableField.CONTACTS, "上次交付", "确认后获取文字联系方式"),
                        CatalogFieldChange(ShareableField.OPEN_KEYWORDS, "旧开团词", "新开团词"),
                    ),
                ),
            ),
            removed = listOf(CatalogRemovedEntry("e5", "下架店", merchant("下架店", "第1版规则"))),
            blockedAdditions = setOf("e4"),
        )
        var selection = CatalogUpdateSelection()
        var later = 0
        var skipped = 0
        compose.setThemedContent {
            var current by remember { mutableStateOf(CatalogUpdateSelection()) }
            CatalogUpdateDialog(
                preview = preview,
                selection = current,
                busy = false,
                error = null,
                onSelectionChange = { current = it; selection = it },
                onApply = {},
                onSkip = { skipped++ },
                onCancel = { later++ },
            )
        }
        compose.waitForText("新增 2 · 修改 2 · 冲突 1 · 移除 1")
        compose.waitForText("冲突 · 预订窗口：旧窗口 → 新窗口（本机已修改，保留本机） 本机：本机手动窗口")
        compose.waitForText("新增 · 重复店 与本机资料重复或需核对，不自动关联")
        compose.waitForText("开团词：旧开团词 → 新开团词（需手动核对）")
        compose.onNodeWithText("预订窗口：旧窗口 → 新窗口").assertDoesNotExist()

        // 按商家勾选无冲突项：只选甲店的规则说明与取餐点，不含冲突字段。
        compose.onNodeWithText("选中这家无冲突项").performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(selection.updatedFields.keys).containsExactly("e1")
        assertThat(selection.updatedFields["e1"].orEmpty()).containsExactly(ShareableField.RULE_NOTE, ShareableField.PICKUP_POINTS)

        // 采纳全部无冲突项：排除冲突、待手动核对字段与重复新增；移除项保留为可确认勾选。
        compose.onNodeWithText("采纳全部无冲突项（选中后确认）").performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(selection.addedEntryIds).containsExactly("e3")
        assertThat(selection.updatedFields.keys).containsExactly("e1")
        assertThat(selection.updatedFields["e1"].orEmpty()).containsExactly(ShareableField.RULE_NOTE, ShareableField.PICKUP_POINTS)
        assertThat(selection.removedEntryIds).containsExactly("e5")
        compose.onNodeWithText("采纳所选更新").assertIsEnabled()

        // 联系方式不随安全选择顺带勾上，需用户明确选择后才切换确认文案。
        compose.onNodeWithText("联系方式：上次交付 → 确认后获取文字联系方式").performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(selection.updatedFields["e2"].orEmpty()).containsExactly(ShareableField.CONTACTS)
        compose.waitForText("确认获取所选联系方式并采纳")

        compose.onNodeWithText("稍后").performScrollTo().performClick()
        compose.onNodeWithText("跳过本版").performScrollTo().performClick()
        assertThat(later).isEqualTo(1)
        assertThat(skipped).isEqualTo(1)
    }
}