package com.campuseats.ui.settings

import com.campuseats.parser.ParseMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B37（#531）：AI 设置六个分组的状态汇总纯函数测试。
 * 只核对公开接缝：分组顺序、授权状态派生、发送范围边界与本地回退说明，不触碰内部实现。
 */
class AiSettingsOverviewTest {

    private val now = 1_760_000_000_000L

    private fun source(
        id: String,
        mode: ParseMode,
        type: WatchSourceType = WatchSourceType.GROUP_CHAT,
    ): WatchSource = WatchSource(
        id = id,
        merchantId = "m-1",
        sourceName = "吐司店团购群",
        sourceType = type,
        enabled = true,
        parseMode = mode,
        createdAtEpochMillis = now,
    )

    private fun summarize(
        prefs: UserPreferences = UserPreferences(),
        modelConfigured: Boolean = false,
        sources: List<WatchSource> = emptyList(),
        adviceEnabled: Boolean = false,
    ) = AiSettingsOverview.summarize(prefs, modelConfigured, sources, adviceEnabled)

    @Test
    fun `six sections listed in fixed order`() {
        assertThat(AiSettingsSection.entries.map { it.title }).containsExactly(
            "模型连接",
            "识图",
            "群消息识别",
            "每日推荐",
            "偏好分析",
            "采购建议",
        ).inOrder()
    }

    @Test
    fun `group message scope note bounds authorization to groups and excludes takeout`() {
        val note = AiSettingsSection.GROUP_MESSAGE.scopeNote
        assertThat(note).contains("外卖")
        assertThat(note).contains("群")
    }

    @Test
    fun `source row marks authorized only for AI parse modes`() {
        val local = AiSettingsOverview.sourceRow(source("w-local", ParseMode.LOCAL_ONLY))
        val enhanced = AiSettingsOverview.sourceRow(source("w-enh", ParseMode.AI_ENHANCED))
        val hosted = AiSettingsOverview.sourceRow(source("w-host", ParseMode.AI_HOSTED))

        assertThat(local.authorized).isFalse()
        assertThat(local.modeLabel).isEqualTo(ParseMode.LOCAL_ONLY.displayName)
        assertThat(enhanced.authorized).isTrue()
        assertThat(enhanced.modeLabel).isEqualTo(ParseMode.AI_ENHANCED.displayName)
        assertThat(hosted.authorized).isTrue()
        assertThat(hosted.typeLabel).isEqualTo(WatchSourceType.GROUP_CHAT.displayName)
    }

    @Test
    fun `model connection section follows configured state`() {
        val missing = summarize(modelConfigured = false).single { it.section == AiSettingsSection.MODEL_CONNECTION }
        val ready = summarize(modelConfigured = true).single { it.section == AiSettingsSection.MODEL_CONNECTION }

        assertThat(missing.enabled).isFalse()
        assertThat(missing.statusLabel).contains("未配置")
        assertThat(ready.enabled).isTrue()
        assertThat(ready.statusLabel).contains("已连接")
    }

    @Test
    fun `vision section reflects independent image and text toggles`() {
        val bothOff = summarize(prefs = UserPreferences())
            .single { it.section == AiSettingsSection.VISION }
        assertThat(bothOff.enabled).isFalse()
        assertThat(bothOff.statusLabel).isEqualTo("图片识别与文字解析已关闭")

        val imageOn = summarize(
            prefs = UserPreferences(aiVisionEnabled = true),
        ).single { it.section == AiSettingsSection.VISION }
        assertThat(imageOn.enabled).isTrue()
        assertThat(imageOn.statusLabel).isEqualTo("图片识别已开启；文字解析关闭")

        val textOn = summarize(
            prefs = UserPreferences(aiTextParseEnabled = true),
        ).single { it.section == AiSettingsSection.VISION }
        assertThat(textOn.enabled).isTrue()
        assertThat(textOn.statusLabel).isEqualTo("文字解析已开启；图片识别关闭")

        val bothOn = summarize(
            prefs = UserPreferences(aiVisionEnabled = true, aiTextParseEnabled = true),
        ).single { it.section == AiSettingsSection.VISION }
        assertThat(bothOn.statusLabel).isEqualTo("图片识别 · 文字解析已开启")
    }

    @Test
    fun `vision section notes hidden entry when user dismissed`() {
        val dismissed = summarize(
            prefs = UserPreferences(aiVisionEntryDismissed = true),
        ).single { it.section == AiSettingsSection.VISION }

        assertThat(dismissed.statusLabel).contains("识图入口已隐藏")
        assertThat(dismissed.statusLabel).contains("恢复")
    }

    @Test
    fun `group section counts authorized sources and honors global switch`() {
        val mixed = summarize(
            sources = listOf(source("w-a", ParseMode.AI_ENHANCED), source("w-b", ParseMode.LOCAL_ONLY)),
        ).single { it.section == AiSettingsSection.GROUP_MESSAGE }
        val allLocal = summarize(sources = listOf(source("w-c", ParseMode.LOCAL_ONLY)))
            .single { it.section == AiSettingsSection.GROUP_MESSAGE }

        assertThat(mixed.enabled).isTrue()
        assertThat(mixed.statusLabel).contains("1")
        assertThat(mixed.statusLabel).contains("AI 托管已开启")
        assertThat(allLocal.enabled).isFalse()
        assertThat(allLocal.statusLabel).contains("暂无已授权来源")
    }

    @Test
    fun `group section disables when global group switch off`() {
        val off = summarize(
            prefs = UserPreferences(aiGroupMessageEnabled = false),
            sources = listOf(source("w-a", ParseMode.AI_HOSTED)),
        ).single { it.section == AiSettingsSection.GROUP_MESSAGE }

        assertThat(off.enabled).isFalse()
        assertThat(off.statusLabel).contains("群消息识别已全局关闭")
    }

    @Test
    fun `recommendation section follows auto switch`() {
        val off = summarize(prefs = UserPreferences(autoDailyRecommendation = false))
            .single { it.section == AiSettingsSection.RECOMMENDATION }
        val on = summarize(prefs = UserPreferences(autoDailyRecommendation = true))
            .single { it.section == AiSettingsSection.RECOMMENDATION }

        assertThat(off.enabled).isFalse()
        assertThat(on.enabled).isTrue()
    }

    @Test
    fun `taste analysis section follows model configuration`() {
        val missing = summarize(modelConfigured = false).single { it.section == AiSettingsSection.TASTE_ANALYSIS }
        val ready = summarize(modelConfigured = true).single { it.section == AiSettingsSection.TASTE_ANALYSIS }

        assertThat(missing.enabled).isFalse()
        assertThat(ready.enabled).isTrue()
    }

    @Test
    fun `advice section follows advice switch`() {
        val off = summarize(adviceEnabled = false).single { it.section == AiSettingsSection.PURCHASE_ADVICE }
        val on = summarize(adviceEnabled = true).single { it.section == AiSettingsSection.PURCHASE_ADVICE }

        assertThat(off.enabled).isFalse()
        assertThat(on.enabled).isTrue()
    }

    @Test
    fun `every section keeps a local fallback note when unavailable`() {
        summarize(modelConfigured = false).forEach { summary ->
            assertThat(summary.localFallback.trim()).isNotEmpty()
        }
    }

    @Test
    fun `fresh preferences are local-safe for old-data defaults`() {
        val prefs = UserPreferences()
        // 全新安装不自动获得图片 / 文字外发授权；群消息与托管沿用既有默认开启。
        assertThat(prefs.aiVisionEnabled).isFalse()
        assertThat(prefs.aiTextParseEnabled).isFalse()
        assertThat(prefs.aiGroupMessageEnabled).isTrue()
        assertThat(prefs.aiHostingEnabled).isTrue()
        assertThat(prefs.aiVisionEntryDismissed).isFalse()
        assertThat(prefs.autoDailyRecommendation).isFalse()
        assertThat(prefs.adviceAutoGenerateEnabled).isFalse()
        assertThat(prefs.aiRedactBeforeSend).isTrue()
        assertThat(prefs.aiIncludeMerchantNotes).isTrue()
    }
}
