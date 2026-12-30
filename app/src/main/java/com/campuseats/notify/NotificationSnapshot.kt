package com.campuseats.notify

/**
 * 通知来源：按平台与会话形态区分。
 */
enum class NotifySource(val displayName: String) {
    WECHAT_GROUP("微信群"),
    WECHAT_SERVICE_NOTICE("微信服务通知"),
    WECOM_SERVICE("企微客服"),
    WEIDIAN("微店"),
    /** 外卖平台（美团等）履约通知；独立授权，不混入群团餐捕获链路。 */
    TAKEOUT_PLATFORM("外卖平台"),
}

/**
 * 从系统 `StatusBarNotification` 抽取的纯数据快照。
 *
 * Service 适配层只负责把 Android 对象拆成这些原始字段；业务判断全部在纯 Kotlin 编排层，
 * 单测可直接构造快照，无需 Robolectric 或 mock NotificationManager。
 */
data class NotificationSnapshot(
    val packageName: String,
    val channelId: String?,
    val category: String?,
    val title: String?,
    val text: String?,
    val key: String,
    val tag: String?,
    val id: Int,
    val postTimeMillis: Long,
    /** 扩展长文本：`EXTRA_BIG_TEXT` 与 MessagingStyle 消息合并后的正文；基础摘要被折叠截断时兜底。 */
    val expandedText: String? = null,
    /** 是否为系统通知组汇总条目（`FLAG_GROUP_SUMMARY`）；外卖链路直接忽略，避免误解析汇总摘要。 */
    val isGroupSummary: Boolean = false,
    /** 是否为常驻进行中通知（`FLAG_ONGOING_EVENT`），如配送进度条。 */
    val isOngoing: Boolean = false,
    /** 是否携带自定义 RemoteViews（正文可能为空或固定模板）。 */
    val hasCustomContentView: Boolean = false,
    /** `EXTRA_SUB_TEXT` 副文本（如平台栏或摘要标签）。 */
    val subText: String? = null,
    /** `EXTRA_TITLE_BIG` 展开态大标题。 */
    val bigTitle: String? = null,
    /** 仅键名列表（不含值），供 Debug 脱敏诊断核对平台下发了哪些 extras 字段。 */
    val extrasKeys: List<String> = emptyList(),
    /** 厂商实况 / 焦点通知原始负载（如小米 `miui.focus.param` JSON，或华为/OPPO/vivo 同类扩展文本）。 */
    val liveFocusPayload: String? = null,
    /** 系统发布时刻只用于匹配通知实例，业务时间仍沿用消息时间。 */
    val systemPostTimeMillis: Long? = null,
    val listenerSession: Long? = null,
    val conversationTitle: String? = null,
    val isGroupConversation: Boolean? = null,
    val groupKey: String? = null,
    val messagingConversationTitles: List<String> = emptyList(),
    val incompleteMessageTitles: Boolean = false,
) {
    /**
     * 标题 + 正文拼接的展示文本，供关键词 / 源渠道匹配使用；扩展长文本比基础摘要
     * 更完整（去空白后更长）时一并纳入匹配口径，避免折叠摘要漏匹配商家 / 关键词。
     */
    val displayText: String
        get() {
            val base = listOfNotNull(title?.trim(), text?.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            val expanded = expandedText?.trim().orEmpty()
            return if (expanded.isNotEmpty() && expanded.length > base.length) expanded else base
        }

    /**
     * 解析入库使用的正文：扩展长文本比基础摘要更完整（去空白后更长）时优先采用，
     * 否则回退基础摘要；仍为空时用标题兜底。
     */
    val resolvableBody: String
        get() {
            val base = text?.trim().orEmpty().ifEmpty { title.orEmpty().trim() }
            val expanded = expandedText?.trim().orEmpty()
            return if (expanded.isNotEmpty() && expanded.length > base.length) expanded else base
        }
}

/**
 * 用户在 DataStore 中配置的本地捕获策略。
 *
 * 目标应用（微信 / 企业微信 / 微店）默认全部监听，无需预填白名单；
 * [ignoredSources] 保存用户一键「忽略此来源」的群 / 客服 / 小程序名（规范化后比较）。
 * [hosting] 为群消息托管档位与提醒范围快照，默认关闭。
 */
data class NotificationPolicy(
    val ignoredSources: List<String> = emptyList(),
    val hosting: NotificationHostingPolicy = NotificationHostingPolicy.DEFAULT,
)
