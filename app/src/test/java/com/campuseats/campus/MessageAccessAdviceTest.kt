package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.MessageAccessAdviceOptions
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.validated
import com.campuseats.storage.db.CatalogImport
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class MessageAccessAdviceTest {
    private fun shop(name: String, advice: MessageAccessAdvice? = null) = RulePackMerchant(
        name = name, supplyMode = "CAMPUS_GROUP_MEAL", pickupPoints = listOf("北门"),
        groupTemplates = listOf(GroupRuleTemplate(referenceName = "规则", open = listOf("开团"))),
        messageAccess = advice,
    )

    private fun delivery(version: Int, merchants: List<Pair<String, RulePackMerchant>>) = CatalogDelivery(
        id = "work-origin", contentVersion = version, updated = 1_760_000_000L + version,
        entryIds = merchants.map { it.first },
        content = Submission(
            "示例大学", "东区", "东区午餐", "原作者甲", "", merchants.map { it.second },
            RULE_PACK_VERSION, AppVersion.current,
        ),
    )

    @Test
    fun optionalFieldRoundTripsAndOldListsStayValid() {
        val oldJson = """{"name":"老张","supplyMode":"CAMPUS_GROUP_MEAL"}"""
        assertThat(Json { ignoreUnknownKeys = true }.decodeFromString<RulePackMerchant>(oldJson).messageAccess)
            .isNull()
        val advice = MessageAccessAdvice(
            listOf("MUTE_ALLOW_ALL", "NO_MUTE_ALL", "NO_MUTE_ALL"),
            "  团长开团时会 @所有人，建议同时关注团长。  ",
        )
        val normalized = advice.normalized()!!
        assertThat(normalized.options).containsExactly("NO_MUTE_ALL", "MUTE_ALLOW_ALL").inOrder()
        assertThat(normalized.note).isEqualTo("团长开团时会 @所有人，建议同时关注团长。")
        assertThat(MessageAccessAdvice(listOf("UNKNOWN"), "  ").normalized()).isNull()
        val encoded = Json.encodeToString(shop("老张", normalized))
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<RulePackMerchant>(encoded)
        assertThat(decoded.messageAccess).isEqualTo(normalized)
        // Public file validation trims/normalizes and accepts legacy file without the field.
        val pack = RulePack("CAMPUS_RULE_PACK", 2, 1L, listOf(
            shop("老张", MessageAccessAdvice(listOf("GROUP_ANNOUNCEMENT"), " 新版说明 ")),
            shop("阿明"),
        ))
        val validated = pack.validated()
        assertThat(validated.merchants[0].messageAccess).isEqualTo(
            MessageAccessAdvice(listOf("GROUP_ANNOUNCEMENT"), "新版说明"),
        )
        assertThat(validated.merchants[1].messageAccess).isNull()
    }

    @Test
    fun adviceTravelsWithPrivateCopySubmissionAndDerivedMerge() {
        val advice = MessageAccessAdvice(listOf("FOLLOW_MEMBERS", "GROUP_ANNOUNCEMENT"), "关注团长").normalized()!!
        val v8 = delivery(8, listOf("e1" to shop("老张", advice), "e2" to shop("阿明")))
        val copied = buildCopiedDraft(v8)
        assertThat(copied.merchants.getValue("source:e1").messageAccess).isEqualTo(advice)
        assertThat(copied.merchants.getValue("source:e1").contacts).isEmpty()
        val submitted = copied.forReview("小周")
        assertThat(submitted.merchants[0].messageAccess).isEqualTo(advice)

        // Author edits the advice in their draft; snapshot detects it and staged revision labels it.
        val updatedAdvice = MessageAccessAdvice(listOf("NO_MUTE_ALL"), "改为关闭免打扰")
        val authorDraft = copied.copy(
            author = "小周",
            merchants = copied.merchants + ("source:e1" to copied.merchants.getValue("source:e1").copy(messageAccess = updatedAdvice)),
        )
        val draftSnap = ShareableMerchantSnapshot.fromWorkMerchant(authorDraft.merchants.getValue("source:e1"))
        val workSnap = ShareableMerchantSnapshot.fromWorkMerchant(shop("老张", advice))
        assertThat(draftSnap.canonicalFieldValue(ShareableField.MESSAGE_ACCESS))
            .isNotEqualTo(workSnap.canonicalFieldValue(ShareableField.MESSAGE_ACCESS))
        val updatedSnap = ShareableMerchantSnapshot.fromWorkMerchant(shop("老张", updatedAdvice))
        assertThat(updatedSnap.applyFields(shop("老张", advice), setOf(ShareableField.MESSAGE_ACCESS)).messageAccess)
            .isEqualTo(updatedAdvice)

        // Upstream list updates advice in v9: merge shows it as a selectable field and applies it.
        val v9 = delivery(9, listOf(
            "e1" to shop("老张", MessageAccessAdvice(listOf("MUTE_ALLOW_ME"), "新建议")),
            "e2" to shop("阿明"),
        ))
        val baseDraft = buildCopiedDraft(v8)
        val preview = buildDraftUpdatePreview(baseDraft, v9)
        val field = preview.updated.single { it.sourceEntryId == "e1" }.fields.single()
        assertThat(field.field).isEqualTo(ShareableField.MESSAGE_ACCESS)
        assertThat(field.conflict).isFalse()
        val merged = applyDraftMerge(
            baseDraft, preview,
            DraftMergeSelection(updatedFields = mapOf("source:e1" to setOf(ShareableField.MESSAGE_ACCESS))),
        ).draft
        assertThat(merged.merchants.getValue("source:e1").messageAccess)
            .isEqualTo(MessageAccessAdvice(listOf("MUTE_ALLOW_ME"), "新建议"))
        // And a conflicting local edit is preserved instead of overwritten.
        val conflictPreview = buildDraftUpdatePreview(authorDraft, v9)
        assertThat(conflictPreview.updated.single().fields.single().conflict).isTrue()
        val conflictResult = applyDraftMerge(
            authorDraft, conflictPreview,
            DraftMergeSelection(updatedFields = mapOf("source:e1" to setOf(ShareableField.MESSAGE_ACCESS))),
        )
        assertThat(conflictResult.draft.merchants.getValue("source:e1").messageAccess).isEqualTo(updatedAdvice)
        assertThat(conflictResult.preservedConflicts).isNotEmpty()
    }

    @Test
    fun receiverDetailSourcesComeFromImportedSnapshotsOnlyAndNeverTouchOtherState() {
        val advice = MessageAccessAdvice(listOf("MUTE_ALLOW_ALL"), "开团时会 @所有人")
        val snapshot = Json.encodeToString(shop("老张", advice))
        val row = CatalogImport("w1", "e1", "merchant-1", 2, "示例大学", "东区", "东区午餐", "原作者甲", snapshot)
        val sources = listOf(row).messageAdviceSources()
        assertThat(sources).hasSize(1)
        assertThat(sources[0].workName).isEqualTo("东区午餐")
        assertThat(sources[0].author).isEqualTo("原作者甲")
        assertThat(sources[0].advice).isEqualTo(advice)
        val oldRow = CatalogImport("w2", "e2", "merchant-1", 1, "示例大学", "东区", "旧清单", "作者乙",
            """{"name":"老张","supplyMode":"CAMPUS_GROUP_MEAL"}""")
        assertThat(listOf(oldRow).messageAdviceSources()).isEmpty()
        // Display labels are human-readable and include the supplement; options are fixed codes only.
        assertThat(MessageAccessAdviceOptions.label("MUTE_ALLOW_ALL")).contains("@所有人")
        assertThat(MessageAccessAdviceOptions.all.map { it.code })
            .containsExactly(
                "NO_MUTE_ALL", "MUTE_ALLOW_ME", "MUTE_ALLOW_ALL", "GROUP_ANNOUNCEMENT", "FOLLOW_MEMBERS",
            )
            .inOrder()
    }

    @Test
    fun comboPresetIsDefaultAndClassifiesSelectionState() {
        // 推荐默认组合：@我 + @所有人 + 群公告，顺序即建议优先级。
        assertThat(MessageAccessAdviceOptions.defaultOptions())
            .containsExactly("MUTE_ALLOW_ME", "MUTE_ALLOW_ALL", "GROUP_ANNOUNCEMENT")
            .inOrder()
        val combo = MessageAccessAdviceOptions.comboCodes
        assertThat(combo.all { MessageAccessAdviceOptions.isComboCode(it) }).isTrue()
        assertThat(MessageAccessAdviceOptions.isComboCode("FOLLOW_MEMBERS")).isFalse()
        assertThat(MessageAccessAdviceOptions.comboState(combo))
            .isEqualTo(MessageAccessAdviceOptions.ComboState.ALL)
        assertThat(MessageAccessAdviceOptions.comboState(listOf("MUTE_ALLOW_ME", "GROUP_ANNOUNCEMENT")))
            .isEqualTo(MessageAccessAdviceOptions.ComboState.PARTIAL)
        assertThat(MessageAccessAdviceOptions.comboState(listOf("FOLLOW_MEMBERS")))
            .isEqualTo(MessageAccessAdviceOptions.ComboState.NONE)
    }

    @Test
    fun displayRowsGroupComboPresetAndKeepIndependentsSeparate() {
        val all = MessageAccessAdviceOptions.defaultOptions() +
            listOf("NO_MUTE_ALL", "FOLLOW_MEMBERS")
        val rows = MessageAccessAdviceOptions.displayRows(all)
        assertThat(rows.map { it.code }).containsExactly(
            "NO_MUTE_ALL", MessageAccessAdviceOptions.COMBO_PRESET, "FOLLOW_MEMBERS",
        ).inOrder()
        assertThat(rows.first { it.isComboPreset }.label)
            .isEqualTo(MessageAccessAdviceOptions.COMBO_PRESET_LABEL)

        val partial = MessageAccessAdviceOptions.displayRows(listOf("MUTE_ALLOW_ME", "FOLLOW_MEMBERS"))
        assertThat(partial.map { it.code }).containsExactly("MUTE_ALLOW_ME", "FOLLOW_MEMBERS").inOrder()

        assertThat(MessageAccessAdviceOptions.displayRows(emptyList())).isEmpty()
    }

    @Test
    fun defaultComboAdvicePersistsAndLegacyDataStaysCompatible() {
        val advice = MessageAccessAdvice(MessageAccessAdviceOptions.defaultOptions(), "优先接收 @我 和 @所有人")
        val normalized = advice.normalized()!!
        assertThat(normalized.options)
            .containsExactly("MUTE_ALLOW_ME", "MUTE_ALLOW_ALL", "GROUP_ANNOUNCEMENT")
            .inOrder()
        val encoded = Json.encodeToString(shop("老张", normalized))
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<RulePackMerchant>(encoded)
        assertThat(decoded.messageAccess).isEqualTo(normalized)

        // 旧清单缺少该字段仍为 null；历史选项原样保留，不被升级成默认组合。
        val oldJson = """{"name":"老张","supplyMode":"CAMPUS_GROUP_MEAL"}"""
        assertThat(Json { ignoreUnknownKeys = true }.decodeFromString<RulePackMerchant>(oldJson).messageAccess)
            .isNull()
        val legacy = MessageAccessAdvice(listOf("MUTE_ALLOW_ALL"), "历史建议").normalized()!!
        assertThat(legacy.options).containsExactly("MUTE_ALLOW_ALL")
    }
}