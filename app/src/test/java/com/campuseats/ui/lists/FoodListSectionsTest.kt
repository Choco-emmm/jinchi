package com.campuseats.ui.lists

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.Submission
import com.campuseats.campus.forReview
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.CreatorDraftBackup
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.PLACE_ENTRY_SUPPLY_MODE
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.backupJson
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.campus.CatalogDelivery
import com.campuseats.campus.buildCopiedDraft
import com.campuseats.campus.computePartialRevisionDiff
import com.campuseats.campus.buildPartialSubmission
import com.campuseats.campus.PartialMetadataField
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class FoodListSectionsTest {
    @get:Rule val tempFolder = TemporaryFolder()
    @get:Rule val compose = createComposeRule()
    @get:Rule val resources = UiResourceLifecycleRule()

    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        scopes.clear()
    }

    private fun newScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }

    private fun scrollTo(tag: String, list: String = "food_list_editor_list") {
        compose.onNodeWithTag(list).performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).assertIsDisplayed()
    }

    private fun baseDraft(
        id: String = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        name: String = "大学城美食清单",
        merchants: Map<String, RulePackMerchant> = emptyMap(),
        recommendations: List<ListRecommendation> = emptyList(),
        sections: List<String> = emptyList(),
        merchantSections: Map<String, String> = emptyMap(),
        recommendationSections: Map<String, String> = emptyMap(),
        entryOrder: List<String> = emptyList(),
    ): CampusListDraft = CampusListDraft(
        id = id,
        name = name,
        author = "测试作者",
        note = "原始简介",
        merchants = merchants,
        recommendations = recommendations,
        themes = listOf("性价比", "夜宵"),
        cover = ListCover(kind = ListCover.KIND_ILLUSTRATION, illustration = FoodListCoverTheme.STICKER_COLLAGE),
        sections = sections,
        merchantSections = merchantSections,
        recommendationSections = recommendationSections,
        entryOrder = entryOrder,
        titleCustomized = true,
        coverCustomized = true,
        updatedAtEpochMillis = 1_761_000_000_000L,
    )

    @Test
    fun shortUnsectionedListDefaultsUnsectionedAndOpensWithZeroFriction() {
        val draft = baseDraft(
            name = "短清单",
            merchants = linkedMapOf(
                "m1" to RulePackMerchant(name = "老王饺子", supplyMode = "CAMPUS_GROUP_MEAL"),
                "m2" to RulePackMerchant(name = "北门面家", supplyMode = "ON_SITE"),
            ),
            recommendations = listOf(
                ListRecommendation(id = "r1", name = "冰柠檬茶", priceText = "8元"),
            ),
        )
        assertThat(FoodListSections.hasSections(draft)).isFalse()
        val groups = FoodListSections.groupedEntries(draft)
        assertThat(groups).hasSize(1)
        assertThat(groups.single().sectionName).isNull()
        assertThat(groups.single().entries.map { it.displayName })
            .containsExactly("老王饺子", "北门面家", "冰柠檬茶")
            .inOrder()

        val controller = FoodListAutosaveController(draft, newScope(), saveFn = {}, debounceMillis = 10L)
        compose.setThemedContent {
            FoodListEditorScreen(
                controller = controller,
                onBack = {},
                onShareAndPublish = {},
            )
        }

        // 无任何章节标题打扰，全部条目直接展示。
        scrollTo("food_list_editor_merchant_m1")
        scrollTo("food_list_editor_merchant_m2")
        compose.onNodeWithTag("food_list_editor_section_header_unsectioned").assertDoesNotExist()

        // 预览也保持扁平无章节头。
        compose.onNodeWithTag("food_list_editor_preview").performClick()
        compose.waitForTag("food_list_editor_preview_dialog").assertIsDisplayed()
        compose.onNodeWithTag("food_list_reader_preview_section_unsectioned").assertDoesNotExist()
        scrollTo("food_list_reader_preview_merchant_m1", "food_list_reader_preview_list")
    }

    @Test
    fun dragWithinSectionMovesMixedEntriesAndReopensInSavedOrder() {
        val initial = baseDraft(
            merchants = linkedMapOf(
                "a" to RulePackMerchant("一饭", "ON_SITE"),
                "b" to RulePackMerchant("二饭", "ON_SITE"),
            ),
            recommendations = listOf(ListRecommendation(id = "p", name = "豆花")),
            sections = listOf("早餐", "晚餐"),
            merchantSections = mapOf("a" to "早餐", "b" to "晚餐"),
            recommendationSections = mapOf("p" to "早餐"),
        )
        var saved = initial
        compose.setThemedContent {
            FoodListBatchOrganizeDialog(initial, onDismiss = {}, onApply = { saved = it(initial) })
        }
        compose.waitForTag("food_list_editor_batch_drag_m:a").performTouchInput {
            swipe(center, center + Offset(0f, 92.dp.toPx()))
        }
        compose.onNodeWithTag("food_list_editor_batch_apply").performClick()
        val reopened = backupJson.decodeFromString<CampusListDraft>(backupJson.encodeToString(saved))
        val groups = FoodListSections.groupedEntries(reopened)
        assertThat(groups[0].entries.map { it.entryKey }).containsExactly("r:p", "m:a").inOrder()
        assertThat(groups[1].entries.map { it.entryKey }).containsExactly("m:b")
        assertThat(reopened.merchantSections).isEqualTo(initial.merchantSections)
    }

    @Test
    fun sectionsAreIndependentOfSupplyModeAndIsolateEditsFromOtherSections() {
        val initial = baseDraft(
            merchants = linkedMapOf(
                "m_delivery" to RulePackMerchant(name = "外卖店A", supplyMode = "DELIVERY"),
                "m_onsite" to RulePackMerchant(name = "实体店B", supplyMode = "ON_SITE"),
                "m_group" to RulePackMerchant(name = "团餐店C", supplyMode = "CAMPUS_GROUP_MEAL"),
                "m_place" to RulePackMerchant(
                    name = "三饭二楼",
                    supplyMode = PLACE_ENTRY_SUPPLY_MODE,
                    entryKind = ENTRY_KIND_PLACE,
                    placeKind = PlaceKind.CANTEEN.code,
                ),
            ),
            recommendations = listOf(
                ListRecommendation(id = "r_place", kind = ListRecommendation.KIND_PLACE, name = "贝岗小吃街"),
            ),
        )

        var d = FoodListSections.createSection(initial, "正餐必吃")
        d = FoodListSections.createSection(d, "夜宵散步")
        d = FoodListSections.createSection(d, "自习续命")

        // 把不同供给形态（外卖 + 实体 + 场所）放进同一章节。
        d = FoodListSections.batchMoveToSection(
            d,
            setOf("m:m_delivery", "m:m_onsite", "m:m_place"),
            "正餐必吃",
        )
        d = FoodListSections.batchMoveToSection(d, setOf("m:m_group", "r:r_place"), "夜宵散步")

        // 调整“正餐必吃”的重命名与顺序，不影响“夜宵散步”、“自习续命”及元数据。
        val renamed = FoodListSections.renameSection(d, "正餐必吃", "午晚正餐")
        assertThat(renamed.sections).containsExactly("午晚正餐", "夜宵散步", "自习续命").inOrder()
        assertThat(FoodListSections.sectionOf(renamed, "m:m_delivery")).isEqualTo("午晚正餐")
        assertThat(FoodListSections.sectionOf(renamed, "m:m_onsite")).isEqualTo("午晚正餐")
        assertThat(FoodListSections.sectionOf(renamed, "m:m_place")).isEqualTo("午晚正餐")
        assertThat(FoodListSections.sectionOf(renamed, "m:m_group")).isEqualTo("夜宵散步")
        assertThat(FoodListSections.sectionOf(renamed, "r:r_place")).isEqualTo("夜宵散步")
        assertThat(renamed.name).isEqualTo(initial.name)
        assertThat(renamed.note).isEqualTo(initial.note)
        assertThat(renamed.themes).isEqualTo(initial.themes)
        assertThat(renamed.cover).isEqualTo(initial.cover)

        // 重排章节顺序。
        val reorderedSections = FoodListSections.reorderSections(renamed, listOf("夜宵散步", "午晚正餐", "自习续命"))
        assertThat(reorderedSections.sections).containsExactly("夜宵散步", "午晚正餐", "自习续命").inOrder()
        assertThat(reorderedSections.merchantSections).isEqualTo(renamed.merchantSections)
        assertThat(reorderedSections.recommendationSections).isEqualTo(renamed.recommendationSections)

        // 组内排序不改变其他章节顺序。
        val reorderedItems = FoodListSections.moveEntryWithinGroup(reorderedSections, "m:m_place", -1)
        val lunchGroup = FoodListSections.groupedEntries(reorderedItems).first { it.sectionName == "午晚正餐" }
        assertThat(lunchGroup.entries.map { it.entryKey })
            .containsExactly("m:m_delivery", "m:m_place", "m:m_onsite")
            .inOrder()
        val nightGroup = FoodListSections.groupedEntries(reorderedItems).first { it.sectionName == "夜宵散步" }
        assertThat(nightGroup.entries.map { it.entryKey })
            .containsExactly("m:m_group", "r:r_place")
            .inOrder()
    }

    @Test
    fun removingSectionPreservesAllItemsWithExplicitDestinationAndNeverDeletesAnything() {
        val draft = baseDraft(
            merchants = linkedMapOf(
                "m1" to RulePackMerchant(name = "档口1", supplyMode = "ON_SITE"),
                "m2" to RulePackMerchant(name = "档口2", supplyMode = "DELIVERY"),
                "m3" to RulePackMerchant(name = "档口3", supplyMode = "CAMPUS_GROUP_MEAL"),
            ),
            recommendations = listOf(
                ListRecommendation(id = "r1", kind = ListRecommendation.KIND_PLACE, name = "二饭露台"),
            ),
            sections = listOf("早餐", "正餐", "夜宵"),
            merchantSections = mapOf("m1" to "早餐", "m2" to "正餐", "m3" to "夜宵"),
            recommendationSections = mapOf("r1" to "早餐"),
        )

        // 1. 删除“早餐” -> 显式移至未分组：m1 和 r1 均保留，其他章节不动。
        val movedToUnsectioned = FoodListSections.removeSection(
            draft,
            "早餐",
            RemoveSectionDestination.Unsectioned,
        )
        assertThat(movedToUnsectioned.sections).containsExactly("正餐", "夜宵").inOrder()
        assertThat(movedToUnsectioned.merchants.keys).containsExactly("m1", "m2", "m3")
        assertThat(movedToUnsectioned.recommendations.map { it.id }).containsExactly("r1")
        assertThat(FoodListSections.sectionOf(movedToUnsectioned, "m:m1")).isNull()
        assertThat(FoodListSections.sectionOf(movedToUnsectioned, "r:r1")).isNull()
        assertThat(FoodListSections.sectionOf(movedToUnsectioned, "m:m2")).isEqualTo("正餐")
        assertThat(FoodListSections.sectionOf(movedToUnsectioned, "m:m3")).isEqualTo("夜宵")

        // 2. 删除“早餐” -> 显式移至“正餐”：m1 和 r1 移入“正餐”，“夜宵”不动。
        val movedToExisting = FoodListSections.removeSection(
            draft,
            "早餐",
            RemoveSectionDestination.ExistingSection("正餐"),
        )
        assertThat(movedToExisting.sections).containsExactly("正餐", "夜宵").inOrder()
        assertThat(movedToExisting.merchants.keys).containsExactly("m1", "m2", "m3")
        assertThat(movedToExisting.recommendations.map { it.id }).containsExactly("r1")
        assertThat(FoodListSections.sectionOf(movedToExisting, "m:m1")).isEqualTo("正餐")
        assertThat(FoodListSections.sectionOf(movedToExisting, "r:r1")).isEqualTo("正餐")
        assertThat(FoodListSections.sectionOf(movedToExisting, "m:m2")).isEqualTo("正餐")
        assertThat(FoodListSections.sectionOf(movedToExisting, "m:m3")).isEqualTo("夜宵")

        // 3. 目标不能指向被删章节本身或不存在的章节。
        assertThrows(IllegalArgumentException::class.java) {
            FoodListSections.removeSection(draft, "早餐", RemoveSectionDestination.ExistingSection("早餐"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            FoodListSections.removeSection(draft, "早餐", RemoveSectionDestination.ExistingSection("不存在"))
        }
    }

    @Test
    fun purePlaceContentRoundTripsAcrossRestartBackupPreviewAndPublicSubmission(): Unit = runBlocking {
        val purePlaceDraft = baseDraft(
            id = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
            name = "纯场所探店地图",
            merchants = linkedMapOf(
                "place:canteen-1" to RulePackMerchant(
                    name = "一饭三楼",
                    supplyMode = PLACE_ENTRY_SUPPLY_MODE,
                    entryKind = ENTRY_KIND_PLACE,
                    placeId = "canteen-1",
                    placeKind = PlaceKind.CANTEEN.code,
                    publicIntro = "靠窗视野好",
                ),
                "place:stall-2" to RulePackMerchant(
                    name = "三饭二楼泰式档口",
                    supplyMode = PLACE_ENTRY_SUPPLY_MODE,
                    entryKind = ENTRY_KIND_PLACE,
                    placeId = "stall-2",
                    placeKind = PlaceKind.STALL.code,
                    publicIntro = "午高峰建议错峰",
                ),
            ),
            recommendations = listOf(
                ListRecommendation(
                    id = "rec-place-1",
                    kind = ListRecommendation.KIND_PLACE,
                    name = "北亭广场饮品街",
                    placeName = "大学城北亭",
                    reason = "晚饭后散步顺路",
                    sourcePlaceId = "local-place-99",
                ),
                ListRecommendation(
                    id = "rec-place-2",
                    kind = ListRecommendation.KIND_PLACE,
                    name = "GOGO新天地负一楼",
                    placeName = "大学城中心",
                    reason = "雨天室内首选",
                ),
            ),
            sections = listOf("校内食堂", "周边商圈"),
            merchantSections = mapOf(
                "place:canteen-1" to "校内食堂",
                "place:stall-2" to "校内食堂",
            ),
            recommendationSections = mapOf(
                "rec-place-1" to "周边商圈",
                "rec-place-2" to "周边商圈",
            ),
            entryOrder = listOf("r:rec-place-2", "m:place:stall-2", "m:place:canteen-1", "r:rec-place-1"),
        )

        // 1. Restart round-trip via CampusListDraftStore
        val dir = tempFolder.newFolder("pure-place-store")
        CampusListDraftStore(dir).save(purePlaceDraft)
        val reopened = CampusListDraftStore(dir).list().single()
        assertThat(reopened.sections).containsExactly("校内食堂", "周边商圈").inOrder()
        assertThat(reopened.merchantSections).isEqualTo(purePlaceDraft.merchantSections)
        assertThat(reopened.recommendationSections).isEqualTo(purePlaceDraft.recommendationSections)
        assertThat(reopened.entryOrder).isEqualTo(purePlaceDraft.entryOrder)

        // 2. CreatorDraftBackup export -> decode -> restore round-trip
        val exported = CreatorDraftBackup.export(CampusListDraftStore(dir), exportedAtEpochMillis = 1_761_100_000_000L)
        val restoredStore = CampusListDraftStore(tempFolder.newFolder("pure-place-restored"))
        val summary = CreatorDraftBackup.restoreIncremental(restoredStore, exported.json)
        assertThat(summary.added).isEqualTo(1)
        val restored = restoredStore.list().single()
        assertThat(restored.sections).isEqualTo(purePlaceDraft.sections)
        assertThat(restored.merchantSections).isEqualTo(purePlaceDraft.merchantSections)
        assertThat(restored.recommendationSections).isEqualTo(purePlaceDraft.recommendationSections)
        assertThat(restored.entryOrder).isEqualTo(purePlaceDraft.entryOrder)

        // 3. Reader preview round-trip (respects sections & entryOrder, strips local IDs)
        val preview = buildReaderPreviewModel(restored)
        assertThat(preview.sections).containsExactly("校内食堂", "周边商圈").inOrder()
        assertThat(preview.groupedSections.map { it.title }).containsExactly("校内食堂", "周边商圈").inOrder()
        assertThat(preview.groupedSections[0].items.map { it.itemKey })
            .containsExactly("preview_m:place:stall-2", "preview_m:place:canteen-1")
            .inOrder()
        assertThat(preview.groupedSections[1].items.map { it.itemKey })
            .containsExactly("preview_r:rec-place-2", "preview_r:rec-place-1")
            .inOrder()
        assertThat(preview.toString()).doesNotContain("local-place-99")

        // 4. Public Submission round-trip (forReview -> JSON -> AuthorWork.correction -> Draft)
        val submission = restored.forReview(nickname = "作者甲")
        val wireJson = backupJson.encodeToString(submission)
        assertThat(wireJson).doesNotContain("place:canteen-1")
        assertThat(wireJson).doesNotContain("place:stall-2")
        assertThat(wireJson).doesNotContain("local-place-99")

        val decodedSubmission = backupJson.decodeFromString<Submission>(wireJson)
        assertThat(decodedSubmission.sections).containsExactly("校内食堂", "周边商圈").inOrder()
        assertThat(decodedSubmission.merchants.map { it.name to it.section })
            .containsExactly("三饭二楼泰式档口" to "校内食堂", "一饭三楼" to "校内食堂")
            .inOrder()
        assertThat(decodedSubmission.recommendations.map { it.id to it.section })
            .containsExactly("rec-place-2" to "周边商圈", "rec-place-1" to "周边商圈")
            .inOrder()
        assertThat(decodedSubmission.entryOrder)
            .containsExactly("r:rec-place-2", "m:0", "m:1", "r:rec-place-1")
            .inOrder()

        val work = AuthorWork(
            id = "work-place-1",
            status = "approved",
            reason = "",
            contentVersion = 2,
            content = decodedSubmission,
            entryIds = listOf("entry-0", "entry-1"),
        )
        val correctionDraft = work.correction(owner = "owner-1")
        val copy = buildCopiedDraft(CatalogDelivery(work.id, 2, 0, work.entryIds, work.content))
        assertThat(copy.entryOrder).containsExactly("r:rec-place-2", "m:source:entry-0", "m:source:entry-1", "r:rec-place-1").inOrder()
        assertThat(copy.merchantSections["source:entry-0"]).isEqualTo("校内食堂")
        assertThat(computePartialRevisionDiff(work, correctionDraft).isEmpty).isTrue()
        val changed = FoodListSections.renameSection(correctionDraft, "周边商圈", "周边")
        val diff = computePartialRevisionDiff(work, changed)
        assertThat(diff.metadataChanges.map { it.field }).containsExactly(PartialMetadataField.ORGANIZATION)
        val revised = buildPartialSubmission(work, changed, diff.allSelection()).submission
        assertThat(revised.sections).containsExactly("校内食堂", "周边").inOrder()
        assertThat(revised.entryOrder).isEqualTo(work.content.entryOrder)
        assertThat(revised.merchants).isEqualTo(work.content.merchants)
        assertThat(revised.recommendations.map { it.section }).containsExactly("周边", "周边")

        assertThat(correctionDraft.sections).containsExactly("校内食堂", "周边商圈").inOrder()
        assertThat(correctionDraft.merchantSections).containsExactly("entry-0", "校内食堂", "entry-1", "校内食堂")
        assertThat(correctionDraft.recommendationSections)
            .containsExactly("rec-place-2", "周边商圈", "rec-place-1", "周边商圈")
        assertThat(correctionDraft.entryOrder)
            .containsExactly("r:rec-place-2", "m:entry-0", "m:entry-1", "r:rec-place-1")
            .inOrder()
    }

    @Test
    fun fiftyMerchantSectionedListSupportsBatchMoveCancelRemoveSectionAndPreviewWithoutPerSectionShare() {
        val merchants = LinkedHashMap<String, RulePackMerchant>()
        val merchantSections = LinkedHashMap<String, String>()
        repeat(50) { idx ->
            val n = idx + 1
            val id = "m$n"
            merchants[id] = RulePackMerchant(
                name = "第${n}家档口",
                supplyMode = if (idx % 3 == 0) "DELIVERY" else if (idx % 3 == 1) "ON_SITE" else "CAMPUS_GROUP_MEAL",
                publicIntro = "推荐语 $n",
            )
            merchantSections[id] = when {
                n <= 20 -> "一饭精选"
                n <= 40 -> "三饭精选"
                else -> "夜宵备选"
            }
        }
        val initial = baseDraft(
            id = "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
            name = "五十家分章食单",
            merchants = merchants,
            sections = listOf("一饭精选", "三饭精选", "夜宵备选"),
            merchantSections = merchantSections,
        )
        val controller = FoodListAutosaveController(initial, newScope(), saveFn = {}, debounceMillis = 10L)

        compose.setThemedContent {
            FoodListEditorScreen(
                controller = controller,
                onBack = {},
                onShareAndPublish = {},
            )
        }

        // 1. 验证章节头展示，且不存在任何“分享章节”按钮。
        scrollTo("food_list_editor_section_header_一饭精选")
        assertThat(compose.onAllNodesWithText("分享章节").fetchSemanticsNodes()).isEmpty()

        // 2. 批量移动 + 取消：在批量整理中勾选 m1、m2 移到“夜宵备选”后点击取消，原草稿必须零变化。
        compose.onNodeWithTag("food_list_editor_batch_manage").performClick()
        compose.waitForTag("food_list_editor_batch_dialog").assertIsDisplayed()
        compose.waitForTag("food_list_editor_batch_check_m_m1").performClick()
        compose.waitForTag("food_list_editor_batch_check_m_m2").performClick()
        compose.waitForTag("food_list_editor_batch_move_section").performClick()
        compose.waitForTag("food_list_editor_batch_move_target_夜宵备选").performClick()
        compose.onNodeWithTag("food_list_editor_batch_cancel").performClick()
        assertThat(controller.currentDraft.value.merchantSections["m1"]).isEqualTo("一饭精选")
        assertThat(controller.currentDraft.value.merchantSections["m2"]).isEqualTo("一饭精选")

        // 3. 批量移动 + 确认：再次勾选 m1、m2 移到“夜宵备选”并点击完成整理。
        compose.onNodeWithTag("food_list_editor_batch_manage").performClick()
        compose.waitForTag("food_list_editor_batch_check_m_m1").performClick()
        compose.waitForTag("food_list_editor_batch_check_m_m2").performClick()
        compose.waitForTag("food_list_editor_batch_move_section").performClick()
        compose.waitForTag("food_list_editor_batch_move_target_夜宵备选").performClick()
        compose.onNodeWithTag("food_list_editor_batch_apply").performClick()

        assertThat(controller.currentDraft.value.merchantSections["m1"]).isEqualTo("夜宵备选")
        assertThat(controller.currentDraft.value.merchantSections["m2"]).isEqualTo("夜宵备选")
        assertThat(controller.currentDraft.value.merchants).hasSize(50)

        // 4. 打开章节管理：重命名“三饭精选”->“三饭二楼”，再删除“夜宵备选”并显式选择移至“一饭精选”。
        scrollTo("food_list_editor_manage_sections")
        compose.onNodeWithTag("food_list_editor_manage_sections").performClick()
        compose.waitForTag("food_list_sections_dialog").assertIsDisplayed()
        compose.waitForTag("food_list_section_rename_三饭精选").performClick()
        compose.waitForTag("food_list_section_rename_input").performTextReplacement("三饭二楼")
        compose.waitForTag("food_list_section_rename_confirm").performClick()
        assertThat(controller.currentDraft.value.sections).containsExactly("一饭精选", "三饭二楼", "夜宵备选").inOrder()

        // 删除章节时，未选去向之前确认按钮必须禁用；选择目标章节后确认，50 家商家全部保留。
        compose.waitForTag("food_list_section_delete_夜宵备选").performClick()
        compose.waitForTag("food_list_section_remove_dialog").assertIsDisplayed()
        compose.onNodeWithTag("food_list_section_remove_confirm").assertIsNotEnabled()
        compose.onNodeWithTag("food_list_section_remove_dest_一饭精选").performClick()
        compose.onNodeWithTag("food_list_section_remove_confirm").assertIsEnabled()
        compose.onNodeWithTag("food_list_section_remove_confirm").performClick()
        compose.onNodeWithTag("food_list_sections_done").performClick()

        val afterRemove = controller.currentDraft.value
        assertThat(afterRemove.sections).containsExactly("一饭精选", "三饭二楼").inOrder()
        assertThat(afterRemove.merchants).hasSize(50)
        assertThat(afterRemove.merchantSections["m1"]).isEqualTo("一饭精选")
        assertThat(afterRemove.merchantSections["m50"]).isEqualTo("一饭精选")
        assertThat(afterRemove.merchantSections["m21"]).isEqualTo("三饭二楼")

        // 5. 进入读者预览：确认章节头按顺序渲染且无分章节分享入口。
        compose.onNodeWithTag("food_list_editor_preview").performClick()
        compose.waitForTag("food_list_editor_preview_dialog").assertIsDisplayed()
        scrollTo("food_list_reader_preview_section_一饭精选", "food_list_reader_preview_list")
        compose.onNodeWithTag("food_list_reader_preview_list")
            .performScrollToNode(hasTestTag("food_list_reader_preview_section_三饭二楼"))
        compose.onNodeWithTag("food_list_reader_preview_section_三饭二楼").assertIsDisplayed()
        assertThat(compose.onAllNodesWithText("分享章节").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun purePlaceEditorUiSupportsCreateSectionBatchMoveAndRemoveToUnsectioned() {
        val initial = baseDraft(
            id = "dddddddd-dddd-4ddd-8ddd-dddddddddddd",
            name = "纯场所单",
            recommendations = listOf(
                ListRecommendation(id = "p1", kind = ListRecommendation.KIND_PLACE, name = "一饭堂"),
                ListRecommendation(id = "p2", kind = ListRecommendation.KIND_PLACE, name = "二饭堂"),
                ListRecommendation(id = "p3", kind = ListRecommendation.KIND_PLACE, name = "北门奶茶街"),
            ),
        )
        val controller = FoodListAutosaveController(initial, newScope(), saveFn = {}, debounceMillis = 10L)

        compose.setThemedContent {
            FoodListEditorScreen(
                controller = controller,
                onBack = {},
                onShareAndPublish = {},
            )
        }

        // 1. 新建章节“校内”
        scrollTo("food_list_editor_manage_sections")
        compose.onNodeWithTag("food_list_editor_manage_sections").performClick()
        compose.waitForTag("food_list_sections_new_input").performTextInput("校内")
        compose.waitForTag("food_list_sections_create_button").performClick()
        compose.waitForTag("food_list_sections_done").performClick()
        assertThat(controller.currentDraft.value.sections).containsExactly("校内")

        // 2. 批量移入 p1、p2 到“校内”
        compose.onNodeWithTag("food_list_editor_batch_manage").performClick()
        compose.waitForTag("food_list_editor_batch_check_r_p1").performClick()
        compose.waitForTag("food_list_editor_batch_check_r_p2").performClick()
        compose.waitForTag("food_list_editor_batch_move_section").performClick()
        compose.waitForTag("food_list_editor_batch_move_target_校内").performClick()
        compose.onNodeWithTag("food_list_editor_batch_apply").performClick()

        assertThat(controller.currentDraft.value.recommendationSections)
            .containsExactly("p1", "校内", "p2", "校内")
        scrollTo("food_list_editor_section_header_校内")
        scrollTo("food_list_editor_section_header_unsectioned")

        // 3. 删除“校内”并显式移至未分组，3 条纯场所推荐全部保留。
        scrollTo("food_list_editor_manage_sections")
        compose.onNodeWithTag("food_list_editor_manage_sections").performClick()
        compose.waitForTag("food_list_section_delete_校内").performClick()
        compose.waitForTag("food_list_section_remove_dest_unsectioned").performClick()
        compose.waitForTag("food_list_section_remove_confirm").performClick()
        compose.waitForTag("food_list_sections_done").performClick()

        val finalDraft = controller.currentDraft.value
        assertThat(finalDraft.sections).isEmpty()
        assertThat(finalDraft.recommendationSections).isEmpty()
        assertThat(finalDraft.recommendations.map { it.id }).containsExactly("p1", "p2", "p3").inOrder()
    }
}
