package com.campuseats.ui.settings

import com.campuseats.notify.ActiveNotificationSourceItem
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GroupLinkRecommendationTest {

    private fun merchant(
        id: String,
        name: String,
        supplyMode: SupplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
    ) = ImportedMerchantItem(
        localId = id,
        name = name,
        supplyModeCode = supplyMode.code,
        locationSummary = "广工三饭",
        isNew = true,
        hasContact = false,
    )

    private fun inbox(
        id: String,
        sourceKey: String,
        receivedAt: Long,
        expiresAt: Long = 10_000_000L,
        merchantId: String? = null,
        isOwnMessage: Boolean = false,
    ) = DurableInboxEntry(
        id = id,
        sourceKey = sourceKey,
        merchantId = merchantId,
        rawBody = "敏感消息正文不应出现在推荐结果",
        receivedAt = receivedAt,
        status = InboxStatus.PENDING,
        retryCount = 0,
        nextRetryAt = null,
        expiresAt = expiresAt,
        channelTarget = null,
        isOwnMessage = isOwnMessage,
    )

    @Test
    fun collectAuthorizedCandidates_returnsEmptyWhenPermissionRevoked() {
        val result = collectAuthorizedGroupCandidates(
            hasNotificationAccess = false,
            systemSessions = listOf(ActiveNotificationSourceItem("三饭老王黄焖鸡②群", "微信", 5_000L)),
            inboxEntries = listOf(inbox("i1", "青禾轻食群", receivedAt = 6_000L)),
            boundSourceNames = emptySet(),
            ignoredSourceNames = emptySet(),
            nowEpochMillis = 1_000L,
        )
        assertThat(result).isEmpty()
    }

    @Test
    fun collectAuthorizedCandidates_filtersExpiredOwnBoundAndIgnored_andDeduplicates() {
        val result = collectAuthorizedGroupCandidates(
            hasNotificationAccess = true,
            systemSessions = listOf(
                ActiveNotificationSourceItem("三饭老王黄焖鸡②群", "微信", 5_000L),
                ActiveNotificationSourceItem("已绑定群", "微信", 9_000L),
                ActiveNotificationSourceItem("已屏蔽群", "微信", 9_000L),
            ),
            inboxEntries = listOf(
                inbox("i1", "三饭 老王黄焖鸡②群", receivedAt = 6_000L),
                inbox("i2", "过期群", receivedAt = 1_000L, expiresAt = 999L),
                inbox("i3", "自己发的消息群", receivedAt = 7_000L, isOwnMessage = true),
                inbox("i4", "收件箱已有商家群", receivedAt = 7_000L, merchantId = "m99"),
                inbox("i5", "青禾轻食团餐群", receivedAt = 8_000L),
            ),
            boundSourceNames = setOf("已绑定群"),
            ignoredSourceNames = setOf("已屏蔽群"),
            nowEpochMillis = 1_000L,
        )

        assertThat(result.map { it.groupName }).containsExactly("青禾轻食团餐群", "三饭 老王黄焖鸡②群").inOrder()
        val deduped = result.first { it.groupName.contains("老王黄焖鸡") }
        assertThat(deduped.lastActiveEpochMillis).isEqualTo(6_000L)
        assertThat(deduped.sourceApp).isEqualTo("微信")
    }

    @Test
    fun match_marksUniqueExactContainmentAsHigh_andExcludesBoundAndNonGroupMerchants() {
        val recommendations = GroupLinkRecommendationMatcher.match(
            importedMerchants = listOf(
                merchant("m1", "老王黄焖鸡"),
                merchant("m2", "青禾轻食"),
                merchant("m3", "泰岛蛋", supplyMode = SupplyMode.ON_SITE),
            ),
            boundMerchantIds = setOf("m2"),
            candidates = listOf(
                RecommendedGroupCandidate("三饭老王黄焖鸡②群", "微信", 5_000L),
                RecommendedGroupCandidate("青禾轻食南门群", "微信", 4_000L),
                RecommendedGroupCandidate("泰岛蛋粉丝群", "微信", 3_000L),
            ),
            hasNotificationAccess = true,
        )

        assertThat(recommendations).hasSize(1)
        val rec = recommendations.single()
        assertThat(rec.merchant.localId).isEqualTo("m1")
        assertThat(rec.confidence).isEqualTo(GroupMatchConfidence.HIGH)
        assertThat(rec.reason).isNull()
        assertThat(rec.candidates.map { it.groupName }).containsExactly("三饭老王黄焖鸡②群")
    }

    @Test
    fun match_marksDuplicateMerchantNamesAsAmbiguous() {
        val recommendations = GroupLinkRecommendationMatcher.match(
            importedMerchants = listOf(
                merchant("m1", "老王黄焖鸡"),
                merchant("m2", "老王黄焖鸡"),
            ),
            boundMerchantIds = emptySet(),
            candidates = listOf(
                RecommendedGroupCandidate("三饭老王黄焖鸡②群", "微信", 5_000L),
            ),
            hasNotificationAccess = true,
        )

        assertThat(recommendations).hasSize(2)
        recommendations.forEach { rec ->
            assertThat(rec.confidence).isEqualTo(GroupMatchConfidence.AMBIGUOUS)
            assertThat(rec.reason).isEqualTo(AmbiguityReason.DUPLICATE_MERCHANT_NAME)
        }
    }

    @Test
    fun match_marksMultipleCandidatesForSingleMerchantAsAmbiguous() {
        val recommendations = GroupLinkRecommendationMatcher.match(
            importedMerchants = listOf(merchant("m1", "老王黄焖鸡")),
            boundMerchantIds = emptySet(),
            candidates = listOf(
                RecommendedGroupCandidate("老王黄焖鸡①群", "微信", 5_000L),
                RecommendedGroupCandidate("老王黄焖鸡②群", "微信", 6_000L),
            ),
            hasNotificationAccess = true,
        )

        val rec = recommendations.single()
        assertThat(rec.confidence).isEqualTo(GroupMatchConfidence.AMBIGUOUS)
        assertThat(rec.reason).isEqualTo(AmbiguityReason.MULTIPLE_CANDIDATES)
        assertThat(rec.candidates.map { it.groupName })
            .containsExactly("老王黄焖鸡②群", "老王黄焖鸡①群").inOrder()
    }

    @Test
    fun match_marksSharedCandidateAcrossDifferentMerchantsAsAmbiguous() {
        val recommendations = GroupLinkRecommendationMatcher.match(
            importedMerchants = listOf(
                merchant("m1", "老王"),
                merchant("m2", "老王黄焖鸡"),
            ),
            boundMerchantIds = emptySet(),
            candidates = listOf(
                RecommendedGroupCandidate("三饭老王黄焖鸡②群", "微信", 5_000L),
            ),
            hasNotificationAccess = true,
        )

        assertThat(recommendations).hasSize(2)
        recommendations.forEach { rec ->
            assertThat(rec.confidence).isEqualTo(GroupMatchConfidence.AMBIGUOUS)
            assertThat(rec.reason).isEqualTo(AmbiguityReason.SHARED_CANDIDATE)
        }
    }

    @Test
    fun match_marksSimilarButNotExactNameAsAmbiguous() {
        val recommendations = GroupLinkRecommendationMatcher.match(
            importedMerchants = listOf(merchant("m1", "老王黄焖鸡")),
            boundMerchantIds = emptySet(),
            candidates = listOf(
                RecommendedGroupCandidate("老王快餐福利群", "微信", 5_000L),
            ),
            hasNotificationAccess = true,
        )

        val rec = recommendations.single()
        assertThat(rec.confidence).isEqualTo(GroupMatchConfidence.AMBIGUOUS)
        assertThat(rec.reason).isEqualTo(AmbiguityReason.SIMILAR_NAME)
        assertThat(rec.candidates.map { it.groupName }).containsExactly("老王快餐福利群")
    }

    @Test
    fun match_returnsEmptyWhenNoCandidatesOrNoPermission() {
        val noCandidates = GroupLinkRecommendationMatcher.match(
            importedMerchants = listOf(merchant("m1", "老王黄焖鸡")),
            boundMerchantIds = emptySet(),
            candidates = emptyList(),
            hasNotificationAccess = true,
        )
        assertThat(noCandidates).isEmpty()

        val noPermission = GroupLinkRecommendationMatcher.match(
            importedMerchants = listOf(merchant("m1", "老王黄焖鸡")),
            boundMerchantIds = emptySet(),
            candidates = listOf(RecommendedGroupCandidate("老王黄焖鸡②群", "微信", 5_000L)),
            hasNotificationAccess = false,
        )
        assertThat(noPermission).isEmpty()
    }
}
