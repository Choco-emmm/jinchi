package com.campuseats.takeout

import com.campuseats.notify.NotificationSnapshot
import com.campuseats.parser.AiModule
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.TakeoutOrderRepository
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.UserPreferencesRepository
import kotlinx.coroutines.flow.first

/**
 * 外卖待办通知编排（B32）。
 *
 * 授权与降级边界：
 * - 平台跟踪开关默认关闭；未开启的平台通知直接忽略，不回扫历史；
 * - 不继承群 AI 托管 / 识图授权；AI 文字解析复用「文字解析」独立开关，与群托管、视觉模型彼此独立；
 * - 本地规则优先；AI 仅在本地缺可靠订单号且另行授权时补全订单号，失败回落本地结果，
 *   缺证据时不由模型补造订单 / 商家名；本链路无本地 OCR 兜底；
 * - 确认取走只置终态，不自动写用餐记录。
 */
class TakeoutOrderService(
    private val repository: TakeoutOrderRepository,
    private val preferences: UserPreferencesRepository,
    private val l2Client: L2ParserClient? = null,
) {

    suspend fun handle(snapshot: NotificationSnapshot): TakeoutApplyResult? {
        val prefs = preferences.observePreferences().first()
        val platform = ChannelPlatform.byPackage(snapshot.packageName) ?: return null
        if (platform.name !in prefs.takeoutEnabledPlatforms) return null

        var signal = TakeoutNotificationParser.classify(
            snapshot.title,
            snapshot.resolvableBody,
            platform,
        )
        var aiAssisted = false

        if (prefs.aiTextParseEnabled && l2Client != null && signal.platformOrderId == null) {
            val enriched = runCatching { assist(signal, snapshot, platform, prefs) }.getOrNull()
            if (enriched != null) {
                signal = enriched
                aiAssisted = true
            }
        }
        return repository.applySignal(signal, aiAssisted = aiAssisted, platform = platform)
    }

    /** 经授权的 AI 兜底：只补全可校验的订单号；模型不可用 / 无订单号时返回 null，沿用本地结果。 */
    private suspend fun assist(
        base: TakeoutParsedSignal,
        snapshot: NotificationSnapshot,
        platform: ChannelPlatform,
        prefs: UserPreferences,
    ): TakeoutParsedSignal? {
        val content = l2Client?.parse(
            ParseInput(
                text = snapshot.resolvableBody,
                module = AiModule.TAKEOUT,
                sourceLabel = platform.displayName,
                // 外发前再次确认授权：平台跟踪与文字解析开关任一关闭即不外发。
                stillAuthorized = {
                    platform.name in prefs.takeoutEnabledPlatforms && prefs.aiTextParseEnabled
                },
            ),
        )?.getOrNull() ?: return null
        val orderId = ORDER_ID_REGEX.find(content)?.groupValues?.get(1) ?: return null
        return base.copy(platformOrderId = orderId)
    }

    private companion object {
        val ORDER_ID_REGEX = Regex("(?:订单号|订单编号|尾号|订单)\\s*[:：]?\\s*([0-9]{6,})")
    }
}
