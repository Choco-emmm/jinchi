package com.campuseats.ui.merchant

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.GroupListDecision
import com.campuseats.capture.GroupListImportService
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.AppContainer
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionSupport
import com.campuseats.notify.ActiveNotificationSourceItem
import com.campuseats.parser.KeywordCategoryOverrides
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.GroupListSourceDraft
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForTag
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantDetailCrossGroupReuseUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private var hasAccess = false
    private lateinit var database: CampusEatsDatabase
    private lateinit var container: AppContainer
    private val globalKeywords = StoredKeywordList(
        open = listOf("开团", "被排除开团"),
        stop = listOf("截单"),
        block = listOf("广告"),
    )
    private lateinit var merchantAId: String
    private lateinit var merchantBId: String
    private lateinit var templateA: PublicGroupTemplateEntity
    private lateinit var templateB: PublicGroupTemplateEntity

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = TestFixtures.newTestDataStore(tempFolder.newFolder("cross_group_ui_prefs"), prefsScope)
        val prefsRepo = UserPreferencesRepository(dataStore)
        container = AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = database,
            preferencesRepository = prefsRepo,
            externalLaunchPort = FakeExternalLaunchPort(),
            notificationGateway = object : com.campuseats.notify.NotificationGateway by com.campuseats.notify.NoOpNotificationGateway {
                override fun isPermissionGranted() = hasAccess
            },
            activeNotificationSource = object : com.campuseats.notify.ActiveNotificationSource {
                override suspend fun activeSessions() = listOf(
                    com.campuseats.notify.ActiveNotificationSourceItem("老张轻食八群", "微信", 1_760_000_000_000L),
                )
            },
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope

        runBlocking {
            prefsRepo.setGlobalKeywords(LocalKeywordCategory.OPEN, globalKeywords.open)
            prefsRepo.setGlobalKeywords(LocalKeywordCategory.STOP, globalKeywords.stop)
            prefsRepo.setGlobalKeywords(LocalKeywordCategory.BLOCK, globalKeywords.block)
            merchantAId = container.merchantRepository.createMerchant(
                MerchantDraft(
                    id = "merchant-a",
                    name = "老张轻食",
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    channels = emptyList(),
                ),
            ).merchant.id
            merchantBId = container.merchantRepository.createMerchant(
                MerchantDraft(
                    id = "merchant-b",
                    name = "老李沙拉",
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    channels = emptyList(),
                ),
            ).merchant.id
            templateA = PublicGroupTemplateEntity(
                id = "tpl-a-1",
                merchantId = merchantAId,
                referenceName = "老张轻食一群",
                referenceKey = "老张轻食一群",
                triggerAtAll = true,
                triggerAttachments = listOf(TriggerAttachmentKind.MINI_PROGRAM.name, TriggerAttachmentKind.IMAGE.name),
                triggerKeywords = listOf("秘制出锅", "被排除开团"),
                keywordList = StoredKeywordList(
                    open = listOf("秘制出锅", "被排除开团"),
                    stop = listOf("今日售罄"),
                    block = listOf("集赞抽奖"),
                    followsGlobal = emptySet(),
                ),
            )
            templateB = PublicGroupTemplateEntity(
                id = "tpl-b-1",
                merchantId = merchantBId,
                referenceName = "老李沙拉二群",
                referenceKey = "老李沙拉二群",
                triggerAtAll = false,
                triggerAttachments = emptyList(),
                triggerKeywords = listOf("他店专属"),
                keywordList = StoredKeywordList(open = listOf("他店专属"), followsGlobal = emptySet()),
            )
            database.publicGroupTemplateDao().upsertAll(listOf(templateA, templateB))
        }
    }

    private fun showLateGroup() {
        hasAccess = true
        val shops = runBlocking { container.merchantRepository.observeMerchants().first() }
        val prefs = runBlocking { container.preferencesRepository.observePreferences().first() }
        composeRule.setThemedContent {
            val sources by container.watchSourceRepository.observeAll().collectAsState(initial = emptyList())
            com.campuseats.ui.settings.LaterGroupLink(container, shops, sources, emptyList(), prefs) { }
        }
        composeRule.waitForTag("later_group_link")
    }

    @Test
    fun singleSafeRuleCanBeAppliedFromTheCard() {
        runBlocking {
            database.publicGroupTemplateDao().upsertAll(listOf(templateA.copy(
                triggerAtAll = false, triggerAttachments = emptyList(), triggerKeywords = emptyList(),
                keywordList = StoredKeywordList(stop = listOf("本日已售完"), followsGlobal = emptySet()),
            )))
        }
        showLateGroup()
        composeRule.waitForTag("later_link_apply").performClick()
        composeRule.waitUntil(5000) { runBlocking { container.watchSourceRepository.observeAll().first().isNotEmpty() } }
        val source = runBlocking { container.watchSourceRepository.observeAll().first().single() }
        assertThat(source.sourceName).isEqualTo("老张轻食八群")
        assertThat(source.keywordList.stop).contains("本日已售完")
    }

    private fun reviewLateGroup() {
        showLateGroup()
        composeRule.onNodeWithText("核对关联").performClick()
        composeRule.waitForTag("group_rule_${merchantAId}_confirm_expand").performScrollTo().performClick()
    }

    @Test
    fun laterGroupUsesOwnChatAndLocalRulesAfterConfirmation() {
        reviewLateGroup()
        composeRule.onNodeWithTag("group_link_confirm").performClick()
        composeRule.waitUntil(5000) { runBlocking { container.watchSourceRepository.observeAll().first().isNotEmpty() } }
        val source = runBlocking { container.watchSourceRepository.observeAll().first().single() }
        assertThat(source.sourceName).isEqualTo("老张轻食八群")
        assertThat(source.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(source.keywordList.open).contains("秘制出锅")
    }

    @Test
    fun revocationBeforeConfirmRejectsLateGroup() {
        reviewLateGroup()
        hasAccess = false
        composeRule.onNodeWithTag("group_link_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("later_group_link").assertDoesNotExist()
        assertThat(runBlocking { container.watchSourceRepository.observeAll().first() }).isEmpty()
    }

    @Test
    fun unjoinedUser_canSkipAndResumeOnReenter_withoutCreatingBinding() {
        var visitVersion by mutableIntStateOf(0)
        var wizardOpened = 0
        var screenshotOpened = 0

        composeRule.setThemedContent {
            val profile by container.merchantRepository.observeMerchant(merchantAId).collectAsState(initial = null)
            val sources by container.watchSourceRepository.observeAll().collectAsState(initial = emptyList())
            val templates by container.watchSourceRepository.observePublicGroupTemplates(merchantAId)
                .collectAsState(initial = emptyList())
            key(visitVersion) {
                MerchantDetailScreen(
                    profile = profile,
                    onBack = {},
                    onEdit = {},
                    onUpdateStance = {},
                    onToggleArchive = {},
                    onSoftDelete = {},
                    onLaunchChannel = {},
                    onLaunchNoteUrl = {},
                    watchSources = sources.filter { it.merchantId == merchantAId },
                    publicTemplates = templates + templateB,
                    globalKeywords = globalKeywords,
                    onOpenNotificationWizard = { wizardOpened++ },
                    onOpenGroupListImport = { screenshotOpened++ },
                )
            }
        }

        composeRule.waitForTag("merchant_detail_tab_notes").performScrollTo().performClick()
        composeRule.waitForTag("detail_reference_rules_card")
        composeRule.onNodeWithText("老张轻食一群").performScrollTo().assertIsDisplayed()
        // Other merchant's template must never appear on current merchant's detail screen.
        composeRule.onNodeWithText("老李沙拉二群").assertDoesNotExist()
        composeRule.onNodeWithText("开团词：秘制出锅、被排除开团", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("停接词：今日售罄", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("屏蔽词：集赞抽奖", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("@所有人：开启", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("附件条件：小程序、图片", substring = true).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("detail_bind_from_notifications").performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_bind_from_screenshot").performScrollTo().performClick()
        assertThat(wizardOpened).isEqualTo(1)
        assertThat(screenshotOpened).isEqualTo(1)

        // Skip while not yet in a group: no WatchSource created.
        composeRule.onNodeWithTag("detail_skip_template_bind").performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_reference_rules_skipped_hint").assertIsDisplayed()
        assertThat(runBlocking { container.watchSourceRepository.observeAll().first() }).isEmpty()

        // Re-entering MerchantDetailScreen resumes full card so user can continue.
        composeRule.runOnUiThread { visitVersion++ }
        composeRule.waitForIdle()
        composeRule.waitForTag("merchant_detail_tab_notes").performScrollTo().performClick()
        composeRule.onNodeWithText("老张轻食一群").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_bind_manual_with_template").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun manualBindFromMerchantDetail_previewsAllFields_requiresExpansionConfirm_andBindsGroupEight() {
        composeRule.setThemedContent {
            val scope = rememberCoroutineScope()
            val coordinator = rememberWatchSourceBindingCoordinator(container.watchSourceRepository, scope, onMessage = {})
            val profile by container.merchantRepository.observeMerchant(merchantAId).collectAsState(initial = null)
            val sources by container.watchSourceRepository.observeAll().collectAsState(initial = emptyList())
            val templates by container.watchSourceRepository.observePublicGroupTemplates(merchantAId)
                .collectAsState(initial = emptyList())
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                watchSources = sources.filter { it.merchantId == merchantAId },
                publicTemplates = templates + templateB,
                globalKeywords = globalKeywords,
                onAddWatchSourceWithTemplate = { mid, name, type, kw, pts, tplId, confirmExpand ->
                    coordinator.addSource(
                        merchantId = mid,
                        name = name,
                        type = type,
                        keywordList = kw,
                        pickupPointIds = pts,
                        publicTemplateId = tplId,
                        confirmTriggerExpansion = confirmExpand,
                    )
                },
            )
        }

        composeRule.waitForTag("merchant_detail_tab_notes").performScrollTo().performClick()
        composeRule.waitForTag("detail_bind_manual_with_template")
        composeRule.onNodeWithTag("detail_bind_manual_with_template").performScrollTo().performClick()
        composeRule.waitForTag("detail_source_name_input")
        composeRule.onNodeWithTag("detail_source_name_input").performTextInput("老张轻食八群")

        composeRule.onNodeWithTag("detail_source_add_template_preview").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_source_add_template_select").performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_source_add_template_option_tpl-b-1").assertDoesNotExist()
        composeRule.onNodeWithTag("detail_source_add_template_option_tpl-a-1").performClick()

        composeRule.onNodeWithTag("detail_source_add_template_preview").performScrollTo().assertIsDisplayed()
        val addPreview = hasAnyAncestor(hasTestTag("detail_source_add_template_preview"))
        composeRule.onNode(addPreview and hasText("开团词：秘制出锅、被排除开团", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(addPreview and hasText("停接词：今日售罄", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(addPreview and hasText("屏蔽词：集赞抽奖", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(addPreview and hasText("@所有人：开启", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(addPreview and hasText("附件条件：小程序、图片", substring = true)).performScrollTo().assertIsDisplayed()

        // Confirm without checking trigger expansion must fail and write nothing.
        // The required checkbox and validation error must be visible without manual scrolling.
        composeRule.onNodeWithTag("detail_source_add_template_confirm_expand").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_source_add_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_source_add_error").assertIsDisplayed()
        assertThat(runBlocking { container.watchSourceRepository.observeAll().first() }).isEmpty()

        // Check confirmation and submit.
        composeRule.onNodeWithTag("detail_source_add_template_confirm_expand").performClick()
        composeRule.onNodeWithTag("detail_source_add_confirm").performClick()
        composeRule.waitForIdle()

        val saved = runBlocking { container.watchSourceRepository.listForMerchant(merchantAId) }
        assertThat(saved).hasSize(1)
        val groupEight = saved.single()
        assertThat(groupEight.sourceName).isEqualTo("老张轻食八群")
        assertThat(groupEight.parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(groupEight.triggerMode).isEqualTo(TriggerMode.CONDITIONAL)
        assertThat(groupEight.triggerAtAll).isTrue()
        assertThat(groupEight.triggerAttachments).containsExactly(
            TriggerAttachmentKind.MINI_PROGRAM,
            TriggerAttachmentKind.IMAGE,
        )
        assertThat(groupEight.keywordList.open).contains("秘制出锅")
        assertThat(groupEight.keywordList.stop).contains("今日售罄")
        assertThat(groupEight.keywordList.block).contains("集赞抽奖")
    }

    @Test
    fun manageGroupFromChannels_canCorrectOneNameWithoutEditingOtherSource() {
        val profile = runBlocking { container.merchantRepository.observeMerchant(merchantAId).first() }
        val groups = runBlocking {
            listOf("八群", "九群").map { name ->
                container.watchSourceRepository.save(
                    merchantId = merchantAId,
                    sourceName = name,
                    sourceType = WatchSourceType.GROUP_CHAT,
                )
            }
        }
        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                watchSources = groups,
                publicTemplates = listOf(templateA),
                groupLinkSlot = { _, _, _, manage ->
                    androidx.compose.material3.TextButton(onClick = manage) {
                        androidx.compose.material3.Text("维护群关联")
                    }
                },
            )
        }
        composeRule.waitForTag("merchant_detail_tab_channels").performScrollTo().performClick()
        composeRule.onNodeWithText("维护群关联").performScrollTo().performClick()
        composeRule.waitForTag("detail_correct_source_${groups.last().id}").performScrollTo().performClick()
        composeRule.waitForTag("detail_source_edit_dialog")
        composeRule.waitForTag("detail_source_edit_name_input").assertTextContains("九群")
        assertThat(runBlocking { container.watchSourceRepository.listForMerchant(merchantAId) }).hasSize(2)
    }

    @Test
    fun existingBoundGroup_applyTemplate_previewsPreservedSettings_requiresConfirm_andStaysIdempotent() {
        val groupEight = runBlocking {
            val saved = container.watchSourceRepository.save(
                merchantId = merchantAId,
                sourceName = "老张轻食八群",
                sourceType = WatchSourceType.GROUP_CHAT,
                triggerMode = TriggerMode.CONDITIONAL,
                triggerAtAll = false,
                triggerSenders = listOf("八群团长"),
                parseMode = ParseMode.AI_ENHANCED,
            )
            container.watchSourceRepository.updateKeywordList(
                saved.id,
                saved.keywordList.copy(
                    open = listOf("开团"),
                    globalExclusions = KeywordCategoryOverrides(open = listOf("被排除开团")),
                ),
            )
            container.watchSourceRepository.listForMerchant(merchantAId).single()
        }

        composeRule.setThemedContent {
            val scope = rememberCoroutineScope()
            val coordinator = rememberWatchSourceBindingCoordinator(container.watchSourceRepository, scope, onMessage = {})
            val profile by container.merchantRepository.observeMerchant(merchantAId).collectAsState(initial = null)
            val sources by container.watchSourceRepository.observeAll().collectAsState(initial = emptyList())
            val templates by container.watchSourceRepository.observePublicGroupTemplates(merchantAId)
                .collectAsState(initial = emptyList())
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                watchSources = sources.filter { it.merchantId == merchantAId },
                publicTemplates = templates + templateB,
                globalKeywords = globalKeywords,
                onApplyPublicTemplate = { sourceId, templateId, confirmExpand ->
                    coordinator.applyPublicTemplate(sourceId, templateId, globalKeywords, confirmExpand)
                },
            )
        }

        composeRule.waitForTag("merchant_detail_tab_notes").performScrollTo().performClick()
        composeRule.waitForTag("detail_apply_template_existing")
        composeRule.onNodeWithTag("detail_apply_template_existing").performScrollTo().performClick()
        composeRule.waitForTag("apply_template_dialog")

        // Verify all 5 rule dimensions + preserved exclusions/senders/parseMode are previewed.
        composeRule.onNodeWithTag("apply_template_option_tpl-b-1").assertDoesNotExist()
        val applyPreview = hasAnyAncestor(hasTestTag("apply_template_preview"))
        composeRule.onNode(applyPreview and hasText("开团词：秘制出锅、被排除开团", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(applyPreview and hasText("停接词：今日售罄", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(applyPreview and hasText("屏蔽词：集赞抽奖", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(applyPreview and hasText("@所有人：开启", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(applyPreview and hasText("附件条件：小程序、图片", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(applyPreview and hasText("已保留明确排除词：被排除开团", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(applyPreview and hasText("保留本群发送人限制：八群团长", substring = true)).performScrollTo().assertIsDisplayed()
        composeRule.onNode(applyPreview and hasText("保留原有识别模式（智能增强）", substring = true)).performScrollTo().assertIsDisplayed()

        // Confirm without checking trigger expansion is rejected; error and checkbox stay visible without scrolling.
        composeRule.onNodeWithTag("apply_template_confirm_expand").assertIsDisplayed()
        composeRule.onNodeWithTag("apply_template_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("apply_template_error").assertIsDisplayed()
        val before = runBlocking { container.watchSourceRepository.listForMerchant(merchantAId).single() }
        assertThat(before.keywordList.open).containsExactly("开团")
        assertThat(before.triggerAtAll).isFalse()

        // Confirm after checking expansion.
        composeRule.onNodeWithTag("apply_template_confirm_expand").performClick()
        composeRule.onNodeWithTag("apply_template_confirm").performClick()
        composeRule.waitForIdle()

        val after = runBlocking { container.watchSourceRepository.listForMerchant(merchantAId).single() }
        assertThat(after.id).isEqualTo(groupEight.id)
        assertThat(after.keywordList.open).containsExactly("开团", "秘制出锅").inOrder()
        assertThat(after.keywordList.open).doesNotContain("被排除开团")
        assertThat(after.keywordList.stop).contains("今日售罄")
        assertThat(after.keywordList.block).contains("集赞抽奖")
        assertThat(after.triggerAtAll).isTrue()
        assertThat(after.triggerAttachments).containsExactly(
            TriggerAttachmentKind.MINI_PROGRAM,
            TriggerAttachmentKind.IMAGE,
        )
        assertThat(after.triggerSenders).containsExactly("八群团长")
        assertThat(after.parseMode).isEqualTo(ParseMode.AI_ENHANCED)
    }

    @Test
    fun defaultsRequireSingleMatchingRuleAndNeverBorrowFromOtherMerchant() {
        assertThat(defaultGroupTemplateId(merchantAId, listOf(templateB))).isNull()
        assertThat(defaultGroupTemplateId(merchantAId, listOf(templateA, templateB))).isEqualTo(templateA.id)
        assertThat(defaultGroupTemplateId(merchantAId, listOf(templateA, templateA.copy(id = "other")))).isNull()
        assertThat(defaultGroupTemplateId(null, listOf(templateA))).isNull()
        val choices = listOf(templateA, templateA.copy(id = "other"))
        assertThat(needsRuleChoice(null, merchantAId, choices)).isTrue()
        assertThat(needsRuleChoice(GroupTemplateChoice(null), merchantAId, choices)).isFalse()
        assertThat(GroupTemplateChoice(null).resolveFor(merchantAId, listOf(templateA))).isNull()
    }

    @Test
    fun notificationWizard_decliningOneDefaultDoesNotAffectOtherGroups() {
        val drafts = mutableListOf<GroupListSourceDraft>()
        val merchants = runBlocking { container.merchantRepository.observeMerchants().first() }
        composeRule.setThemedContent {
            NotificationSourceWizardDialog(
                candidates = listOf("八群", "九群").map { ActiveNotificationSourceItem(it, "微信", 1_760_000_000_000L) },
                merchants = merchants,
                publicTemplates = mapOf(merchantAId to listOf(templateA)),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onQuickCreateMerchant = null,
                onConfirm = { drafts.addAll(it) },
                onDismiss = {},
                onOpenScreenshotImport = {},
                scopedMerchantId = merchantAId,
                globalKeywords = globalKeywords,
            )
        }
        fun click(tag: String) = composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        click("wizard_row_0")
        click("wizard_template_0_select")
        composeRule.onNodeWithTag("wizard_template_0_option_none").performClick()
        click("wizard_row_1")
        composeRule.onNodeWithTag("wizard_template_0_preview").assertDoesNotExist()
        click("wizard_template_1_confirm_expand")
        composeRule.onNodeWithTag("wizard_confirm").performClick()
        composeRule.waitForIdle()
        assertThat(drafts.single { it.sourceName == "八群" }.publicTemplateId).isNull()
        assertThat(drafts.single { it.sourceName == "九群" }.publicTemplateId).isEqualTo(templateA.id)
    }

    @Test
    fun notificationWizard_scopedToMerchant_previewsAllFields_andRequiresExpansionConfirm() {
        val drafts = mutableListOf<GroupListSourceDraft>()
        val merchants = runBlocking { container.merchantRepository.observeMerchants().first() }

        composeRule.setThemedContent {
            NotificationSourceWizardDialog(
                candidates = listOf(ActiveNotificationSourceItem("老张轻食八群", "微信", 1_760_000_000_000L)),
                merchants = merchants,
                publicTemplates = mapOf(merchantAId to listOf(templateA), merchantBId to listOf(templateB)),
                zoneId = ZoneId.of("Asia/Shanghai"),
                onQuickCreateMerchant = null,
                onConfirm = { drafts.addAll(it) },
                onDismiss = {},
                onOpenScreenshotImport = {},
                scopedMerchantId = merchantAId,
                globalKeywords = globalKeywords,
            )
        }

        composeRule.onNodeWithTag("wizard_row_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("wizard_template_0_preview").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("wizard_template_0_select").performScrollTo().performClick()
        composeRule.onNodeWithTag("wizard_template_0_option_tpl-b-1").assertDoesNotExist()
        composeRule.onNodeWithTag("wizard_template_0_option_tpl-a-1").performClick()

        composeRule.onNodeWithText("开团词：秘制出锅、被排除开团", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("停接词：今日售罄", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("屏蔽词：集赞抽奖", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("@所有人：开启", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("附件条件：小程序、图片", substring = true).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("wizard_confirm").performClick()
        composeRule.waitForIdle()
        assertThat(drafts).isEmpty()

        composeRule.onNodeWithTag("wizard_template_0_confirm_expand").performScrollTo().performClick()
        composeRule.onNodeWithTag("wizard_confirm").performClick()
        composeRule.waitForIdle()

        assertThat(drafts).hasSize(1)
        assertThat(drafts.single().merchantId).isEqualTo(merchantAId)
        assertThat(drafts.single().sourceName).isEqualTo("老张轻食八群")
        assertThat(drafts.single().publicTemplateId).isEqualTo(templateA.id)
        assertThat(drafts.single().confirmTriggerExpansion).isTrue()
    }

    @Test
    fun groupListImport_scopedToMerchant_previewsAllFields_requiresConfirm_andBindsGroupEight() {
        val service = GroupListImportService(
            merchants = container.merchantRepository,
            watchSources = container.watchSourceRepository,
            l2Client = FakeL2ParserClient(Result.success("老张轻食八群")),
            resolveVision = {
                VisionEnvironment(
                    visionEnabled = true,
                    configured = true,
                    support = VisionSupport.SUPPORTED,
                    isOnline = true,
                    visionPrivacyAcknowledged = true,
                )
            },
            imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
        )
        val photoPort = object : MealPhotoPort {
            override suspend fun importCompressed(imageUri: String): String = "/private/groups.jpg"
        }
        val merchants = runBlocking { container.merchantRepository.observeMerchants().first() }
        var decisions: List<GroupListDecision>? = null

        composeRule.setThemedContent {
            GroupListImportDialog(
                merchants = merchants,
                recognition = service,
                photoPort = photoPort,
                visionDecision = null,
                onOpenAiSettings = {},
                onDismiss = {},
                onConfirm = { result ->
                    decisions = result
                    runBlocking { service.save(result, globalKeywords) }
                },
                publicTemplates = mapOf(merchantAId to listOf(templateA), merchantBId to listOf(templateB)),
                initialImageUri = "content://demo/groups.png",
                scopedMerchantId = merchantAId,
                globalKeywords = globalKeywords,
            )
        }

        composeRule.waitForTag("group_list_row_0")
        composeRule.onNodeWithTag("group_list_template_0_preview").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("group_list_template_0_select").performScrollTo().performClick()
        composeRule.onNodeWithTag("group_list_template_0_option_tpl-b-1").assertDoesNotExist()
        composeRule.onNodeWithTag("group_list_template_0_option_tpl-a-1").performClick()

        composeRule.onNodeWithText("开团词：秘制出锅、被排除开团", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("停接词：今日售罄", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("屏蔽词：集赞抽奖", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("@所有人：开启", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("附件条件：小程序、图片", substring = true).performScrollTo().assertIsDisplayed()

        // Without checking expansion confirm, submit fails and writes nothing.
        composeRule.onNodeWithTag("group_list_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("group_list_error").assertIsDisplayed()
        assertThat(decisions).isNull()

        // After checking expansion confirm, submit binds 老张轻食八群 locally.
        composeRule.onNodeWithTag("group_list_template_0_confirm_expand").performScrollTo().performClick()
        composeRule.onNodeWithTag("group_list_confirm").performClick()
        composeRule.waitForIdle()

        val saved = runBlocking { container.watchSourceRepository.listForMerchant(merchantAId) }
        assertThat(saved).hasSize(1)
        assertThat(saved.single().sourceName).isEqualTo("老张轻食八群")
        assertThat(saved.single().parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        assertThat(saved.single().triggerAtAll).isTrue()
        assertThat(saved.single().triggerAttachments).containsExactly(
            TriggerAttachmentKind.MINI_PROGRAM,
            TriggerAttachmentKind.IMAGE,
        )
    }
}
