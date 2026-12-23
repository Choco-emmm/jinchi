package com.campuseats.capture

import com.campuseats.core.DAY_MILLIS
import com.campuseats.notify.NotificationChannelPolicy
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.WatchSource

/** 配置体检的检查项，枚举顺序即展示顺序。 */
enum class SourceCheckupIssue {
    EMPTY_CONDITION,
    AI_PAUSED,
    ZERO_ARRIVAL,
    ALL_FILTERED,
    LOW_SAMPLES,
}

/**
 * 一条配置体检结论：只陈述本地能确认的事实与下一步动作，不生成配置建议、不改配置。
 * [detail] 是给用户看的解释与微信侧操作指引。
 */
data class SourceCheckupFinding(
    val issue: SourceCheckupIssue,
    val title: String,
    val detail: String? = null,
)

/**
 * 配置体检（见 GLOSSARY.md）：纯本地、零成本、无需模型凭证的逐来源诊断。
 * 只读来源的触发 / 解析配置与持久化收件箱里绑定后的原始到达条数（含会被屏蔽词 / 发送人过滤的消息），
 * 不调用模型、不读微信数据、不修改任何配置。
 */
object SourceConfigCheckupEvaluator {

    /** 绑定满一天后仍零到达才提示，避免刚绑定就误报。 */
    const val ZERO_ARRIVAL_MIN_AGE_MILLIS: Long = DAY_MILLIS

    /** 持久化收件箱对已绑定来源只保留 7 天；超过后提示改说「近 7 天」。 */
    private const val INBOX_RETENTION_MILLIS: Long = 7 * DAY_MILLIS

    /** 与冷启动引导一致的「样本够用」门槛。 */
    const val LOW_SAMPLE_THRESHOLD: Int = 5

    private val policy = NotificationChannelPolicy()

    /** 绑定后到达该来源、仍在保留窗口内的原始收件箱条目（含会被屏蔽 / 过滤的消息，不含自己的消息）。 */
    fun arrivals(
        source: WatchSource,
        inboxEntries: List<DurableInboxEntry>,
        nowMillis: Long,
    ): List<DurableInboxEntry> {
        val key = BoundSourceMatcher.normalizeName(source.sourceName)
        if (key.isEmpty()) return emptyList()
        return inboxEntries.filter {
            BoundSourceMatcher.normalizeName(it.sourceKey) == key && !it.isOwnMessage &&
                it.receivedAt >= source.createdAtEpochMillis && it.expiresAt > nowMillis
        }
    }

    /** 从原始收件箱条目出发做体检；停用或已列入「忽略的来源」的来源不体检，返回空列表。 */
    fun fromInbox(
        source: WatchSource,
        inboxEntries: List<DurableInboxEntry>,
        globalKeywords: StoredKeywordList,
        ignoredSources: List<String>,
        nowMillis: Long,
    ): List<SourceCheckupFinding> {
        if (!source.enabled) return emptyList()
        val normalizedName = policy.normalize(source.sourceName)
        if (ignoredSources.any { policy.normalize(it) == normalizedName }) return emptyList()
        return evaluate(
            source = source,
            arrivedBodies = arrivals(source, inboxEntries, nowMillis).map { it.rawBody },
            globalKeywords = globalKeywords,
            nowMillis = nowMillis,
        )
    }

    /** 纯函数核心：输入来源配置、窗口内原始到达正文、全局词表与当前时间。 */
    fun evaluate(
        source: WatchSource,
        arrivedBodies: List<String>,
        globalKeywords: StoredKeywordList,
        nowMillis: Long,
    ): List<SourceCheckupFinding> {
        if (!source.enabled) return emptyList()
        val words = source.configKeywords(globalKeywords)
        val blocked = arrivedBodies.count { source.blocksMessage(it, words) }
        val effective = arrivedBodies.size - blocked
        val boundAge = nowMillis - source.createdAtEpochMillis
        return buildList {
            if (source.hasEmptyCondition) {
                add(
                    SourceCheckupFinding(
                        issue = SourceCheckupIssue.EMPTY_CONDITION,
                        title = "触发条件全空，暂不解析该来源",
                        detail = "当前按条件触发，但没有勾选 @所有人、发送人、附件或开团词。" +
                            "点「去改触发条件」补齐后即可恢复解析。",
                    ),
                )
            }
            if (source.needsAiReview) {
                add(
                    SourceCheckupFinding(
                        issue = SourceCheckupIssue.AI_PAUSED,
                        title = "智能增强被暂停，正退回纯本地",
                        detail = "「智能增强 + 收到即触发」在复核前只走纯本地。" +
                            "点「去改触发条件」复核并保存为按条件触发即可恢复。",
                    ),
                )
            }
            if (arrivedBodies.isEmpty()) {
                if (boundAge >= ZERO_ARRIVAL_MIN_AGE_MILLIS) {
                    val window = if (boundAge >= INBOX_RETENTION_MILLIS) "近 7 天" else "绑定以来"
                    add(
                        SourceCheckupFinding(
                            issue = SourceCheckupIssue.ZERO_ARRIVAL,
                            title = "${window}没收到过这个群的通知",
                            detail = "如果群里其实有开团消息、这里却没有记录，说明微信没把通知推给今吃：" +
                                "在微信群开启 @我、@所有人、群公告通知，或把团长设为「关注的群成员」。" +
                                "今吃不读取微信关注名单，无法确认是否被免打扰挡住。",
                        ),
                    )
                }
            } else if (effective == 0) {
                add(
                    SourceCheckupFinding(
                        issue = SourceCheckupIssue.ALL_FILTERED,
                        title = "收到 ${arrivedBodies.size} 条通知，全被屏蔽词或发送人过滤了",
                        detail = "可在展开后的「词表」或「触发」里检查屏蔽词与发送人限制。",
                    ),
                )
            } else if (effective < LOW_SAMPLE_THRESHOLD) {
                add(
                    SourceCheckupFinding(
                        issue = SourceCheckupIssue.LOW_SAMPLES,
                        title = "可用样本偏少：近 7 天仅 $effective 条通知",
                        detail = "智能配置建议仅供参考；可先手动核对开团词，或再攒几条通知。",
                    ),
                )
            }
        }
    }
}