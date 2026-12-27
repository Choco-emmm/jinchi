package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.parser.ParseMode
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.resolveKeywords
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WatchSourceRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var repository: WatchSourceRepository
    private lateinit var globalKeywords: MutableStateFlow<StoredKeywordList?>
    private lateinit var merchantRepository: MerchantRepository
    private lateinit var pickupPointRepository: PickupPointRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        globalKeywords = MutableStateFlow(null)
        repository = WatchSourceRepository(database, clock, globalKeywords)
        merchantRepository = MerchantRepository(database, clock)
        pickupPointRepository = PickupPointRepository(database, clock)
    }

    private suspend fun seedPoint(id: String, name: String) {
        pickupPointRepository.upsert(PickupPointDraft(id = id, name = name))
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedMerchant(id: String) {
        merchantRepository.createMerchant(
            MerchantDraft(
                id = id,
                name = "商家$id",
                supplyMode = SupplyMode.DELIVERY,
                channels = emptyList(),
            ),
        )
    }

    @Test
    fun renameCannotRedirectAGroupAndDuplicateBindingPreservesPickupPoints() = runTest {
        seedMerchant("a")
        seedPoint("gate", "南门")
        val morning = repository.save("a", "早饭群", WatchSourceType.GROUP_CHAT, pickupPointIds = listOf("gate"))
        val noon = repository.save("a", "午饭群", WatchSourceType.GROUP_CHAT)
        val duplicate = repository.save("a", "早饭群", WatchSourceType.GROUP_CHAT)
        assertThat(duplicate.pickupPointIds).containsExactly("gate")
        val failure = runCatching { repository.updateSource(noon.id, "早 饭群", noon.keywordList) }
        assertThat(failure.exceptionOrNull()).hasMessageThat().contains("已绑定")
        assertThat(repository.observeAll().first()).containsExactly(morning, noon)
    }

    @Test
    fun changingDefaultsOnlyAffectsNewBindingsAndNeverGrantsAi() = runTest {
        seedMerchant("a")
        val atAll = MutableStateFlow(false)
        val bindings = WatchSourceRepository(database, clock, globalKeywords, atAll)
        bindings.save("a", "早餐群", WatchSourceType.GROUP_CHAT)
        atAll.value = true
        val result = bindings.bindGroupListSources(
            listOf(GroupListSourceDraft("a", "早餐群"), GroupListSourceDraft("a", "晚餐群")),
            StoredKeywordList.seed(),
        )
        assertThat(result.map { it.triggerAtAll }).containsExactly(false, true).inOrder()
        assertThat(result.all { it.parseMode == ParseMode.LOCAL_ONLY && it.triggerMode == TriggerMode.CONDITIONAL }).isTrue()
        val manual = bindings.save("a", "午餐群", WatchSourceType.GROUP_CHAT, triggerAtAll = false)
        assertThat(manual.triggerAtAll).isFalse()
    }

    @Test
    fun publicTemplateIsUnboundUntilExplicitlySelectedAndThenOnlyAddsAllowedRules() = runTest {
        seedMerchant("a")
        seedMerchant("b")
        val global = StoredKeywordList(
            open = listOf("全局开团", "被排除词"),
            stop = listOf("全局停接"),
            block = listOf("全局屏蔽"),
        )
        globalKeywords.value = global
        database.publicGroupTemplateDao().upsertAll(
            listOf(
                PublicGroupTemplateEntity(
                    id = "public-6",
                    merchantId = "a",
                    referenceName = "参考第六群",
                    referenceKey = "参考第六群",
                    triggerAtAll = true,
                    triggerAttachments = listOf(TriggerAttachmentKind.IMAGE.name),
                    triggerKeywords = listOf("模板触发词"),
                    keywordList = StoredKeywordList(
                        open = listOf("模板开团词", "被排除词"),
                        stop = listOf("模板停接词"),
                        block = listOf("模板屏蔽词"),
                        followsGlobal = emptySet(),
                    ),
                ),
            ),
        )

        val plain = repository.bindGroupListSources(
            listOf(GroupListSourceDraft("a", "实际新群")),
            global,
        ).single()
        assertThat(database.watchSourceDao().getAll().map { it.sourceName }).containsExactly("实际新群")
        assertThat(plain.keywordList.open).containsExactly("全局开团", "被排除词").inOrder()
        assertThat(plain.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(plain.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
        repository.updateKeywordList(
            plain.id,
            plain.keywordList.copy(
                open = listOf("全局开团"),
                globalExclusions = com.campuseats.parser.KeywordCategoryOverrides(open = listOf("被排除词")),
            ),
        )

        val selected = repository.bindGroupListSources(
            listOf(GroupListSourceDraft("a", "实际新群", "public-6")),
            global,
        ).single()
        assertThat(selected.keywordList.open).containsExactly("全局开团", "模板开团词").inOrder()
        assertThat(selected.keywordList.stop).containsExactly("全局停接", "模板停接词").inOrder()
        assertThat(selected.keywordList.block).containsExactly("全局屏蔽", "模板屏蔽词").inOrder()
        assertThat(selected.keywordList.open).doesNotContain("模板触发词")
        assertThat(selected.triggerKeywords).contains("模板开团词")
        assertThat(selected.triggerAtAll).isTrue()
        assertThat(selected.triggerAttachments).containsExactly(TriggerAttachmentKind.IMAGE)
        assertThat(selected.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(database.watchSourceDao().getAll().map { it.sourceName }).containsExactly("实际新群")

        repository.bindGroupListSources(
            listOf(GroupListSourceDraft("a", "实际新群", "public-6")),
            global,
        )
        val repeated = repository.listForMerchant("a").single { it.sourceName == "实际新群" }
        assertThat(repeated.keywordList.open.count { it == "模板开团词" }).isEqualTo(1)
        assertThat(repeated.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(runCatching {
            repository.bindGroupListSources(listOf(GroupListSourceDraft("b", "错商家", "public-6")), global)
        }.exceptionOrNull()).hasMessageThat().contains("不属于所选商家")
    }

    @Test
    fun allBindingRoutesRejectReassigningAnotherMerchantsGroupWithoutPartialWrites() = runTest {
        seedMerchant("a")
        seedMerchant("b")
        val first = repository.save("a", "南门早餐群", WatchSourceType.GROUP_CHAT)
        val batch = runCatching {
            repository.bindGroupListSources(listOf(
                GroupListSourceDraft("b", "晚饭群"), GroupListSourceDraft("b", " 南门早餐群 "),
            ), StoredKeywordList.seed())
        }
        assertThat(batch.exceptionOrNull()).hasMessageThat().contains("已绑定")
        val manual = runCatching { repository.save("b", "南门早餐群", WatchSourceType.GROUP_CHAT) }
        assertThat(manual.exceptionOrNull()).hasMessageThat().contains("已绑定")
        assertThat(repository.observeAll().first()).containsExactly(first)
    }

    @Test
    fun saveToggleUpdateKeywordsDeleteRoundTrip() = runTest {
        seedMerchant("m-1")
        val saved = repository.save(
            merchantId = "m-1",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
        )
        assertThat(saved.enabled).isTrue()

        repository.setEnabled(saved.id, false)
        assertThat(repository.observeAll().first().single().enabled).isFalse()

        repository.updateSource(
            saved.id,
            "午团群改名",
            StoredKeywordList(block = listOf("广告")),
        )
        val updated = repository.observeAll().first().single()
        assertThat(updated.sourceName).isEqualTo("午团群改名")
        assertThat(updated.keywordList.block).isEqualTo(listOf("广告"))

        repository.delete(saved.id)
        assertThat(repository.observeAll().first()).isEmpty()
    }

    @Test
    fun saveDedupsSameMerchantAndNormalizedName() = runTest {
        seedMerchant("m-1")
        repository.save("m-1", " 栗子泥面包团 ", WatchSourceType.GROUP_CHAT)
        repository.save("m-1", "栗子泥面包团", WatchSourceType.GROUP_CHAT)
        assertThat(repository.observeAll().first()).hasSize(1)
    }

    @Test
    fun saveDedupKeepsEnabledStateAndIgnoredKeywords() = runTest {
        seedMerchant("m-1")
        val first = repository.save(
            "m-1",
            "栗子泥面包团",
            WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(block = listOf("广告")),
        )
        repository.setEnabled(first.id, false)

        // 再次按同名保存：不带启停态与群词表，不得把既有值覆盖回默认。
        repository.save("m-1", "栗子泥面包团", WatchSourceType.MERCHANT_DM)

        val row = repository.observeAll().first().single()
        assertThat(row.enabled).isFalse()
        assertThat(row.keywordList.block).containsExactly("广告")
        assertThat(row.sourceType).isEqualTo(WatchSourceType.MERCHANT_DM)
    }

    @Test
    fun restoreGlobalKeywords_overridesGroupListWithGlobalSnapshot() = runTest {
        seedMerchant("m-1")
        val global = StoredKeywordList(
            open = listOf("开团", "接龙"),
            stop = listOf("截单"),
            block = listOf("广告"),
        )
        val saved = repository.save(
            "m-1",
            "午团群",
            WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(open = listOf("出炉"), stop = emptyList(), block = emptyList()),
        )

        repository.restoreGlobalKeywords(saved.id, global)

        val row = repository.observeAll().first().single()
        assertThat(row.keywordList.open).containsExactly("开团", "接龙")
        assertThat(row.keywordList.stop).containsExactly("截单")
        assertThat(row.keywordList.block).containsExactly("广告")
        assertThat(row.keywordList.open).doesNotContain("出炉")
    }

    @Test
    fun inheritedKeywordCategories_keepAdditionsAndExclusionsAcrossGlobalChanges() = runTest {
        seedMerchant("m-1")
        globalKeywords.value = StoredKeywordList(
            open = listOf("开团", "接龙"),
            stop = listOf("截单"),
            block = listOf("广告", "刷屏"),
        )
        val saved = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        val inherited = repository.observeAll().first().single().keywordList

        repository.updateKeywordList(
            saved.id,
            inherited.copy(
                open = listOf("开团", "本群开团"),
                stop = listOf("截单", "本群停接"),
                block = listOf("本群屏蔽", "刷屏"),
            ),
        )
        globalKeywords.value = StoredKeywordList(
            open = listOf("开团", "接龙", "新开团词"),
            stop = listOf("截单", "新停接词"),
            block = listOf("广告", "新屏蔽词"),
        )

        val updated = repository.observeAll().first().single().keywordList
        assertThat(updated.open).containsExactly("开团", "新开团词", "本群开团").inOrder()
        assertThat(updated.stop).containsExactly("截单", "新停接词", "本群停接").inOrder()
        assertThat(updated.block).containsExactly("新屏蔽词", "本群屏蔽").inOrder()
    }

    @Test
    fun dormantKeywordDeltasSurviveGlobalRemovalAndUnrelatedEdit() = runTest {
        seedMerchant("m-1")
        globalKeywords.value = StoredKeywordList(open = listOf("开团", "接龙"), stop = listOf("截单"))
        val source = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        val inherited = repository.observeAll().first().single().keywordList
        repository.updateKeywordList(source.id, inherited.copy(open = listOf("接龙", "本群开团词")))

        globalKeywords.value = StoredKeywordList(open = listOf("接龙"), stop = listOf("截单"))
        val afterRemoval = repository.observeAll().first().single()
        repository.updateSource(
            source.id,
            "午团群改名",
            afterRemoval.keywordList.copy(stop = listOf("本群停接词")),
        )
        globalKeywords.value = StoredKeywordList(open = listOf("开团", "接龙"), stop = listOf("截单"))

        val restored = repository.observeAll().first().single()
        assertThat(restored.keywordList.open).containsExactly("接龙", "本群开团词").inOrder()
        assertThat(restored.keywordList.stop).containsExactly("本群停接词")
    }

    @Test
    fun localAdditionCanBeRemovedAfterGlobalTemporarilyPromotesIt() = runTest {
        seedMerchant("m-1")
        globalKeywords.value = StoredKeywordList(open = listOf("开团"))
        val source = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        var local = repository.observeAll().first().single().keywordList
        repository.updateKeywordList(source.id, local.copy(open = listOf("开团", "群新增")))

        globalKeywords.value = StoredKeywordList(open = listOf("开团", "群新增"))
        local = repository.observeAll().first().single().keywordList
        repository.updateKeywordList(source.id, local.copy(open = listOf("开团")))
        globalKeywords.value = StoredKeywordList(open = listOf("开团"))

        assertThat(repository.observeAll().first().single().keywordList.open).containsExactly("开团")
    }

    @Test
    fun restoringOneKeywordCategoryResumesInheritanceForThatCategoryOnly() = runTest {
        seedMerchant("m-1")
        globalKeywords.value = StoredKeywordList(
            open = listOf("开团", "接龙"),
            stop = listOf("截单"),
            block = listOf("广告"),
        )
        val saved = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        val inherited = repository.observeAll().first().single().keywordList
        repository.updateKeywordList(saved.id, inherited.copy(open = listOf("本群开团")))

        repository.restoreGlobalKeywordCategory(saved.id, LocalKeywordCategory.OPEN)
        globalKeywords.value = StoredKeywordList(
            open = listOf("新开团词"),
            stop = listOf("截单", "新停接词"),
            block = listOf("广告", "新屏蔽词"),
        )

        val updated = repository.observeAll().first().single().keywordList
        assertThat(updated.open).containsExactly("新开团词")
        assertThat(updated.stop).containsExactly("截单", "新停接词").inOrder()
        assertThat(updated.block).containsExactly("广告", "新屏蔽词").inOrder()
    }

    @Test
    fun explicitlyEmptyLocalCategoryAllowsLegacyBlocksUntilEditedOrReset() = runTest {
        seedMerchant("m-1")
        globalKeywords.value = StoredKeywordList(
            open = listOf("开团"),
            stop = listOf("截单"),
            block = listOf("广告"),
        )
        val saved = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        val inherited = repository.observeAll().first().single().keywordList
        repository.updateKeywordList(
            saved.id,
            inherited.copy(
                block = emptyList(),
                followsGlobal = inherited.followsGlobal.orEmpty() - LocalKeywordCategory.BLOCK,
            ),
        )
        database.watchSourceDao().upsert(
            requireNotNull(database.watchSourceDao().get(saved.id)).copy(ignoredKeywords = listOf("旧屏蔽")),
        )

        globalKeywords.value = StoredKeywordList(
            open = listOf("开团"),
            stop = listOf("截单"),
            block = listOf("广告", "新屏蔽"),
        )

        val restored = repository.observeAll().first().single()
        assertThat(restored.keywordList.block).containsExactly("旧屏蔽")
        assertThat(resolveKeywords(globalKeywords.value!!, restored.effectiveKeywordList()).block.map { it.keyword })
            .containsExactly("旧屏蔽")
        repository.updateKeywordList(saved.id, restored.keywordList.setWords(LocalKeywordCategory.BLOCK, emptyList()))
        assertThat(repository.listEnabled().single().effectiveKeywordList().block).isEmpty()
        repository.restoreGlobalKeywordCategory(saved.id, LocalKeywordCategory.BLOCK)
        assertThat(repository.listEnabled().single().effectiveKeywordList().block).containsExactly("广告", "新屏蔽")
    }

    @Test
    fun resettingAfterGlobalRemovalForgetsOnlyTheSelectedDormantExclusion() = runTest {
        seedMerchant("m-1")
        val original = StoredKeywordList(listOf("开团"), listOf("截单"), listOf("广告"))
        globalKeywords.value = original
        val source = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        repository.updateKeywordList(source.id, source.keywordList.copy(open = emptyList(), stop = emptyList()))
        globalKeywords.value = StoredKeywordList()
        repository.restoreGlobalKeywordCategory(source.id, LocalKeywordCategory.OPEN)
        globalKeywords.value = original
        val edited = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        assertThat(edited.unifiedTriggerKeywords).containsExactly("开团")
        assertThat(edited.keywordList.stop).isEmpty()
    }

    @Test
    fun editingOneLegacyCategoryStartsFollowingFutureUpdatesForThatCategoryOnly() = runTest {
        seedMerchant("m-1")
        globalKeywords.value = StoredKeywordList(listOf("开团"), listOf("停接"), listOf("广告"))
        val old = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(open = listOf("旧暗号"), followsGlobal = emptySet()))
        val edit = old.keywordList.setWords(LocalKeywordCategory.OPEN, listOf("旧暗号", "报饭"))
        repository.updateKeywordList(old.id, edit)
        globalKeywords.value = StoredKeywordList(listOf("开团", "预订"), listOf("已满"), listOf("刷屏"))
        val updated = repository.listEnabled().single()
        assertThat(updated.unifiedTriggerKeywords).containsExactly("旧暗号", "报饭", "预订")
        assertThat(updated.keywordList.stop).isEmpty()
        assertThat(updated.keywordList.block).isEmpty()
    }

    @Test
    fun saveAttachesSupportedPickupPoints_asSetOrderIndependent() = runTest {
        seedMerchant("m-1")
        seedPoint("p-1", "三饭")
        seedPoint("p-2", "南门")

        val saved = repository.save(
            merchantId = "m-1",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(),
            pickupPointIds = listOf("p-2", "p-1"),
        )

        val source = repository.observeAll().first().single()
        assertThat(source.pickupPointIds).containsExactly("p-1", "p-2")
        assertThat(repository.listSupportedPointIds(saved.id)).containsExactly("p-1", "p-2")
        assertThat(repository.listSupportedPoints(saved.id).map { it.name })
            .containsExactly("三饭", "南门")
    }

    @Test
    fun replaceSupportedPoints_replacesWholeSetAndAllowsClear() = runTest {
        seedMerchant("m-1")
        seedPoint("p-1", "三饭")
        seedPoint("p-2", "南门")
        seedPoint("p-3", "东门")
        val saved = repository.save(
            merchantId = "m-1",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("p-1"),
        )

        repository.replaceSupportedPointIds(saved.id, listOf("p-3", "p-2"))
        assertThat(repository.listSupportedPointIds(saved.id)).containsExactly("p-2", "p-3")

        repository.replaceSupportedPointIds(saved.id, emptyList())
        assertThat(repository.listSupportedPointIds(saved.id)).isEmpty()
        assertThat(repository.observeAll().first().single().pickupPointIds).isEmpty()
    }

    @Test
    fun replaceSupportedPoints_isIdempotent() = runTest {
        seedMerchant("m-1")
        seedPoint("p-1", "三饭")
        seedPoint("p-2", "南门")
        val saved = repository.save(
            merchantId = "m-1",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("p-1", "p-2"),
        )

        repository.replaceSupportedPointIds(saved.id, listOf("p-1", "p-2"))
        repository.replaceSupportedPointIds(saved.id, listOf("p-1", "p-2"))

        assertThat(repository.listSupportedPointIds(saved.id)).containsExactly("p-1", "p-2")
        assertThat(database.sourcePickupPointDao().countAll()).isEqualTo(2)
    }

    @Test
    fun deletingPickupPoint_cascadesLinksWithoutRemovingSource() = runTest {
        seedMerchant("m-1")
        seedPoint("p-1", "三饭")
        seedPoint("p-2", "南门")
        val saved = repository.save(
            merchantId = "m-1",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("p-1", "p-2"),
        )

        pickupPointRepository.delete("p-1")

        // 级联清理：p-1 关联行消失，p-2 关联完好，来源本身不被误删。
        assertThat(database.sourcePickupPointDao().countAll()).isEqualTo(1)
        assertThat(repository.listSupportedPointIds(saved.id)).containsExactly("p-2")
        val source = repository.observeAll().first().single()
        assertThat(source.id).isEqualTo(saved.id)
        assertThat(source.pickupPointIds).containsExactly("p-2")
    }

    @Test
    fun listSupportedPointIds_unknownSourceReturnsEmpty() = runTest {
        assertThat(repository.listSupportedPointIds("missing")).isEmpty()
    }

    @Test
    fun remembersLastPickedPickupPoint_andCanSwitchAndClear() = runTest {
        seedMerchant("m-1")
        seedPoint("p-1", "三饭")
        seedPoint("p-2", "南门")
        val saved = repository.save(
            merchantId = "m-1",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            pickupPointIds = listOf("p-1", "p-2"),
        )

        assertThat(repository.getLastPickupPointId(saved.id)).isNull()

        repository.setLastPickupPointId(saved.id, "p-1")
        assertThat(repository.getLastPickupPointId(saved.id)).isEqualTo("p-1")
        assertThat(repository.observeAll().first().single().lastPickupPointId).isEqualTo("p-1")

        // 一键切换到另一个点。
        repository.setLastPickupPointId(saved.id, "p-2")
        assertThat(repository.getLastPickupPointId(saved.id)).isEqualTo("p-2")

        // 清除记忆。
        repository.setLastPickupPointId(saved.id, null)
        assertThat(repository.getLastPickupPointId(saved.id)).isNull()
    }

    @Test
    fun reSavingSource_preservesLastPickedPickupPoint() = runTest {
        seedMerchant("m-1")
        seedPoint("p-1", "三饭")
        val saved = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        repository.setLastPickupPointId(saved.id, "p-1")

        // 再次按同名保存（不带记忆）：不得把上次选择覆盖回空。
        repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)

        assertThat(repository.getLastPickupPointId(saved.id)).isEqualTo("p-1")
    }

    @Test
    fun newlySavedSource_defaultsToConditionalAndLocalOnly() = runTest {
        seedMerchant("m-1")

        val saved = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        val source = repository.observeAll().first().single()

        assertThat(source.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
        assertThat(source.triggerAtAll).isFalse()
        assertThat(source.triggerSenders).isEmpty()
        assertThat(source.triggerAttachments).isEmpty()
        assertThat(source.triggerKeywords).contains("开团")
        assertThat(source.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(saved.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
    }

    @Test
    fun saveStoresTriggerAndParseConfig_roundTrip() = runTest {
        seedMerchant("m-1")

        val saved = repository.save(
            merchantId = "m-1",
            sourceName = "午团群",
            sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = true,
            triggerSenders = listOf("客服小王", " 阿莉 "),
            triggerAttachments = listOf(TriggerAttachmentKind.MINI_PROGRAM, TriggerAttachmentKind.IMAGE),
            triggerKeywords = listOf("开团", "接龙"),
            parseMode = ParseMode.AI_HOSTED,
        )

        val source = repository.observeAll().first().single()
        assertThat(source.id).isEqualTo(saved.id)
        assertThat(source.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
        assertThat(source.triggerAtAll).isTrue()
        assertThat(source.triggerSenders).containsExactly("客服小王", "阿莉")
        assertThat(source.triggerAttachments)
            .containsExactly(TriggerAttachmentKind.MINI_PROGRAM, TriggerAttachmentKind.IMAGE)
        assertThat(source.triggerKeywords).containsExactly("开团", "接龙")
        assertThat(source.parseMode).isEqualTo(ParseMode.AI_HOSTED)
    }

    @Test
    fun updateTriggerConfig_replacesWholeConfigAndClearsConditions() = runTest {
        seedMerchant("m-1")
        val saved = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        repository.updateTriggerConfig(
            id = saved.id,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.LOCAL_ONLY,
            triggerAtAll = false,
            triggerSenders = listOf("客服小王"),
            triggerAttachments = listOf(TriggerAttachmentKind.LINK),
            triggerKeywords = emptyList(),
        )

        val source = repository.observeAll().first().single()
        assertThat(source.triggerMode).isEqualTo(TriggerMode.ANY_NOTIFICATION)
        assertThat(source.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(source.triggerSenders).containsExactly("客服小王")
        assertThat(source.triggerAttachments).containsExactly(TriggerAttachmentKind.LINK)
        assertThat(source.triggerKeywords).isEmpty()

        repository.updateTriggerConfig(
            id = saved.id,
            triggerMode = TriggerMode.CONDITIONAL,
            parseMode = ParseMode.LOCAL_ONLY,
            triggerAtAll = false,
            triggerSenders = emptyList(),
            triggerAttachments = emptyList(),
            triggerKeywords = emptyList(),
        )
        val cleared = repository.observeAll().first().single()
        assertThat(cleared.triggerSenders).isEmpty()
        assertThat(cleared.triggerAttachments).isEmpty()
        assertThat(cleared.triggerKeywords).isEmpty()
    }

    @Test
    fun reSavingSource_preservesTriggerConfig() = runTest {
        seedMerchant("m-1")
        val saved = repository.save(
            "m-1",
            "午团群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            triggerSenders = listOf("客服小王"),
            triggerAttachments = listOf(TriggerAttachmentKind.MINI_PROGRAM),
            triggerKeywords = listOf("开团"),
            parseMode = ParseMode.AI_HOSTED,
        )

        // 再次按同名保存（不带触发配置）：既有闸门 / 解析方式不得被覆盖回默认。
        repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)

        val source = repository.observeAll().first().single()
        assertThat(source.triggerMode).isEqualTo(TriggerMode.ANY_NOTIFICATION)
        assertThat(source.triggerSenders).containsExactly("客服小王")
        assertThat(source.triggerAttachments).containsExactly(TriggerAttachmentKind.MINI_PROGRAM)
        assertThat(source.triggerKeywords).containsExactly("开团")
        assertThat(source.parseMode).isEqualTo(ParseMode.AI_HOSTED)
    }

    @Test
    fun concurrentRenameAndTriggerConfigSave_keepBothEdits() = runTest {
        seedMerchant("m-1")
        val saved = repository.save("m-1", "午团群", WatchSourceType.GROUP_CHAT)
        val block = StoredKeywordList(block = listOf("外卖红包"))

        // 界面上「保存来源」与「保存触发条件」是两次独立调用：并发回写时后写的一方不得带回旧快照。
        repeat(20) { round ->
            val name = "晚团群$round"
            val barrier = CompletableDeferred<Unit>()
            val rename = launch {
                barrier.await()
                repository.updateSource(saved.id, name, block)
            }
            val trigger = launch {
                barrier.await()
                repository.updateTriggerConfig(
                    id = saved.id,
                    triggerMode = TriggerMode.CONDITIONAL,
                    parseMode = ParseMode.AI_HOSTED,
                    triggerAtAll = false,
                    triggerSenders = listOf("客服小王"),
                    triggerAttachments = emptyList(),
                    triggerKeywords = listOf("开团"),
                )
            }
            barrier.complete(Unit)
            rename.join()
            trigger.join()

            val source = repository.observeAll().first().single()
            assertThat(source.sourceName).isEqualTo(name)
            assertThat(source.keywordList.block).containsExactly("外卖红包")
            assertThat(source.parseMode).isEqualTo(ParseMode.AI_HOSTED)
            assertThat(source.triggerSenders).containsExactly("客服小王")
            assertThat(source.triggerKeywords).containsExactly("开团")
        }
    }

    @Test
    fun saveAndResolveStripStopWordsFromOpenAndTriggerKeywords() = runTest {
        seedMerchant("m-clean")
        val dirty = StoredKeywordList(
            open = listOf("开团", "下单", "截单", "停接", "截团"),
            stop = listOf("截单", "停接", "截团"),
            block = emptyList(),
            followsGlobal = emptySet(),
        )
        val saved = repository.save(
            merchantId = "m-clean",
            sourceName = "面包群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = dirty,
            triggerKeywords = listOf("开团", "截单", "停接"),
        )
        assertThat(saved.keywordList.open).containsExactly("开团", "下单")
        assertThat(saved.triggerKeywords).containsExactly("开团", "下单")

        // 模拟历史库中已存有污染行：读取时同样清洗掉停接词。
        val raw = database.watchSourceDao().get(saved.id)!!
        database.watchSourceDao().upsert(
            raw.copy(
                keywordList = dirty,
                triggerKeywords = listOf("开团", "截单", "停接"),
            ),
        )
        val reloaded = repository.get(saved.id)!!
        assertThat(reloaded.keywordList.open).containsExactly("开团", "下单")
        assertThat(reloaded.triggerKeywords).containsExactly("开团", "下单")
    }
}
