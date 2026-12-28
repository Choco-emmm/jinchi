package com.campuseats.campus

import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackChannel
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkCopyTest {
    @get:Rule val folder = TemporaryFolder()

    private fun reopen() = CampusListDraftStore(folder.root)

    private val item = ListRecommendation(id = "tea", name = "红茶", reason = "不甜", section = "饮品")
    private val source = CatalogDelivery(
        id = "original", contentVersion = 3, updated = 123L, entryIds = emptyList(),
        content = Submission(
            school = "大学", campus = "东区", name = "午餐", author = "小王", note = "平日",
            merchants = emptyList(), schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
            cover = ListCover(kind = ListCover.KIND_ILLUSTRATION, illustration = "tea"),
            recommendations = listOf(item), sections = listOf("饮品"), entryOrder = listOf("r:tea"),
        ),
    )

    @Test fun pureItemCopyRetainsOrganizationAndAttributionAfterReopen() = runBlocking {
        val draft = copyPublicWorkToPrivateDraft(source, reopen())
        assertThat(UUID.fromString(draft.id).toString()).isEqualTo(draft.id)
        assertThat(draft.isPrivateList).isTrue()
        assertThat(draft.workId).isNull()
        assertThat(draft.owner).isNull()
        assertThat(draft.author).isEmpty()
        assertThat(draft.merchants).isEmpty()
        val saved = reopen().list().single()
        assertThat(saved).isEqualTo(draft)
        val review = saved.forReview("我")
        assertThat(review.name).isEqualTo(source.content.name)
        assertThat(review.cover).isEqualTo(source.content.cover)
        assertThat(review.sections).isEqualTo(source.content.sections)
        assertThat(review.entryOrder).isEqualTo(source.content.entryOrder)
        assertThat(review.recommendations).containsExactly(item)
        assertThat(review.derivedFrom).isEqualTo(DerivedOrigin("original", 3, "小王", "午餐"))
    }

    @Test fun addingOriginalFavoriteToEditedCopySkipsOnlyThatCopy() = runBlocking<Unit> {
        val store = reopen()
        val draft = copyPublicWorkToPrivateDraft(source, store)
        val edited = draft.copy(recommendations = draft.recommendations.map { it.copy(name = "我的茶") })
        store.save(edited)
        val other = store.createPrivate("夜宵", 1)
        val favorite = FavoriteMenuItem(source.id, source.content.name, item.id, item.kind, item.name)
        val added = store.addFavoriteToPrivateLists(favorite, listOf(draft.id, other.id))
        assertThat(added).containsExactly(other.id)
        val lists = reopen().list().associateBy { it.id }
        assertThat(lists.getValue(draft.id)).isEqualTo(edited)
        assertThat(lists.getValue(other.id).recommendations.single().name).isEqualTo(item.name)
        val differentSource = favorite.copy(workId = "other")
        assertThat(store.addFavoriteToPrivateLists(differentSource, listOf(draft.id))).containsExactly(draft.id)
    }

    @Test fun previewCopyRetainsComparisonWithoutCredentials() = runBlocking {
        val preview = source.copy(confirmToken = "preview-token", shareCode = "link")
        val draft = copyPublicWorkToPrivateDraft(preview, reopen(), owner = "reader")
        assertThat(draft.owner).isEqualTo("reader")
        val baseline = checkNotNull(reopen().list().single().sourceBaseline)
        assertThat(baseline.confirmToken).isEmpty()
        assertThat(baseline.shareCode).isNull()
        assertThat(baseline.contentVersion).isEqualTo(source.contentVersion)
    }

    @Test fun mixedCopyKeepsPublicOrderWithoutDeliveryOrLocalBindings() = runBlocking {
        val merchant = RulePackMerchant(
            name = "面馆", supplyMode = "CAMPUS_GROUP_MEAL", section = "正餐",
            contacts = listOf(RulePackContact(wechatId = "private-contact")),
            channels = listOf(RulePackChannel(ChannelPlatform.MEITUAN, "群", "private-channel")),
            groupTemplates = listOf(GroupRuleTemplate(referenceName = "private-group")),
        )
        val mixed = source.copy(
            entryIds = listOf("shop"), confirmToken = "private-token", importReceipt = "private-receipt",
            content = source.content.copy(
                merchants = listOf(merchant), sections = listOf("饮品", "正餐"),
                recommendations = listOf(item.copy(sourceMenuItemId = "private-menu", sourcePlaceId = "private-place")),
                entryOrder = listOf("r:tea", "m:0"),
            ),
        )
        copyPublicWorkToPrivateDraft(mixed, reopen())
        val saved = reopen().list().single()
        assertThat(saved.sourceBaseline).isNull()
        val shop = saved.merchants.values.single()
        assertThat(shop.contacts).isEmpty()
        assertThat(shop.channels).isEmpty()
        assertThat(shop.groupTemplates).isEmpty()
        assertThat(shop.messageAccess).isNull()
        assertThat(saved.recommendations.single()).isEqualTo(item.copy(section = null))
        val review = saved.forReview("我")
        assertThat(review.entrySources).containsExactly("shop")
        assertThat(review.merchants.single().section).isEqualTo("正餐")
        assertThat(review.entryOrder).isEqualTo(mixed.content.entryOrder)
        assertThat(merchant.contacts).hasSize(1)
    }

    @Test fun editingAndRemovingEntriesSurvivesCopyingANewerVersion() = runBlocking<Unit> {
        val store = reopen()
        val first = copyPublicWorkToPrivateDraft(source, store)
        val edited = first.copy(
            name = "我的午餐", recommendations = emptyList(),
            recommendationSections = emptyMap(), entryOrder = emptyList(),
        )
        store.save(edited)
        assertThat(source.content.name).isEqualTo("午餐")
        assertThat(source.content.recommendations).containsExactly(item)
        val updated = source.copy(contentVersion = 4, content = source.content.copy(name = "新版"))
        val second = copyPublicWorkToPrivateDraft(updated, store)
        assertThat(second.id).isNotEqualTo(first.id)
        assertThat(second.sourceVersion).isEqualTo(4)
        assertThat(second.name).isEqualTo("新版")
        assertThat(reopen().list()).containsExactly(edited, second)
    }
}
