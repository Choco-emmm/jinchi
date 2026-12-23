package com.campuseats.parser

import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.MerchantMatchTier
import com.campuseats.storage.MerchantProfile

/** 疑似重复命中的字段来源，供新建表单展示“可能已存在”的提示依据。 */
enum class DuplicateReason {
    NAME,
    ALIAS,
    CHANNEL,
}

/**
 * 新建 / 编辑前的商家身份草稿。学校 / 校区用于区分不同校区的同名商家；
 * 两侧都明确填写且不一致时不判为重复，任一侧为空视为位置未知。
 */
data class MerchantIdentityDraft(
    val name: String,
    val aliases: List<String> = emptyList(),
    val channelTargets: List<String> = emptyList(),
    val school: String? = null,
    val campus: String? = null,
)

/** 一条只读的疑似重复候选：不携带任何合并动作，供“查看已有”或“仍要另建”两个分支使用。 */
data class DuplicateCandidate(
    val profile: MerchantProfile,
    val tier: MerchantMatchTier,
    val reasons: Set<DuplicateReason>,
    val matchedOn: String,
)

/**
 * 纯规则检测器：按名称 / 别名 / 渠道目标找出与草稿疑似重复的已有商家。
 * 全程只读，绝不合并、改写或改名任何已有商家；同名分店、多条候选各自独立返回。
 */
class MerchantDuplicateDetector(
    private val matcher: MerchantMatcher = MerchantMatcher(),
) {
    /**
     * @param selfId 编辑场景下传入当前商家 id，避免把自身判成重复候选；新建传 null。
     */
    fun findCandidates(
        draft: MerchantIdentityDraft,
        merchants: List<MerchantProfile>,
        selfId: String? = null,
    ): List<DuplicateCandidate> {
        val draftName = MerchantMatcher.normalizeName(draft.name)
        val draftAliases = draft.aliases.map(MerchantMatcher::normalizeName).filter { it.isNotBlank() }
        val draftChannels = draft.channelTargets.map(MerchantMatcher::normalizeName).filter { it.isNotBlank() }
        if (draftName.isBlank() && draftAliases.isEmpty() && draftChannels.isEmpty()) return emptyList()

        return merchants
            .filter { it.merchant.id != selfId }
            .filter { sameCampus(draft, it.merchant) }
            .mapNotNull { profile -> match(draftName, draftAliases, draftChannels, profile) }
            .sortedBy { it.tier.ordinal }
    }

    /** 两侧学校 / 校区都明确填写且不一致时判为不同校区；任一侧为空视为位置未知，不据此拆分。 */
    private fun sameCampus(draft: MerchantIdentityDraft, existing: com.campuseats.storage.Merchant): Boolean {
        fun matches(left: String?, right: String?): Boolean {
            val l = left?.trim().orEmpty()
            val r = right?.trim().orEmpty()
            if (l.isEmpty() || r.isEmpty()) return true
            return l == r
        }
        return matches(draft.school, existing.school) && matches(draft.campus, existing.campus)
    }

    private fun match(
        draftName: String,
        draftAliases: List<String>,
        draftChannels: List<String>,
        profile: MerchantProfile,
    ): DuplicateCandidate? {
        val existingName = MerchantMatcher.normalizeName(profile.merchant.name)
        val existingAliases = profile.merchant.aliases.map(MerchantMatcher::normalizeName).filter { it.isNotBlank() }
        val reasons = mutableSetOf<DuplicateReason>()
        var matchedOn = ""

        if (draftName.isNotBlank() && draftName == existingName) {
            reasons += DuplicateReason.NAME
            matchedOn = existingName
        }

        val aliasHit = draftName in existingAliases ||
            existingName in draftAliases ||
            draftAliases.any { it in existingAliases }
        if (aliasHit) {
            reasons += DuplicateReason.ALIAS
            if (matchedOn.isBlank()) matchedOn = existingName
        }

        val channelTargets = profile.channels.map(ChannelEntry::rawTarget).map(MerchantMatcher::normalizeName)
        val channelHit = draftChannels.any { it in channelTargets }
        if (channelHit) {
            reasons += DuplicateReason.CHANNEL
            matchedOn = profile.channels.firstOrNull {
                MerchantMatcher.normalizeName(it.rawTarget) in draftChannels
            }?.rawTarget.orEmpty()
        }

        if (reasons.isEmpty()) return null

        val tier = when {
            DuplicateReason.CHANNEL in reasons -> MerchantMatchTier.CHANNEL_BINDING
            else -> MerchantMatchTier.NAME_ALIAS
        }
        return DuplicateCandidate(profile = profile, tier = tier, reasons = reasons, matchedOn = matchedOn)
    }
}
