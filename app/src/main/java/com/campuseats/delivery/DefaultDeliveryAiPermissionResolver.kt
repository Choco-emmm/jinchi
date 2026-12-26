package com.campuseats.delivery

import com.campuseats.core.ByokConfigResolver
import com.campuseats.core.NetworkAvailabilityPort
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSource
import kotlinx.coroutines.flow.first

/**
 * 默认配送 AI 权限解析（B31）：把偏好、逐来源授权、BYOK 模型配置与联网状态交给纯规则门禁判定。
 *
 * 读取偏好 / 密钥 / 联网状态的失败都按保守处理（不外发），不抛异常打断配送落库链路。
 */
class DefaultDeliveryAiPermissionResolver(
    private val preferences: UserPreferencesRepository,
    private val byok: ByokConfigResolver,
    private val network: NetworkAvailabilityPort,
) : DeliveryAiPermissionResolver {

    override suspend fun evaluate(source: WatchSource): DeliveryAiGateDecision {
        val prefs = runCatching { preferences.observePreferences().first() }.getOrNull()
        val configured = runCatching { byok.resolve().isConfigured }.getOrDefault(false)
        val online = runCatching { network.isOnline() }.getOrDefault(false)
        val groupMessageEnabled = prefs?.aiGroupMessageEnabled ?: false
        val hostingEnabled = prefs?.aiHostingEnabled ?: false
        return DeliveryAiGate.evaluate(
            DeliveryAiGateInput(
                groupMessageEnabled = groupMessageEnabled,
                hostingEnabled = hostingEnabled,
                sourceMode = source.parseMode,
                needsAiReview = source.needsAiReview,
                modelConfigured = configured,
                online = online,
            ),
        )
    }
}
