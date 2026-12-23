package com.campuseats.core

import com.campuseats.parser.L2HttpException
import com.campuseats.parser.L2NotConfiguredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeoutException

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
 * 旧版图片识别档位，仅用于读取历史 `vision_mode` 偏好做迁移；
 * 新设置页不再暴露三档，改由 [com.campuseats.storage.UserPreferences.aiVisionEnabled] 等独立开关控制。
 */
enum class VisionMode {
    AUTO,
    OFFLINE_ONLY,
    AI_ONLY,
}

/** 入口禁用原因：开关关闭、配置不完整、模型不支持图片、离线或尚未授权发图。 */
enum class VisionEntryDisabledReason {
    NOT_ENABLED,
    NOT_CONFIGURED,
    NOT_SUPPORTED,
    NOT_AUTHORIZED,
    OFFLINE;

    /** 入口禁用时的用户可见文案；不再引导切回本地 OCR。 */
    val disabledMessage: String
        get() = when (this) {
            NOT_ENABLED -> "AI 图片识别已关闭，可在 AI 设置中开启。"
            NOT_CONFIGURED -> "识图需要先配置视觉模型，可在 AI 设置中完成配置。"
            NOT_AUTHORIZED -> "尚未授权发送图片，请在 AI 设置中确认图片外发授权。"
            NOT_SUPPORTED -> "当前模型不支持图片输入，可在 AI 设置中更换支持视觉的模型。"
            OFFLINE -> "当前网络不可用，联网后重试，或继续手动填写。"
        }
}

/**
 * 图片识别链路一次决策的结果：
 * - [DirectUpload]：图片直传用户授权的视觉模型，失败如实反馈，不回退本地识别。
 * - [EntryHidden]：用户选择了「不再显示」，入口整体隐藏；可从 AI 设置恢复。
 * - [EntryDisabled]：入口展示禁用原因，点击可引导去配置或继续手填。
 */
sealed interface VisionDecision {
    data object DirectUpload : VisionDecision

    data object EntryHidden : VisionDecision

    data class EntryDisabled(val reason: VisionEntryDisabledReason) : VisionDecision
}

/** 链路在入口禁用态下抛出；UI 捕获后展示禁用态与「去配置」引导。 */
class VisionEntryDisabledException(
    val reason: VisionEntryDisabledReason,
) : RuntimeException("识图入口当前不可用：${reason.name}")

/** 决策所需的当前环境快照；由链路编排层从偏好、密钥、能力探测与联网状态解析。 */
data class VisionEnvironment(
    val visionEnabled: Boolean,
    val configured: Boolean,
    val support: VisionSupport,
    val isOnline: Boolean,
    val visionPrivacyAcknowledged: Boolean = false,
    val visionEntryDismissed: Boolean = false,
    val textParseEnabled: Boolean = false,
    /** 群消息识别 AI 开关；与逐来源授权叠加。 */
    val groupMessageEnabled: Boolean = true,
    /** 群消息 AI 托管开关；与逐来源授权叠加。 */
    val hostingEnabled: Boolean = true,
)

/**
 * 图片识别 / 文本解析能力决策纯函数：图片内容识别只由用户授权的视觉模型完成，
 * 不静默切模型、不回退本地 OCR；文本解析开关与图片开关相互独立。
 */
object VisionRecognitionPolicy {

    /** 界面入口判断：用户选过「不再显示」时隐藏全部识图入口；服务执行仍走 [decideImage]。 */
    fun decideEntry(env: VisionEnvironment): VisionDecision =
        if (env.visionEntryDismissed) VisionDecision.EntryHidden else decideImage(env)

    /** 图片链路：开关 + 已配置 + 能力支持 + 联网 + 图片外发授权，缺一不可。 */
    fun decideImage(env: VisionEnvironment): VisionDecision {
        if (!env.visionEnabled) return VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_ENABLED)
        if (!env.configured) return VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_CONFIGURED)
        if (!env.visionPrivacyAcknowledged) {
            return VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_AUTHORIZED)
        }
        if (env.support == VisionSupport.NOT_SUPPORTED) {
            return VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_SUPPORTED)
        }
        if (!env.isOnline) return VisionDecision.EntryDisabled(VisionEntryDisabledReason.OFFLINE)
        // 能力未知时允许尝试直传；真实失败会明确反馈给用户，不静默换模型或回退本地。
        return VisionDecision.DirectUpload
    }

    /** 文本解析是否允许走 AI；不允许时调用方走本地规则 / 手填，不构造请求。 */
    fun aiTextAllowed(env: VisionEnvironment): Boolean = env.textParseEnabled && env.configured
}

/**
 * 把识别失败归类的用户可见提示：未配置 / 不支持视觉 / 断网 / 超时 / 额度或鉴权 / 其他。
 * 不包含 API Key 或底层敏感响应；文案都提示可重试或继续手填。
 */
fun visionErrorMessage(error: Throwable?): String = when (error) {
    null -> "AI 识别未返回可用结果，请重试或继续手动填写。"
    is VisionEntryDisabledException -> error.reason.disabledMessage
    is L2NotConfiguredException -> "尚未配置 AI 模型，请先在 AI 设置中完成配置，或继续手动填写。"
    is L2HttpException -> when (error.httpStatus) {
        400, 415 -> "当前模型不支持图片输入，请更换支持视觉的模型，或继续手动填写。"
        401, 403 -> "模型鉴权失败，请检查 AI 设置中的 API Key，或继续手动填写。"
        404 -> "未找到配置的模型，请在 AI 设置中检查模型名，或继续手动填写。"
        429 -> "模型额度不足或请求过于频繁，请稍后重试，或继续手动填写。"
        else -> "AI 服务暂时不可用（${error.httpStatus}），请重试或继续手动填写。"
    }
    is SocketTimeoutException, is TimeoutCancellationException, is TimeoutException ->
        "识别超时，请检查网络后重试，或继续手动填写。"
    is IOException -> "网络异常或已断网，请检查网络后重试，或继续手动填写。"
    else -> error.message?.takeIf { it.isNotBlank() }?.let { "$it；可重试或继续手动填写。" }
        ?: "AI 识别失败，请重试或继续手动填写。"
}