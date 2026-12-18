package com.campuseats.core

import kotlinx.coroutines.CancellationException

/** 只有带图片数据的 data URL 才能进入识图请求，读取失败时不得以本机路径替代。 */
internal suspend fun readVisionImage(source: String, provider: suspend (String) -> String?): String? {
    val image = try {
        provider(source)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } ?: return null
    val separator = image.indexOf(";base64,")
    return image.takeIf {
        it.startsWith("data:image/") && separator > "data:image/".length &&
            it.length > separator + ";base64,".length && !it.last().isWhitespace()
    }
}

/**
 * 全局解析偏好三档：主动识图与主动文本导入两条链路共用同一套判定。
 */
enum class VisionMode {
    /** 自动：联网且能力支持时直传 AI；离线 / 不支持 / 未知 / 失败回退本地规则。 */
    AUTO,

    /** 仅本地：只走离线 OCR / 本地规则，不发起 AI 请求。 */
    OFFLINE_ONLY,

    /** 仅 AI：不跑本地规则；未配置或明确不支持时入口禁用并引导去配置。 */
    AI_ONLY;

    val label: String
        get() = when (this) {
            AUTO -> "自动"
            OFFLINE_ONLY -> "仅本地"
            AI_ONLY -> "仅 AI"
        }
}

/** 入口禁用原因：配置不完整、模型不支持图片或尚未授权发图。 */
enum class VisionEntryDisabledReason {
    NOT_CONFIGURED,
    NOT_SUPPORTED,
    NOT_AUTHORIZED;

    /** 入口禁用时的用户可见文案；离线 OCR 仍可通过切回自动 / 离线档使用，不锁死整条链路。 */
    val disabledMessage: String
        get() = when (this) {
            NOT_CONFIGURED -> "尚未配置 AI 模型：当前档位不能直传，可去配置或切回离线识别。"
            NOT_AUTHORIZED -> "尚未授权发送图片，请在模型设置中确认识图授权或切换为仅本地。"
            NOT_SUPPORTED -> "当前模型不支持图片输入：可去配置或切回离线识别。"
        }
}

/**
 * 识图链路一次决策的结果：
 * - [DirectUpload]：压缩图片直传 AI；[DirectUpload.fallbackToOffline] 为 true 时 AI 失败可回退离线 OCR。
 * - [OfflineOcr]：只走离线 OCR，不发起 AI 请求。
 * - [EntryDisabled]：当前档位下入口不可用，界面给「去配置」引导；离线 OCR 仍可经切换档位使用。
 */
sealed interface VisionDecision {
    data class DirectUpload(val fallbackToOffline: Boolean) : VisionDecision

    data object OfflineOcr : VisionDecision

    data class EntryDisabled(val reason: VisionEntryDisabledReason) : VisionDecision
}

/** 链路在入口禁用态下抛出；UI 捕获后展示禁用态与「去配置」引导。 */
class VisionEntryDisabledException(
    val reason: VisionEntryDisabledReason,
) : RuntimeException("识图入口当前不可用：${reason.name}")

/** 决策所需的当前环境快照；由链路编排层从偏好、密钥、能力探测与联网状态解析。 */
data class VisionEnvironment(
    val mode: VisionMode,
    val configured: Boolean,
    val support: VisionSupport,
    val isOnline: Boolean,
    val visionPrivacyAcknowledged: Boolean = false,
)

/**
 * 主动识图 / 主动文本导入路径决策纯函数：两条链路都调这里，不允许各自复制 if-else 分支。
 *
 * 能力判定优先级沿用探测编排：手改标记 > 预设提示 > 实测缓存。仅 AI 档下能力为未知时
 * 仍直接尝试直传，不静默回落本地规则；明确不支持、配置不全或未授权时禁用并引导配置。
 */
object VisionRecognitionPolicy {

    /** 图片外发需另有识图授权；文本导入不受图片授权影响。 */
    fun decideImage(env: VisionEnvironment): VisionDecision {
        val decision = decide(env.mode, env.configured, env.support, env.isOnline)
        if (decision !is VisionDecision.DirectUpload || env.visionPrivacyAcknowledged) return decision
        return if (decision.fallbackToOffline) VisionDecision.OfflineOcr
        else VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_AUTHORIZED)
    }

    fun decide(
        mode: VisionMode,
        configured: Boolean,
        support: VisionSupport,
        isOnline: Boolean,
    ): VisionDecision {
        if (mode == VisionMode.OFFLINE_ONLY) return VisionDecision.OfflineOcr

        // 入口禁用只发生在「仅 AI」档：未配置或明确不支持时给「去配置」引导；
        // 自动档遇到未配置 / 不支持 / 未知 / 离线一律回落本地规则，不阻断链路。
        if (!configured) {
            return if (mode == VisionMode.AI_ONLY) {
                VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_CONFIGURED)
            } else {
                VisionDecision.OfflineOcr
            }
        }
        return when (support) {
            VisionSupport.NOT_SUPPORTED ->
                if (mode == VisionMode.AI_ONLY) {
                    VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_SUPPORTED)
                } else {
                    VisionDecision.OfflineOcr
                }

            // 仅 AI 档：能力未知仍直传尝试，不悄悄回退本地规则；自动档未知回落本地。
            VisionSupport.UNKNOWN ->
                if (mode == VisionMode.AI_ONLY) {
                    VisionDecision.DirectUpload(fallbackToOffline = false)
                } else {
                    VisionDecision.OfflineOcr
                }

            VisionSupport.SUPPORTED ->
                if (isOnline) {
                    VisionDecision.DirectUpload(fallbackToOffline = mode == VisionMode.AUTO)
                } else if (mode == VisionMode.AI_ONLY) {
                    // 仅 AI 档离线不静默跑本地规则：直传失败后由编排层把网络错误如实上抛。
                    VisionDecision.DirectUpload(fallbackToOffline = false)
                } else {
                    VisionDecision.OfflineOcr
                }
        }
    }
}
