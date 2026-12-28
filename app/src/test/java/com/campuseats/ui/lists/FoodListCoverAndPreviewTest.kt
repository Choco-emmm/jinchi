package com.campuseats.ui.lists

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.campuseats.R
import com.campuseats.campus.SCOPE_REGION
import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.RulePackChannel
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class FoodListCoverAndPreviewTest {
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

    private fun contrastRatio(foreground: Color, background: Color): Float {
        val l1 = max(foreground.luminance(), background.luminance())
        val l2 = min(foreground.luminance(), background.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    @Test
    fun autoMetadataIsDeterministicAndReusesCategoriesAndRecommendationKinds() {
        val draft = CampusListDraft(
            id = "00000000-0000-0000-0000-000000000001",
            name = "",
            author = "自由基",
            note = "",
            scopeKind = SCOPE_REGION,
            region = REGION_GZ_UNIVERSITY_TOWN,
            merchants = mapOf(
                "m1" to RulePackMerchant(
                    name = "三饭二楼",
                    supplyMode = "PLACE",
                    entryKind = ENTRY_KIND_PLACE,
                    placeKind = PlaceKind.CANTEEN.code,
                ),
                "m2" to RulePackMerchant(
                    name = "妈妈的味道",
                    supplyMode = "CAMPUS_GROUP_MEAL",
                ),
            ),
            recommendations = listOf(
                ListRecommendation(id = "r1", kind = ListRecommendation.KIND_ITEM, name = "泰式打抛饭"),
                ListRecommendation(id = "r2", kind = ListRecommendation.KIND_PLACE, name = "北门奶茶站"),
            ),
        )

        val first = FoodListAutoMetadata.generate(draft)
        val second = FoodListAutoMetadata.generate(draft)
        assertThat(second).isEqualTo(first)
        assertThat(first.categories).containsExactly("食堂", "校园团餐", "单品", "场所").inOrder()
        assertThat(first.defaultCoverTheme).isEqualTo(FoodListCoverTheme.MENU_CHALKBOARD)
        assertThat(first.suggestedTitle).isEqualTo("广州大学城食堂精选")
    }

    @Test
    fun manualTitleAndCoverCustomizationsSurviveReopenAndAddingEntries() {
        val draftsDir = tempFolder.newFolder("c04-drafts")
        val store = CampusListDraftStore(draftsDir)

        val initial = CampusListDraft(
            id = "11111111-1111-1111-1111-111111111111",
            name = "我亲手起的标题",
            author = "阿梨",
            note = "手工简介",
            merchants = emptyMap(),
            titleCustomized = true,
            cover = ListCover(
                kind = ListCover.KIND_ILLUSTRATION,
                illustration = FoodListCoverTheme.WRAPPING_PAPER,
            ),
            coverCustomized = true,
        )

        runBlocking {
            store.save(initial)
            // 添加一条食堂商家，若未保护手动标志，默认会切到 MENU_CHALKBOARD 并改写标题。
            store.addLocalMerchant(
                draftId = initial.id,
                localMerchantId = "m-canteen",
                merchant = RulePackMerchant(
                    name = "一饭堂",
                    supplyMode = "PLACE",
                    entryKind = ENTRY_KIND_PLACE,
                    placeKind = PlaceKind.CANTEEN.code,
                ),
                nowEpochMillis = 1_760_000_000_000L,
            )
            val reopened = store.list().single()
            val afterAuto = FoodListAutoMetadata.applyIfUnset(reopened)
            assertThat(afterAuto.name).isEqualTo("我亲手起的标题")
            assertThat(afterAuto.titleCustomized).isTrue()
            assertThat(afterAuto.cover?.illustration).isEqualTo(FoodListCoverTheme.WRAPPING_PAPER)
            assertThat(afterAuto.coverCustomized).isTrue()
        }

        // 未手动锁定时，允许自动更新标题和默认封面。
        val unlocked = CampusListDraft(
            id = "22222222-2222-2222-2222-222222222222",
            name = "",
            author = "阿梨",
            note = "",
            merchants = mapOf(
                "m1" to RulePackMerchant(
                    name = "老王饺子",
                    supplyMode = "DELIVERY",
                ),
                "m2" to RulePackMerchant(
                    name = "青禾轻食",
                    supplyMode = "DELIVERY",
                ),
            ),
            titleCustomized = false,
            coverCustomized = false,
        )
        val populated = FoodListAutoMetadata.applyIfUnset(unlocked)
        assertThat(populated.name).isEqualTo("老王饺子等 2 项")
        assertThat(populated.cover?.illustration).isEqualTo(FoodListCoverTheme.RETRO_POSTER)
        assertThat(populated.titleCustomized).isFalse()
        assertThat(populated.coverCustomized).isFalse()
    }

    @Test
    fun allFiveThemesHaveStableCodesCycleCleanlyAndKeepStrongContrastInLightAndDark() {
        assertThat(FoodListCoverTheme.all).containsExactly(
            "STICKER_COLLAGE",
            "MENU_CHALKBOARD",
            "RETRO_POSTER",
            "WRAPPING_PAPER",
            "JUBAO_THEME",
        ).inOrder()

        var theme = FoodListCoverTheme.STICKER_COLLAGE
        val visited = mutableListOf(theme)
        repeat(5) {
            theme = FoodListCoverTheme.next(theme)
            visited += theme
        }
        assertThat(visited.last()).isEqualTo(FoodListCoverTheme.STICKER_COLLAGE)
        assertThat(visited.dropLast(1)).containsExactlyElementsIn(FoodListCoverTheme.all).inOrder()

        FoodListCoverTheme.all.forEach { code ->
            listOf(false, true).forEach { dark ->
                val palette = coverPaletteFor(code, dark)
                assertThat(contrastRatio(palette.content, palette.background)).isAtLeast(4.5f)
                assertThat(contrastRatio(palette.badgeContent, palette.badgeBackground)).isAtLeast(4.5f)
            }
        }
    }

    @Test
    fun readerPreviewStrictlyStripsPrivateRemarksContactsGroupBindingsAndUnselectedRecords() {
        val draft = CampusListDraft(
            id = "33333333-3333-3333-3333-333333333333",
            name = "隐私隔离测试单",
            author = "自由基",
            note = "这是公开简介",
            merchants = linkedMapOf(
                "keep" to RulePackMerchant(
                    name = "公开可见店",
                    supplyMode = "CAMPUS_GROUP_MEAL",
                    canteen = "三饭",
                    floor = "二楼",
                    publicIntro = "公开推荐语",
                    ruleNote = "SECRET_RULE_NOTE_DO_NOT_LEAK",
                    contacts = listOf(
                        RulePackContact(
                            wechatId = "SECRET_WX_12345",
                            phone = "13800138000",
                            qrBase64 = "SECRET_QR_BASE64",
                            joinInstructions = "SECRET_JOIN_NOTE",
                        ),
                    ),
                    channels = listOf(
                        RulePackChannel(
                            platform = ChannelPlatform.WECHAT_GROUP,
                            label = "SECRET_GROUP_LABEL",
                            rawTarget = "SECRET_GROUP_ID_999",
                        ),
                    ),
                    groupTemplates = listOf(
                        GroupRuleTemplate(referenceName = "SECRET_TEMPLATE_NAME"),
                    ),
                    messageAccess = MessageAccessAdvice(
                        options = listOf("NO_MUTE_ALL"),
                        note = "SECRET_ACCESS_NOTE",
                    ),
                    placeId = "SECRET_PLACE_ID",
                    parentCanteenId = "SECRET_CANTEEN_ID",
                    recommendedDish = RecommendedDish(name = "打抛饭", price = "12元"),
                ),
                "drop" to RulePackMerchant(
                    name = "未选中的私密商家",
                    supplyMode = "DELIVERY",
                    publicIntro = "UNSELECTED_MERCHANT_INTRO",
                ),
            ),
            recommendations = listOf(
                ListRecommendation(
                    id = "rec-keep",
                    kind = ListRecommendation.KIND_ITEM,
                    name = "手打柠檬茶",
                    merchantName = "冰室小站",
                    priceText = "9元",
                    reason = "三分糖好喝",
                    sourceMenuItemId = "SECRET_MENU_ID",
                    sourcePlaceId = "SECRET_SOURCE_PLACE_ID",
                ),
                ListRecommendation(
                    id = "rec-drop",
                    kind = ListRecommendation.KIND_ITEM,
                    name = "未选中单品",
                ),
            ),
        )

        val preview = buildReaderPreviewModel(
            draft = draft,
            selectedMerchantKeys = setOf("keep"),
            selectedRecommendationIds = setOf("rec-keep"),
        )
        assertThat(preview.merchants.map { it.name }).containsExactly("公开可见店")
        assertThat(preview.recommendations.map { it.name }).containsExactly("手打柠檬茶")

        val dumped = preview.toString()
        listOf(
            "SECRET_RULE_NOTE_DO_NOT_LEAK",
            "SECRET_WX_12345",
            "13800138000",
            "SECRET_QR_BASE64",
            "SECRET_JOIN_NOTE",
            "SECRET_GROUP_LABEL",
            "SECRET_GROUP_ID_999",
            "SECRET_TEMPLATE_NAME",
            "SECRET_ACCESS_NOTE",
            "SECRET_PLACE_ID",
            "SECRET_CANTEEN_ID",
            "SECRET_MENU_ID",
            "SECRET_SOURCE_PLACE_ID",
            "未选中的私密商家",
            "未选中单品",
        ).forEach { forbidden ->
            assertThat(dumped).doesNotContain(forbidden)
        }
    }

    @Test
    fun cycleCoverAndVisualPickerUpdateDraftAndMarkCustomized() {
        val scope = newScope()
        val initial = CampusListDraft(
            id = "44444444-4444-4444-4444-444444444444",
            name = "短食单",
            author = "自由基",
            note = "午饭常吃",
            merchants = mapOf(
                "m1" to RulePackMerchant(name = "泰岛蛋", supplyMode = "CAMPUS_GROUP_MEAL"),
            ),
            titleCustomized = true,
            cover = ListCover(
                kind = ListCover.KIND_ILLUSTRATION,
                illustration = FoodListCoverTheme.STICKER_COLLAGE,
            ),
            coverCustomized = false,
        )
        val controller = FoodListAutosaveController(initial, scope, saveFn = {}, debounceMillis = 10L)

        compose.setContent {
            CampusEatsTheme(darkTheme = false) {
                FoodListEditorScreen(
                    controller = controller,
                    onBack = {},
                    onShareAndPublish = {},
                )
            }
        }

        // 点“换一张”从 STICKER_COLLAGE 切换到 MENU_CHALKBOARD 并锁定 coverCustomized。
        compose.waitForTag("food_list_cover_cycle").performClick()
        compose.waitForCondition("cover cycled") {
            controller.currentDraft.value.cover?.illustration == FoodListCoverTheme.MENU_CHALKBOARD &&
                controller.currentDraft.value.coverCustomized
        }

        // 打开可视化封面选择器，选择 JUBAO_THEME。
        compose.waitForTag("food_list_cover_picker_button").performClick()
        compose.waitForTag("food_list_cover_picker_sheet").assertIsDisplayed()
        compose.waitForTag("food_list_cover_option_${FoodListCoverTheme.JUBAO_THEME}").performClick()
        compose.waitForTag("food_list_cover_picker_done").performClick()
        assertThat(controller.currentDraft.value.cover?.illustration).isEqualTo(FoodListCoverTheme.JUBAO_THEME)
        assertThat(controller.currentDraft.value.coverCustomized).isTrue()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h740dp")
    fun longTitleAndZeroMerchantListRenderCleanlyAt320dpLargeFontDarkTheme() {
        val longTitleDraft = CampusListDraft(
            id = "55555555-5555-5555-5555-555555555555",
            name = "这是一个超级无敌长的大学城三饭二楼与贝岗村夜宵散步指南合集",
            author = "自由基",
            note = "零商家空列表也能在窄屏大字号深色模式下正常预览。",
            merchants = emptyMap(),
            titleCustomized = true,
            cover = ListCover(
                kind = ListCover.KIND_ILLUSTRATION,
                illustration = FoodListCoverTheme.RETRO_POSTER,
            ),
            coverCustomized = true,
        )

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.4f)) {
                CampusEatsTheme(darkTheme = true) {
                    FoodListReaderPreviewScreen(
                        draft = longTitleDraft,
                        onExit = {},
                    )
                }
            }
        }

        compose.waitForTag("food_list_cover_card").assertIsDisplayed()
        compose.waitForTag("food_list_cover_title").assertIsDisplayed()
        compose.waitForTag("food_list_reader_preview_list")
            .performScrollToNode(hasTestTag("food_list_reader_preview_empty"))
        compose.onNodeWithTag("food_list_reader_preview_empty").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h800dp")
    fun fiftyMerchantListKeepsScrollPositionWhenExitingReaderPreview() {
        val scope = newScope()
        val merchants = LinkedHashMap<String, RulePackMerchant>()
        repeat(50) { index ->
            val num = index + 1
            merchants["m$num"] = RulePackMerchant(
                name = "第${num}家食堂档口",
                supplyMode = if (index % 2 == 0) "CAMPUS_GROUP_MEAL" else "DELIVERY",
                publicIntro = "公开推荐第${num}条",
                ruleNote = "PRIVATE_REMARK_$num",
            )
        }
        val draft = CampusListDraft(
            id = "66666666-6666-6666-6666-666666666666",
            name = "五十家食单压测",
            author = "自由基",
            note = "滚动位置保持验证",
            merchants = merchants,
            titleCustomized = true,
        )
        val controller = FoodListAutosaveController(draft, scope, saveFn = {}, debounceMillis = 10L)

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.4f)) {
                CampusEatsTheme(darkTheme = false) {
                    FoodListEditorScreen(
                        controller = controller,
                        onBack = {},
                        onShareAndPublish = {},
                    )
                }
            }
        }

        // 先滚动到第 40 家商家附近。
        compose.waitForTag("food_list_editor_list")
            .performScrollToNode(hasTestTag("food_list_editor_merchant_m40"))
        compose.onNodeWithTag("food_list_editor_merchant_m40").assertIsDisplayed()

        // 进入读者预览，验证私密备注被剔除且能看到公开内容。
        compose.onNodeWithTag("food_list_editor_preview").performClick()
        compose.waitForTag("food_list_editor_preview_dialog").assertIsDisplayed()
        compose.onNodeWithText("PRIVATE_REMARK_1").assertDoesNotExist()

        // 退出预览后，编辑器仍然停留在第 40 家商家位置。
        compose.onNodeWithTag("food_list_editor_preview_close").performClick()
        compose.onNodeWithTag("food_list_editor_merchant_m40").assertIsDisplayed()
    }

    @Test
    fun jubaoThemeSelectionDoesNotOverwriteNonJubaoPickerThumbnails() {
        val draft = CampusListDraft(
            id = "77777777-7777-7777-7777-777777777777",
            name = "牛肉面食单",
            author = "自由基",
            note = "回归测试",
            merchants = mapOf(
                "m1" to RulePackMerchant(
                    name = "老王牛肉面",
                    recommendedDish = RecommendedDish(name = "红烧牛肉面"),
                    supplyMode = "DELIVERY",
                ),
            ),
            titleCustomized = true,
            cover = ListCover(
                kind = ListCover.KIND_ILLUSTRATION,
                illustration = FoodListCoverTheme.JUBAO_THEME,
            ),
            coverCustomized = true,
        )

        var entryDrawables: List<Int> = emptyList()
        var jubaoDrawables: List<Int> = emptyList()

        compose.setContent {
            CampusEatsTheme(darkTheme = false) {
                entryDrawables = rememberFoodEntryCoverDrawables(draft)
                jubaoDrawables = rememberCoverDrawables(draft, FoodListCoverTheme.JUBAO_THEME)
            }
        }

        compose.waitForCondition("cover drawables resolved") {
            entryDrawables.isNotEmpty() && jubaoDrawables.isNotEmpty()
        }
        assertThat(jubaoDrawables.first()).isEqualTo(R.drawable.jubao_pick)
        assertThat(entryDrawables.first()).isNotEqualTo(R.drawable.jubao_pick)
        assertThat(
            resolveCoverPickerThumbnail(FoodListCoverTheme.JUBAO_THEME, entryDrawables),
        ).isEqualTo(R.drawable.jubao_pick)
        (FoodListCoverTheme.all - FoodListCoverTheme.JUBAO_THEME).forEach { code ->
            val thumb = resolveCoverPickerThumbnail(code, entryDrawables)
            assertThat(thumb).isEqualTo(entryDrawables.first())
            assertThat(thumb).isNotEqualTo(R.drawable.jubao_pick)
        }
    }
}
