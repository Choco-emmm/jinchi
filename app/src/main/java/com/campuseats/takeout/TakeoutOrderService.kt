package com.campuseats.takeout

import com.campuseats.notify.NotificationSnapshot
import com.campuseats.parser.L2ParserClient
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.TakeoutOrderRepository
import com.campuseats.storage.UserPreferencesRepository
import kotlinx.coroutines.flow.first

/**
 * 外卖待办通知编排（ADR-0030）。
 *
 * 授权与安全边界：
 * - 平台跟踪开关默认关闭；未开启的平台通知直接忽略，不回扫历史；
 * - 忽略系统组汇总通知（`FLAG_GROUP_SUMMARY`），并对同通知键 + 规范化内容做内存去重，
 *   拦截常驻配送进度条的高频无变化刷新；
 * - 第一阶段外卖链路完全运行纯本地规则，暂停自动 AI 外发（避免广告/未知通知外发大模型）；
 * - 任何通知永不自动置为本人已拿到终态，确认取走始终由用户手动触发且不自动写用餐记录。
 */
class TakeoutOrderService(
    private val repository: TakeoutOrderRepository,
    private val preferences: UserPreferencesRepository,
    @Suppress("UNUSED_PARAMETER")
    private val l2Client: L2ParserClient? = null,
    private val allowedPlatforms: Set<ChannelPlatform> = setOf(
        ChannelPlatform.MEITUAN,
        ChannelPlatform.TAOBAO_SHANGOU,
    ),
) {
    private val dedupLock = Any()
    private val lastSignatureByKey = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_DEDUP_KEYS
    }

    suspend fun handle(snapshot: NotificationSnapshot): TakeoutApplyResult? {
        val platform = ChannelPlatform.byPackage(snapshot.packageName) ?: return null
        if (platform !in allowedPlatforms) return null
        val prefs = preferences.observePreferences().first()
        if (platform.name !in prefs.takeoutEnabledPlatforms) return null
        if (snapshot.isGroupSummary) {
            return TakeoutApplyResult.NoChange("忽略系统组汇总通知")
        }

        val focus = TakeoutFocusNotificationExtractor.extract(snapshot.liveFocusPayload)
        val dedupKey = "${snapshot.packageName}\u0000${snapshot.key}"
        val signature = buildSignature(snapshot, focus)
        synchronized(dedupLock) {
            if (lastSignatureByKey[dedupKey] == signature) {
                return TakeoutApplyResult.NoChange("重复通知已去重")
            }
            lastSignatureByKey[dedupKey] = signature
        }

        val (effectiveTitle, effectiveBody) = TakeoutFocusNotificationExtractor.resolveEffectiveTitleAndBody(snapshot)
        val parsed = TakeoutNotificationParser.classify(
            effectiveTitle,
            effectiveBody,
            platform,
        )
        val signal = if (
            parsed.kind != TakeoutSignalKind.UNKNOWN &&
            parsed.platformOrderId == null &&
            focus?.orderId != null &&
            ORDER_ID_PATTERN.matches(focus.orderId)
        ) {
            parsed.copy(platformOrderId = focus.orderId)
        } else {
            parsed
        }
        return repository.applySignal(signal, aiAssisted = false, platform = platform)
    }

    private fun buildSignature(
        snapshot: NotificationSnapshot,
        focus: FocusNotificationContent?,
    ): String = listOf(
        snapshot.title?.trim().orEmpty(),
        snapshot.resolvableBody.trim(),
        snapshot.subText?.trim().orEmpty(),
        snapshot.bigTitle?.trim().orEmpty(),
        focus?.combinedText.orEmpty(),
        focus?.isCancelled?.toString().orEmpty(),
    ).joinToString("\u0000")

    private companion object {
        const val MAX_DEDUP_KEYS = 256
        val ORDER_ID_PATTERN = Regex("[A-Za-z0-9_\\-]{6,40}")
    }
}
