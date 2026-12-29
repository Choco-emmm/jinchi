package com.campuseats.campus

import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.ui.lists.mergeMyFoodLists
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WorkHistoryAndTakedownTest {
    private fun work(version: Int, keys: List<String>) = AuthorWork(
        "work", "published", "", version,
        Submission(
            "学校", "北区", "版本$version", "作者", "说明",
            keys.map { RulePackMerchant("$it-$version", "CAMPUS_GROUP_MEAL") },
            RULE_PACK_VERSION, AppVersion.current,
        ), keys,
    )

    private val current = work(2, listOf("same", "new"))
    private val old = work(1, listOf("lost", "same"))
    private val comparison = WorkComparison(
        current, old, WorkVersionDiff(restricted = listOf("merchants.same.contacts.0.phone")),
    )

    @Test fun diffUsesStableIdsAndKeepsDisabledFieldSeparate() {
        val diff = comparison.merchantDiff()
        assertThat(diff.added).containsExactly("lost")
        assertThat(diff.removed).containsExactly("new")
        assertThat(diff.modified).containsExactly("same")
        assertThat(diff.restricted).containsExactly("merchants.same.contacts.0.phone")
    }

    @Test fun wholeRestorePreservesLocalDraftAndRebasesIdentities() {
        val local = current.correction("owner").copy(note = "未提交修改")
        val restored = comparison.restoreDraft("owner", RestorePart.values().toSet())
        assertThat(restored.id).isNotEqualTo(local.id)
        assertThat(restored.baseVersion).isEqualTo(2)
        assertThat(restored.restoredFromVersion).isEqualTo(1)
        assertThat(restored.entryIds).containsExactly("same", "same")
        assertThat(restored.merchants.keys).containsExactly("lost", "same")
        assertThat(restored.name).isEqualTo("版本1")
        val rows = mergeMyFoodLists(listOf(restored, local), listOf(current), "owner")
        assertThat(rows.map { it.draft?.id }).containsExactly(restored.id, local.id)
        assertThat(rows.single { it.work != null }.draft?.note).isEqualTo("未提交修改")
    }

    @Test fun partialRestoreKeepsCurrentItemsAndCreatesIndependentDrafts() {
        val local = current.correction("owner").copy(name = "未提交")
        val restored = comparison.restoreDraft("owner", setOf(RestorePart.DETAILS))
        assertThat(restored.name).isEqualTo(old.content.name)
        assertThat(restored.merchants).isEqualTo(local.merchants)
        assertThat(restored.id).isNotEqualTo(local.id)
        assertThat(local.name).isEqualTo("未提交")
        assertThat(restored.merchants.getValue("same").contacts).isEmpty()
    }

    @Test fun adminRestrictionBlocksRestoreWhileAuthorCanPrepareReview() {
        val removed = current.copy(status = "removed", removedBy = "admin_takedown")
        assertThat(removed.takedownLabel).isEqualTo("管理员下架")
        val parts = setOf(RestorePart.ITEMS)
        assertThat(runCatching { comparison.copy(current = removed).restoreDraft("owner", parts) }.isFailure).isTrue()
        val own = removed.copy(removedBy = "author_takedown")
        assertThat(own.takedownLabel).isEqualTo("作者自行下架")
        assertThat(comparison.copy(current = own).restoreDraft("owner", parts).workId).isEqualTo(own.id)
    }
}
