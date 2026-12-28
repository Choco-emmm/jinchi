package com.campuseats.ui.lists

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.campuseats.campus.CampusDeliveryRule
import com.campuseats.campus.CampusScopeTarget
import com.campuseats.campus.ruleForCampus
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.google.common.truth.Truth.assertThat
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
@Config(sdk = [35], qualifiers = "w400dp-h900dp")
class BatchOrganizeUiTest {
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

    /**
     * 防抖触发的自动保存挂在主调度器上，若写入正持有写锁，主线程直接 `runBlocking { flushNow() }`
     * 会和它互等卡死。这里把 flushNow 放到后台线程，主线程在等待期间持续排空主循环让在途写入收尾。
     */
    private fun flushAndAwaitSaved(controller: FoodListAutosaveController) {
        val future = java.util.concurrent.FutureTask { runBlocking { controller.flushNow() } }
        Thread(future, "flush-list-autosave").start()
        val deadline = System.currentTimeMillis() + 5_000
        while (!future.isDone && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertThat(future.isDone).isTrue()
        assertThat(future.get()).isTrue()
    }

    private val campusA = CampusScopeTarget("中山大学", "东校区")
    private val campusB = CampusScopeTarget("华南理工大学", "大学城校区")

    private fun syntheticDraft(id: String, count: Int): CampusListDraft {
        val sections = listOf("一饭精选", "三饭精选", "夜宵备选")
        val merchants = LinkedHashMap<String, RulePackMerchant>(count)
        val merchantSections = LinkedHashMap<String, String>(count)
        val entryOrder = mutableListOf<String>()
        for (i in 1..count) {
            val mid = "m$i"
            val sec = sections[(i - 1) % sections.size]
            val missingContact = i % 5 == 0
            val pendingRule = i % 4 == 0
            merchants[mid] = RulePackMerchant(
                name = "商家$i",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                campusDeliveryRules = listOf(
                    CampusDeliveryRule(
                        school = campusA.school,
                        campus = campusA.campus,
                        cutoffText = if (pendingRule) "" else "11:00截单",
                        pickupPoints = if (pendingRule) emptyList() else listOf("东区正门"),
                    ),
                    CampusDeliveryRule(
                        school = campusB.school,
                        campus = campusB.campus,
                        cutoffText = "11:30截单",
                        pickupPoints = listOf("华工西门"),
                    ),
                ),
                contacts = if (missingContact) emptyList() else listOf(RulePackContact(wechatId = "wx$i")),
            )
            merchantSections[mid] = sec
            entryOrder += FoodListSections.merchantEntryKey(mid)
        }
        return CampusListDraft(
            id = id,
            name = "${count}家测试食单",
            author = "作者",
            note = "长食单测试",
            merchants = merchants,
            school = campusA.school,
            campus = campusA.campus,
            scopeKind = "MULTI_CAMPUS",
            scopeTargets = listOf(campusA, campusB),
            sections = sections,
            merchantSections = merchantSections,
            entryOrder = entryOrder,
        )
    }

    @Test
    fun list25_filterSelectAllVisible_crossSectionMove_cancelDoesNotWrite_confirmPersistsAndReopensConsistent() {
        val store = CampusListDraftStore(tempFolder.newFolder("drafts-25"))
        val draftId = "11111111-1111-1111-1111-111111111125"
        val initial = syntheticDraft(draftId, 25)
        runBlocking { store.save(initial) }

        val controller = FoodListAutosaveController(
            initialDraft = initial,
            scope = newScope(),
            saveFn = { store.save(it) },
            clock = { 2000L },
            debounceMillis = 10L,
        )

        compose.setThemedContent {
            FoodListEditorScreen(
                controller = controller,
                onBack = {},
                onShareAndPublish = {},
            )
        }

        // Open BatchOrganizeScreen from FoodListEditorScreen's "批量整理" menu
        compose.waitForTag("food_list_editor_more").performClick()
        compose.waitForTag("food_list_editor_menu_batch").performClick()
        compose.waitForTag("batch_organize_screen").assertIsDisplayed()

        // Filter by missing contacts (m5, m10, m15, m20, m25 -> 5 merchants) & select all visible
        compose.onNodeWithTag("batch_organize_filter_${BatchFilter.MISSING_CONTACT.code}").performClick()
        compose.onNodeWithTag("batch_organize_summary").assertTextContains("显示 5/25 家", substring = true)
        compose.onNodeWithTag("batch_organize_select_visible").performClick()
        compose.onNodeWithTag("batch_organize_summary").assertTextContains("已选 5 家", substring = true)

        // Switch filter to pending update -> hidden selections remain intact and visible in summary
        compose.onNodeWithTag("batch_organize_filter_${BatchFilter.MISSING_CONTACT.code}").performClick()
        compose.onNodeWithTag("batch_organize_filter_${BatchFilter.PENDING_UPDATE.code}").performClick()
        compose.onNodeWithTag("batch_organize_summary").assertTextContains("在当前筛选之外", substring = true)

        // Move selected to "夜宵备选" -> Cancel on diff dialog must leave draft untouched
        compose.onNodeWithTag("batch_organize_action_move").performClick()
        compose.waitForTag("batch_organize_section_dialog").assertIsDisplayed()
        compose.onNodeWithTag("batch_organize_move_target_夜宵备选").performClick()
        compose.waitForTag("batch_organize_diff_dialog").assertIsDisplayed()
        compose.onNodeWithTag("batch_organize_diff_cancel").performClick()
        assertThat(controller.currentDraft.value.merchantSections["m5"]).isEqualTo("三饭精选")

        // Move again & Confirm -> writes to draft
        compose.onNodeWithTag("batch_organize_action_move").performClick()
        compose.waitForTag("batch_organize_move_target_夜宵备选").performClick()
        compose.waitForTag("batch_organize_diff_confirm").performClick()

        val afterMove = controller.currentDraft.value
        listOf("m5", "m10", "m15", "m20", "m25").forEach { id ->
            assertThat(afterMove.merchantSections[id]).isEqualTo("夜宵备选")
        }
        assertThat(afterMove.merchantSections["m1"]).isEqualTo("一饭精选")

        // Flush, reopen from store, and verify preview consistency
        compose.onNodeWithTag("batch_organize_close").performClick()
        flushAndAwaitSaved(controller)
        val reopened = runBlocking { store.list().first { it.id == draftId } }
        assertThat(reopened.merchants).hasSize(25)
        assertThat(reopened.merchantSections["m5"]).isEqualTo("夜宵备选")
        assertThat(reopened.merchantSections["m25"]).isEqualTo("夜宵备选")

        // Open reader preview and verify it displays
        compose.waitForTag("food_list_editor_preview").performClick()
        compose.waitForTag("food_list_editor_preview_dialog").assertIsDisplayed()
        compose.onNodeWithTag("food_list_editor_preview_close").performClick()
    }

    @Test
    fun list50_partialPerCampusCutoffAndPickupUpdate_preservesOtherCampusAndUntouchedMerchants() {
        val store = CampusListDraftStore(tempFolder.newFolder("drafts-50"))
        val draftId = "22222222-2222-2222-2222-222222222250"
        val initial = syntheticDraft(draftId, 50)
        runBlocking { store.save(initial) }

        val controller = FoodListAutosaveController(
            initialDraft = initial,
            scope = newScope(),
            saveFn = { store.save(it) },
            clock = { 2000L },
            debounceMillis = 10L,
        )

        compose.setThemedContent {
            val draft by controller.currentDraft.collectAsState()
            BatchOrganizeScreen(
                draft = draft,
                onApply = { transform -> controller.update(transform) },
                onDismiss = {},
            )
        }

        // Filter pending updates on 50-merchant list (m4, m8, ..., m48 -> 12 merchants) and select all visible
        compose.waitForTag("batch_organize_filter_${BatchFilter.PENDING_UPDATE.code}").performClick()
        compose.onNodeWithTag("batch_organize_summary").assertTextContains("显示 12/50 家", substring = true)
        compose.onNodeWithTag("batch_organize_select_visible").performClick()

        // Edit delivery rules for campusA ONLY (index 0)
        compose.onNodeWithTag("batch_organize_action_delivery").performClick()
        compose.waitForTag("batch_organize_delivery_dialog").assertIsDisplayed()
        compose.onNodeWithTag("batch_organize_campus_0").performClick()
        compose.onNodeWithTag("batch_organize_edit_cutoff").performClick()
        compose.onNodeWithTag("batch_organize_cutoff").performTextReplacement("10:30截单")
        compose.onNodeWithTag("batch_organize_edit_pickup").performScrollTo().performClick()
        compose.onNodeWithTag("batch_organize_pickup").performScrollTo().performTextReplacement("东区北门、东区南门")
        compose.onNodeWithTag("batch_organize_delivery_preview").performClick()

        // Diff dialog shows campusA & 12 affected merchants
        compose.waitForTag("batch_organize_diff_dialog").assertIsDisplayed()
        compose.onNodeWithTag("batch_organize_diff_header").assertTextContains("将变更 12 家", substring = true)
        compose.onNodeWithTag("batch_organize_diff_header").assertTextContains("东校区", substring = true)
        compose.onNodeWithTag("batch_organize_diff_confirm").performClick()

        val updated = controller.currentDraft.value
        assertThat(updated.merchants).hasSize(50)
        val m4 = updated.merchants.getValue("m4")
        assertThat(m4.ruleForCampus(campusA.school, campusA.campus)?.cutoffText).isEqualTo("10:30截单")
        assertThat(m4.ruleForCampus(campusA.school, campusA.campus)?.pickupPoints)
            .containsExactly("东区北门", "东区南门").inOrder()
        // Campus B untouched
        assertThat(m4.ruleForCampus(campusB.school, campusB.campus)?.cutoffText).isEqualTo("11:30截单")
        assertThat(m4.ruleForCampus(campusB.school, campusB.campus)?.pickupPoints).containsExactly("华工西门")
        // Untouched merchant m1 completely unchanged
        assertThat(updated.merchants.getValue("m1")).isEqualTo(initial.merchants.getValue("m1"))

        // Persist and reload consistency
        flushAndAwaitSaved(controller)
        val reloaded = runBlocking { store.list().first { it.id == draftId } }
        assertThat(reloaded.merchants.getValue("m48").ruleForCampus(campusA.school, campusA.campus)?.cutoffText)
            .isEqualTo("10:30截单")
        assertThat(reloaded.merchants.getValue("m48").ruleForCampus(campusB.school, campusB.campus)?.cutoffText)
            .isEqualTo("11:30截单")
    }
}
