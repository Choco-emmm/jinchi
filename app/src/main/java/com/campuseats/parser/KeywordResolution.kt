package com.campuseats.parser

import kotlinx.serialization.Serializable

/** 命中词所属的词表来源：全局词表 / 本群词表。 */
enum class KeywordOrigin(val displayName: String) {
    GLOBAL("全局"),
    GROUP("本群"),
}

/** 词表类别：开团动作词 / 停接闭团词 / 噪声屏蔽词。 */
enum class LocalKeywordCategory(val displayName: String) {
    OPEN("开团词"),
    STOP("停接词"),
    BLOCK("屏蔽词"),
}

/**
 * 一份可落库的词表（全局词表存偏好，群词表存 `watch_sources` JSON 列）。
 * 三类词各自独立；归一化在 [normalized] 中完成：逐项去首尾空白、去空项、保序去重。
 */
@Serializable
data class KeywordCategoryOverrides(
    val open: List<String> = emptyList(),
    val stop: List<String> = emptyList(),
    val block: List<String> = emptyList(),
) {
    fun words(category: LocalKeywordCategory): List<String> = when (category) {
        LocalKeywordCategory.OPEN -> open
        LocalKeywordCategory.STOP -> stop
        LocalKeywordCategory.BLOCK -> block
    }

    fun setWords(category: LocalKeywordCategory, words: List<String>): KeywordCategoryOverrides = when (category) {
        LocalKeywordCategory.OPEN -> copy(open = clean(words))
        LocalKeywordCategory.STOP -> copy(stop = clean(words))
        LocalKeywordCategory.BLOCK -> copy(block = clean(words))
    }

    fun normalized(): KeywordCategoryOverrides = KeywordCategoryOverrides(
        open = clean(open),
        stop = clean(stop),
        block = clean(block),
    )
}

@Serializable
data class StoredKeywordList(
    val open: List<String> = emptyList(),
    val stop: List<String> = emptyList(),
    val block: List<String> = emptyList(),
    /** 仅群词表持久化时使用。null 代表旧版快照，空集合表示全部独立。 */
    val followsGlobal: Set<LocalKeywordCategory>? = null,
    /** 跟随全局类别中由本来源额外追加的词。 */
    val globalAdditions: KeywordCategoryOverrides = KeywordCategoryOverrides(),
    /** 跟随全局类别中由本来源排除的词。 */
    val globalExclusions: KeywordCategoryOverrides = KeywordCategoryOverrides(),
) {
    fun words(category: LocalKeywordCategory): List<String> = when (category) {
        LocalKeywordCategory.OPEN -> open
        LocalKeywordCategory.STOP -> stop
        LocalKeywordCategory.BLOCK -> block
    }

    fun normalized(): StoredKeywordList = StoredKeywordList(
        open = clean(open),
        stop = clean(stop),
        block = clean(block),
        followsGlobal = followsGlobal,
        globalAdditions = globalAdditions.normalized(),
        globalExclusions = globalExclusions.normalized(),
    )

    fun setWords(category: LocalKeywordCategory, words: List<String>): StoredKeywordList {
        val cleaned = clean(words)
        if (cleaned == words(category)) return this
        val edited = when (category) {
            LocalKeywordCategory.OPEN -> copy(open = cleaned)
            LocalKeywordCategory.STOP -> copy(stop = cleaned)
            LocalKeywordCategory.BLOCK -> copy(block = cleaned)
        }
        return edited.copy(followsGlobal = followsGlobal?.plus(category))
    }

    /** 比较生效词与全局词，保留暂时不在全局的排除词和暂时升为全局的本群新增词。 */
    fun withGlobalOverrides(global: StoredKeywordList): StoredKeywordList {
        val inherited = followsGlobal ?: LocalKeywordCategory.entries.toSet()
        var additions = KeywordCategoryOverrides()
        var exclusions = KeywordCategoryOverrides()
        for (category in inherited) {
            val effective = words(category)
            val defaults = global.words(category)
            val added = globalAdditions.words(category).filter { it in effective } +
                effective.filterNot { it in defaults }
            val excluded = globalExclusions.words(category).filterNot { it in effective } +
                defaults.filterNot { it in effective }
            additions = additions.setWords(category, added)
            exclusions = exclusions.setWords(category, excluded)
        }
        return copy(followsGlobal = inherited, globalAdditions = additions, globalExclusions = exclusions)
    }

    fun addWord(category: LocalKeywordCategory, word: String): StoredKeywordList {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) return this
        if (words(category).any { it.trim() == trimmed }) return this
        return setWords(category, words(category) + trimmed)
    }

    fun removeWord(category: LocalKeywordCategory, word: String): StoredKeywordList {
        val trimmed = word.trim()
        return setWords(category, words(category).filterNot { it.trim() == trimmed })
    }

    fun totalCount(): Int = open.size + stop.size + block.size

    fun resetCategoryToGlobal(category: LocalKeywordCategory, global: StoredKeywordList): StoredKeywordList =
        setWords(category, global.words(category)).copy(
            followsGlobal = followsGlobal.orEmpty() + category,
            globalAdditions = globalAdditions.setWords(category, emptyList()),
            globalExclusions = globalExclusions.setWords(category, emptyList()),
        )

    companion object {
        /** 全局词表出厂种子（原内置默认词）；只在全新安装 / 一键恢复默认时使用。 */
        fun seed(): StoredKeywordList = StoredKeywordList(
            open = GroupBuyKeywords.builtInOpenActions,
            stop = GroupBuyKeywords.builtInStopActions,
            block = GroupBuyKeywords.builtInNoiseActions,
        )
    }
}

/** 生效词表中的一条词，标明来源词表与所属类别。 */
@Serializable
data class KeywordEntry(
    val keyword: String,
    val origin: KeywordOrigin,
    val category: LocalKeywordCategory,
)

/** 结构化命中结果：命中词 + 来源词表 + 类别，不只返回布尔。 */
data class KeywordHit(
    val keyword: String,
    val origin: KeywordOrigin,
    val category: LocalKeywordCategory,
)

/**
 * 解析实际消费的一份生效词表；群详情预览与判定复用同一结果。
 */
data class KeywordList(
    val open: List<KeywordEntry>,
    val stop: List<KeywordEntry>,
    val block: List<KeywordEntry>,
) {
    fun entries(category: LocalKeywordCategory): List<KeywordEntry> = when (category) {
        LocalKeywordCategory.OPEN -> open
        LocalKeywordCategory.STOP -> stop
        LocalKeywordCategory.BLOCK -> block
    }

    /** 命中某类词的第一条；未命中返回 null。开团词自动排除紧邻否定前缀（如「不开团」「暂停开团」）。 */
    fun hit(category: LocalKeywordCategory, text: String): KeywordHit? =
        entries(category)
            .firstOrNull { entry ->
                if (entry.keyword.isEmpty()) {
                    false
                } else if (category == LocalKeywordCategory.OPEN) {
                    GroupBuyKeywords.containsPositiveOpenKeyword(text, entry.keyword)
                } else if (category == LocalKeywordCategory.STOP) {
                    GroupBuyKeywords.containsStopKeyword(text, entry.keyword)
                } else {
                    text.contains(entry.keyword)
                }
            }
            ?.let { KeywordHit(it.keyword, it.origin, it.category) }

    fun hitOpen(text: String): KeywordHit? = hit(LocalKeywordCategory.OPEN, text)

    fun hitStop(text: String): KeywordHit? = hit(LocalKeywordCategory.STOP, text)

    fun hitBlock(text: String): KeywordHit? {
        val openWords = open.map { it.keyword }
        return entries(LocalKeywordCategory.BLOCK)
            .firstOrNull { entry ->
                entry.keyword.isNotEmpty() &&
                    text.contains(entry.keyword) &&
                    FulfillmentNoticeDetector.shouldBlockKeywordApply(entry.keyword, text, openWords)
            }
            ?.let { KeywordHit(it.keyword, it.origin, it.category) }
    }
}

/**
 * 词表解析的唯一入口：绑定来源用群词表；未绑定 / 无来源回退全局词表。
 *
 * 来源仓储已将跟随全局的类别替换为当前值。
 * 仅无继承标记的历史空快照回退全局，用户明确清空的词表保持为空。
 */
fun resolveKeywords(global: StoredKeywordList, group: StoredKeywordList?): KeywordList {
    val groupNormalized = group?.normalized()
    val useGroup = groupNormalized != null &&
        (groupNormalized.totalCount() > 0 || groupNormalized.followsGlobal != null)
    val source = if (useGroup) groupNormalized!! else global.normalized()
    val origin = if (useGroup) KeywordOrigin.GROUP else KeywordOrigin.GLOBAL
    // 旧版群词表把停接词复制进了 open；同一词只归停接，不能再作为开团词触发成场。
    val stopSet = source.stop.toSet()

    return KeywordList(
        open = source.open.filterNot { it in stopSet }.map { KeywordEntry(it, origin, LocalKeywordCategory.OPEN) },
        stop = source.stop.map { KeywordEntry(it, origin, LocalKeywordCategory.STOP) },
        block = source.block.map { KeywordEntry(it, origin, LocalKeywordCategory.BLOCK) },
    )
}

private fun clean(words: List<String>): List<String> =
    words.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
