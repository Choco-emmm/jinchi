package com.campuseats.storage.backup

import com.campuseats.campus.CampusScopeTarget
import com.campuseats.campus.CatalogDelivery
import com.campuseats.campus.Submission
import com.campuseats.storage.ChannelPlatform
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class CreatorDraftBackupTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun richDraft(
        id: String = "11111111-1111-4111-8111-111111111111",
        updatedAt: Long = 1_760_950_000_000L,
        includeSensitiveInputs: Boolean = false,
    ): CampusListDraft {
        val merchant = RulePackMerchant(
            name = "示例脆皮鸡拌饭",
            supplyMode = "CAMPUS_GROUP_MEAL",
            venueKind = "GENERIC",
            aliases = listOf("脆皮鸡"),
            channels = listOf(RulePackChannel(ChannelPlatform.WECHAT_GROUP, "晚间团餐", "示例群接龙")),
            canteen = "示例三饭",
            floor = "二楼",
            stall = "二号档口",
            ruleNote = "16:30 开团，17:30 截单",
            pickupPoints = listOf("西区宿舍楼下", "图书馆北门"),
            contacts = listOf(
                RulePackContact(
                    wechatId = "demo_wx_01",
                    phone = "13800000001",
                    qrBase64 = if (includeSensitiveInputs) "data:image/png;base64,SENSITIVE_QR_CODE_PAYLOAD" else "",
                    joinInstructions = "备注校区楼栋",
                ),
            ),
            messageAccess = MessageAccessAdvice(
                options = MessageAccessAdviceOptions.defaultOptions(),
                note = "群公告必看",
            ),
            publicIntro = "分量足，可免辣",
            entryKind = ENTRY_KIND_MERCHANT,
            placeId = "local-place-stall-01",
            placeKind = "STALL",
            parentCanteenId = "local-place-canteen-01",
            recommendedDish = RecommendedDish(
                name = "蜜汁脆皮鸡饭",
                price = "15元",
                location = "三饭二楼",
                mealPeriods = listOf("LUNCH", "DINNER"),
                reason = "出餐稳定",
                image = if (includeSensitiveInputs) "file:///data/user/0/personal_dish_photo.jpg" else null,
            ),
        )
        val baseline = CatalogDelivery(
            id = "work-origin-01",
            contentVersion = 1,
            updated = 1_760_800_000L,
            entryIds = listOf("origin-entry-01"),
            content = Submission(
                school = "示例大学",
                campus = "北校区",
                name = "原校园清单",
                author = "原作者",
                note = "原说明",
                merchants = listOf(merchant),
                schemaVersion = RULE_PACK_VERSION,
                senderAppVersion = AppVersion(100, "1.0.0"),
                cover = if (includeSensitiveInputs) {
                    ListCover(kind = ListCover.KIND_PHOTO, image = "data:image/jpeg;base64,BASELINE_PHOTO")
                } else {
                    ListCover(kind = ListCover.KIND_ILLUSTRATION, illustration = "noodle")
                },
            ),
            confirmToken = if (includeSensitiveInputs) "secret-confirm-token" else "",
            importReceipt = if (includeSensitiveInputs) "secret-import-receipt" else "",
        )
        return CampusListDraft(
            id = id,
            name = "示例高校夜宵清单",
            author = "示例创作者",
            note = "个人整理草稿",
            merchants = mapOf("local-merchant-stable-01" to merchant),
            school = "示例大学",
            campus = "北校区",
            workId = "work-rev-01",
            owner = "author-demo-01",
            baseVersion = 3,
            entryIds = mapOf("local-merchant-stable-01" to "entry-rev-01"),
            sourceWorkId = "work-origin-01",
            sourceAuthor = "原作者",
            sourceName = "原校园清单",
            sourceVersion = 1,
            sourceEntryIds = mapOf("local-merchant-stable-01" to "origin-entry-01"),
            sourceBaseline = baseline,
            themes = listOf("夜宵", "性价比"),
            cover = if (includeSensitiveInputs) {
                ListCover(
                    kind = ListCover.KIND_PHOTO,
                    illustration = "rice_bowl",
                    image = "data:image/jpeg;base64,PERSONAL_COVER_PHOTO",
                )
            } else {
                ListCover(kind = ListCover.KIND_ILLUSTRATION, illustration = "rice_bowl")
            },
            recommendations = listOf(
                ListRecommendation(
                    id = "rec-01",
                    kind = ListRecommendation.KIND_ITEM,
                    name = "双拼烧鸭饭",
                    merchantName = "示例烧腊铺",
                    placeName = "二饭一楼",
                    priceText = "16元",
                    reason = "现斩不柴",
                    coverIllustration = "roast_duck",
                    sourceMenuItemId = "local-menu-01",
                    sourcePlaceId = "local-place-02",
                ),
            ),
            hasRevisionDetails = true,
            scopeKind = "MULTI_CAMPUS",
            scopeTargets = listOf(
                CampusScopeTarget("示例大学", "北校区"),
                CampusScopeTarget("示例大学", "南校区"),
            ),
            region = "示例大学城",
            sortOrder = 2,
            createdAtEpochMillis = 1_760_900_000_000L,
            updatedAtEpochMillis = updatedAt,
            sections = listOf("正餐主推", "深夜加餐"),
            titleCustomized = true,
            coverCustomized = true,
        )
    }

    @Test
    fun goldenSampleV1DecodesCleanlyAndContainsExpectedSchema() {
        val stream = javaClass.classLoader!!.getResourceAsStream("creator-draft-backup-v1-sample.json")
        assertThat(stream).isNotNull()
        val raw = stream!!.bufferedReader().use { it.readText() }

        val decoded = CreatorDraftBackup.decode(raw)
        assertThat(decoded.type).isEqualTo(CREATOR_DRAFT_BACKUP_TYPE)
        assertThat(decoded.schemaVersion).isEqualTo(1)
        assertThat(decoded.minSupportedSchemaVersion).isEqualTo(1)
        assertThat(decoded.drafts).hasSize(2)

        val first = decoded.drafts[0]
        assertThat(first.name).isEqualTo("示例高校周边夜宵清单")
        assertThat(first.titleCustomized).isTrue()
        assertThat(first.coverCustomized).isTrue()
        assertThat(first.scopeKind).isEqualTo("MULTI_CAMPUS")
        assertThat(first.scopeTargets).hasSize(2)
        assertThat(first.sections).containsExactly("正餐主推", "深夜加餐").inOrder()
        assertThat(first.recommendations).hasSize(1)
        assertThat(first.recommendations.single().sourceMenuItemId).isEqualTo("local-menu-demo-01")
        assertThat(first.recommendations.single().sourcePlaceId).isEqualTo("place-demo-canteen-02")

        val second = decoded.drafts[1]
        assertThat(second.workId).isEqualTo("work-demo-02")
        assertThat(second.baseVersion).isEqualTo(2)
        assertThat(second.sourceWorkId).isEqualTo("work-origin-01")
        assertThat(second.sourceBaseline).isNotNull()
        assertThat(second.hasRevisionDetails).isTrue()

        // Golden sample must not contain any QR code, photo, or sensitive token keys.
        assertThat(raw).doesNotContain("qrBase64")
        assertThat(raw).doesNotContain("apiKey")
        assertThat(raw).doesNotContain("watchSources")
        assertThat(raw).doesNotContain("permissions")
    }

    @Test
    fun roundTripPreservesAllDraftFieldsAndStripsSensitiveData(): Unit = runBlocking {
        val storeDir = temp.newFolder("roundtrip_store")
        val store = CampusListDraftStore(storeDir)
        val input = richDraft(includeSensitiveInputs = true)
        store.save(input)

        val exported = CreatorDraftBackup.export(store, exportedAtEpochMillis = 1_761_000_000_000L)
        assertThat(exported.draftCount).isEqualTo(1)
        assertThat(exported.file.type).isEqualTo(CREATOR_DRAFT_BACKUP_TYPE)
        assertThat(exported.file.schemaVersion).isEqualTo(CREATOR_DRAFT_BACKUP_SCHEMA_VERSION)
        assertThat(exported.file.minSupportedSchemaVersion)
            .isEqualTo(CREATOR_DRAFT_BACKUP_MIN_SUPPORTED_SCHEMA_VERSION)

        // Strict exclusions: zero QR codes, zero personal photos, zero session tokens, zero keys/permissions/bindings.
        val json = exported.json
        assertThat(json).doesNotContain("qrBase64")
        assertThat(json).doesNotContain("SENSITIVE_QR_CODE_PAYLOAD")
        assertThat(json).doesNotContain("PERSONAL_COVER_PHOTO")
        assertThat(json).doesNotContain("BASELINE_PHOTO")
        assertThat(json).doesNotContain("personal_dish_photo.jpg")
        assertThat(json).doesNotContain("secret-confirm-token")
        assertThat(json).doesNotContain("secret-import-receipt")
        assertThat(json).doesNotContain("watchSources")
        assertThat(json).doesNotContain("apiKey")
        assertThat(json).doesNotContain("permissions")

        val decoded = CreatorDraftBackup.decode(json)
        val restored = decoded.drafts.single()
        val expectedSanitized = CreatorDraftBackup.sanitize(input)
        assertThat(restored).isEqualTo(expectedSanitized)

        // Verify sanitized fields explicitly.
        val restoredMerchant = restored.merchants.getValue("local-merchant-stable-01")
        assertThat(restoredMerchant.contacts.single().wechatId).isEqualTo("demo_wx_01")
        assertThat(restoredMerchant.contacts.single().phone).isEqualTo("13800000001")
        assertThat(restoredMerchant.contacts.single().qrBase64).isEmpty()
        assertThat(restoredMerchant.recommendedDish?.image).isNull()
        assertThat(restored.cover?.kind).isEqualTo(ListCover.KIND_COLLAGE)
        assertThat(restored.cover?.image).isNull()
        assertThat(restored.sourceBaseline?.confirmToken).isEmpty()
        assertThat(restored.sourceBaseline?.importReceipt).isEmpty()
    }

    @Test
    fun fullLifecycleExportRestartSameAppOverwriteIndependentInstallEditReExport(): Unit = runBlocking {
        val originalDir = temp.newFolder("lifecycle_origin")
        val store1 = CampusListDraftStore(originalDir)
        val draftA = richDraft(id = "11111111-1111-4111-8111-111111111111", updatedAt = 1_760_950_000_000L)
        val draftB = CampusListDraft(
            id = "22222222-2222-4222-8222-222222222222",
            name = "第二份草稿",
            author = "作者B",
            note = "备注B",
            merchants = emptyMap(),
            sortOrder = 1,
            createdAtEpochMillis = 1_760_900_000_000L,
            updatedAtEpochMillis = 1_760_940_000_000L,
        )
        store1.save(draftA)
        store1.save(draftB)

        // 1. Export
        val export1 = CreatorDraftBackup.export(store1, exportedAtEpochMillis = 1_761_000_000_000L)

        // 2. Restart (new store instance on same dir)
        val restartedStore = CampusListDraftStore(originalDir)
        assertThat(restartedStore.list().map { it.id }).containsExactly(draftA.id, draftB.id)

        // 3. Same-app overwrite (simulate older draftA locally, newer incoming should overwrite it)
        restartedStore.save(draftA.copy(name = "旧名称", updatedAtEpochMillis = 1_760_910_000_000L))
        val sameAppSummary = CreatorDraftBackup.restoreIncremental(restartedStore, export1.json)
        assertThat(sameAppSummary.updated).isEqualTo(1)
        assertThat(sameAppSummary.unchanged).isEqualTo(1)
        assertThat(restartedStore.list().first { it.id == draftA.id }.name).isEqualTo(draftA.name)

        // 4. Independent install import (brand new empty store)
        val independentDir = temp.newFolder("lifecycle_independent")
        val independentStore = CampusListDraftStore(independentDir)
        val independentSummary = CreatorDraftBackup.restoreIncremental(independentStore, export1.json)
        assertThat(independentSummary.added).isEqualTo(2)
        assertThat(independentSummary.updated).isEqualTo(0)
        assertThat(independentStore.list()).hasSize(2)

        // 5. Reopen / edit on independent install
        val reopened = independentStore.list().first { it.id == draftA.id }
        val edited = reopened.copy(
            name = "换机后继续编辑的清单",
            sections = reopened.sections + "新增分区",
            updatedAtEpochMillis = 1_761_100_000_000L,
        )
        independentStore.save(edited)

        // 6. Re-export and verify edited fields survive round-trip
        val export2 = CreatorDraftBackup.export(independentStore, exportedAtEpochMillis = 1_761_200_000_000L)
        val decoded2 = CreatorDraftBackup.decode(export2.json)
        val roundTrippedEdited = decoded2.drafts.first { it.id == draftA.id }
        assertThat(roundTrippedEdited.name).isEqualTo("换机后继续编辑的清单")
        assertThat(roundTrippedEdited.sections).containsExactly("正餐主推", "深夜加餐", "新增分区").inOrder()
        assertThat(roundTrippedEdited.updatedAtEpochMillis).isEqualTo(1_761_100_000_000L)
    }

    @Test
    fun duplicateImportIsIdempotentAndNewerLocalWins(): Unit = runBlocking {
        val storeDir = temp.newFolder("idempotent_store")
        val store = CampusListDraftStore(storeDir)
        val draft = richDraft(updatedAt = 1_760_950_000_000L)
        store.save(draft)

        val backup = CreatorDraftBackup.export(store, exportedAtEpochMillis = 1_761_000_000_000L).json

        // Repeated import on same store -> zero duplicates, zero changes
        val repeat1 = CreatorDraftBackup.restoreIncremental(store, backup)
        val repeat2 = CreatorDraftBackup.restoreIncremental(store, backup)
        assertThat(repeat1.added).isEqualTo(0)
        assertThat(repeat1.updated).isEqualTo(0)
        assertThat(repeat1.preservedLocal).isEqualTo(0)
        assertThat(repeat1.unchanged).isEqualTo(1)
        assertThat(repeat2).isEqualTo(repeat1)
        assertThat(store.list()).hasSize(1)

        // Newer local edit must be preserved when importing older backup
        val newerLocal = draft.copy(
            name = "本机最新修改",
            updatedAtEpochMillis = 1_761_500_000_000L,
        )
        store.save(newerLocal)
        val afterNewerLocal = CreatorDraftBackup.restoreIncremental(store, backup)
        assertThat(afterNewerLocal.preservedLocal).isEqualTo(1)
        assertThat(afterNewerLocal.updated).isEqualTo(0)
        assertThat(afterNewerLocal.added).isEqualTo(0)
        assertThat(store.list().single().name).isEqualTo("本机最新修改")
        assertThat(store.list().single().updatedAtEpochMillis).isEqualTo(1_761_500_000_000L)
    }

    @Test
    fun missingLocalMerchantAndPlaceRefsStayRecognizableAndNeverAutoLinkByName(): Unit = runBlocking {
        val originStore = CampusListDraftStore(temp.newFolder("missing_ref_origin"))
        val originalDraft = richDraft()
        originStore.save(originalDraft)
        val backupJsonText = CreatorDraftBackup.export(originStore, 1_761_000_000_000L).json

        // Restore into an independent install that does NOT have "local-merchant-stable-01",
        // but DOES have a different local merchant with the EXACT same name.
        val targetStore = CampusListDraftStore(temp.newFolder("missing_ref_target"))
        CreatorDraftBackup.restoreIncremental(targetStore, backupJsonText)

        val restored = targetStore.list().single()
        assertThat(restored.merchants).containsKey("local-merchant-stable-01")
        assertThat(restored.recommendations.single().sourceMenuItemId).isEqualTo("local-menu-01")
        assertThat(restored.recommendations.single().sourcePlaceId).isEqualTo("local-place-02")

        val sameNameDifferentIdChoice = RulePackChoice(
            id = "local-merchant-different-999",
            merchant = RulePackMerchant(
                name = "示例脆皮鸡拌饭",
                supplyMode = "CAMPUS_GROUP_MEAL",
                publicIntro = "另一家同名商家",
            ),
            availablePoints = listOf("东门"),
        )
        val independentCatalog = RulePackCatalog(
            choices = listOf(sameNameDifferentIdChoice),
            updatedAtEpochMillis = 1_761_000_000_000L,
        )

        val resumed = restored.resume(independentCatalog)
        // Missing ref stays recognizable & editable under its original stable ID,
        // and the same-name local merchant stays completely separate (never auto-linked).
        assertThat(resumed.choices.map { it.id })
            .containsExactly("local-merchant-stable-01", "local-merchant-different-999")
            .inOrder()
        val missingRefChoice = resumed.choices.first { it.id == "local-merchant-stable-01" }
        assertThat(missingRefChoice.merchant.name).isEqualTo("示例脆皮鸡拌饭")
        assertThat(missingRefChoice.merchant.placeId).isEqualTo("local-place-stall-01")
        assertThat(missingRefChoice.merchant.parentCanteenId).isEqualTo("local-place-canteen-01")
        assertThat(missingRefChoice.availablePoints).containsExactly("西区宿舍楼下", "图书馆北门")
    }

    @Test
    fun corruptedWrongTypeAndFutureVersionFilesFailCleanlyWithoutAlteringExistingDrafts(): Unit = runBlocking {
        val storeDir = temp.newFolder("corrupt_reject_store")
        val store = CampusListDraftStore(storeDir)
        val existing = richDraft(id = UUID.randomUUID().toString(), updatedAt = 1_760_950_000_000L)
        store.save(existing)

        val invalidInputs = listOf(
            "" to "为空",
            "{not valid json" to "损坏",
            "[]" to "损坏",
            """{"type":"CAMPUS_RULE_PACK","schemaVersion":2,"updatedAtEpochMillis":1,"merchants":[]}""" to "规则包",
            """{"schemaVersion":2,"mode":"FULL","exportedAtEpochMillis":1,"merchants":[]}""" to "个人全量备份",
            """{"type":"UNKNOWN_TYPE","schemaVersion":1,"minSupportedSchemaVersion":1,"exportedAtEpochMillis":1,"drafts":[]}""" to "类型不匹配",
            """{"type":"JINCHI_CREATOR_DRAFT_BACKUP","schemaVersion":99,"minSupportedSchemaVersion":1,"exportedAtEpochMillis":1,"drafts":[]}""" to "高于当前今吃支持的版本",
            """{"type":"JINCHI_CREATOR_DRAFT_BACKUP","schemaVersion":1,"minSupportedSchemaVersion":2,"exportedAtEpochMillis":1,"drafts":[]}""" to "高于当前今吃支持的版本",
            """{"type":"JINCHI_CREATOR_DRAFT_BACKUP","schemaVersion":1,"minSupportedSchemaVersion":1,"exportedAtEpochMillis":1,"drafts":[{"id":"not-a-uuid","name":"坏草稿","author":"","note":"","merchants":{}}]}""" to "无效的草稿标识",
        )

        for ((payload, expectedHint) in invalidInputs) {
            val error = assertThrows(CreatorDraftBackupError::class.java) {
                runBlocking { CreatorDraftBackup.restoreIncremental(store, payload) }
            }
            assertThat(error.message).contains(expectedHint)
            // Existing local draft MUST remain completely untouched after every failed import.
            assertThat(store.list()).containsExactly(existing)
        }
    }

    @Test
    fun plaintextWarningClearlyStatesPersonalDataAndNonPublicBoundary() {
        assertThat(CREATOR_DRAFT_BACKUP_PLAINTEXT_WARNING).contains("明文")
        assertThat(CREATOR_DRAFT_BACKUP_PLAINTEXT_WARNING).contains("联系方式")
        assertThat(CREATOR_DRAFT_BACKUP_PLAINTEXT_WARNING).contains("规则包")
        assertThat(CREATOR_DRAFT_BACKUP_SCOPE_NOTE).contains("不包含设备权限")
        assertThat(CREATOR_DRAFT_BACKUP_SCOPE_NOTE).contains("不会自动投稿")
    }
}
