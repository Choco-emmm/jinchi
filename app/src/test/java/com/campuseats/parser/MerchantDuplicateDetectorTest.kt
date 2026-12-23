package com.campuseats.parser

import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantMatchTier
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 新建商家前的疑似重复候选规则（#498 B04）：
 * - 渠道目标一致给渠道绑定级；名称 / 别名一致给名称别名级；
 * - 只做只读提示，绝不合并或改写已有商家；同名分店 / 多条候选各自独立返回；
 * - 编辑自身时排除自身。
 */
class MerchantDuplicateDetectorTest {

    private val detector = MerchantDuplicateDetector()
    private val now = 1_760_000_000_000L

    private fun profile(
        id: String,
        name: String,
        aliases: List<String> = emptyList(),
        rawTarget: String? = null,
        school: String? = null,
        campus: String? = null,
    ) = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = aliases,
            supplyMode = SupplyMode.ON_SITE,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
            school = school,
            campus = campus,
        ),
        channels = rawTarget?.let {
            listOf(
                ChannelEntry(
                    id = "c-$id",
                    merchantId = id,
                    platform = ChannelPlatform.OFFLINE_MARKET,
                    label = "门店",
                    rawTarget = it,
                    isPreferred = true,
                    createdAtEpochMillis = now,
                ),
            )
        } ?: emptyList(),
        groups = emptyList(),
    )

    private fun draft(
        name: String,
        aliases: List<String> = emptyList(),
        channelTargets: List<String> = emptyList(),
    ) = MerchantIdentityDraft(name = name, aliases = aliases, channelTargets = channelTargets)

    @Test
    fun channelTargetMatch_isChannelBindingCandidate() {
        val existing = profile("m-1", "三饭", rawTarget = "campus-eats://group/100")

        val candidates = detector.findCandidates(
            draft(name = "三饭新档", channelTargets = listOf("campus-eats://group/100")),
            listOf(existing),
        )

        assertThat(candidates).hasSize(1)
        with(candidates.single()) {
            assertThat(profile.merchant.id).isEqualTo("m-1")
            assertThat(tier).isEqualTo(MerchantMatchTier.CHANNEL_BINDING)
            assertThat(reasons).containsExactly(DuplicateReason.CHANNEL)
            assertThat(matchedOn).isEqualTo("campus-eats://group/100")
        }
    }

    @Test
    fun exactNameMatch_isNameAliasCandidate() {
        val existing = profile("m-1", "老张轻食")

        val candidates = detector.findCandidates(draft(name = "老张轻食"), listOf(existing))

        assertThat(candidates).hasSize(1)
        with(candidates.single()) {
            assertThat(tier).isEqualTo(MerchantMatchTier.NAME_ALIAS)
            assertThat(reasons).containsExactly(DuplicateReason.NAME)
        }
    }

    @Test
    fun aliasMatch_isNameAliasCandidate_withAliasReason() {
        val existing = profile("m-1", "老张轻食", aliases = listOf("老张家"))

        val byExistingAlias = detector.findCandidates(draft(name = "老张家"), listOf(existing))
        assertThat(byExistingAlias.single().reasons).containsExactly(DuplicateReason.ALIAS)

        val byDraftAlias = detector.findCandidates(
            draft(name = "新店", aliases = listOf("老张轻食")),
            listOf(existing),
        )
        assertThat(byDraftAlias.single().tier).isEqualTo(MerchantMatchTier.NAME_ALIAS)
        assertThat(byDraftAlias.single().reasons).containsExactly(DuplicateReason.ALIAS)
    }

    @Test
    fun multipleMatches_returnSeparateCandidatesWithoutMerging() {
        val first = profile("m-1", "老张轻食", aliases = listOf("东门店"))
        val second = profile("m-2", "隔壁便当", aliases = listOf("东门店"))

        val candidates = detector.findCandidates(draft(name = "新店", aliases = listOf("东门店")), listOf(first, second))

        // 同名 / 同别名分店各自独立返回，不合并成一条，也不自动挂到任一已有商家。
        assertThat(candidates.map { it.profile.merchant.id }).containsExactly("m-1", "m-2")
        assertThat(candidates.all { it.tier == MerchantMatchTier.NAME_ALIAS }).isTrue()
    }

    @Test
    fun unrelatedDraft_yieldsNoCandidate() {
        val existing = profile("m-1", "老张轻食", rawTarget = "campus-eats://group/100")

        assertThat(detector.findCandidates(draft(name = "完全不同的店"), listOf(existing))).isEmpty()
    }

    @Test
    fun editingOwnProfile_excludesSelfFromCandidates() {
        val self = profile("m-self", "我自己的店")
        val other = profile("m-other", "我自己的店")

        val candidates = detector.findCandidates(
            draft(name = "我自己的店"),
            listOf(self, other),
            selfId = "m-self",
        )

        // 同名分店各自独立返回；编辑自身时把自己排除，不自动合并到任一已有商家。
        assertThat(candidates.map { it.profile.merchant.id }).containsExactly("m-other")
    }

    @Test
    fun sameNameInDifferentCampus_isNotCandidate() {
        val existing = profile(
            id = "m-1",
            name = "老张轻食",
            school = "广东工业大学",
            campus = "大学城校区",
        )

        val candidates = detector.findCandidates(
            MerchantIdentityDraft(
                name = "老张轻食",
                school = "广东工业大学",
                campus = "龙洞校区",
            ),
            listOf(existing),
        )

        assertThat(candidates).isEmpty()
    }

    @Test
    fun sameNameInSameCampus_isCandidate() {
        val existing = profile(
            id = "m-1",
            name = "老张轻食",
            school = "广东工业大学",
            campus = "大学城校区",
        )

        val candidates = detector.findCandidates(
            MerchantIdentityDraft(
                name = "老张轻食",
                school = "广东工业大学",
                campus = "大学城校区",
            ),
            listOf(existing),
        )

        assertThat(candidates.map { it.profile.merchant.id }).containsExactly("m-1")
    }
}
