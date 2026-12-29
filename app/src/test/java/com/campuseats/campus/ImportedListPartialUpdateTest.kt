package com.campuseats.campus

import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ImportedListPartialUpdateTest {

    private fun merchant(
        name: String = "测试商家",
        ruleNote: String = "10:00 截单",
    ) = RulePackMerchant(
        name = name,
        supplyMode = "CAMPUS_GROUP_MEAL",
        ruleNote = ruleNote,
    )

    private fun catalogWork(id: String = "w1", version: Int = 2) = CatalogWork(
        id = id,
        school = "广东工业大学",
        campus = "大学城校区",
        name = "午饭合集",
        author = "作者",
        note = "",
        contentVersion = version,
        updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION,
        senderAppVersion = AppVersion.current,
        merchants = listOf(CatalogMerchant("e1", "商家A"), CatalogMerchant("e2", "商家B")),
    )

    private fun delivery(
        version: Int,
        merchants: List<RulePackMerchant>,
        entryIds: List<String>,
        contactStates: Map<String, CatalogContactState> = emptyMap(),
    ) = CatalogDelivery(
        id = "w1",
        contentVersion = version,
        updated = 1_760_000_000L,
        entryIds = entryIds,
        contactStates = contactStates,
        content = Submission(
            school = "广东工业大学",
            campus = "大学城校区",
            name = "午饭合集",
            author = "作者",
            note = "",
            merchants = merchants,
            schemaVersion = RULE_PACK_VERSION,
            senderAppVersion = AppVersion.current,
        ),
    )

    @Test
    fun previewExcludesDisabledContactsByDefault() {
        val base = delivery(
            version = 1,
            merchants = listOf(
                merchant("商家A", "10:00 截单").copy(
                    contacts = listOf(RulePackContact(wechatId = "old_wx")),
                ),
            ),
            entryIds = listOf("e1"),
            contactStates = mapOf("e1" to CatalogContactState(CatalogContactState.AVAILABLE, "r1")),
        )
        val latest = delivery(
            version = 2,
            merchants = listOf(merchant("商家A", "10:00 截单")),
            entryIds = listOf("e1"),
            contactStates = mapOf("e1" to CatalogContactState(CatalogContactState.DISABLED, "r2")),
        )

        val defaultPreview = buildCatalogUpdatePreview(catalogWork(), base, latest)
        assertThat(defaultPreview.hasChanges).isFalse()

        val withDisabled = buildCatalogUpdatePreview(catalogWork(), base, latest, includeDisabled = true)
        assertThat(withDisabled.updated).hasSize(1)
    }

    @Test
    fun safeSelectionExcludesConflictsContactsAndBlockedAdditions() {
        val ruleChange = CatalogFieldChange(ShareableField.RULE_NOTE, "10:00 截单", "10:30 截单")
        val conflictChange = CatalogFieldChange(ShareableField.BASIC_INFO, "旧店名", "新店名", localValue = "我改的店名")
        val contactChange = CatalogFieldChange(ShareableField.CONTACTS, "", "确认后获取文字联系方式")
        val preview = CatalogUpdatePreview(
            work = catalogWork(),
            baselineVersion = 1,
            latest = delivery(2, listOf(merchant("商家A"), merchant("商家B")), listOf("e1", "e2")),
            added = listOf("e_ok" to merchant("新店OK"), "e_blocked" to merchant("新店拦截")),
            updated = listOf(
                CatalogUpdatedEntry(
                    entryId = "e1",
                    name = "商家A",
                    old = merchant("旧店名", "10:00 截单"),
                    new = merchant("新店名", "10:30 截单"),
                    changes = listOf(ruleChange, conflictChange, contactChange),
                    conflictFields = listOf(conflictChange),
                ),
            ),
            removed = listOf(CatalogRemovedEntry("e_old", "已移除", merchant("已移除"))),
            blockedAdditions = setOf("e_blocked"),
        )

        val safe = preview.safeSelection()
        assertThat(safe.addedEntryIds).containsExactly("e_ok")
        assertThat(safe.updatedFields["e1"]).containsExactly(ShareableField.RULE_NOTE)
        assertThat(safe.removedEntryIds).containsExactly("e_old")
    }
}
