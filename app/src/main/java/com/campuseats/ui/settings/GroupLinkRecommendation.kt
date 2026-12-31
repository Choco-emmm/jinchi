package com.campuseats.ui.settings

import com.campuseats.notify.ActiveNotificationSourceItem
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.GroupListSourceDraft
import com.campuseats.storage.WatchSourceRepository
import kotlinx.coroutines.flow.first

/**
 * 微信群推荐候选（隐私白名单模型）：只保留群名、来源标签与最近活跃时间，绝不携带消息正文。
 */
internal data class RecommendedGroupCandidate(
    val groupName: String,
    val sourceApp: String,
    val lastActiveEpochMillis: Long,
)

internal enum class GroupMatchConfidence {
    HIGH,
    AMBIGUOUS,
}

internal enum class AmbiguityReason(val label: String) {
    DUPLICATE_MERCHANT_NAME("食单里有同名商家"),
    MULTIPLE_CANDIDATES("有多个可能对应的群"),
    SHARED_CANDIDATE("群名可能对应多家店"),
    SIMILAR_NAME("群名相近，请核对"),
}

internal data class MerchantGroupLinkRecommendation(
    val merchant: ImportedMerchantItem,
    val confidence: GroupMatchConfidence,
    val candidates: List<RecommendedGroupCandidate>,
    val reason: AmbiguityReason? = null,
)

internal data class GroupLinkCommitResult(
    val boundCount: Int,
    val skippedAlreadyBound: Int,
    val rejectedNoPermission: Boolean = false,
    val appliedRuleCount: Int = 0,
)

/**
 * 仅在已获得通知访问权限时合并本机活跃通知会话与持久化收件箱的未绑定群名元数据。
 * 已绑定、已屏蔽、已过期与本人发送的消息一律不进入候选，正文绝不读取。
 */
internal fun collectAuthorizedGroupCandidates(
    hasNotificationAccess: Boolean,
    systemSessions: List<ActiveNotificationSourceItem>,
    inboxEntries: List<DurableInboxEntry>,
    boundSourceNames: Set<String>,
    ignoredSourceNames: Set<String>,
    nowEpochMillis: Long,
): List<RecommendedGroupCandidate> {
    if (!hasNotificationAccess) return emptyList()

    val boundKeys = boundSourceNames.map { BoundSourceMatcher.normalizeName(it) }.toSet()
    val ignoredKeys = ignoredSourceNames.map { BoundSourceMatcher.normalizeName(it) }.toSet()

    val fromSystem = systemSessions.map {
        RecommendedGroupCandidate(
            groupName = it.groupName.trim(),
            sourceApp = it.sourceApp.ifBlank { "微信" },
            lastActiveEpochMillis = it.lastActiveEpochMillis,
        )
    }

    val fromInbox = inboxEntries.mapNotNull { entry ->
        if (entry.expiresAt <= nowEpochMillis) return@mapNotNull null
        if (entry.merchantId != null || entry.isOwnMessage) return@mapNotNull null
        val name = entry.sourceKey.trim()
        if (name.isEmpty()) return@mapNotNull null
        RecommendedGroupCandidate(
            groupName = name,
            sourceApp = INBOX_SOURCE_LABEL,
            lastActiveEpochMillis = entry.receivedAt,
        )
    }

    val merged = LinkedHashMap<String, RecommendedGroupCandidate>()
    (fromSystem + fromInbox).forEach { candidate ->
        val key = BoundSourceMatcher.normalizeName(candidate.groupName)
        if (key.isEmpty() || key in boundKeys || key in ignoredKeys) return@forEach
        val existing = merged[key]
        if (existing == null) {
            merged[key] = candidate
        } else {
            val newestTime = maxOf(existing.lastActiveEpochMillis, candidate.lastActiveEpochMillis)
            val preferredName = if (candidate.lastActiveEpochMillis >= existing.lastActiveEpochMillis) {
                candidate.groupName
            } else {
                existing.groupName
            }
            val preferredApp = when {
                existing.sourceApp != INBOX_SOURCE_LABEL -> existing.sourceApp
                candidate.sourceApp != INBOX_SOURCE_LABEL -> candidate.sourceApp
                else -> INBOX_SOURCE_LABEL
            }
            merged[key] = RecommendedGroupCandidate(
                groupName = preferredName,
                sourceApp = preferredApp,
                lastActiveEpochMillis = newestTime,
            )
        }
    }

    return merged.values.sortedByDescending { it.lastActiveEpochMillis }
}

/**
 * 纯本地群名与未关联商家匹配器。
 *
 * - 只有「商家名在未关联列表中唯一 + 归一化完整包含 + 仅命中唯一群 + 该群只命中这一家店」才标为 [GroupMatchConfidence.HIGH]。
 * - 同名商家、一店多群、一群多店、仅部分相似一律标为 [GroupMatchConfidence.AMBIGUOUS]，交由用户手选。
 * - 不自动绑定，不联网，不使用 AI。
 */
internal object GroupLinkRecommendationMatcher {

    fun match(
        importedMerchants: List<ImportedMerchantItem>,
        boundMerchantIds: Set<String>,
        candidates: List<RecommendedGroupCandidate>,
        hasNotificationAccess: Boolean,
    ): List<MerchantGroupLinkRecommendation> {
        if (!hasNotificationAccess || candidates.isEmpty()) return emptyList()

        val unlinked = importedMerchants.filter {
            it.supportsGroupBuyActivity && it.localId !in boundMerchantIds
        }
        if (unlinked.isEmpty()) return emptyList()

        val merchantKeys = unlinked.associate { it.localId to BoundSourceMatcher.normalizeName(it.name) }
        val duplicateMerchantKeys = merchantKeys.values
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys

        val normalizedCandidates = candidates.mapNotNull { candidate ->
            val key = BoundSourceMatcher.normalizeName(candidate.groupName)
            if (key.isEmpty()) null else candidate to key
        }

        val exactHitsByMerchant = LinkedHashMap<String, List<Pair<RecommendedGroupCandidate, String>>>()
        val similarHitsByMerchant = LinkedHashMap<String, List<Pair<RecommendedGroupCandidate, String>>>()

        unlinked.forEach { merchant ->
            val mKey = merchantKeys[merchant.localId].orEmpty()
            if (mKey.length < 2) return@forEach

            val exact = normalizedCandidates.filter { (_, gKey) -> gKey.contains(mKey) }
                .sortedByDescending { it.first.lastActiveEpochMillis }
            exactHitsByMerchant[merchant.localId] = exact

            if (exact.isEmpty()) {
                val similar = normalizedCandidates.filter { (_, gKey) ->
                    isSimilarName(mKey, gKey)
                }.sortedByDescending { it.first.lastActiveEpochMillis }
                if (similar.isNotEmpty()) {
                    similarHitsByMerchant[merchant.localId] = similar
                }
            }
        }

        // 统计每个候选群在所有商家中的精确命中次数，用于识别一群多店。
        val candidateMerchantCount = mutableMapOf<String, MutableSet<String>>()
        exactHitsByMerchant.forEach { (merchantId, hits) ->
            hits.forEach { (_, gKey) ->
                candidateMerchantCount.getOrPut(gKey) { mutableSetOf() }.add(merchantId)
            }
        }
        similarHitsByMerchant.forEach { (merchantId, hits) ->
            hits.forEach { (_, gKey) ->
                candidateMerchantCount.getOrPut(gKey) { mutableSetOf() }.add(merchantId)
            }
        }

        val results = mutableListOf<MerchantGroupLinkRecommendation>()
        unlinked.forEach { merchant ->
            val mKey = merchantKeys[merchant.localId].orEmpty()
            val exactHits = exactHitsByMerchant[merchant.localId].orEmpty()
            val similarHits = similarHitsByMerchant[merchant.localId].orEmpty()
            val allHits = if (exactHits.isNotEmpty()) exactHits else similarHits
            if (allHits.isEmpty()) return@forEach

            val sortedCandidates = allHits.map { it.first }
            val isDuplicateName = mKey in duplicateMerchantKeys
            val hasSharedCandidate = allHits.any { (_, gKey) ->
                (candidateMerchantCount[gKey]?.size ?: 0) > 1
            }

            val recommendation = when {
                isDuplicateName -> MerchantGroupLinkRecommendation(
                    merchant = merchant,
                    confidence = GroupMatchConfidence.AMBIGUOUS,
                    candidates = sortedCandidates,
                    reason = AmbiguityReason.DUPLICATE_MERCHANT_NAME,
                )
                exactHits.size > 1 -> MerchantGroupLinkRecommendation(
                    merchant = merchant,
                    confidence = GroupMatchConfidence.AMBIGUOUS,
                    candidates = sortedCandidates,
                    reason = AmbiguityReason.MULTIPLE_CANDIDATES,
                )
                hasSharedCandidate -> MerchantGroupLinkRecommendation(
                    merchant = merchant,
                    confidence = GroupMatchConfidence.AMBIGUOUS,
                    candidates = sortedCandidates,
                    reason = AmbiguityReason.SHARED_CANDIDATE,
                )
                exactHits.size == 1 -> MerchantGroupLinkRecommendation(
                    merchant = merchant,
                    confidence = GroupMatchConfidence.HIGH,
                    candidates = sortedCandidates,
                    reason = null,
                )
                else -> MerchantGroupLinkRecommendation(
                    merchant = merchant,
                    confidence = GroupMatchConfidence.AMBIGUOUS,
                    candidates = sortedCandidates,
                    reason = AmbiguityReason.SIMILAR_NAME,
                )
            }
            results += recommendation
        }

        return results.sortedBy { if (it.confidence == GroupMatchConfidence.HIGH) 0 else 1 }
    }

    private fun isSimilarName(merchantKey: String, groupKey: String): Boolean {
        val cleanedGroup = stripGroupNoise(groupKey)
        if (cleanedGroup.length < 2) return false

        val lcp = commonPrefixLength(merchantKey, cleanedGroup)
        if (merchantKey.length >= 3 && lcp >= 2) {
            return true
        }

        if (merchantKey.length < 3 || cleanedGroup.length < 3) return false
        val mBigrams = merchantKey.windowed(2).toSet()
        val gBigrams = cleanedGroup.windowed(2).toSet()
        val overlap = mBigrams.intersect(gBigrams).size
        return overlap >= 2 && overlap.toDouble() / mBigrams.size >= 0.5
    }

    private fun stripGroupNoise(raw: String): String =
        raw.replace(NOISE_PATTERN, "")

    private fun commonPrefixLength(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var i = 0
        while (i < limit && a[i] == b[i]) i++
        return i
    }

    private val NOISE_PATTERN = Regex("""(团餐|拼团|福利|接龙|外卖|通知|粉丝|代购|群|vip|[0-9]+|[\u2460-\u2473])""")
}

/**
 * 确认关联守卫：
 * 1. 仅在用户显式点击确认后调用；
 * 2. 若权限在打开弹窗后失效，拒绝写入自动推荐项（手填项仍可提交）；
 * 3. 写入前重读当前绑定，绝不覆盖已有商家绑定或重复绑定同一群名。
 */
internal suspend fun commitRecommendedGroupLinks(
    recommendedDrafts: List<GroupListSourceDraft>,
    manualDrafts: List<GroupListSourceDraft> = emptyList(),
    hasNotificationAccess: Boolean,
    watchSourceRepository: WatchSourceRepository,
    globalKeywords: StoredKeywordList,
): GroupLinkCommitResult {
    val allowedRecommended = if (hasNotificationAccess) recommendedDrafts else emptyList()
    val rejectedNoPermission = !hasNotificationAccess && recommendedDrafts.isNotEmpty()
    val combined = (allowedRecommended + manualDrafts)
        .filter { it.merchantId.isNotBlank() && it.sourceName.trim().isNotEmpty() }

    if (combined.isEmpty()) {
        return GroupLinkCommitResult(
            boundCount = 0,
            skippedAlreadyBound = 0,
            rejectedNoPermission = rejectedNoPermission,
        )
    }

    val existing = watchSourceRepository.observeAll().first()
    val existingMerchantIds = existing.map { it.merchantId }.toMutableSet()
    val existingSourceKeys = existing.map { BoundSourceMatcher.normalizeName(it.sourceName) }.toMutableSet()

    val toWrite = mutableListOf<GroupListSourceDraft>()
    var skippedAlreadyBound = 0

    combined.forEach { draft ->
        val normalizedName = BoundSourceMatcher.normalizeName(draft.sourceName)
        if (draft.merchantId in existingMerchantIds || normalizedName in existingSourceKeys) {
            skippedAlreadyBound++
        } else {
            existingMerchantIds += draft.merchantId
            existingSourceKeys += normalizedName
            toWrite += draft.copy(sourceName = draft.sourceName.trim())
        }
    }

    if (toWrite.isEmpty()) {
        return GroupLinkCommitResult(
            boundCount = 0,
            skippedAlreadyBound = skippedAlreadyBound,
            rejectedNoPermission = rejectedNoPermission,
        )
    }

    val saved = watchSourceRepository.bindGroupListSources(toWrite, globalKeywords)
    return GroupLinkCommitResult(
        boundCount = saved.size,
        appliedRuleCount = toWrite.count { it.publicTemplateId != null },
        skippedAlreadyBound = skippedAlreadyBound,
        rejectedNoPermission = rejectedNoPermission,
    )
}

private const val INBOX_SOURCE_LABEL = "收件箱"
