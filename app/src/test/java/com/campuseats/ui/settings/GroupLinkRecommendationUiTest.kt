package com.campuseats.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.GroupListSourceDraft
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.MerchantEntity
import com.campuseats.storage.db.PublicGroupTemplateEntity
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class GroupLinkRecommendationUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zoneId: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun merchant(id: String, name: String) = ImportedMerchantItem(
        localId = id,
        name = name,
        supplyModeCode = SupplyMode.CAMPUS_GROUP_MEAL.code,
        locationSummary = "广工三饭",
        isNew = true,
        hasContact = false,
    )

    private fun rule(id: String, merchantId: String, expands: Boolean = false) =
        PublicGroupTemplateEntity(
            id = id, merchantId = merchantId, referenceName = "作者群$id", referenceKey = id,
            triggerAtAll = false, triggerAttachments = emptyList(), triggerKeywords = emptyList(),
            keywordList = StoredKeywordList(
                open = if (expands) listOf("今晚发餐$id") else emptyList(),
                stop = listOf("今日售完$id"), block = emptyList(),
            ),
        )

    @Test
    fun ignoredForeignAndRedundantRulesDoNotBlockAndConsentDoesNotTravelToAnotherChat() {
        val target = GroupListSourceDraft("m1", "我的三群")
        val templates = listOf(rule("a", "m1", true), rule("b", "m2"), rule("c", "m1"))
        val global = StoredKeywordList(stop = listOf("今日售完c"))
        val initial = target.withGroupRule(templates, null, global, false)
        assertThat(initial.draft.publicTemplateId).isEqualTo("a")
        assertThat(initial.needsExpansionConsent).isTrue()
        val consent = GroupRuleChoice("a", "我的三群")
        assertThat(target.withGroupRule(templates, consent, global, false).needsExpansionConsent).isFalse()
        assertThat(target.copy(sourceName = "我的四群")
            .withGroupRule(templates, consent, global, false).needsExpansionConsent).isTrue()
    }

    @Test
    fun manualGroupCanUseSingleRuleWithoutNotificationAccessAndCanOptOut() {
        val m = merchant("m1", "青禾轻食")
        var saved = emptyList<GroupListSourceDraft>()
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupLinkRecommendationDialog(
                    unlinkedMerchants = listOf(m), recommendations = emptyList(),
                    allAuthorizedCandidates = emptyList(), hasNotificationAccess = false,
                    zoneId = zoneId, scopedMerchantId = m.localId,
                    publicTemplates = mapOf("m1" to listOf(rule("a", "m1"))),
                    onConfirm = { _, manual -> saved = manual }, onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag("group_link_manual_input").performScrollTo().performTextInput("我的三群")
        composeRule.onNodeWithTag("group_link_confirm").performClick()
        assertThat(saved.single().sourceName).isEqualTo("我的三群")
        assertThat(saved.single().publicTemplateId).isEqualTo("a")
        composeRule.onNodeWithTag("group_rule_m1_select").performScrollTo().performClick()
        composeRule.onNodeWithTag("group_rule_m1_option_none").performClick()
        composeRule.onNodeWithTag("group_link_confirm").performClick()
        assertThat(saved.single().publicTemplateId).isNull()
    }

    @Test
    fun batchRulesRequireExplicitChoiceForMultipleAndExpansionConsentForCurrentGroup() {
        val merchants = listOf(merchant("m1", "青禾轻食"), merchant("m2", "阿花"))
        val recommendations = merchants.map {
            MerchantGroupLinkRecommendation(
                it, GroupMatchConfidence.HIGH,
                listOf(RecommendedGroupCandidate(it.name + "三群", "微信", 1_700_000_000_000L)),
            )
        }
        var saved = emptyList<GroupListSourceDraft>()
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupLinkRecommendationDialog(
                    unlinkedMerchants = merchants, recommendations = recommendations,
                    allAuthorizedCandidates = recommendations.flatMap { it.candidates },
                    hasNotificationAccess = true, zoneId = zoneId,
                    publicTemplates = mapOf(
                        "m1" to listOf(rule("a", "m1")),
                        "m2" to listOf(rule("b", "m2"), rule("c", "m2", expands = true)),
                    ),
                    onConfirm = { recommended, _ -> saved = recommended }, onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag("group_link_confirm").assertIsNotEnabled()
        composeRule.onNodeWithTag("group_rule_m2_select").performScrollTo().performClick()
        composeRule.onNodeWithTag("group_rule_m2_option_c").performClick()
        composeRule.onNodeWithTag("group_link_confirm").assertIsNotEnabled()
        composeRule.onNodeWithTag("group_rule_m2_confirm_expand").performScrollTo().performClick()
        composeRule.onNodeWithTag("group_link_confirm").assertIsEnabled().performClick()
        assertThat(saved.map { it.publicTemplateId }).containsExactly("a", "c").inOrder()
        assertThat(saved.last().confirmTriggerExpansion).isTrue()
    }

    @Test
    fun manualEntryOverridesPreselectedGroupForSameShop() {
        val m = merchant("m1", "青禾轻食")
        val candidate = RecommendedGroupCandidate("青禾轻食一群", "微信", 1_700_000_000_000L)
        var saved = emptyList<GroupListSourceDraft>()
        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupLinkRecommendationDialog(
                    unlinkedMerchants = listOf(m),
                    recommendations = listOf(MerchantGroupLinkRecommendation(m, GroupMatchConfidence.HIGH, listOf(candidate))),
                    allAuthorizedCandidates = listOf(candidate), hasNotificationAccess = true,
                    zoneId = zoneId, scopedMerchantId = m.localId,
                    publicTemplates = mapOf("m1" to listOf(rule("a", "m1"))),
                    onConfirm = { recommended, manual -> saved = recommended + manual }, onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag("group_link_expand_manual").performScrollTo().performClick()
        composeRule.onNodeWithTag("group_link_manual_input").performScrollTo().performTextInput("我的三群")
        composeRule.onNodeWithTag("group_link_confirm").performClick()
        assertThat(saved.single().sourceName).isEqualTo("我的三群")
        assertThat(saved.single().publicTemplateId).isEqualTo("a")
    }

    @Test
    fun dialog_showsHighBatchAndAmbiguousManualSelection_andConfirmsOnlySelected() {
        val m1 = merchant("m1", "老王黄焖鸡")
        val m2 = merchant("m2", "青禾轻食")
        val recommendations = listOf(
            MerchantGroupLinkRecommendation(
                merchant = m1,
                confidence = GroupMatchConfidence.HIGH,
                candidates = listOf(RecommendedGroupCandidate("三饭老王黄焖鸡②群", "微信", 1_700_000_000_000L)),
            ),
            MerchantGroupLinkRecommendation(
                merchant = m2,
                confidence = GroupMatchConfidence.AMBIGUOUS,
                candidates = listOf(
                    RecommendedGroupCandidate("青禾轻食①群", "微信", 1_700_000_001_000L),
                    RecommendedGroupCandidate("青禾轻食②群", "微信", 1_700_000_002_000L),
                ),
                reason = AmbiguityReason.MULTIPLE_CANDIDATES,
            ),
        )
        var confirmedRecommended: List<GroupListSourceDraft>? = null
        var confirmedManual: List<GroupListSourceDraft>? = null

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupLinkRecommendationDialog(
                    unlinkedMerchants = listOf(m1, m2),
                    recommendations = recommendations,
                    allAuthorizedCandidates = recommendations.flatMap { it.candidates },
                    hasNotificationAccess = true,
                    zoneId = zoneId,
                    onConfirm = { rec, man ->
                        confirmedRecommended = rec
                        confirmedManual = man
                    },
                    onDismiss = {},
                )
            }
        }

        // 高匹配默认勾选 1 项，歧义项绝不预选。
        composeRule.onNodeWithTag("group_link_high_section").assertIsDisplayed()
        composeRule.onNodeWithText("老王黄焖鸡 → 三饭老王黄焖鸡②群", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_ambiguous_section").assertIsDisplayed()
        composeRule.onNodeWithText("确认关联 (1)").assertIsDisplayed()

        // 手选歧义项的第二个候选群后变为 2 项。
        composeRule.onNodeWithTag("group_link_ambiguous_option_m2_1").performScrollTo().performClick()
        composeRule.onNodeWithText("确认关联 (2)").assertIsDisplayed().performClick()

        assertThat(confirmedRecommended).containsExactly(
            GroupListSourceDraft("m1", "三饭老王黄焖鸡②群"),
            GroupListSourceDraft("m2", "青禾轻食②群"),
        )
        assertThat(confirmedManual).isEmpty()
    }

    @Test
    fun dialog_emptyCandidatesAndNoPermission_allowManualGroupEntry() {
        val m1 = merchant("m1", "老王黄焖鸡")
        var confirmedRecommended: List<GroupListSourceDraft>? = null
        var confirmedManual: List<GroupListSourceDraft>? = null

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                GroupLinkRecommendationDialog(
                    unlinkedMerchants = listOf(m1),
                    recommendations = emptyList(),
                    allAuthorizedCandidates = emptyList(),
                    hasNotificationAccess = false,
                    zoneId = zoneId,
                    onConfirm = { rec, man ->
                        confirmedRecommended = rec
                        confirmedManual = man
                    },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("group_link_no_permission_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_high_section").assertDoesNotExist()
        composeRule.onNodeWithTag("group_link_confirm").assertIsNotEnabled()

        composeRule.onNodeWithTag("group_link_manual_input").performScrollTo().performTextInput("三饭老王黄焖鸡②群")
        composeRule.onNodeWithTag("group_link_confirm").assertIsEnabled().performClick()

        assertThat(confirmedRecommended).isEmpty()
        assertThat(confirmedManual).containsExactly(GroupListSourceDraft("m1", "三饭老王黄焖鸡②群"))
    }

    @Test
    fun guide_showsRecommendationBanner_andNoPermissionHint() {
        val m1 = merchant("m1", "老王黄焖鸡")
        val state = CatalogImportSuccessState(
            listName = "大学城食单",
            subtitle = "广工",
            newlyAddedCount = 1,
            updatedExistingCount = 0,
            skippedCount = 0,
            items = listOf(m1),
        )
        val recs = listOf(
            MerchantGroupLinkRecommendation(
                merchant = m1,
                confidence = GroupMatchConfidence.HIGH,
                candidates = listOf(RecommendedGroupCandidate("三饭老王黄焖鸡②群", "微信", 1_700_000_000_000L)),
            ),
        )
        var opened = false

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                CatalogImportSuccessGuide(
                    state = state,
                    goal = ImportGuideGoal.GROUP_BUY,
                    boundMerchantIds = emptySet(),
                    groupRecommendations = recs,
                    hasNotificationAccess = true,
                    onOpenRecommendations = { opened = true },
                    onLinkMerchant = {},
                    onBatchLink = {},
                    onOpenMerchant = {},
                    onStartFlipping = {},
                    onBrowseList = {},
                    onSkipLater = {},
                )
            }
        }

        composeRule.onNodeWithTag("catalog_import_recommendation_banner").assertIsDisplayed()
        composeRule.onNodeWithText("推荐：三饭老王黄焖鸡②群", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("catalog_import_open_recommendations").performClick()
        assertThat(opened).isTrue()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi", fontScale = 1.4f)
    fun dialog_narrowScreenLargeFontDarkMode_keepsConfirmAndCancelReachable() {
        val m1 = merchant("m1", "老王超长名称黄焖鸡米饭校园团餐专门店")
        val recs = listOf(
            MerchantGroupLinkRecommendation(
                merchant = m1,
                confidence = GroupMatchConfidence.HIGH,
                candidates = listOf(RecommendedGroupCandidate("广工三饭一楼东侧老王黄焖鸡②群", "微信", 1_700_000_000_000L)),
            ),
        )

        composeRule.setContent {
            CampusEatsTheme(darkTheme = true) {
                GroupLinkRecommendationDialog(
                    unlinkedMerchants = listOf(m1),
                    recommendations = recs,
                    allAuthorizedCandidates = recs.flatMap { it.candidates },
                    hasNotificationAccess = true,
                    zoneId = zoneId,
                    onConfirm = { _, _ -> },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("group_link_recommendation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_confirm").assertIsDisplayed()
        composeRule.onNodeWithTag("group_link_cancel").assertIsDisplayed()
    }

    @Test
    fun commitRecommendedGroupLinks_guardsPermissionAndPreventsOverwriteOrDuplicates() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = TestFixtures.newInMemoryDb(context)
        try {
            val clock = FakeClock(1_700_000_000_000L)
            val repo = WatchSourceRepository(db, clock)
            val keywords = StoredKeywordList()

            // 先准备两家商家
            db.merchantDao().insertMerchant(
                MerchantEntity(
                    id = "m1",
                    name = "老王黄焖鸡",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    stance = MerchantStance.TO_EXPLORE,
                    noteUrl = null,
                    notes = null,
                    ruleNote = null,
                    lunchBookingWindow = null,
                    dinnerBookingWindow = null,
                    schedule = MerchantSchedule.PERMANENT,
                    openOnEpochDay = null,
                    isArchived = false,
                    deletedAtEpochMillis = null,
                    createdAtEpochMillis = 1_700_000_000_000L,
                    updatedAtEpochMillis = 1_700_000_000_000L,
                ),
            )
            db.merchantDao().insertMerchant(
                MerchantEntity(
                    id = "m2",
                    name = "青禾轻食",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    stance = MerchantStance.TO_EXPLORE,
                    noteUrl = null,
                    notes = null,
                    ruleNote = null,
                    lunchBookingWindow = null,
                    dinnerBookingWindow = null,
                    schedule = MerchantSchedule.PERMANENT,
                    openOnEpochDay = null,
                    isArchived = false,
                    deletedAtEpochMillis = null,
                    createdAtEpochMillis = 1_700_000_000_000L,
                    updatedAtEpochMillis = 1_700_000_000_000L,
                ),
            )

            // 权限失效时拒绝自动推荐项
            val blocked = commitRecommendedGroupLinks(
                recommendedDrafts = listOf(GroupListSourceDraft("m1", "三饭老王黄焖鸡②群")),
                manualDrafts = emptyList(),
                hasNotificationAccess = false,
                watchSourceRepository = repo,
                globalKeywords = keywords,
            )
            assertThat(blocked.boundCount).isEqualTo(0)
            assertThat(blocked.rejectedNoPermission).isTrue()
            assertThat(repo.observeAll().first()).isEmpty()

            db.publicGroupTemplateDao().upsertAll(listOf(rule("a", "m1", expands = true)))
            // 正常确认绑定
            val firstCommit = commitRecommendedGroupLinks(
                recommendedDrafts = listOf(GroupListSourceDraft("m1", "三饭老王黄焖鸡②群", "a", true)),
                manualDrafts = emptyList(),
                hasNotificationAccess = true,
                watchSourceRepository = repo,
                globalKeywords = keywords,
            )
            assertThat(firstCommit.boundCount).isEqualTo(1)
            assertThat(firstCommit.appliedRuleCount).isEqualTo(1)
            assertThat(repo.observeAll().first().single().keywordList.open).contains("今晚发餐a")
            assertThat(firstCommit.skippedAlreadyBound).isEqualTo(0)
            assertThat(repo.observeAll().first()).hasSize(1)

            // 重复确认或尝试覆盖已绑定商家/群名时跳过，不覆盖旧绑定
            val duplicateCommit = commitRecommendedGroupLinks(
                recommendedDrafts = listOf(
                    GroupListSourceDraft("m1", "试图覆盖老王的新群"),
                    GroupListSourceDraft("m2", "三饭老王黄焖鸡②群"),
                ),
                manualDrafts = emptyList(),
                hasNotificationAccess = true,
                watchSourceRepository = repo,
                globalKeywords = keywords,
            )
            assertThat(duplicateCommit.boundCount).isEqualTo(0)
            assertThat(duplicateCommit.skippedAlreadyBound).isEqualTo(2)

            val stored = repo.observeAll().first()
            assertThat(stored).hasSize(1)
            assertThat(stored.single().merchantId).isEqualTo("m1")
            assertThat(stored.single().sourceName).isEqualTo("三饭老王黄焖鸡②群")

            // 权限失效时手填仍可绑定未关联商家
            val manualOnly = commitRecommendedGroupLinks(
                recommendedDrafts = emptyList(),
                manualDrafts = listOf(GroupListSourceDraft("m2", "青禾轻食南门群")),
                hasNotificationAccess = false,
                watchSourceRepository = repo,
                globalKeywords = keywords,
            )
            assertThat(manualOnly.boundCount).isEqualTo(1)
            assertThat(manualOnly.rejectedNoPermission).isFalse()
            assertThat(repo.observeAll().first()).hasSize(2)
        } finally {
            db.close()
        }
    }
}
