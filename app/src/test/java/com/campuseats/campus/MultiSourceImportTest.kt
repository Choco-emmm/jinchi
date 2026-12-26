package com.campuseats.campus

import com.campuseats.storage.backup.ENTRY_KIND_MERCHANT
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MultiSourceImportTest {

    private fun dish(name: String = "打抛饭", reason: String = "下饭") = RecommendedDish(
        name = name, price = "12 元", location = "二楼", reason = reason,
    )

    private fun entry(
        id: String,
        name: String,
        ruleNote: String? = null,
        publicIntro: String? = null,
        dish: RecommendedDish? = null,
        entryKind: String = ENTRY_KIND_MERCHANT,
        placeId: String? = null,
        stall: String? = null,
        canteen: String? = null,
        supplyMode: String = "CAMPUS_GROUP_MEAL",
    ) = CatalogEntry(
        id = id, name = name, entryKind = entryKind, placeId = placeId,
        supplyMode = supplyMode, stall = stall, canteen = canteen,
        ruleNote = ruleNote, publicIntro = publicIntro, recommendedDish = dish,
    )

    private fun work(
        id: String,
        author: String,
        updated: Long,
        entries: List<CatalogEntry>,
        school: String = "示例大学",
        campus: String = "北区",
        name: String = "合集",
        version: Int = 1,
    ) = CatalogWork(
        id = id, school = school, campus = campus, name = name, author = author,
        note = "", contentVersion = version, updated = updated, schemaVersion = RULE_PACK_VERSION,
        senderAppVersion = AppVersion.current,
        merchants = entries.map { CatalogMerchant(it.id, it.name) }, items = entries,
    )

    @Test fun multipleSourcesSameMerchantAggregateKeepingReasonsAuthorsAndVersions() {
        val a = work("w1", "甲", 100, listOf(
            entry("e1", "泰岛蛋", ruleNote = "锅气足", dish = dish(reason = "香辣下饭")),
        ), version = 2)
        val b = work("w2", "乙", 200, listOf(
            entry("e2", "泰岛蛋", ruleNote = "份量足", dish = dish(reason = "价格划算")),
        ), version = 3)
        val preview = buildMultiSourcePreview(listOf(a, b))
        assertThat(preview.rows).hasSize(1)
        val row = preview.rows.single()
        assertThat(row.sources).hasSize(2)
        assertThat(row.sources.map { it.author }).containsExactly("甲", "乙")
        assertThat(row.sources.map { it.storeReason }).containsExactly("锅气足", "份量足")
        assertThat(row.sources.map { it.contentVersion }).containsExactly(2, 3)
        assertThat(row.dish).isNotNull()
    }

    @Test fun defaultSelectionChecksSafeAddsButNotOverwriteOrAmbiguous() {
        val add = work("w1", "甲", 100, listOf(entry("e1", "新店")))
        val fill = work("w2", "乙", 100, listOf(entry("e2", "老店")))
        val overwrite = work("w3", "丙", 100, listOf(entry("e3", "本机有备注的店")))
        val ambiguous = work("w4", "丁", 100, listOf(entry("e4", "同名候选")))
        val preview = buildMultiSourcePreview(
            listOf(add, fill, overwrite, ambiguous),
            localMatch = mapOf(
                multiSourceObjectKey(fill, entry("e2", "老店")) to
                    LocalImportMatch(localMerchantId = "m2", importedBefore = true),
                multiSourceObjectKey(overwrite, entry("e3", "本机有备注的店")) to
                    LocalImportMatch(localMerchantId = "m3", importedBefore = true,
                        protectedFields = setOf(ProtectedImportField.NOTE)),
                multiSourceObjectKey(ambiguous, entry("e4", "同名候选")) to
                    LocalImportMatch(localMerchantId = null, importedBefore = false, candidateCount = 2),
            ),
        )
        val byName = preview.rows.associateBy { it.name }
        assertThat(byName.getValue("新店").diff).isEqualTo(ImportDiffKind.ADD)
        assertThat(byName.getValue("老店").diff).isEqualTo(ImportDiffKind.FILL)
        assertThat(byName.getValue("本机有备注的店").diff).isEqualTo(ImportDiffKind.OVERWRITE)
        assertThat(byName.getValue("同名候选").diff).isEqualTo(ImportDiffKind.AMBIGUOUS)

        val selected = preview.defaultSelected()
        assertThat(selected).contains(byName.getValue("新店").key)
        assertThat(selected).contains(byName.getValue("老店").key)
        assertThat(selected).doesNotContain(byName.getValue("本机有备注的店").key)
        assertThat(selected).doesNotContain(byName.getValue("同名候选").key)
    }

    @Test fun onlyNotImportedFilterDropsImportedBeforeRows() {
        val fresh = work("w1", "甲", 100, listOf(entry("e1", "新店")))
        val imported = work("w2", "乙", 100, listOf(entry("e2", "已导入店")))
        val preview = buildMultiSourcePreview(
            listOf(fresh, imported),
            localMatch = mapOf(
                multiSourceObjectKey(imported, entry("e2", "已导入店")) to
                    LocalImportMatch(localMerchantId = "m2", importedBefore = true),
            ),
        )
        val visible = preview.visible(onlyNotImported = true)
        assertThat(visible.map { it.name }).containsExactly("新店")
        assertThat(preview.visible(onlyNotImported = false)).hasSize(2)
    }

    @Test fun selectAllAndClearAllOperateOnVisibleRows() {
        val works = listOf(
            work("w1", "甲", 100, listOf(entry("e1", "店一"))),
            work("w2", "乙", 100, listOf(entry("e2", "店二"))),
        )
        val preview = buildMultiSourcePreview(works)
        val visible = preview.visible(false)
        val all = preview.selectAll(visible, emptySet())
        assertThat(all).hasSize(2)
        val cleared = preview.clearAll(visible, all)
        assertThat(cleared).isEmpty()
    }

    @Test fun protectedFieldsBlockAutoOverwriteAndAreKeptOutOfPlan() {
        val local = work("w1", "甲", 100, listOf(entry("e1", "本店")))
        val preview = buildMultiSourcePreview(
            listOf(local),
            localMatch = mapOf(
                multiSourceObjectKey(local, entry("e1", "本店")) to LocalImportMatch(
                    localMerchantId = "m1",
                    importedBefore = true,
                    protectedFields = setOf(
                        ProtectedImportField.NOTE,
                        ProtectedImportField.RATING,
                        ProtectedImportField.PRICE,
                        ProtectedImportField.GROUP_BINDING,
                        ProtectedImportField.AUTHORIZATION,
                    ),
                ),
            ),
        )
        val row = preview.rows.single()
        assertThat(row.diff).isEqualTo(ImportDiffKind.OVERWRITE)
        assertThat(row.protectsField(ProtectedImportField.NOTE)).isTrue()
        assertThat(row.protectsField(ProtectedImportField.AUTHORIZATION)).isTrue()
        // 覆盖候选不进入默认勾选；合并计划只采纳来源公开资料，不触碰受保护字段。
        assertThat(preview.defaultSelected()).doesNotContain(row.key)
        val breakdown = preview.selectedBreakdown(emptySet())
        assertThat(breakdown.safeCount).isEqualTo(0)
        assertThat(breakdown.overwriteCount).isEqualTo(0)
    }

    @Test fun sameNameDifferentCampusStaySeparate() {
        val a = work("w1", "甲", 100, listOf(entry("e1", "同名品牌")), campus = "北区")
        val b = work("w2", "乙", 200, listOf(entry("e2", "同名品牌")), campus = "南区")
        val preview = buildMultiSourcePreview(listOf(a, b))
        assertThat(preview.rows).hasSize(2)
    }

    @Test fun placesGroupByStablePlaceIdNotText() {
        val a = work("w1", "甲", 100, listOf(entry(
            "e1", "三饭", ruleNote = "窗口干净", entryKind = ENTRY_KIND_PLACE, placeId = "place-1",
        )))
        val b = work("w2", "乙", 200, listOf(entry(
            "e2", "三饭", ruleNote = "出餐快", entryKind = ENTRY_KIND_PLACE, placeId = "place-1",
        )))
        val c = work("w3", "丙", 300, listOf(entry(
            "e3", "三饭", ruleNote = "另一家", entryKind = ENTRY_KIND_PLACE, placeId = "place-2",
        )))
        val preview = buildMultiSourcePreview(listOf(a, b, c))
        assertThat(preview.rows).hasSize(2)
        val placeOne = preview.rows.first { it.sources.any { it.workId == "w1" } }
        assertThat(placeOne.sources).hasSize(2)
    }

    @Test fun breakdownCountsSelectedSafeAndOverwriteRows() {
        val works = listOf(
            work("w1", "甲", 100, listOf(entry("e1", "店一"))),
            work("w2", "乙", 100, listOf(entry("e2", "店二"))),
        )
        val preview = buildMultiSourcePreview(works)
        val all = preview.selectAll(preview.visible(false), emptySet())
        val breakdown = preview.selectedBreakdown(all)
        assertThat(breakdown.safeCount).isEqualTo(2)
        assertThat(breakdown.overwriteCount).isEqualTo(0)
    }

    @Test fun followScopeCoversOnlySelectedEntriesOfEachSourceWork() {
        val a = work("w1", "甲", 100, listOf(entry("e1", "店一"), entry("e2", "店二")))
        val b = work("w2", "乙", 100, listOf(entry("e3", "店三")))
        val preview = buildMultiSourcePreview(listOf(a, b))
        val selected = setOf(
            preview.rows.first { it.name == "店一" }.key,
            preview.rows.first { it.name == "店三" }.key,
        )

        val w1Scope = preview.followScopeFor("w1", selected)
        assertThat(w1Scope).isEqualTo(
            FollowScope(kind = FollowScopeKind.SELECTED_ENTRIES, entryIds = listOf("e1")),
        )
        assertThat(preview.followScopeFor("w2", selected)?.entryIds).containsExactly("e3")
        assertThat(preview.followScopeFor("w3", selected)).isNull()
        assertThat(preview.followScopeFor("w1", emptySet())).isNull()
    }

    @Test fun followScopeKeepsOnlySelectedSourceEntriesWhenOneRowAggregatesWorks() {
        val a = work("w1", "甲", 100, listOf(entry("e1", "泰岛蛋")))
        val b = work("w2", "乙", 100, listOf(entry("e2", "泰岛蛋")))
        val preview = buildMultiSourcePreview(listOf(a, b))
        val selected = preview.defaultSelected()

        assertThat(preview.rows.single().sources).hasSize(2)
        assertThat(preview.followScopeFor("w1", selected)?.entryIds).containsExactly("e1")
        assertThat(preview.followScopeFor("w2", selected)?.entryIds).containsExactly("e2")
    }
}
