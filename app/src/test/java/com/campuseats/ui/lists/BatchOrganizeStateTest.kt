package com.campuseats.ui.lists

import com.campuseats.campus.CampusDeliveryRule
import com.campuseats.campus.CampusScopeTarget
import com.campuseats.campus.LocalCampusDeliveryState
import com.campuseats.campus.applyCampusDeliveryImport
import com.campuseats.campus.ruleForCampus
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.MessageAccessAdviceOptions
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BatchOrganizeStateTest {

    private val campusA = CampusScopeTarget("中山大学", "东校区")
    private val campusB = CampusScopeTarget("华南理工大学", "大学城校区")

    private fun buildSyntheticDraft(count: Int): CampusListDraft {
        val sections = listOf("一饭精选", "三饭精选", "夜宵备选")
        val merchants = LinkedHashMap<String, RulePackMerchant>(count)
        val merchantSections = LinkedHashMap<String, String>(count)
        val entryOrder = mutableListOf<String>()

        for (i in 1..count) {
            val id = "m$i"
            val section = sections[(i - 1) % sections.size]
            val hasContact = i % 3 != 0
            val completeRules = i % 4 != 0
            val rules = listOf(
                CampusDeliveryRule(
                    school = campusA.school,
                    campus = campusA.campus,
                    cutoffText = if (completeRules) "11:00截单" else "",
                    pickupPoints = if (completeRules) listOf("东区正门") else emptyList(),
                    ruleNote = "保留备注-$i",
                ),
                CampusDeliveryRule(
                    school = campusB.school,
                    campus = campusB.campus,
                    cutoffText = "11:30截单",
                    pickupPoints = listOf("华工西门"),
                    ruleNote = "B校区备注-$i",
                ),
            )
            merchants[id] = RulePackMerchant(
                name = "测试商家$i",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                pickupPoints = listOf("公共点$i"),
                campusDeliveryRules = if (i % 10 == 0) emptyList() else rules,
                contacts = if (hasContact) listOf(RulePackContact(wechatId = "wx_$i")) else emptyList(),
                messageAccess = if (i % 2 == 0) {
                    MessageAccessAdvice(listOf(MessageAccessAdviceOptions.MUTE_ALLOW_ME), "旧建议$i")
                } else {
                    null
                },
            )
            merchantSections[id] = section
            entryOrder += FoodListSections.merchantEntryKey(id)
        }

        return CampusListDraft(
            id = "00000000-0000-0000-0000-000000000650",
            name = "${count}家长食单",
            author = "学长",
            note = "用于验证长食单批量整理",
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
    fun searchAndFilters_preserveHiddenSelectionsAndReportExactScope_on25MerchantList() {
        val draft = buildSyntheticDraft(25)
        var state = BatchOrganizeState(draft)

        assertThat(state.allRows).hasSize(25)
        assertThat(state.visibleRows).hasSize(25)
        assertThat(state.summary).contains("显示 25/25 家（全部商家）· 已选 0 家")

        // Search by section name and select all visible
        state = state.withQuery("一饭精选").selectAllVisible()
        val firstSectionIds = state.visibleRows.map { it.id }.toSet()
        assertThat(firstSectionIds).hasSize(9) // 1,4,7,10,13,16,19,22,25
        assertThat(state.selectedCount).isEqualTo(9)
        assertThat(state.hiddenSelectedCount).isEqualTo(0)

        // Switch to another search (pickup point) -> previous selections stay intact, shown as hidden
        state = state.withQuery("公共点2")
        assertThat(state.visibleRows.map { it.id }).containsExactly("m2", "m20", "m21", "m22", "m23", "m24", "m25")
        assertThat(state.selectedCount).isEqualTo(9)
        assertThat(state.visibleSelectedCount).isEqualTo(2) // m22, m25
        assertThat(state.hiddenSelectedCount).isEqualTo(7)
        assertThat(state.summary).contains("搜索「公共点2」")
        assertThat(state.summary).contains("其中 7 家在当前筛选之外")

        // Combine missing contact + pending update filters
        state = state.withQuery("")
            .toggleFilter(BatchFilter.MISSING_CONTACT)
            .toggleFilter(BatchFilter.PENDING_UPDATE)
        val expectedBoth = state.allRows.filter { it.missingContact && it.pendingUpdate }.map { it.id }
        assertThat(state.visibleRows.map { it.id }).containsExactlyElementsIn(expectedBoth)
        assertThat(state.selectedCount).isEqualTo(9) // never silently cleared
        assertThat(state.summary).contains("缺联系方式")
        assertThat(state.summary).contains("待更新资料")

        // Clear visible only removes visible selections, keeping hidden ones
        state = state.selectAllVisible()
        val afterSelectVisible = state.selectedCount
        state = state.clearVisible()
        assertThat(state.visibleSelectedCount).isEqualTo(0)
        assertThat(state.selectedCount).isLessThan(afterSelectVisible)
        assertThat(state.hiddenSelectedCount).isEqualTo(state.selectedCount)
    }

    @Test
    fun batchMoveToSectionAndUnsectioned_on50MerchantList_onlyTouchesSelected() {
        val draft = buildSyntheticDraft(50)
        val selected = (1..15).map { "m$it" }.toSet()
        val op = BatchOperation.MoveToSection("夜宵备选")

        val diff = BatchOrganizeEngine.diff(draft, selected, op)
        // Out of m1..m15, 5 are already in "夜宵备选" (3,6,9,12,15), so 10 actually change
        assertThat(diff.selectedCount).isEqualTo(15)
        assertThat(diff.affectedMerchantIds).hasSize(10)
        assertThat(diff.lines.all { it.scope == "章节" && it.after == "夜宵备选" }).isTrue()

        val moved = BatchOrganizeEngine.apply(draft, selected, op)
        selected.forEach { id ->
            assertThat(moved.merchantSections[id]).isEqualTo("夜宵备选")
        }
        // Untouched merchants stay in original section
        assertThat(moved.merchantSections["m16"]).isEqualTo("一饭精选")
        assertThat(moved.merchantSections["m17"]).isEqualTo("三饭精选")
        assertThat(moved.merchants).hasSize(50)

        // Move subset to unsectioned (null)
        val unsectioned = BatchOrganizeEngine.apply(moved, setOf("m1", "m2"), BatchOperation.MoveToSection(null))
        assertThat(unsectioned.merchantSections).doesNotContainKey("m1")
        assertThat(unsectioned.merchantSections).doesNotContainKey("m2")
        assertThat(unsectioned.merchantSections["m3"]).isEqualTo("夜宵备选")
    }

    @Test
    fun batchRemoveFromList_onlyRemovesFromDraftAndCleansMetadata() {
        val draft = buildSyntheticDraft(25).copy(
            entryIds = mapOf("m1" to "e1", "m2" to "e2"),
            sourceEntryIds = mapOf("m1" to "se1", "m2" to "se2"),
        )
        val selected = setOf("m1", "m5", "m10")
        val diff = BatchOrganizeEngine.diff(draft, selected, BatchOperation.RemoveFromList)
        assertThat(diff.affectedMerchantIds).containsExactly("m1", "m5", "m10")
        assertThat(diff.lines.all { it.after.contains("本机商家保留") }).isTrue()

        val updated = BatchOrganizeEngine.apply(draft, selected, BatchOperation.RemoveFromList)
        assertThat(updated.merchants).hasSize(22)
        assertThat(updated.merchants).doesNotContainKey("m1")
        assertThat(updated.entryIds).doesNotContainKey("m1")
        assertThat(updated.entryIds["m2"]).isEqualTo("e2")
        assertThat(updated.sourceEntryIds).doesNotContainKey("m1")
        assertThat(updated.merchantSections).doesNotContainKey("m5")
        assertThat(updated.entryOrder).doesNotContain("m:m10")
        // Original draft unchanged
        assertThat(draft.merchants).hasSize(25)
    }

    @Test
    fun partialPerCampusDeliveryEdit_preservesOtherCampusesUntouchedFieldsAndLocalPickupChoice() {
        val draft = buildSyntheticDraft(50)
        val selected = setOf("m1", "m2", "m10") // m10 had empty campusDeliveryRules

        // Update ONLY campusA cutoff + pickupPoints; leave campusB and messageAccess untouched
        val op = BatchOperation.EditDelivery(
            campuses = listOf(campusA),
            cutoffText = "10:45截单",
            pickupPoints = listOf("东区北门", "东区南门"),
            messageAccess = null,
        )
        val diff = BatchOrganizeEngine.diff(draft, selected, op)
        assertThat(diff.affectedMerchantIds).containsExactly("m1", "m2", "m10")
        assertThat(diff.affectedCampuses).containsExactly("中山大学 · 东校区")
        assertThat(diff.lines.any { it.merchantId == "m10" && it.field == "配送规则" && it.after == "新增规则" }).isTrue()

        val updated = BatchOrganizeEngine.apply(draft, selected, op)

        // m1: campusA updated, ruleNote preserved, campusB untouched, messageAccess untouched
        val m1 = updated.merchants.getValue("m1")
        val m1A = m1.ruleForCampus(campusA.school, campusA.campus)!!
        val m1B = m1.ruleForCampus(campusB.school, campusB.campus)!!
        assertThat(m1A.cutoffText).isEqualTo("10:45截单")
        assertThat(m1A.pickupPoints).containsExactly("东区北门", "东区南门").inOrder()
        assertThat(m1A.ruleNote).isEqualTo("保留备注-1")
        assertThat(m1B.cutoffText).isEqualTo("11:30截单")
        assertThat(m1B.pickupPoints).containsExactly("华工西门")
        assertThat(m1.messageAccess).isEqualTo(draft.merchants.getValue("m1").messageAccess)

        // m10: campusA rule created, no campusB invented
        val m10 = updated.merchants.getValue("m10")
        assertThat(m10.campusDeliveryRules).hasSize(1)
        assertThat(m10.ruleForCampus(campusA.school, campusA.campus)?.cutoffText).isEqualTo("10:45截单")

        // Untouched merchant m3 completely identical
        assertThat(updated.merchants["m3"]).isEqualTo(draft.merchants["m3"])

        // Importing updated rule into local state MUST NOT overwrite user's localSelectedPickupPoint
        val localBefore = LocalCampusDeliveryState(
            localSelectedPickupPoint = "用户自选宿舍楼下",
            availablePickupPoints = listOf("东区正门"),
        )
        val localAfter = applyCampusDeliveryImport(localBefore, m1, campusA.school, campusA.campus)
        assertThat(localAfter.localSelectedPickupPoint).isEqualTo("用户自选宿舍楼下")
        assertThat(localAfter.availablePickupPoints).containsAtLeast("东区正门", "东区北门", "东区南门")
    }

    @Test
    fun messageAccessBatchEdit_supportsSetAndClear_withoutTouchingCampusRules() {
        val draft = buildSyntheticDraft(25)
        val setOp = BatchOperation.EditDelivery(
            messageAccess = MessageAccessAdvice(
                options = MessageAccessAdviceOptions.comboCodes,
                note = "群内接龙",
            ),
        )
        assertThat(BatchOrganizeEngine.validate(draft, setOp)).isNull()
        val updated = BatchOrganizeEngine.apply(draft, setOf("m1", "m2"), setOp)
        assertThat(updated.merchants.getValue("m1").messageAccess?.options)
            .containsExactlyElementsIn(MessageAccessAdviceOptions.comboCodes)
        assertThat(updated.merchants.getValue("m1").messageAccess?.note).isEqualTo("群内接龙")
        assertThat(updated.merchants.getValue("m1").campusDeliveryRules)
            .isEqualTo(draft.merchants.getValue("m1").campusDeliveryRules)

        // Clearing advice with empty MessageAccessAdvice
        val clearOp = BatchOperation.EditDelivery(messageAccess = MessageAccessAdvice())
        val cleared = BatchOrganizeEngine.apply(updated, setOf("m1"), clearOp)
        assertThat(cleared.merchants.getValue("m1").messageAccess).isNull()
        assertThat(cleared.merchants.getValue("m2").messageAccess).isNotNull()
    }
}
