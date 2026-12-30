package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.backupJson
import com.campuseats.ui.lists.createPrivate
import com.campuseats.ui.lists.newPrivateDraft
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrivateFoodListTest {
    @get:Rule val temp = TemporaryFolder()
    private fun store() = CampusListDraftStore(temp.root)
    private val shop = RulePackMerchant("老张轻食", "CAMPUS_GROUP_MEAL")

    @Test fun newDraftScopesFollowPlazaOnlyAtCreation() = runBlocking<Unit> {
        val blank = newPrivateDraft("空白", location = SavedHomeLocation.Unset)
        assertThat(blank.school).isEmpty()
        assertThat(blank.campus).isEmpty()
        val campus = SavedHomeLocation.Campus(SelectedCampus("中山大学", "南校园"))
        val school = SavedHomeLocation.Campus(SelectedCampus("中山大学", null))
        val region = SavedHomeLocation.Region(REGION_GZ_UNIVERSITY_TOWN)
        for (location in listOf(campus, school, region, SavedHomeLocation.Anywhere, SavedHomeLocation.Unset)) {
            val created = store().createPrivate("清单", 100L, owner = null, location = location)
            val saved = store().list().single { it.id == created.id }
            assertThat(saved.isPrivateList).isTrue()
            when (location) {
                is SavedHomeLocation.Campus -> {
                    assertThat(saved.school).isEqualTo(location.selection.school)
                    assertThat(saved.campus).isEqualTo(location.selection.campus.orEmpty())
                }
                is SavedHomeLocation.Region -> {
                    assertThat(saved.scopeKind).isEqualTo(SCOPE_REGION)
                    assertThat(saved.region).isEqualTo(location.region)
                }
                SavedHomeLocation.Anywhere -> assertThat(saved.scopeKind).isEqualTo(SCOPE_ANYWHERE)
                SavedHomeLocation.Unset -> {
                    assertThat(saved.school).isEmpty()
                    assertThat(saved.campus).isEmpty()
                    assertThat(saved.scopeKind).isEqualTo(blank.scopeKind)
                }
            }
        }
    }

    @Test fun offlineNameOnlyCreationAndRename() = runBlocking<Unit> {
        val s = store()
        val d = s.createPrivate("  宵夜  ", 100)
        assertThat(d.name).isEqualTo("宵夜")
        assertThat(d.isPrivateList).isTrue()
        assertThat(d.isRevisionDraft).isFalse()
        assertThat(d.isDerivedCopy).isFalse()
        val r = s.rename(d.id, "早餐", 200)!!
        assertThat(r.name).isEqualTo("早餐")
        assertThat(r.updatedAtEpochMillis).isEqualTo(200)
        assertThat(r.createdAtEpochMillis).isEqualTo(100)
        assertThat(s.rename("00000000-0000-0000-0000-000000000000", "x", 1)).isNull()
    }

    @Test fun sameNameListsNeverOverwriteAndOrderSurvivesRestart() = runBlocking<Unit> {
        val s = store()
        val a = s.createPrivate("同名", 5)
        val b = s.createPrivate("同名", 5)
        val c = s.createPrivate("同名", 5)
        assertThat(setOf(a.id, b.id, c.id)).hasSize(3)
        assertThat(s.list().map { it.id }).containsExactly(c.id, b.id, a.id).inOrder()
        s.reorder(listOf(b.id, a.id, c.id))
        val reloaded = store().list()
        assertThat(reloaded.map { it.id }).containsExactly(b.id, a.id, c.id).inOrder()
        assertThat(reloaded.map { it.sortOrder }).containsExactly(0, 1, 2).inOrder()
        s.delete(a.id)
        assertThat(store().list().map { it.id }).containsExactly(b.id, c.id).inOrder()
    }

    @Test fun sameLocalMerchantInTwoListsNoDuplicateAndIndependentRemoval() = runBlocking<Unit> {
        val s = store()
        val a = s.createPrivate("A", 1)
        val b = s.createPrivate("B", 1)
        assertThat(s.addLocalMerchant(a.id, "m1", shop, 2)).isTrue()
        assertThat(s.addLocalMerchant(a.id, "m1", shop, 3)).isFalse()
        assertThat(s.addLocalMerchant(b.id, "m1", shop, 4)).isTrue()
        val after = s.removeLocalMerchant(a.id, "m1", 5)!!
        assertThat(after.merchants).isEmpty()
        val list = s.list().associateBy { it.id }
        assertThat(list.getValue(b.id).merchants.keys).containsExactly("m1")
    }

    @Test fun manualRecommendationDedupedByIdAndNoPlaceholderMerchant() = runBlocking<Unit> {
        val s = store()
        val d = s.createPrivate("手填", 1)
        val rec = ListRecommendation(id = "r1", kind = ListRecommendation.KIND_PLACE, name = "楼下小店")
        s.addManualRecommendation(d.id, rec, 2)
        val twice = s.addManualRecommendation(d.id, rec, 3)!!
        assertThat(twice.recommendations).hasSize(1)
        assertThat(twice.merchants).isEmpty()
        val none = s.removeRecommendation(d.id, "r1", 4)!!
        assertThat(none.recommendations).isEmpty()
    }

    @Test fun legacyJsonDecodesAndLegacyFilesStillListed() = runBlocking<Unit> {
        val legacy = """{"id":"11111111-1111-1111-1111-111111111111","name":"旧","author":"","note":"","merchants":{}}"""
        java.io.File(temp.root, "11111111-1111-1111-1111-111111111111.json").writeText(legacy)
        val l = store().list().single()
        assertThat(l.sortOrder).isEqualTo(0)
        assertThat(l.sections).isEmpty()
        assertThat(l.isPrivateList).isTrue()
    }

    @Test fun revisionAndDerivedClassification() {
        val base = CampusListDraft("i", "n", "", "", emptyMap())
        assertThat(base.copy(workId = "w").isPrivateList).isFalse()
        assertThat(base.copy(workId = "w").isRevisionDraft).isTrue()
        assertThat(base.copy(sourceWorkId = "s").isDerivedCopy).isTrue()
        assertThat(base.copy(workId = "w", sourceWorkId = "s").isDerivedCopy).isFalse()
    }

    @Test fun onlySectionsUsedBySubmittedEntriesArePublic() {
        val draft = CampusListDraft(
            id = "private-draft", name = "食单", author = "作者", note = "",
            merchants = mapOf("local-shop" to shop),
            recommendations = listOf(
                ListRecommendation(id = "r1", name = "豆花"),
                ListRecommendation(id = "invalid", name = " "),
            ),
            sections = listOf("甜品", "私密空章", "私密已删", "正餐", "私密无效"),
            merchantSections = mapOf("local-shop" to "正餐", "removed" to "私密已删"),
            recommendationSections = mapOf("r1" to "甜品", "invalid" to "私密无效"),
        )
        val submission = draft.forReview("昵称")
        assertThat(submission.sections).containsExactly("甜品", "正餐").inOrder()
        assertThat(submission.merchants.single().section).isEqualTo("正餐")
        assertThat(submission.recommendations.single().section).isEqualTo("甜品")
        assertThat(backupJson.encodeToString(submission)).doesNotContain("私密")

        val work = AuthorWork("work", "published", "", 1, submission, listOf("entry"))
        val local = work.correction("owner")
        val emptyOnly = local.copy(sections = local.sections + "私密空章")
        assertThat(computePartialRevisionDiff(work, emptyOnly).isEmpty).isTrue()
        val revision = emptyOnly.copy(
            recommendations = local.recommendations + ListRecommendation(id = "new", name = "未发布"),
            merchantSections = mapOf("entry" to "新正餐"),
            recommendationSections = local.recommendationSections + ("new" to "私密未选"),
            sections = listOf("新正餐", "私密未选", "甜品", "私密空章"),
        )
        val selection = PartialSubmissionSelection(metadataFields = setOf(PartialMetadataField.ORGANIZATION))
        val partial = buildPartialSubmission(work, revision, selection).submission
        assertThat(partial.sections).containsExactly("新正餐", "甜品").inOrder()
        assertThat(backupJson.encodeToString(partial)).doesNotContain("私密")
    }

    @Test fun reviewProjectionDoesNotLeakPrivateMetadata() = runBlocking<Unit> {
        val s = store()
        val d = s.createPrivate("秘密清单名", 1)
        s.addLocalMerchant(d.id, "local-merchant-secret", shop, 2)
        val other = s.createPrivate("另一张私密", 3)
        s.addLocalMerchant(other.id, "local-merchant-secret", shop, 4)
        val draft = s.list().first { it.id == d.id }.copy(sections = listOf("私密分区"), sortOrder = 77)
        val json = backupJson.encodeToString(draft.forReview("nick"))
        assertThat(json).doesNotContain("local-merchant-secret")
        assertThat(json).doesNotContain("另一张私密")
        assertThat(json).doesNotContain("私密分区")
        assertThat(json).doesNotContain("sortOrder")
        assertThat(json).doesNotContain(d.id)
    }
}