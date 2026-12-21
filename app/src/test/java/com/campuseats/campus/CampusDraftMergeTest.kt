package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CampusDraftMergeTest {
    @get:Rule val tempFolder = TemporaryFolder()

    private fun merchant(name: String, pickup: String = "北门", note: String? = null, stop: List<String> = emptyList()) =
        RulePackMerchant(
            name = name, supplyMode = "CAMPUS_GROUP_MEAL", pickupPoints = listOf(pickup), ruleNote = note,
            groupTemplates = if (stop.isEmpty()) emptyList() else listOf(
                GroupRuleTemplate(referenceName = "规则", stop = stop),
            ),
        )

    private fun delivery(
        version: Int, merchants: List<Pair<String, RulePackMerchant>>, name: String = "东区午餐", author: String = "原作者甲",
    ) = CatalogDelivery(
        id = "work-origin", contentVersion = version, updated = 1_760_000_000L + version,
        entryIds = merchants.map { it.first },
        content = Submission(
            school = "示例大学", campus = "东区", name = name, author = author, note = "原说明",
            merchants = merchants.map { it.second }, schemaVersion = RULE_PACK_VERSION,
            senderAppVersion = AppVersion.current,
        ),
    )

    private fun v8() = delivery(8, listOf("e1" to merchant("老张", note = "旧说明"), "e2" to merchant("阿明", pickup = "南门")))

    private fun v9() = delivery(
        9, listOf(
            "e1" to merchant("老张", pickup = "东门", note = "原作者新说明"),
            "e2" to merchant("阿明", pickup = "南门", stop = listOf("停接")),
            "e3" to merchant("新店", pickup = "北门"),
        ),
    )

    @Test
    fun showsBothSidesChangesAndMergesOnlySelectedAddedEntryPreservingConflicts() = runBlocking {
        val copied = buildCopiedDraft(v8())
        val editedMerchants = copied.merchants.toMutableMap().apply {
            put("source:e1", getValue("source:e1").copy(ruleNote = "我的说明"))
            put("local-1", merchant("我的自选店", pickup = "西门"))
        }
        val draft = copied.copy(author = "小周", merchants = editedMerchants)
        val preview = buildDraftUpdatePreview(draft, v9())
        assertThat(preview.baselineVersion).isEqualTo(8)
        assertThat(preview.latestVersion).isEqualTo(9)
        assertThat(preview.added.map { it.merchant.name }).containsExactly("新店")
        assertThat(preview.myAdded).containsExactly("我的自选店")
        assertThat(preview.myFieldEdits.map { it.entryName to it.fieldLabel }).contains("老张" to "发团规律说明")

        val e1 = preview.updated.single { it.sourceEntryId == "e1" }
        val note = e1.fields.single { it.field == ShareableField.RULE_NOTE }
        assertThat(note.conflict).isTrue()
        assertThat(note.myText).isEqualTo("我的说明")
        assertThat(note.latestText).isEqualTo("原作者新说明")
        val pickup = e1.fields.single { it.field == ShareableField.PICKUP_POINTS }
        assertThat(pickup.conflict).isFalse()
        assertThat(preview.updated.single { it.sourceEntryId == "e2" }.fields.single().field)
            .isEqualTo(ShareableField.STOP_KEYWORDS)

        // Acceptance: only pick the new merchant from v9; same-field conflict must keep author's edit.
        val result = applyDraftMerge(
            draft, preview,
            DraftMergeSelection(addedKeys = setOf("source:e3"), updatedFields = mapOf("source:e1" to setOf(ShareableField.RULE_NOTE))),
        )
        assertThat(result.added).containsExactly("新店")
        assertThat(result.updated).isEmpty()
        assertThat(result.preservedConflicts).contains("老张 · 发团规律说明：保留你的修改")
        val merged = result.draft
        assertThat(merged.merchants).hasSize(4)
        assertThat(merged.merchants.getValue("source:e1").ruleNote).isEqualTo("我的说明")
        assertThat(merged.merchants.getValue("source:e1").pickupPoints).containsExactly("北门")
        assertThat(merged.merchants.getValue("source:e2").groupTemplates).isEmpty()
        assertThat(merged.merchants.getValue("source:e3").name).isEqualTo("新店")
        assertThat(merged.merchants.getValue("local-1").name).isEqualTo("我的自选店")
        assertThat(merged.sourceVersion).isEqualTo(9)
        assertThat(merged.sourceName).isEqualTo("东区午餐")
        assertThat(merged.sourceAuthor).isEqualTo("原作者甲")
        assertThat(merged.sourceBaseline?.contentVersion).isEqualTo(9)
        assertThat(merged.sourceEntryIds["source:e3"]).isEqualTo("e3")

        val store = CampusListDraftStore(tempFolder.newFolder("drafts"))
        store.save(merged)
        val reopened = store.list().single()
        assertThat(reopened.sourceVersion).isEqualTo(9)
        assertThat(reopened.sourceWorkId).isEqualTo("work-origin")
        assertThat(reopened.sourceEntryIds["source:e1"]).isEqualTo("e1")
        assertThat(reopened.sourceEntryIds["source:e3"]).isEqualTo("e3")
        assertThat(reopened.merchants.getValue("source:e1").ruleNote).isEqualTo("我的说明")
        assertThat(reopened.merchants.getValue("local-1").name).isEqualTo("我的自选店")

        // Re-applying the same preview or building a new preview is idempotent: no duplicates.
        val repeated = applyDraftMerge(merged, preview, DraftMergeSelection(addedKeys = setOf("source:e3")))
        assertThat(repeated.alreadyApplied).isTrue()
        assertThat(repeated.draft.merchants).hasSize(4)
        assertThat(buildDraftUpdatePreview(reopened, v9()).hasOriginChanges).isFalse()
    }

    @Test
    fun partialFieldMergeRemovesSelectedEntryWithoutTouchingOthersAndSkipChangesNothing() = runBlocking {
        val draft = buildCopiedDraft(v8())
        val preview = buildDraftUpdatePreview(draft, v9())
        val result = applyDraftMerge(
            draft, preview,
            DraftMergeSelection(
                updatedFields = mapOf(
                    "source:e1" to setOf(ShareableField.RULE_NOTE, ShareableField.PICKUP_POINTS),
                    "source:e2" to setOf(ShareableField.STOP_KEYWORDS),
                ),
                removedKeys = emptySet(),
            ),
        )
        // Unedited fields merge safely; a field the author changed would be kept instead (covered above).
        assertThat(result.draft.merchants.getValue("source:e1").ruleNote).isEqualTo("原作者新说明")
        assertThat(result.draft.merchants.getValue("source:e1").pickupPoints).containsExactly("东门")
        assertThat(result.preservedConflicts).isEmpty()
        assertThat(result.draft.merchants.getValue("source:e2").groupTemplates.single().stop).containsExactly("停接")
        assertThat(result.draft.merchants.keys).containsExactly("source:e1", "source:e2")
        assertThat(result.updated).containsExactly("老张", "阿明")

        // Removing a selected entry removes its draft/source metadata and keeps unrelated entries.
        val v10 = delivery(
            10,
            listOf(
                "e1" to merchant("老张", pickup = "东门", note = "原作者新说明"),
            ),
        )
        val draft2 = buildCopiedDraft(v9())
        val pre2 = buildDraftUpdatePreview(draft2, v10)
        assertThat(pre2.removed.map { it.sourceEntryId }).containsExactly("e2", "e3")
        val r2 = applyDraftMerge(draft2, pre2, DraftMergeSelection(removedKeys = setOf("source:e2")))
        assertThat(r2.removed).containsExactly("阿明")
        assertThat(r2.draft.merchants.keys).containsExactly("source:e1", "source:e3")
        assertThat(r2.draft.sourceEntryIds).doesNotContainKey("source:e2")

        // Skip this version (empty selection) advances baseline only, leaving content untouched.
        val draft3 = buildCopiedDraft(v8())
        val preview3 = buildDraftUpdatePreview(draft3, v9())
        val skip = applyDraftMerge(draft3, preview3, DraftMergeSelection())
        assertThat(skip.draft.merchants).isEqualTo(draft3.merchants)
        assertThat(skip.draft.sourceVersion).isEqualTo(9)
        assertThat(skip.draft.sourceEntryIds).isEqualTo(draft3.sourceEntryIds)
        // Cancel is represented by simply not saving; original draft object is immutable.
        assertThat(draft3.sourceVersion).isEqualTo(8)
        assertThat(draft3.merchants).hasSize(2)
    }
}