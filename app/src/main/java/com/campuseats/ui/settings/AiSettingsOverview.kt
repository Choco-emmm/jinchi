package com.campuseats.ui.settings

import com.campuseats.parser.ParseMode
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource

/**
 * B37（#531）：AI 设置对外分组的展示模型。
 *
 * 六个分组对应规格 135：模型连接、识图、群消息识别、每日推荐、偏好分析、采购建议。
 * 这里只做状态汇总与文案派生，不新增持久化；授权状态仍来自既有偏好与来源 `parseMode`。
 *
 * Spec 2：旧全局三档已拆除，能力按独立开关汇总——AI 图片识别、文字解析、群消息识别、
 * AI 托管；图片识别与文字解析互不替代，未配置 / 关闭时不外发。
 */
enum class AiSettingsSection(
    val title: String,
    val scopeNote: String,
) {
    MODEL_CONNECTION(
        title = "模型连接",
        scopeNote = "API Key 仅存本机 Keystore，不进备份、不出现在调用记录；未配置模型时全部 AI 功能不外发。",
    ),
    VISION(
        title = "识图",
        scopeNote = "手动触发的图片会发给当前配置的视觉模型；文字解析与图片识别各自独立。未配置或关闭时不外发，可继续手动填写、粘贴文字本地解析与使用本地通知规则。",
    ),
    GROUP_MESSAGE(
        title = "群消息识别",
        scopeNote = "仅对已绑定的微信群 / 商家私聊授权；外卖平台订单不随此授权外发，群授权不会扩大到外卖。未授权来源只走本地规则识别。",
    ),
    RECOMMENDATION(
        title = "每日推荐",
        scopeNote = "翻牌推荐只发送本地整理的结构化事实（候选商家、记录与偏好摘要），私人备注按隐私边界处理。",
    ),
    TASTE_ANALYSIS(
        title = "偏好分析",
        scopeNote = "仅在你手动确认或点击更新时提炼，不做后台静默调用；固定忌口与手动偏好只读不交给模型修改。",
    ),
    PURCHASE_ADVICE(
        title = "采购建议",
        scopeNote = "采购建议基于本机囤货、在途订单与记录生成；不发送私人备注，建议结果仍由你决定是否购买。",
    ),
}

/** 单个来源在 AI 设置中的授权行。 */
data class AiSourceAuthRow(
    val source: WatchSource,
    val authorized: Boolean,
    val modeLabel: String,
    val typeLabel: String,
)

/** 单个分组在 AI 设置中的状态汇总。 */
data class AiSectionSummary(
    val section: AiSettingsSection,
    val enabled: Boolean,
    val statusLabel: String,
    val localFallback: String,
)

object AiSettingsOverview {

    fun sourceRow(source: WatchSource): AiSourceAuthRow = AiSourceAuthRow(
        source = source,
        authorized = source.parseMode.usesAi,
        modeLabel = source.parseMode.displayName,
        typeLabel = source.sourceType.displayName,
    )

    fun sourceRows(sources: List<WatchSource>): List<AiSourceAuthRow> = sources.map(::sourceRow)

    /**
     * 汇总六个分组的当前状态。
     *
     * @param modelConfigured 密钥、接口地址与模型名均已填写（由编排层按 Keystore + 偏好计算）。
     * @param adviceAutoGenerateEnabled 采购建议自动生成开关（沿用既有偏好）。
     */
    fun summarize(
        preferences: UserPreferences,
        modelConfigured: Boolean,
        sources: List<WatchSource>,
        adviceAutoGenerateEnabled: Boolean,
    ): List<AiSectionSummary> {
        val authorizedCount = sources.count { it.parseMode.usesAi }

        val visionOn = preferences.aiVisionEnabled
        val textOn = preferences.aiTextParseEnabled
        val visionStatus = when {
            visionOn && textOn -> "图片识别 · 文字解析已开启"
            visionOn -> "图片识别已开启；文字解析关闭"
            textOn -> "文字解析已开启；图片识别关闭"
            else -> "图片识别与文字解析已关闭"
        }
        val dismissedNote = if (preferences.aiVisionEntryDismissed) "（识图入口已隐藏，可在本页恢复）" else ""

        val globalGroupOn = preferences.aiGroupMessageEnabled
        val hostingOn = preferences.aiHostingEnabled
        val groupStatus = when {
            !globalGroupOn -> "群消息识别已全局关闭"
            authorizedCount == 0 -> "已开启群消息识别；暂无已授权来源"
            else -> "已授权 $authorizedCount 个来源"
        }
        val hostingStatus = if (hostingOn) "AI 托管已开启" else "AI 托管已关闭"

        return listOf(
            AiSectionSummary(
                section = AiSettingsSection.MODEL_CONNECTION,
                enabled = modelConfigured,
                statusLabel = if (modelConfigured) "已连接" else "未配置模型",
                localFallback = "未配置模型时，本地规则识别、记一餐、囤货与复盘均可正常使用，不会外发任何数据。",
            ),
            AiSectionSummary(
                section = AiSettingsSection.VISION,
                enabled = visionOn || textOn,
                statusLabel = visionStatus + dismissedNote,
                localFallback = "图片 / 文字解析关闭时，截图与消息仍可手动录入、粘贴文字走本地规则；通知捕获、本地规则与历史数据始终可用。",
            ),
            AiSectionSummary(
                section = AiSettingsSection.GROUP_MESSAGE,
                enabled = globalGroupOn && authorizedCount > 0,
                statusLabel = "$groupStatus · $hostingStatus",
                localFallback = "未授权来源不调用模型，可继续用本地开团词与规则识别；外卖订单不随群授权外发。",
            ),
            AiSectionSummary(
                section = AiSettingsSection.RECOMMENDATION,
                enabled = preferences.autoDailyRecommendation,
                statusLabel = if (preferences.autoDailyRecommendation) "自动推荐已开启" else "自动推荐已关闭",
                localFallback = "关闭后仍可在今日页手动请求推荐；候选池只取本机已记录的商家与历史。",
            ),
            AiSectionSummary(
                section = AiSettingsSection.TASTE_ANALYSIS,
                enabled = modelConfigured,
                statusLabel = if (modelConfigured) "可手动提炼" else "未配置模型",
                localFallback = "本地统计、固定忌口与手动偏好始终保留在本机；未配置模型时不发起提炼请求。",
            ),
            AiSectionSummary(
                section = AiSettingsSection.PURCHASE_ADVICE,
                enabled = adviceAutoGenerateEnabled,
                statusLabel = if (adviceAutoGenerateEnabled) "自动生成已开启" else "自动生成已关闭",
                localFallback = "关闭后可在采购清单手动查看囤货与在途单品；建议结果始终由你决定是否购买。",
            ),
        )
    }
}
