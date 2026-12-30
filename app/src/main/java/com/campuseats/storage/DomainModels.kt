package com.campuseats.storage

import com.campuseats.core.PlatformPackages
import com.campuseats.storage.ActivityChannelChoice

/**
 * 供给形态（GLOSSARY.md「供给形态」，ADR-0015）：四个形态各自声明能力边界。
 *
 * 池子归属与默认行为只在本模型内定义一次，其余代码读取属性，不再散落等值白名单。
 * 持久化编码沿用固定常量（DELIVERY / CAMPUS_GROUP_MEAL / ONLINE_BAKERY / RETAIL_BRAND / ON_SITE），
 * 与历史枚举名一一对应；未知编码经 [fromCode] 直接失败，不回退到任何已知形态。
 */
sealed interface SupplyMode {
    /** 持久化 / 备份 / 模板导入使用的稳定编码，本次重构保持不变。 */
    val code: String

    val displayName: String

    /** 是否进入每日推荐池。 */
    val feedsDailyRecommendation: Boolean

    /** 是否进入采购建议池。 */
    val feedsPurchaseAdvice: Boolean

    /** 新建开团活动时的默认活动形态。 */
    val defaultActivityMode: GroupBuyActivityMode

    /** 是否具备餐段（午 / 晚）概念。 */
    val supportsMealSlot: Boolean

    /** 该供给形态是否允许新建 / 自动生成开团活动；常驻外卖与零售品牌只服务订单 / 囤货，不开团。 */
    val supportsGroupBuyActivity: Boolean

    /** 该形态新建活动时的默认履约标签。 */
    val defaultFulfillmentLabel: String

    data object DELIVERY : SupplyMode {
        override val code = "DELIVERY"
        override val displayName = "常驻外卖"
        override val feedsDailyRecommendation = true
        override val feedsPurchaseAdvice = false
        override val defaultActivityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY
        override val supportsMealSlot = false
        override val supportsGroupBuyActivity = false
        override val defaultFulfillmentLabel = GroupBuyActivityMode.ONLINE_GROUP_BUY.fulfillmentLabel
    }

    data object CAMPUS_GROUP_MEAL : SupplyMode {
        override val code = "CAMPUS_GROUP_MEAL"
        override val displayName = "校园团餐"
        override val feedsDailyRecommendation = true
        override val feedsPurchaseAdvice = false
        override val defaultActivityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL
        override val supportsMealSlot = true
        override val supportsGroupBuyActivity = true
        override val defaultFulfillmentLabel = GroupBuyActivityMode.CAMPUS_GROUP_MEAL.fulfillmentLabel
    }

    data object ONLINE_BAKERY : SupplyMode {
        override val code = "ONLINE_BAKERY"
        override val displayName = "线上团购"
        override val feedsDailyRecommendation = false
        override val feedsPurchaseAdvice = true
        override val defaultActivityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY
        override val supportsMealSlot = false
        override val supportsGroupBuyActivity = true
        override val defaultFulfillmentLabel = GroupBuyActivityMode.ONLINE_GROUP_BUY.fulfillmentLabel
    }

    data object RETAIL_BRAND : SupplyMode {
        override val code = "RETAIL_BRAND"
        override val displayName = "零售品牌"
        override val feedsDailyRecommendation = false
        override val feedsPurchaseAdvice = true
        override val defaultActivityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY
        override val supportsMealSlot = false
        override val supportsGroupBuyActivity = false
        override val defaultFulfillmentLabel = GroupBuyActivityMode.ONLINE_GROUP_BUY.fulfillmentLabel
    }

    /**
     * 实体店（到店）：覆盖校园食堂、普通餐厅、饮品店等线下就餐场景。
     * 参与每日翻牌；不开团活动；可兼有外卖，由主形态决定详情页签，其余方式从概览进入。
     */
    data object ON_SITE : SupplyMode {
        override val code = "ON_SITE"
        override val displayName = "实体店"
        override val feedsDailyRecommendation = true
        override val feedsPurchaseAdvice = false
        override val defaultActivityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY
        override val supportsMealSlot = true
        override val supportsGroupBuyActivity = false
        override val defaultFulfillmentLabel = GroupBuyActivityMode.ONLINE_GROUP_BUY.fulfillmentLabel
    }

    companion object {
        /** 固定顺序的形态列表，供商家编辑 / 列表筛选 / 选择器 / 分享回填统一遍历。 */
        val all: List<SupplyMode> =
            listOf(DELIVERY, CAMPUS_GROUP_MEAL, ONLINE_BAKERY, RETAIL_BRAND, ON_SITE)

        /**
         * 按持久化编码反序列化；编码未知时抛出 [IllegalArgumentException]，
         * 不回退到某个已知形态，避免静默掩盖数据问题。
         */
        fun fromCode(raw: String): SupplyMode =
            all.firstOrNull { it.code == raw }
                ?: throw IllegalArgumentException("未知供给形态编码: $raw")
    }
}

/**
 * 到店子类型（GLOSSARY.md「到店子类型」）：挂在 [SupplyMode.ON_SITE] 之下的轻量场所类型，
 * 不是顶层供给形态。`GENERIC` 为缺省 / 未设置；旧数据不凭 `canteen` 字段猜测子类型。
 *
 * 编码稳定、未知编码明确处理：缺失 / 空白回落 `GENERIC`；出现过的非空但无法识别的编码
 * 直接抛 [IllegalArgumentException]，不静默归到任何已知场所类型。
 */
enum class OnSiteKind(val code: String, val displayName: String) {
    /** 缺省 / 未设置：通用实体店，详情页按普通实体店分流。 */
    GENERIC("GENERIC", "通用实体店"),
    /** 食堂：详情页按概览 / 档口 / 推荐菜 / 记录分流。 */
    CANTEEN("CANTEEN", "食堂"),
    /** 普通餐厅。 */
    RESTAURANT("RESTAURANT", "普通餐厅"),
    /** 饮品店。 */
    DRINK_SHOP("DRINK_SHOP", "饮品店");

    companion object {
        /** 按持久化编码反序列化；缺失 / 空白回落 [GENERIC]，未知非空编码抛错，不静默降级。 */
        fun fromCode(raw: String?): OnSiteKind {
            if (raw.isNullOrBlank()) return GENERIC
            return entries.firstOrNull { it.code == raw }
                ?: throw IllegalArgumentException("未知到店子类型编码: $raw")
        }
    }
}

/**
 * 出摊节奏（GLOSSARY.md「出摊节奏」，ADR-0015）：与供给形态正交，回答「今天在不在场」。
 * 常驻（默认）始终在场；临时出摊默认不进当日推荐候选，需当日点「今天出摊了」才进入当天。
 */
enum class MerchantSchedule(val code: String, val displayName: String) {
    PERMANENT("PERMANENT", "常驻"),
    TEMPORARY("TEMPORARY", "临时出摊");

    companion object {
        /** 按持久化编码反序列化；未知编码抛 [IllegalArgumentException]，不静默回退默认节奏。 */
        fun fromCode(raw: String): MerchantSchedule =
            entries.firstOrNull { it.code == raw }
                ?: throw IllegalArgumentException("未知出摊节奏编码: $raw")
    }
}

/** 当日在场派生状态；常驻不进入「未出摊 / 已收摊」三态。 */
enum class OnSiteState {
    /** 常驻：始终在场。 */
    PERMANENT,
    /** 临时出摊、今日已点「今天出摊了」。 */
    ON_SITE,
    /** 临时出摊、今日尚未标记。 */
    NOT_ON_SITE,
    /** 临时出摊、标记日已过（已收摊）。 */
    CLOSED,
}

/**
 * 由节奏与标记日推导当日在场状态。纯函数：今天日期由调用方注入 [todayEpochDay]，
 * 不读取系统时钟；跨日比较按 epochDay 严格相等，标记日早于今天即视为已收摊。
 */
fun resolveOnSiteState(
    schedule: MerchantSchedule,
    markedEpochDay: Int?,
    todayEpochDay: Int,
): OnSiteState = when (schedule) {
    MerchantSchedule.PERMANENT -> OnSiteState.PERMANENT
    MerchantSchedule.TEMPORARY -> when {
        markedEpochDay == null -> OnSiteState.NOT_ON_SITE
        markedEpochDay == todayEpochDay -> OnSiteState.ON_SITE
        markedEpochDay < todayEpochDay -> OnSiteState.CLOSED
        else -> OnSiteState.NOT_ON_SITE
    }
}

/** 是否进入当日推荐候选池：常驻始终入选；临时出摊仅当日显式标记后入选。 */
fun OnSiteState.isEligibleForDailyPool(): Boolean =
    this == OnSiteState.PERMANENT || this == OnSiteState.ON_SITE

fun Merchant.onSiteState(todayEpochDay: Int): OnSiteState =
    resolveOnSiteState(schedule, openOnEpochDay, todayEpochDay)

fun Merchant.isEligibleForDailyPool(todayEpochDay: Int): Boolean =
    onSiteState(todayEpochDay).isEligibleForDailyPool()

/**
 * 商家印象（GLOSSARY.md「商家印象」）：互斥四档，仅「避雷」排除出日常推荐，「喜欢」加权。
 * 持久化仍沿用 FAVORITE 表示「喜欢」；「收藏」仅指右上角书签/食单收藏，避免两套语义同名。
 */
enum class MerchantStance(val displayName: String) {
    TO_EXPLORE("待探"),
    NEUTRAL("一般"),
    FAVORITE("喜欢"),
    AVOID("避雷"),
}

enum class ChannelPlatform(
    val displayName: String,
    val targetPackage: String?,
) {
    MEITUAN("美团", PlatformPackages.MEITUAN),
    TAOBAO_SHANGOU("淘宝闪购", PlatformPackages.TAOBAO),
    TAOBAO_TMALL("淘宝/天猫", PlatformPackages.TAOBAO),
    JD("京东", PlatformPackages.JD),
    PDD("拼多多", PlatformPackages.PDD),
    OFFLINE_MARKET("线下商超", null),
    WECHAT_GROUP("微信群", PlatformPackages.WECHAT),
    MINI_PROGRAM("小程序", PlatformPackages.WECHAT),
    WEIDIAN("微店", PlatformPackages.WEIDIAN),
    CUSTOM_LINK("自定义备注外链", null);

    companion object {
        /**
         * 旧版收拢为小程序的平台枚举原始值及其旧展示名：迁移回填、备份导入与
         * 枚举反序列化共用同一份映射，避免新增遗留值时两处不同步。
         */
        val LEGACY_MINI_PROGRAM: Map<String, String> = mapOf(
            "KUAITUANTUAN" to "快团团",
            "QUNJIELONG" to "群接龙",
            "WECHAT_MINI_PROGRAM" to "微信小程序",
        )

        /** 旧版枚举值平滑映射：群接龙 / 快团团 / 微信小程序统一收拢为 [MINI_PROGRAM]。 */
        fun fromRaw(raw: String): ChannelPlatform = when (raw) {
            in LEGACY_MINI_PROGRAM -> MINI_PROGRAM
            else -> ChannelPlatform.valueOf(raw)
        }

        /** 遗留小程序平台原始值对应的旧展示名；非遗留值返回 null。 */
        fun legacyDisplayName(raw: String): String? = LEGACY_MINI_PROGRAM[raw]

        /** 按包名反查平台；未收录包名返回 null。 */
        fun byPackage(packageName: String?): ChannelPlatform? =
            entries.firstOrNull { it.targetPackage != null && it.targetPackage == packageName }
    }
}

/**
 * 商家领域模型（GLOSSARY.md / ADR-0003）。
 */
data class Merchant(
    val id: String,
    val name: String,
    val aliases: List<String>,
    val supplyMode: SupplyMode,
    /** ON_SITE 下的场所子类型；非到店形态沿用缺省 [OnSiteKind.GENERIC]，不升格为顶层形态。 */
    val venueKind: OnSiteKind = OnSiteKind.GENERIC,
    val stance: MerchantStance,
    val noteUrl: String?,
    /** 纯文本私人备注（口味避坑 / 包邮门槛 / 上新规律）；仅本机，不进清单、分享与 AI 上下文。 */
    val notes: String? = null,
    /** 本人评价（仅保存在本机，不进入清单、分享与 AI 上下文）。 */
    val personalReview: String? = null,
    /** 可分享的商家介绍：可随清单对外发布；私人备注 / 本人评价不进入此字段。 */
    val publicIntro: String? = null,
    /** 轻量本期菜单（每行一道菜，可带参考价）；用于无团购场次的外卖备选比较与 AI 推荐。 */
    val menuText: String? = null,
    /** 发团规律说明（锁定规则，供 AI 托管、AI 识图与智能配置参考，不被提炼结果改写）。 */
    val ruleNote: String? = null,
    /** 学校（如 广东工业大学），可空。 */
    val school: String? = null,
    /** 校区（如 大学城校区），可空；与学校一起区分不同校区的同名商家。 */
    val campus: String? = null,
    /** 到店商家可选挂靠的场所 ID（ADR-0029）；未挂靠为 null。 */
    val placeId: String? = null,
    /** 食堂/园所（如 三饭），可空。 */
    val canteen: String? = null,
    /** 楼层（如 二楼），可空。 */
    val floor: String? = null,
    /** 具名档口（如 泰岛蛋），不要求编号；可空。 */
    val stall: String? = null,
    /** 午餐常用预订窗口；未配置时为空窗口，不参与场次推断。 */
    val lunchBookingWindow: MealBookingWindow = MealBookingWindow(),
    /** 晚餐常用预订窗口；未配置时为空窗口，不参与场次推断。 */
    val dinnerBookingWindow: MealBookingWindow = MealBookingWindow(),
    /** 常用预订窗口规则集合（日 / 周 / 月重复）；旧午 / 晚窗口由规则集合投影回填。 */
    val bookingWindowRules: List<BookingWindowRule> = emptyList(),
    /** 线上团购长期发团规律；不定期 / 未配置时不生成预计场次。 */
    val onlineScheduleRule: OnlineScheduleRule = OnlineScheduleRule(),
    /** 出摊节奏：常驻 / 临时出摊，默认常驻。 */
    val schedule: MerchantSchedule = MerchantSchedule.PERMANENT,
    /** 临时出摊「今天出摊了」标记日（epochDay）；为空表示今日未标记，跨日自动失效。 */
    val openOnEpochDay: Int? = null,
    val isArchived: Boolean,
    val deletedAtEpochMillis: Long?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    /** 商家锁定规则层默认的常用取餐点 ID 列表（按 sortOrder 排序）；未绑来源也可配置并由来源默认继承。 */
    val defaultPickupPointIds: List<String> = emptyList(),
)

/**
 * 渠道入口领域模型（强归属商家，0..N）。
 */
data class ChannelEntry(
    val id: String,
    val merchantId: String,
    val platform: ChannelPlatform,
    val label: String,
    val rawTarget: String,
    val isPreferred: Boolean,
    val createdAtEpochMillis: Long,
)

/**
 * 展示标题：别名与平台默认名一致时去重，避免出现「小程序 · 小程序」。
 * 别名保留群接龙 / 快团团等旧名称时仍以「平台名 · 别名」展示。
 */
fun ChannelEntry.displayTitle(): String {
    val alias = label.trim()
    return if (alias.isEmpty() || alias == platform.displayName) {
        platform.displayName
    } else {
        "${platform.displayName} · $alias"
    }
}

/**
 * 按活动三态选择解析可跳转入口：
 * - 引用态回查商家渠道列表；被引用入口已删除 / 缺失时回落 null（无入口）；
 * - 专用态就地构造一个不入库的临时入口；
 * - 无入口返回 null，卡片不显示跳转操作。
 */
fun GroupBuyActivity.resolveChannelEntry(channels: List<ChannelEntry>): ChannelEntry? =
    when (val choice = channelChoice) {
        ActivityChannelChoice.None -> null
        is ActivityChannelChoice.Referenced ->
            channels.firstOrNull { it.id == choice.entryId }
        is ActivityChannelChoice.Custom -> ChannelEntry(
            id = "custom-${id}",
            merchantId = merchantId,
            platform = choice.entry.platform,
            label = choice.entry.label,
            rawTarget = choice.entry.rawTarget,
            isPreferred = false,
            createdAtEpochMillis = 0L,
        )
    }

/**
 * 自定义分组领域模型（与商家印象正交，可多选）。
 */
data class CustomGroup(
    val id: String,
    val name: String,
    val sortOrder: Int,
    val createdAtEpochMillis: Long,
)

/**
 * 聚合视图：商家 + 0..N 渠道入口 + 0..N 自定义分组。
 */
data class MerchantProfile(
    val merchant: Merchant,
    val channels: List<ChannelEntry>,
    val groups: List<CustomGroup>,
) {
    val preferredChannel: ChannelEntry?
        get() = channels.firstOrNull { it.isPreferred } ?: channels.firstOrNull()
}

data class ChannelEntryDraft(
    val id: String? = null,
    val platform: ChannelPlatform,
    val label: String = "",
    val rawTarget: String,
    val isPreferred: Boolean = false,
    /** 保存时是否顺带把该纯群名微信群入口绑定为发团来源（仅 Kotlin 层，不落渠道表）。 */
    val bindAsWatchSource: Boolean = false,
)

data class MerchantDraft(
    val id: String? = null,
    val name: String,
    val aliases: List<String> = emptyList(),
    val supplyMode: SupplyMode,
    /** ON_SITE 场所子类型；null 表示沿用既有值（捕获 / 合并链路不覆盖），新建缺省 GENERIC。 */
    val venueKind: OnSiteKind? = null,
    val stance: MerchantStance = MerchantStance.TO_EXPLORE,
    /** 出摊节奏；为空表示沿用既有值（捕获链路只改其他字段时不清空节奏）。 */
    val schedule: MerchantSchedule? = null,
    val noteUrl: String? = null,
    val notes: String? = null,
    /** 本人评价；为空时沿用既有值（捕获链路只改其他字段时不清空），空串清空。 */
    val personalReview: String? = null,
    /** 可分享介绍；为空时沿用既有值，空串清空。 */
    val publicIntro: String? = null,
    /** 轻量本期菜单；为空时沿用既有值（捕获链路只改其他字段时不清空），空串清空。 */
    val menuText: String? = null,
    /** 发团规律说明（锁定规则）；为空时沿用既有值（捕获链路只改其他字段时不清空）。 */
    val ruleNote: String? = null,
    /** 学校；为空沿用既有值，空串清空。 */
    val school: String? = null,
    /** 校区；为空沿用既有值，空串清空。 */
    val campus: String? = null,
    /** 挂靠场所 ID；为空沿用既有值，空串清空。 */
    val placeId: String? = null,
    /** 食堂/园所；为空沿用既有值，空串清空。 */
    val canteen: String? = null,
    /** 楼层；为空沿用既有值，空串清空。 */
    val floor: String? = null,
    /** 具名档口；为空沿用既有值，空串清空。 */
    val stall: String? = null,
    val lunchBookingWindow: MealBookingWindow = MealBookingWindow(),
    val dinnerBookingWindow: MealBookingWindow = MealBookingWindow(),
    /** 常用预订窗口规则集合；为空时退回旧午 / 晚窗口兼容转换。 */
    val bookingWindowRules: List<BookingWindowRule> = emptyList(),
    /** 线上团购长期发团规律；null 表示沿用既有值（捕获 / 合并链路不覆盖）。 */
    val onlineScheduleRule: OnlineScheduleRule? = null,
    val groupIds: Set<String> = emptySet(),
    val channels: List<ChannelEntryDraft>,
    /** 一次录入的商家 ↔ 档口挂靠方案；null 表示不改动既有场所挂靠。 */
    val placeProposal: MerchantPlaceProposal? = null,
    /** 仅在到店表单明确选中餐厅或饮品店时同步地点，导入和旧商家不按名称推断。 */
    val linkStorefront: Boolean = false,
)

/**
 * 商家 ↔ 档口场所一次录入方案（ADR-0029 / ADR-0031）。
 * 选所属食堂稳定 ID；可选已有档口 [existingPlaceId] 复用（换店场景），否则在该食堂下新建档口。
 * 不只凭「食堂 + 楼层」自动认定同一铺位：同层可有多个档口，必须由用户选择已有档口或新建。
 */
data class MerchantPlaceProposal(
    /** 所属食堂场所 ID（必选，稳定标识）。 */
    val canteenPlaceId: String,
    /** 用户主动选择复用的已有档口 ID；null 表示新建档口。 */
    val existingPlaceId: String? = null,
    /** 档口名称；缺省沿用商家名。 */
    val stallName: String? = null,
    val floor: String? = null,
    val stallNumber: String? = null,
    val locationNote: String? = null,
    val aliases: List<String> = emptyList(),
)

/**
 * 从某个捕获流程（截图 / 入库 / 食堂 / 群通知）带进入新建表单的上下文预填。
 * 仅用于初始化表单；取消 / 返回由原流程保留自身待填内容，本预填不回写宿主状态。
 */
data class MerchantPrefill(
    val name: String = "",
    val aliases: List<String> = emptyList(),
    val menuText: String? = null,
    val channelTarget: String? = null,
    /** 来源提示标签，如“来自群通知”“来自入库”；为空不展示。 */
    val sourceKind: String? = null,
)

enum class MerchantMatchTier {
    CHANNEL_BINDING,
    NAME_ALIAS,
    FUZZY,
}

data class MerchantFilter(
    val query: String = "",
    val supplyMode: SupplyMode? = null,
    val stance: MerchantStance? = null,
    val groupId: String? = null,
    val includeArchived: Boolean = false,
    /** 到店场所子类型过滤；null 表示不按子类型区分。 */
    val venueKind: OnSiteKind? = null,
)

