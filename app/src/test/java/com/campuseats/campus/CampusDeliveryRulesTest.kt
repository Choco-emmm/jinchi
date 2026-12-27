package com.campuseats.campus

import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.PLACE_ENTRY_SUPPLY_MODE
import com.campuseats.storage.backup.RULE_PACK_TYPE
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.backupJson
import com.campuseats.storage.backup.validated
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class CampusDeliveryRulesTest {
    @get:Rule val tempFolder = TemporaryFolder()

    private fun sysuRule(
        cutoffText: String = "上午 10:30 截单",
        cutoffMinute: Int = 630,
        pickupPoints: List<String> = listOf("明德园北门", "至善园一楼"),
        ruleNote: String = "中大大学城工作日开团，按楼栋分袋",
    ) = CampusDeliveryRule(
        school = "中山大学",
        campus = "大学城校区",
        cutoffText = cutoffText,
        bookingWindowRules = listOf(
            BookingWindowRule(
                id = "r0",
                slot = CampusMealSlot.LUNCH,
                repeat = BookingRepeat.WEEKLY,
                weekDays = listOf(1, 2, 3, 4, 5),
                openMinuteOfDay = 480,
                cutoffMinuteOfDay = cutoffMinute,
                pickupMinuteOfDay = 720,
            ),
        ),
        pickupPoints = pickupPoints,
        ruleNote = ruleNote,
    )

    private fun scutRule() = CampusDeliveryRule(
        school = "华南理工大学",
        campus = "大学城校区",
        cutoffText = "上午 11:00 截单",
        bookingWindowRules = listOf(
            BookingWindowRule(
                id = "r0",
                slot = CampusMealSlot.LUNCH,
                repeat = BookingRepeat.DAILY,
                openMinuteOfDay = 510,
                cutoffMinuteOfDay = 660,
                pickupMinuteOfDay = 735,
            ),
        ),
        pickupPoints = listOf("C12 宿舍楼下", "二饭门口"),
        ruleNote = "华工满十份发车",
    )

    private fun twoCampusMerchant() = RulePackMerchant(
        name = "阿婆轻食",
        supplyMode = "CAMPUS_GROUP_MEAL",
        campusDeliveryRules = listOf(sysuRule(), scutRule()),
    )

    @Test
    fun deliveryCampusesAreAlwaysExplicit_neverInferredFromRegionOrDisplayScope() {
        val regionScope = ListScope(kind = SCOPE_REGION, region = REGION_GZ_UNIVERSITY_TOWN)
        val unconfiguredMerchant = RulePackMerchant(name = "区域探店", supplyMode = "CAMPUS_GROUP_MEAL")

        // 展示范围默认沿用食单的 REGION，但显式配送校区必须为空，绝不从广州大学城 10 校推断。
        val unconfiguredView = unconfiguredMerchant.deliveryProjection(regionScope)
        assertThat(unconfiguredView.displayScope).isEqualTo(regionScope)
        assertThat(unconfiguredView.explicitDeliveryCampuses).isEmpty()
        assertThat(unconfiguredView.ruleFor("中山大学", "大学城校区")).isNull()

        // 仅配置了 2 个校区的商家，只返回这 2 个校区，不向区域内其他 8 校扩散。
        val configuredView = twoCampusMerchant().deliveryProjection(regionScope)
        assertThat(configuredView.displayScope).isEqualTo(regionScope)
        assertThat(configuredView.explicitDeliveryCampuses).containsExactly(
            CampusDeliveryKey.of("中山大学", "大学城校区"),
            CampusDeliveryKey.of("华南理工大学", "大学城校区"),
        ).inOrder()
        assertThat(configuredView.ruleFor("华南师范大学", "大学城校区")).isNull()
    }

    @Test
    fun twoCampusesOnSameMerchant_preserveBothThroughPreviewImportAndReopenWithoutLeakage() = runBlocking {
        val merchant = twoCampusMerchant()
        val catalog = RulePackCatalog(
            choices = listOf(RulePackChoice("m1", merchant, emptyList())),
            updatedAtEpochMillis = 1_760_000_000_000L,
        )
        val previewPack = catalog.preview(setOf("m1"), name = "大学城双校团餐", author = "小林")
        val decodedPack = backupJson.decodeFromString<RulePack>(previewPack.encode()).validated()

        val draft = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "大学城双校团餐",
            author = "小林",
            note = "实测整理",
            merchants = mapOf("m1" to decodedPack.merchants.single()),
            scopeKind = SCOPE_MULTI_CAMPUS,
            scopeTargets = listOf(
                CampusScopeTarget("中山大学", "大学城校区"),
                CampusScopeTarget("华南理工大学", "大学城校区"),
            ),
        )
        val store = CampusListDraftStore(tempFolder.newFolder("campus_delivery_drafts"))
        store.save(draft)
        val reopened = store.list().single()
        val reopenedMerchant = reopened.merchants.getValue("m1")

        val sysu = reopenedMerchant.ruleForCampus("中山大学", "大学城校区")
        val scut = reopenedMerchant.ruleForCampus("华南理工大学", "大学城校区")
        assertThat(sysu).isNotNull()
        assertThat(scut).isNotNull()

        assertThat(sysu!!.cutoffText).isEqualTo("上午 10:30 截单")
        assertThat(sysu.pickupPoints).containsExactly("明德园北门", "至善园一楼").inOrder()
        assertThat(sysu.ruleNote).isEqualTo("中大大学城工作日开团，按楼栋分袋")
        assertThat(sysu.bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(630)

        assertThat(scut!!.cutoffText).isEqualTo("上午 11:00 截单")
        assertThat(scut.pickupPoints).containsExactly("C12 宿舍楼下", "二饭门口").inOrder()
        assertThat(scut.ruleNote).isEqualTo("华工满十份发车")
        assertThat(scut.bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(660)

        // 导入单一校区时，不会把另一校区的取餐点或规则串入。
        val localSysu = applyCampusDeliveryImport(
            local = LocalCampusDeliveryState(),
            incoming = reopenedMerchant,
            targetSchool = "中山大学",
            targetCampus = "大学城校区",
        )
        assertThat(localSysu.availablePickupPoints).containsExactly("明德园北门", "至善园一楼")
        assertThat(localSysu.appliedCampusRules).hasSize(1)
        assertThat(localSysu.appliedCampusRules.single().school).isEqualTo("中山大学")
    }

    @Test
    fun partialSingleCampusRevision_keepsOtherCampusUntouched_andNeverOverwritesLocalPickupChoice() {
        val original = twoCampusMerchant()
        val revisedSysu = sysuRule(
            cutoffText = "上午 10:15 截单",
            cutoffMinute = 615,
            pickupPoints = listOf("明德园北门", "至善园一楼", "格致园西门"),
            ruleNote = "中大大学城提前 15 分钟截单",
        )

        // 只修订中大校区，华工校区规则必须原样保留。
        val revised = original.reviseCampusDeliveryRule(revisedSysu)
        assertThat(revised.ruleForCampus("中山大学", "大学城校区")).isEqualTo(revisedSysu)
        assertThat(revised.ruleForCampus("华南理工大学", "大学城校区")).isEqualTo(scutRule())

        // 用户本机已手动选择了实际取餐点「自选宿舍楼下」并已导入两校区规则。
        val initialLocal = applyCampusDeliveryImport(
            local = applyCampusDeliveryImport(
                local = LocalCampusDeliveryState(localSelectedPickupPoint = "自选宿舍楼下"),
                incoming = original,
                targetSchool = "中山大学",
                targetCampus = "大学城校区",
            ),
            incoming = original,
            targetSchool = "华南理工大学",
            targetCampus = "大学城校区",
        )
        assertThat(initialLocal.localSelectedPickupPoint).isEqualTo("自选宿舍楼下")

        // 重新导入修订后的 v2（仅更新中大校区）：本机实际取餐点选择绝不被覆盖，华工校区规则不受影响。
        val afterReimport = applyCampusDeliveryImport(
            local = initialLocal,
            incoming = revised,
            targetSchool = "中山大学",
            targetCampus = "大学城校区",
        )
        assertThat(afterReimport.localSelectedPickupPoint).isEqualTo("自选宿舍楼下")
        assertThat(afterReimport.availablePickupPoints).contains("格致园西门")
        assertThat(
            afterReimport.appliedCampusRules.single { it.school == "中山大学" }.cutoffText,
        ).isEqualTo("上午 10:15 截单")
        assertThat(
            afterReimport.appliedCampusRules.single { it.school == "华南理工大学" },
        ).isEqualTo(scutRule())
    }

    @Test
    fun nonCampusParkCanteenAndNamedStall_roundTripWithoutSchoolNumberingOrPlaceholderMerchant() {
        val canteen = parkCanteenEntry(
            placeId = "park-canteen-1",
            name = "软件园二期员工食堂",
            floor = "1-3楼",
            location = "B区东侧裙楼",
            ruleNote = "园区工牌与移动支付均可",
            campusDeliveryRules = listOf(
                CampusDeliveryRule(
                    school = "",
                    campus = "软件园二期",
                    cutoffText = "11:30 现打现取",
                    pickupPoints = listOf("二楼东侧取餐口", "一楼简餐窗口"),
                    ruleNote = "非校园园区通用食堂，无需学校归属",
                ),
            ),
        )
        val stall = namedStallEntry(
            placeId = "park-stall-1",
            parentCanteenId = "park-canteen-1",
            name = "潮汕牛肉粿条",
            floor = "二楼",
            location = "扶梯上来左手边第二家",
            ruleNote = "现烫鲜切",
        )

        val draft = CampusListDraft(
            id = UUID.randomUUID().toString(),
            name = "软件园二期午餐地图",
            author = "小林",
            note = "非校园园区食堂实测",
            merchants = linkedMapOf("c1" to canteen, "s1" to stall),
            school = "",
            campus = "",
            scopeKind = SCOPE_ANYWHERE,
        )
        assertThat(draft.scope().isSchoolless).isTrue()
        assertThat(draft.scope().isValid()).isTrue()

        // Submission -> Moderation/Storage snapshot -> CatalogDelivery -> RulePack validation -> Partial revision
        val submissionV1 = draft.forReview("小林")
        assertThat(submissionV1.school).isEmpty()
        assertThat(submissionV1.campus).isEmpty()
        assertThat(submissionV1.scopeKind).isEqualTo(SCOPE_ANYWHERE)

        val deliveryV1 = CatalogDelivery(
            id = "work-park-1",
            contentVersion = 1,
            updated = 1_760_000_000L,
            entryIds = listOf("e1", "e2"),
            content = submissionV1,
        )
        val packV1 = backupJson.decodeFromString<RulePack>(deliveryV1.pack().encode()).validated()
        val (canteenV1, stallV1) = packV1.merchants

        assertThat(canteenV1.entryKind).isEqualTo(ENTRY_KIND_PLACE)
        assertThat(canteenV1.supplyMode).isEqualTo(PLACE_ENTRY_SUPPLY_MODE)
        assertThat(canteenV1.placeKind).isEqualTo(PlaceKind.CANTEEN.code)
        assertThat(canteenV1.floor).isEqualTo("1-3楼")
        assertThat(canteenV1.location).isEqualTo("B区东侧裙楼")
        assertThat(canteenV1.ruleForCampus("", "软件园二期")?.school).isEmpty()
        assertThat(canteenV1.ruleForCampus("", "软件园二期")?.cutoffText).isEqualTo("11:30 现打现取")

        assertThat(stallV1.entryKind).isEqualTo(ENTRY_KIND_PLACE)
        assertThat(stallV1.placeKind).isEqualTo(PlaceKind.STALL.code)
        assertThat(stallV1.parentCanteenId).isEqualTo(canteenV1.placeId)
        assertThat(stallV1.floor).isEqualTo("二楼")
        assertThat(stallV1.location).isEqualTo("扶梯上来左手边第二家")
        assertThat(stallV1.stall).isNull()

        // 转为本机场所草稿：不要求学校、不要求档口编号、不创建占位商家。
        val canteenDraft = canteenV1.toNonCampusPlaceDraft()
        val stallDraft = stallV1.toNonCampusPlaceDraft(resolvedParentCanteenId = "local-canteen-id")
        assertThat(canteenDraft.school).isNull()
        assertThat(canteenDraft.campus).isNull()
        assertThat(canteenDraft.merchantId).isNull()
        assertThat(canteenDraft.floor).isEqualTo("1-3楼")
        assertThat(canteenDraft.locationNote).isEqualTo("B区东侧裙楼")

        assertThat(stallDraft.kind).isEqualTo(PlaceKind.STALL)
        assertThat(stallDraft.parentCanteenId).isEqualTo("local-canteen-id")
        assertThat(stallDraft.merchantId).isNull()
        assertThat(stallDraft.stallNumber).isNull()
        assertThat(stallDraft.floor).isEqualTo("二楼")
        assertThat(stallDraft.locationNote).isEqualTo("扶梯上来左手边第二家")

        // Partial revision on stall location -> v2 -> re-import preserves canteen & parentCanteenId
        val revisedStall = stallV1.copy(location = "扶梯上来左手边第二家（靠窗）")
        val workV1 = AuthorWork(
            id = "work-park-1",
            status = "published",
            reason = "",
            contentVersion = 1,
            content = submissionV1,
            entryIds = listOf("e1", "e2"),
        )
        val revisionDraft = workV1.correction("owner-1").let { base ->
            base.copy(merchants = base.merchants + ("e2" to revisedStall))
        }
        val submissionV2 = revisionDraft.forReview("小林")
        val deliveryV2 = CatalogDelivery(
            id = "work-park-1",
            contentVersion = 2,
            updated = 1_760_000_100L,
            entryIds = listOf("e1", "e2"),
            content = submissionV2,
        )
        val packV2 = deliveryV2.pack().validated()
        assertThat(packV2.merchants[0].placeId).isEqualTo(canteenV1.placeId)
        assertThat(packV2.merchants[1].parentCanteenId).isEqualTo(canteenV1.placeId)
        assertThat(packV2.merchants[1].floor).isEqualTo("二楼")
        assertThat(packV2.merchants[1].location).isEqualTo("扶梯上来左手边第二家（靠窗）")
    }

    @Test
    fun legacyJsonWithoutCampusDeliveryRulesDecodesSafely_andValidationRejectsInvalidCampusRules() {
        val legacy = Json { ignoreUnknownKeys = true }.decodeFromString<RulePackMerchant>(
            """{"name":"饭团","supplyMode":"CAMPUS_GROUP_MEAL"}""",
        )
        assertThat(legacy.campusDeliveryRules).isEmpty()
        assertThat(legacy.location).isNull()

        val duplicatePack = RulePack(
            type = RULE_PACK_TYPE,
            schemaVersion = RULE_PACK_VERSION,
            updatedAtEpochMillis = 1L,
            senderAppVersion = AppVersion.current,
            contentVersion = 1,
            merchants = listOf(
                RulePackMerchant(
                    name = "重复校区店",
                    supplyMode = "CAMPUS_GROUP_MEAL",
                    campusDeliveryRules = listOf(sysuRule(), sysuRule(cutoffText = "11:00")),
                ),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) { duplicatePack.validated() }

        val blankCampusPack = duplicatePack.copy(
            merchants = listOf(
                RulePackMerchant(
                    name = "空校区店",
                    supplyMode = "CAMPUS_GROUP_MEAL",
                    campusDeliveryRules = listOf(CampusDeliveryRule(school = "中山大学", campus = "  ")),
                ),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) { blankCampusPack.validated() }
    }
}
