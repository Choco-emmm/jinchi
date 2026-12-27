package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ENTRY_KIND_MERCHANT
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.MAX_LIST_THEMES
import com.campuseats.storage.backup.PLACE_ENTRY_SUPPLY_MODE
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.RULE_PACK_TYPE
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.normalizeThemes
import com.campuseats.storage.backup.normalized
import com.campuseats.storage.backup.validated
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class ListContentModelTest {
    @get:Rule val tempFolder = TemporaryFolder()

    private fun dish() = RecommendedDish(
        name = "泰式打抛饭", price = "12 元", location = "二楼 · 泰岛蛋",
        mealPeriods = listOf("LUNCH", "DINNER", "NO_SUCH"), reason = "现做锅气足",
    )

    private fun place(
        name: String,
        placeKind: String,
        placeId: String,
        parentCanteenId: String? = null,
    ) = RulePackMerchant(
        name = name, supplyMode = PLACE_ENTRY_SUPPLY_MODE, entryKind = ENTRY_KIND_PLACE,
        placeId = placeId, placeKind = placeKind, parentCanteenId = parentCanteenId,
        recommendedDish = dish(),
    )

    private fun merchant(name: String, supplyMode: String) = RulePackMerchant(
        name = name, supplyMode = supplyMode, entryKind = ENTRY_KIND_MERCHANT,
    )

    private fun entries(): List<RulePackMerchant> = listOf(
        place("三饭", "CANTEEN", "place-canteen-1"),
        place("泰岛蛋", "STALL", "place-stall-1", parentCanteenId = "place-canteen-1"),
        merchant("轻食团餐", "CAMPUS_GROUP_MEAL"),
        merchant("奶茶外卖", "DELIVERY"),
        merchant("团购面包", "ONLINE_BAKERY"),
    )

    private fun delivery(themes: List<String>, cover: ListCover?): CatalogDelivery {
        val ids = listOf("orig-1", "orig-2", "orig-3", "orig-4", "orig-5")
        return CatalogDelivery(
            id = "work-origin", contentVersion = 3, updated = 1_760_000_000L, entryIds = ids,
            content = Submission(
                school = "示例大学", campus = "东区", name = "东区合集", author = "原作者甲", note = "原说明",
                merchants = entries(),
                schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
                themes = themes, cover = cover,
            ),
        )
    }

    @Test
    fun legacyJsonWithoutNewFieldsDecodesWithDefaults() {
        val raw = """{"school":"示例大学","campus":"东区","name":"旧清单","author":"甲","note":"",
            "merchants":[{"name":"饭团","supplyMode":"CAMPUS_GROUP_MEAL"}],
            "schemaVersion":2,"senderAppVersion":{"code":1,"name":"1.0"}}"""
        val submission = Json { ignoreUnknownKeys = true }
            .decodeFromString<Submission>(raw)
        assertThat(submission.themes).isEmpty()
        assertThat(submission.cover).isNull()
        assertThat(submission.merchants.single().recommendedDish).isNull()

        val pack = Json { ignoreUnknownKeys = true }.decodeFromString<RulePackMerchant>(
            """{"name":"饭团","supplyMode":"CAMPUS_GROUP_MEAL"}""",
        )
        assertThat(pack.recommendedDish).isNull()
        assertThat(pack.entryKind).isEqualTo(ENTRY_KIND_MERCHANT)
        assertThat(pack.placeId).isNull()
    }

    @Test
    fun themesAreTrimmedDedupedAndCapped() {
        val themes = normalizeThemes(listOf(" 午餐 ", "午餐", " 清淡 ", "减脂", "热食", "辣", "甜", "夜宵"))
        assertThat(themes).containsExactly("午餐", "清淡", "减脂", "热食", "辣").inOrder()
        assertThat(themes).hasSize(MAX_LIST_THEMES)
        assertThat(normalizeThemes(listOf(" ", "", "　"))).isEmpty()
    }

    @Test
    fun mixedListCategoriesDeriveFromActualContent() {
        val categories = deriveListCategories(delivery(emptyList(), null).content.merchants)
        assertThat(categories).containsExactly(
            "食堂", "档口", "校园团餐", "常驻外卖", "线上团购",
        ).inOrder()
    }

    @Test
    fun dishNormalizationDropsBlankNameAndUnknownPeriods() {
        val dish = RecommendedDish(
            name = " 打抛饭 ", price = " 12 元 ", location = "二楼",
            mealPeriods = listOf("LUNCH", "NO_SUCH"), reason = " 现做 ",
        ).normalized()
        assertThat(dish).isNotNull()
        assertThat(dish!!.name).isEqualTo("打抛饭")
        assertThat(dish.mealPeriods).containsExactly("LUNCH")
        assertThat(dish.price).isEqualTo("12 元")
        assertThat(RecommendedDish(name = "  ", mealPeriods = listOf("LUNCH")).normalized()).isNull()
    }

    @Test
    fun draftRoundTripPreservesThemesCoverAndDish() = runBlocking {
        val saved = entries().first().copy(recommendedDish = dish())
        val draft = CampusListDraft(
            id = UUID.randomUUID().toString(), name = "我的合集", author = "乙", note = "",
            merchants = mapOf("p1" to saved),
            themes = listOf("午餐", "清淡"),
            cover = ListCover(kind = ListCover.KIND_ILLUSTRATION, illustration = "rice"),
        )
        val store = CampusListDraftStore(tempFolder.newFolder("drafts"))
        store.save(draft)
        val reopened = store.list().single()
        assertThat(reopened.themes).containsExactly("午餐", "清淡")
        assertThat(reopened.cover?.kind).isEqualTo(ListCover.KIND_ILLUSTRATION)
        assertThat(reopened.cover?.illustration).isEqualTo("rice")
        assertThat(reopened.merchants.getValue("p1").recommendedDish?.name).isEqualTo("泰式打抛饭")

        // 旧草稿 JSON（缺 themes/cover）回读为空默认值，不补猜出处。
        val legacy = Json { ignoreUnknownKeys = true }.decodeFromString<CampusListDraft>(
            """{"id":"${UUID.randomUUID()}", "name":"旧稿","author":"","note":"","merchants":{}}""",
        )
        assertThat(legacy.themes).isEmpty()
        assertThat(legacy.cover).isNull()
    }

    @Test
    fun copiedDraftKeepsProvenanceAndListMetadataAndStripsContacts() {
        val origin = delivery(listOf("午餐", "清淡"), ListCover(ListCover.KIND_COLLAGE))
        val draft = buildCopiedDraft(origin)
        assertThat(draft.sourceWorkId).isEqualTo("work-origin")
        assertThat(draft.sourceAuthor).isEqualTo("原作者甲")
        assertThat(draft.sourceVersion).isEqualTo(3)
        assertThat(draft.themes).containsExactly("午餐", "清淡")
        assertThat(draft.cover?.kind).isEqualTo(ListCover.KIND_COLLAGE)
        // 推荐菜随出处保留；联系方式 / 渠道在副本中剥离。
        assertThat(draft.merchants.values.first().recommendedDish?.name).isEqualTo("泰式打抛饭")
        assertThat(draft.merchants.values.all { it.contacts.isEmpty() }).isTrue()
        assertThat(draft.merchants.values.all { it.channels.isEmpty() }).isTrue()

        val submission = draft.forReview("新作者乙")
        assertThat(submission.themes).containsExactly("午餐", "清淡")
        assertThat(submission.cover?.kind).isEqualTo(ListCover.KIND_COLLAGE)
        assertThat(submission.derivedFrom?.workId).isEqualTo("work-origin")
        assertThat(submission.merchants.all { it.contacts.isEmpty() }).isTrue()
    }

    @Test
    fun forReviewCarriesThemesCoverAndDishWithoutPrivateChannels() {
        val draft = CampusListDraft(
            id = UUID.randomUUID().toString(), name = "合集", author = "", note = "",
            merchants = mapOf("p1" to entries().first().copy(contacts = emptyList(), channels = emptyList())),
            themes = listOf("午餐"),
            cover = ListCover(ListCover.KIND_COLLAGE),
        )
        val submission = draft.forReview("乙")
        assertThat(submission.themes).containsExactly("午餐")
        assertThat(submission.merchants.single().recommendedDish?.name).isEqualTo("泰式打抛饭")
        assertThat(submission.merchants.single().channels).isEmpty()
        assertThat(submission.merchants.single().contacts).isEmpty()
    }

    @Test
    fun previewDerivedCategoriesAndThemesFlowIntoPublicPack() {
        val pack = RulePack(
            type = RULE_PACK_TYPE, schemaVersion = RULE_PACK_VERSION, updatedAtEpochMillis = 1L,
            merchants = entries(),
            themes = listOf("午餐", "清淡"),
        ).validated()
        assertThat(pack.themes).containsExactly("午餐", "清淡")
        assertThat(deriveListCategories(pack.merchants)).isNotEmpty()
    }

    @Test
    fun publicPlacesKeepHierarchyAndStableIdentityWithoutLocalIds() {
        val local = entries().take(2).associateBy { it.placeId!! }
        val catalog = RulePackCatalog(local.map { RulePackChoice(it.key, it.value, emptyList()) }, 1L)
        val pack = catalog.preview(local.keys)
        assertThat(pack.encode()).doesNotContain("place-canteen-1")
        assertThat(pack.encode()).doesNotContain("place-stall-1")
        val (canteen, stall) = pack.merchants
        assertThat(canteen.placeId).isNotNull()
        assertThat(stall.parentCanteenId).isEqualTo(canteen.placeId)
        assertThat(stall.placeId).isNotEqualTo(canteen.placeId)
        val draft = CampusListDraft("draft", "三饭", "作者", "", local)
        val submitted = draft.forReview("作者")
        assertThat(submitted.merchants.map { it.placeId }).isEqualTo(pack.merchants.map { it.placeId })
        val revision = draft.copy(merchants = local.keys.zip(submitted.merchants).toMap()).forReview("作者")
        assertThat(revision.merchants).isEqualTo(submitted.merchants)
    }

    @Test
    fun placeEntriesReferenceStablePlaceIdAndNotTextMatching() {
        val placeEntry = entries().first { it.isPlaceEntry }
        assertThat(placeEntry.placeId).isEqualTo("place-canteen-1")
        assertThat(placeEntry.placeKind).isEqualTo("CANTEEN")
        assertThat(placeEntry.supplyMode).isEqualTo(PLACE_ENTRY_SUPPLY_MODE)
        // 身份来自稳定 ID，canteen/stall 位置文本不参与归属。
        assertThat(placeEntry.canteen).isNull()
        assertThat(placeEntry.stall).isNull()
    }
}
