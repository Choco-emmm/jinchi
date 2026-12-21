package com.campuseats.capture

import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionRecognitionPolicy
import com.campuseats.core.readVisionImage
import com.campuseats.order.OrderRecognition
import com.campuseats.order.OrderRecognitionService
import com.campuseats.parser.AiModule
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput
import com.campuseats.parser.Redactor
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.backup.PERSONAL_BACKUP_MESSAGE
import com.campuseats.storage.backup.backupJson
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.SocketTimeoutException
import java.util.concurrent.TimeoutException

/**
 * 智能捕获可识别的四类目标意图（ADR-0017 §3）：开团活动 / 跟团订单 / 用餐记录 / 店铺收藏。
 */
enum class CaptureKind {
    /** 开团活动公告、菜单、截单通知。 */
    GROUP_BUY,

    /** 已付款的跟团订单截图 / 物流信息。 */
    ORDER,

    /** 外卖小票、账单、一餐记录。 */
    MEAL,

    /** 收藏店铺清单、多家店名罗列。 */
    FAVORITES,
}

/**
 * 调用方所在 Tab 的场景先验；[NONE] 表示无先验（系统分享、顶栏全局「+」入口）。
 * 先验只作为模型判别与离线降级的提示，不强制锁定目标类型。
 */
enum class ContextHint {
    NONE,
    GROUP_BUY,
    ORDER,
    MEAL,
    FAVORITES,
}

/** 待路由的原始输入：图片 URI（可多张）或粘贴文本，二者其一非空。 */
data class PendingCaptureInput(
    val imageUri: String? = null,
    val imageUris: List<String> = emptyList(),
    val text: String? = null,
) {
    val isImage: Boolean get() = imageUri != null
}

/**
 * 跨类型自动纠偏提示条状态：当前草稿为 [target]，可一键切回 [originalHint] 对应类型。
 */
data class CaptureRedirect(
    val target: CaptureKind,
    val originalHint: ContextHint,
)

/** 各类型服务产出的结构化载荷；按路由目标类型取用，其余字段保持 null。 */
data class SmartCapturePayload(
    val groupBuy: GroupBuyActiveOutcome? = null,
    val meal: MealCaptureResult? = null,
    val order: OrderRecognition? = null,
    val favorites: FavoritesImportAnalysis? = null,
)

/**
 * 智能捕获路由结果。
 */
sealed interface SmartCaptureResult {

    /**
     * 已确定目标类型，直达对应草稿 / 已落库结果。
     *
     * @property kind 路由目标类型。
     * @property redirected AI 判出的意图与先验不一致且高置信时为 true：当前草稿已纠偏到 [kind]，
     *   顶部轻提示条点击后可一键切回 [originalHint] 对应类型。
     * @property originalHint 被纠偏前的先验类型；未纠偏时与 [kind] 对应先验一致。
     * @property origin 结果真实来源（AI 直出 / 本地规则）。
     * @property payload 目标类型服务产出的草稿或落库结果；服务失败时为 null，由上层回退既有表单链路。
     */
    data class Routed(
        val kind: CaptureKind,
        val redirected: Boolean,
        val originalHint: ContextHint,
        val origin: ParseOrigin,
        val payload: SmartCapturePayload?,
    ) : SmartCaptureResult

    /**
     * 无法确定用途时，宿主保留原输入，在同一面板内说明原因并允许改选。
     */
    data class NeedsKindSelection(
        val hint: ContextHint,
        val reason: String?,
        val canRecognize: Boolean = true,
    ) : SmartCaptureResult

    /** 明确不属于智能捕获的载荷（例如个人全量备份），不进入识别或用途选择。 */
    data class Rejected(val message: String) : SmartCaptureResult
}

/**
 * 统一「智能捕获」意图路由（ADR-0017 §3）：纯 Kotlin 编排，不持有 Android 依赖。
 *
 * 职责边界：
 * - 先按 [VisionRecognitionPolicy] 判定本轮是否允许走大模型链路；
 * - AI 可用时先做一次轻量意图分类，高置信跨类型结果自动纠偏并记录可切回的先验；
 * - 未配置模型 / 「仅本地」档位 / 分类失败时，按 [ContextHint] 走既有离线 OCR / 本地规则链路；
 * - 四类结构化解析分别复用既有服务，不在本路由内重写解析规则。
 *
 * @param groupBuyService 开团活动主动导入编排。
 * @param mealService 用餐记录截屏识别编排。
 * @param orderService 跟团订单截图识别编排。
 * @param favoritesService 店铺收藏批量导入编排。
 * @param l2Client 可注入的 L2 分类客户端；测试注入假实现，生产取装配后的 [L2ParserClient]。
 * @param resolveVision 解析当前识图档位环境（偏好档位 + BYOK 配置 + 能力判定 + 联网状态）。
 */
class SmartCaptureRouter(
    private val enabledScenes: suspend () -> Set<MealPlanningScene> = { MealPlanningScene.entries.toSet() },
    private val groupBuyService: GroupBuyActiveImportService,
    private val mealService: MealCaptureService,
    private val orderService: OrderRecognitionService,
    private val favoritesService: FavoritesImportService,
    private val l2Client: L2ParserClient?,
    private val resolveVision: suspend () -> VisionEnvironment,
    private val imageDataUrlProvider: suspend (String) -> String? = { null },
    private val redactBeforeSend: suspend () -> Boolean = { true },
) {

    /** 图片输入路由：选图 / 拍照 / 系统分享图片统一经此入口。 */
    suspend fun routeImage(uri: String, hint: ContextHint = ContextHint.NONE): SmartCaptureResult =
        routeImages(listOf(uri), hint)

    private fun mealPayload(result: MealCaptureResult): SmartCapturePayload =
        SmartCapturePayload(meal = result)

    /** 多图输入路由：店铺收藏清单一次可选多张截图；其余类型取首图识别。 */
    suspend fun routeImages(uris: List<String>, hint: ContextHint = ContextHint.NONE, explicit: Boolean = false, stage: (String) -> Unit = {}): SmartCaptureResult {
        val first = uris.firstOrNull()
            ?: return SmartCaptureResult.NeedsKindSelection(hint, "没有可识别的图片")
        val env = resolveVision()
        val decision = VisionRecognitionPolicy.decideImage(env)
        if (decision is VisionDecision.EntryDisabled) {
            return SmartCaptureResult.NeedsKindSelection(hint, decision.reason.disabledMessage, canRecognize = false)
        }
        val aiAllowed = decision is VisionDecision.DirectUpload
        val classified = if (aiAllowed && !explicit) {
            val image = readVisionImage(first, imageDataUrlProvider)
                ?: return SmartCaptureResult.NeedsKindSelection(hint, "图片读取失败，可以手动填写或重新选图。")
            stage("正在判断用途")
            classify(image = image, text = null)
        } else null
        return resolveTarget(aiAllowed, classified, hint) { kind ->
            stage("正在识别${kind.displayName()}")
            when (kind) {
                CaptureKind.FAVORITES ->
                    favoritesService.analyze(uris).map { SmartCapturePayload(favorites = it) }
                CaptureKind.GROUP_BUY ->
                    groupBuyService.analyzeImage(first).map { SmartCapturePayload(groupBuy = it) }
                CaptureKind.MEAL ->
                    mealService.analyze(first).map(::mealPayload)
                CaptureKind.ORDER ->
                    orderService.recognize(first).map { SmartCapturePayload(order = it) }
            }
        }
    }

    /** 文本输入路由：粘贴群文本 / 系统分享文本经此入口。 */
    suspend fun routeText(text: String, hint: ContextHint = ContextHint.NONE, explicit: Boolean = false, stage: (String) -> Unit = {}): SmartCaptureResult {
        if (isPersonalBackupText(text)) {
            return SmartCaptureResult.Rejected(PERSONAL_BACKUP_MESSAGE)
        }
        val env = resolveVision()
        val decision = VisionRecognitionPolicy.decide(env.mode, env.configured, env.support, env.isOnline)
        val aiAllowed = decision is VisionDecision.DirectUpload
        if (aiAllowed && !explicit) stage("正在判断用途")
        val classified = if (aiAllowed && !explicit) classify(image = null, text = text) else null
        return resolveTarget(aiAllowed, classified, hint) { kind ->
            stage("正在识别${kind.displayName()}")
            when (kind) {
                CaptureKind.GROUP_BUY ->
                    groupBuyService.analyzeText(text).map { SmartCapturePayload(groupBuy = it) }
                CaptureKind.MEAL ->
                    mealService.analyzeText(text).map(::mealPayload)
                CaptureKind.ORDER ->
                    orderService.parseOfflineText(text).map { SmartCapturePayload(order = it) }
                CaptureKind.FAVORITES -> if (aiAllowed) {
                    favoritesService.assistWithAi(text, platformHint = null)
                        .map { SmartCapturePayload(favorites = FavoritesImportAnalysis(it, emptyList(), text)) }
                } else {
                    Result.success(SmartCapturePayload(favorites = FavoritesImportParser.parse(listOf(text))))
                }
            }
        }
    }

    private suspend fun resolveTarget(
        aiAllowed: Boolean,
        classification: Result<ClassifiedIntent?>?,
        hint: ContextHint,
        dispatch: suspend (CaptureKind) -> Result<SmartCapturePayload>,
    ): SmartCaptureResult {
        kotlin.coroutines.coroutineContext.ensureActive()
        val hintKind = hint.asKind()
        // 没有先验时也不按低置信度猜测，尤其不能据此误登记开团活动。
        val classified = classification?.getOrNull()?.takeIf { it.confidence >= REDIRECT_CONFIDENCE }
        val target = classified?.kind ?: hintKind ?: return SmartCaptureResult.NeedsKindSelection(
            hint = hint,
            reason = when (classification?.exceptionOrNull()) {
                is SocketTimeoutException, is TimeoutException, is TimeoutCancellationException -> "判断用途超时。"
                null -> if (aiAllowed) "未能判断用途。" else "当前使用本地识别，请先选择用途。"
                else -> "智能判断暂时不可用。"
            },
        )
        val redirected = hintKind != null && target != hintKind

        if (!target.visibleFor(enabledScenes())) {
            return SmartCaptureResult.NeedsKindSelection(hint, "该场景已关闭，可改选用途或在选餐习惯中开启。")
        }
        kotlin.coroutines.coroutineContext.ensureActive()
        val outcome = dispatch(target).getOrNull()
        return SmartCaptureResult.Routed(
            kind = target,
            redirected = redirected,
            originalHint = hint,
            origin = originFor(target, outcome, aiAllowed),
            payload = outcome,
        )
    }

    private suspend fun classify(image: String?, text: String?): Result<ClassifiedIntent?> = runCatching {
        kotlin.coroutines.coroutineContext.ensureActive()
        val redaction = if (text != null && redactBeforeSend()) Redactor.redact(text) else null
        val request = ParseInput(
            text = redaction?.redactedText ?: text.orEmpty(),
            redacted = redaction != null,
            imageUri = image,
            systemPrompt = CLASSIFY_PROMPT,
            module = if (image != null) AiModule.VISION else AiModule.MANUAL_TEXT,
        )
        parseClassify(requireNotNull(l2Client).parse(request).getOrThrow())
    }

    private fun originFor(kind: CaptureKind, payload: SmartCapturePayload?, aiAllowed: Boolean): ParseOrigin {
        val local = ParseOrigin.local(
            reason = if (aiAllowed) GroupBuyActiveImportService.AI_FALLBACK_REASON else null,
        )
        return when (kind) {
            CaptureKind.GROUP_BUY -> payload?.groupBuy?.origin ?: local
            CaptureKind.MEAL -> when {
                !aiAllowed -> local
                payload?.meal?.fromAi != true -> ParseOrigin.local(payload?.meal?.fallbackHint)
                payload?.meal?.fallbackHint != null -> ParseOrigin.local(GroupBuyActiveImportService.AI_FALLBACK_REASON)
                else -> ParseOrigin.ai()
            }
            CaptureKind.ORDER -> when {
                payload?.order?.aiPrefill != null -> ParseOrigin.ai()
                else -> local
            }
            CaptureKind.FAVORITES -> when {
                !aiAllowed -> local
                payload?.favorites?.fallbackHint != null ->
                    ParseOrigin.local(GroupBuyActiveImportService.AI_FALLBACK_REASON)
                else -> ParseOrigin.ai()
            }
        }
    }

    private data class ClassifiedIntent(val kind: CaptureKind, val confidence: Double)

    private fun parseClassify(raw: String): ClassifiedIntent? {
        val body = extractJsonObject(raw) ?: return null
        val element = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return null
        val obj = element as? JsonObject ?: return null
        val intent = (obj[FIELD_INTENT] as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase()
        val kind = CaptureKind.entries.firstOrNull { it.name == intent } ?: return null
        // 置信度缺失 / 不可解析时按 0 处理：视为不足以支持跨类型纠偏，保持调用方 Tab 先验。
        val confidence = (obj[FIELD_CONFIDENCE] as? JsonPrimitive)?.contentOrNull
            ?.trim()?.toDoubleOrNull() ?: 0.0
        return ClassifiedIntent(kind, confidence.coerceIn(0.0, 1.0))
    }

    private fun extractJsonObject(raw: String): String? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return raw.substring(start, end + 1)
    }

    private companion object {
        const val REDIRECT_CONFIDENCE = 0.6
        const val FIELD_INTENT = "intent"
        const val FIELD_CONFIDENCE = "confidence"

        val json = Json { ignoreUnknownKeys = true; isLenient = true }

        const val CLASSIFY_PROMPT =
            "你是内容意图分类器。判断这张截图 / 这段文案属于哪一类，只输出一个宽容 JSON，不要解释、不要 Markdown：\n" +
                "{\"intent\":\"GROUP_BUY|ORDER|MEAL|FAVORITES\",\"confidence\":0.0到1.0之间的数值}\n" +
                "GROUP_BUY=开团活动公告、菜单、截单 / 成团通知；" +
                "ORDER=已付款跟团订单截图、物流 / 快递信息；" +
                "MEAL=外卖小票、账单、一餐花费记录；" +
                "FAVORITES=收藏店铺清单、多家店名罗列、店铺主页分享。\n" +
                "判断不出类别时 confidence 给低值（≤0.4），严禁编造字段。"
    }
}

fun ContextHint.asKind(): CaptureKind? = when (this) {
    ContextHint.NONE -> null
    ContextHint.GROUP_BUY -> CaptureKind.GROUP_BUY
    ContextHint.ORDER -> CaptureKind.ORDER
    ContextHint.MEAL -> CaptureKind.MEAL
    ContextHint.FAVORITES -> CaptureKind.FAVORITES
}

/** 反向映射：路由目标类型 → 场景先验（一键切回时复用）。 */
fun CaptureKind.asHint(): ContextHint = when (this) {
    CaptureKind.GROUP_BUY -> ContextHint.GROUP_BUY
    CaptureKind.ORDER -> ContextHint.ORDER
    CaptureKind.MEAL -> ContextHint.MEAL
    CaptureKind.FAVORITES -> ContextHint.FAVORITES
}

/** 类型在提示条 / 切换条上的中文名。 */
fun CaptureKind.displayName(): String = when (this) {
    CaptureKind.GROUP_BUY -> "开团活动"
    CaptureKind.ORDER -> "跟团订单"
    CaptureKind.MEAL -> "用餐记录"
    CaptureKind.FAVORITES -> "店铺收藏"
}

/** 类型在用途选择按钮上的中文文案。 */
fun CaptureKind.purposeLabel(): String = when (this) {
    CaptureKind.FAVORITES -> "添加或更新商家"
    CaptureKind.GROUP_BUY -> "识别开团活动"
    CaptureKind.ORDER -> "记录跟团订单"
    CaptureKind.MEAL -> "记一餐"
}

/** 纠偏提示条文案：「已自动识别为跟团订单，点此改回开团活动」。 */
fun CaptureRedirect.bannerMessage(): String =
    "已自动识别为${target.displayName()}，点此改回${originalHint.asKind()?.displayName() ?: "上一类型"}"

internal fun CaptureKind.visibleFor(scenes: Set<MealPlanningScene>): Boolean = when (this) {
    CaptureKind.GROUP_BUY, CaptureKind.ORDER -> MealPlanningScene.GROUP_BUYS in scenes
    CaptureKind.MEAL -> MealPlanningScene.DELIVERY in scenes
    CaptureKind.FAVORITES -> MealPlanningScene.DELIVERY in scenes || MealPlanningScene.GROUP_BUYS in scenes
}

/** 识别个人全量备份 JSON，防止个人备份误入智能捕获或外发给模型。 */
internal fun isPersonalBackupText(text: String): Boolean {
    val trimmed = text.trim()
    if (!trimmed.startsWith("{")) return false
    val root = runCatching { backupJson.parseToJsonElement(trimmed) }.getOrNull() as? JsonObject ?: return false
    val mode = (root["mode"] as? JsonPrimitive)?.contentOrNull
    if (mode == "FULL") return true
    if ("type" in root && "exportedAtEpochMillis" in root) return true
    return "schemaVersion" in root && "exportedAtEpochMillis" in root && mode != "TEMPLATE"
}
