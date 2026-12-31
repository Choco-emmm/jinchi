package com.campuseats.capture

import com.campuseats.core.Clock
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionMode
import com.campuseats.core.VisionRecognitionPolicy
import com.campuseats.core.VisionSupport
import com.campuseats.core.readVisionImage
import com.campuseats.delivery.DeliveryNoticeClassifier
import com.campuseats.notify.HostedBatchMessage
import com.campuseats.notify.HostedBatchRequest
import com.campuseats.notify.HostedBatchResult
import com.campuseats.notify.NotificationCaptureSink
import com.campuseats.parser.AiModule
import com.campuseats.parser.CaptureAction
import com.campuseats.parser.CountdownCutoffDetector
import com.campuseats.parser.FulfillmentNoticeDetector
import com.campuseats.parser.FutureCutoffDetector
import com.campuseats.parser.HostedAction
import com.campuseats.parser.HostedActionType
import com.campuseats.parser.HostedActionParser
import com.campuseats.parser.L2AuthorizationRevokedException
import com.campuseats.parser.HostedConfidence
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput
import com.campuseats.parser.ParseMode
import com.campuseats.parser.Redactor
import com.campuseats.parser.GenericShellTemplates
import com.campuseats.parser.GroupBuyKeywords
import com.campuseats.parser.GroupBuyL1Parser
import com.campuseats.parser.GroupBuyTimeParser
import com.campuseats.parser.WatchSignals
import com.campuseats.parser.KeywordHit
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.MerchantMatch
import com.campuseats.parser.MerchantMatcher
import com.campuseats.parser.MessageAggregator
import com.campuseats.parser.MessageLineDedupe
import com.campuseats.parser.OrderStatusTemplate
import com.campuseats.parser.ParsedSlot
import com.campuseats.parser.PickupPointMatcher
import com.campuseats.parser.StopClosureEligibility
import com.campuseats.parser.OpenEvidence
import com.campuseats.parser.OpenIntentClassifier
import com.campuseats.parser.SourceTriggerPolicy
import com.campuseats.parser.TriggerContext
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.resolveKeywords
import com.campuseats.parser.TimeBucket
import com.campuseats.parser.L1ParseResult
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ActivityStage
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.effectiveKeywordList
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.CaptureLeadSource
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.BookingState
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TimeSource
import com.campuseats.storage.BookingWindowResolver
import com.campuseats.storage.MealIdentity
import com.campuseats.storage.MealIdentity.declaredMeal
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.MealBookingWindow
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.toLeadSlot
import com.campuseats.storage.toMealSlot
import com.campuseats.storage.MealSession
import com.campuseats.storage.MealSlotTimeGuard
import com.campuseats.storage.MerchantMatchTier
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.WatchSource
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.HostedRerunMarker
import com.campuseats.storage.HostedRerunMessage
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.ChannelEntryDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext

// 通知入口统一按商家偏好发送新场次，避免捕获层再弹一次。其他手动捕获入口仍沿用原行为。
private object ManagedOpenReminder : CoroutineContext.Element, CoroutineContext.Key<ManagedOpenReminder> {
    override val key: CoroutineContext.Key<*> get() = this
}

internal suspend fun <T> withManagedOpenReminder(block: suspend () -> T): T =
    withContext(ManagedOpenReminder) { block() }

/**
 * 自动捕获编排结果。
 */
sealed interface GroupBuyCaptureOutcome {
    /** 写入捕获审计日志的稳定标识，禁止依赖反射或 `::class.simpleName`（避免 Release 混淆后出现 `j0` 等类名）。 */
    val auditOutcome: String

    /** 满足自动晋升门槛，已生成 / 合并正式开团活动；[reason] 为可展示的触发依据。 */
    data class AutoPromoted(
        val activities: List<GroupBuyActivity>,
        val reason: String? = null,
        val hit: KeywordHit? = null,
        /** activities 包括更新和重复转发；新增数只取仓储事务实际插入的场次。 */
        val createdCount: Int = activities.size,
        val createdActivityIds: Set<String> = if (createdCount == activities.size) {
            activities.mapTo(mutableSetOf()) { it.id }
        } else emptySet(),
    ) : GroupBuyCaptureOutcome {
        val auditLabel get() = if (createdCount == 0) "ExistingActivity" else "AutoPromoted"
        override val auditOutcome: String get() = auditLabel
    }

    /** 未达晋升门槛，落入捕获线索收件箱待核实；[reason] 为触发依据或待确认原因；[silent] 表示不提醒。 */
    data class LeadCreated(
        val lead: CaptureLead,
        val reason: String? = null,
        val silent: Boolean = false,
        /** 停接线索不可唯一定位的原因；普通开团线索为 null。供线索分类展示，不持久化。 */
        val reasonCode: StopClosureLocatability? = null,
        val hit: KeywordHit? = null,
    ) : GroupBuyCaptureOutcome {
        override val auditOutcome: String get() = "LeadCreated"
    }

    /** 停接联动：已把当日未结束活动标为已停接，未新建活动。 */
    data class ClosedExisting(val activities: List<GroupBuyActivity>) : GroupBuyCaptureOutcome {
        override val auditOutcome: String get() = "ClosedExisting"
    }

    /** 截单倒计时：唯一定位到场次并更新截单时间，场次仍在接单；已重排该场提醒。 */
    data class CutoffUpdated(
        val activity: GroupBuyActivity,
        val reason: String? = null,
    ) : GroupBuyCaptureOutcome {
        override val auditOutcome: String get() = "CutoffUpdated"
    }

    /** 配送变更只更新既有场次，不触发开团或截单提醒。 */
    data class DeliveryUpdated(val activity: GroupBuyActivity) : GroupBuyCaptureOutcome {
        override val auditOutcome: String get() = "DeliveryUpdated"
    }

    /** 噪声 / 空文本 / 弱信号，静默忽略。 */
    data object Ignored : GroupBuyCaptureOutcome {
        override val auditOutcome: String get() = "Ignored"
    }

    /** 纯履约到货 / 存柜通知：已忽略且未创建任何开团活动，捕获审计记为已忽略。 */
    data object FulfillmentIgnored : GroupBuyCaptureOutcome {
        override val auditOutcome: String get() = "Ignored"
    }
}

/** 截屏识别编排结果；[fallbackHint] 为 AI 不可用后回退离线识别的用户可见提示；[windowSuggestion] 为 #241 预订窗口轻量建议。 */
data class GroupBuyCaptureResult(
    val outcome: GroupBuyCaptureOutcome,
    val fallbackHint: String? = null,
    val windowSuggestion: BookingWindowSuggestion? = null,
)

/**
 * 托管动作结构化输出契约：模型只回宽容 JSON，动作枚举与回填字段固定，禁止解释与 Markdown。
 * 单次响应可在 `actions[]` 中按顺序给出多条动作（先关旧场、再开午晚两场）。
 */
private val HOSTED_ACTION_PROMPT = """
你是团购公告的结构化决策助手。根据群消息、历史上下文与已知商家信息判断本次消息应执行的动作，只输出宽容 JSON，不要解释、不要 Markdown。
动作枚举：CREATE 新建活动；MERGE_UPDATE 合并更新到指定既有活动；STOP_CLOSE 关闭指定既有活动；SKIP 跳过不处理。
单次响应可在 actions 数组中按顺序给出多条动作，例如先关闭旧场次，再新建明日午场与晚场。
每条动作字段：
{
  "action": "CREATE | MERGE_UPDATE | STOP_CLOSE | SKIP",
  "targetActivityId": "MERGE_UPDATE / STOP_CLOSE 指向的既有活动 id，没有则空字符串",
  "confidence": "HIGH | LOW",
  "openingIntentUncertain": false,
  "openAt": "yyyy-M-d HH:mm 或空",
  "cutoffAt": "yyyy-M-d HH:mm 或空",
  "deliveryEnd": "配送结束，yyyy-M-d HH:mm 或空",
  "deliveryStart": "配送开始，不是开订或截单，yyyy-M-d HH:mm 或空",
  "pickupAt": "明确的取餐时间，yyyy-M-d HH:mm 或空",
  "pickupPointId": "命中的常用取餐点 id，没有则空",
  "pickupPointRaw": "原文取餐点描述",
  "summary": "面向用户的简短活动内容（如「周一午餐接龙」「新品司康开团」），严禁写入推理过程、动作名称、锁定规则说明或「未明确取餐点」等元描述，不要加「AI 推测·待核实：」前缀"
}
校园团餐消息本身就是已发接龙或开团、原文没有明确未来开订时刻时，openAt 使用消息收到时刻，不要照抄预订窗口的常规开订时刻。线上团购预告和明确的未来开订时间按原文保留。
只有场次标题（如「明天午餐接龙」）而无接单证据和可靠时间时，CREATE 保留场次，开订和截单留空，不套用上次截单。明确同场的「已开，今晚八点截止」应 MERGE_UPDATE 到原活动，按原文给出实际截单日期时间，即使已过也不要顺延。截单日不是用餐日。多场归属不明时 SKIP，不猜目标。
只要开订或截单时间已明确（含依据商家预订窗口推算），即使消息未写取餐点或取餐时间，confidence 仍标 HIGH；仅在开订与截单都无法推算，或无法确认该消息是否为开团通知时标 LOW。
有疑似开团证据但无法确认开团意图时，openingIntentUncertain 必须为 true，即使已有开订或截单时刻。MERGE_UPDATE 仅在新证据使目标场次本身是否开团存疑时设为 true。普通补充消息、缺少取餐信息或单纯缺时刻均为 false。没有开团依据就 SKIP，不要编造价格、时间或商家名。
若今日某场次已在「今日已截团/已结束活动」中，且本次是无日期的新开团通知，请结合商家的「预订窗口」与「发团规律说明」判断归入明日对应场次还是当日加开场次（动作 CREATE）；若仅为纯取餐提醒/到货通知则输出 SKIP。
未来截单预告（通知中给出晚于当前时刻的截单/截团/截止时刻）：若已有对应进行中活动，返回 MERGE_UPDATE 在目标既有活动上更新 cutoffAt；若当前无对应进行中活动且属于新一期开团/发货/限量截单预告（如「新一期25号发货，23号晚上12点截单」），返回 CREATE 新建活动；这类消息仍在接单，绝不返回 STOP_CLOSE。
MERGE_UPDATE 只填写本次明确补充或变更的字段。补菜单时 summary 给出更新后的完整菜单摘要，改配送只填 deliveryStart 和 deliveryEnd，未变化的字段留空。
纯到货 / 存柜 / 取餐通知（无开团动作、无价格商品、无截单时刻）：返回 SKIP，不新建活动。
线上团购（快递发货形态）没有午 / 晚餐段概念，餐段留空，不要为其推断餐段。
活动形态始终固定跟随「已知商家」的供给形态，不要自行推断、改判或输出 supplyMode。
同一商家不同日期的接龙分别返回动作，summary 保留原文的接龙日期（如「星期六接龙」），不要因缺少链接或时刻合并。
""".trimIndent()

/** 托管解析总尝试次数：初始一次 + 最多两次瞬断退避重试。 */
private const val MAX_HOSTED_ATTEMPTS = 3

/**
 * 通知监听 / 截屏 OCR → L1 解析 → 三级商家匹配 → 晋升门槛 / 软去重 / 停接联动的业务编排。
 *
 * 纯规则与持久化都经仓库接缝；OCR 只经 [OcrEngine] 接缝，单测注入 `FakeOcrEngine`。
 * L2 / BYOK、通知监听与闹钟不在本工单范围。
 */
class GroupBuyCaptureService(
    private val merchants: MerchantRepository,
    private val leadRepository: CaptureLeadRepository,
    private val groupBuyRepository: GroupBuyRepository,
    private val clock: Clock,
    private val matcher: MerchantMatcher = MerchantMatcher(),
    private val parser: GroupBuyL1Parser = GroupBuyL1Parser(),
    private val aggregator: MessageAggregator = MessageAggregator(),
    private val dismissalPort: GroupBuyDismissalPort = NoOpGroupBuyDismissalPort,
    /** 活动保存后的提醒同步接缝：截单更新 / 关单后重排或撤销对应闹钟。 */
    private val activitySavedPort: GroupBuyActivitySavePort = NoOpGroupBuyActivitySavePort,
    /** 全局词表；已绑定群的类别继承由来源仓储解析。 */
    private val globalKeywordsProvider: suspend () -> StoredKeywordList = { StoredKeywordList.seed() },
    /** 发往 AI 前是否在本机脱敏（读取全局设置）；关闭时后台 AI 托管原文直发并如实记审计标记。 */
    private val redactBeforeSendProvider: suspend () -> Boolean = { true },
    /** 「发团来源」；为空时退化为普通通知门槛。 */
    private val watchSources: WatchSourceRepository? = null,
    /** 高优先级捕获横幅；默认关闭，测试注入 Fake。 */
    private val alerts: CaptureAlertPort = NoOpCaptureAlertPort,
    /** 用户是否开启捕获横幅（通知设置开关）。 */
    private val alertsEnabled: suspend () -> Boolean = { true },
    private val resolveVision: (suspend () -> VisionEnvironment)? = null,
    private val l2Client: L2ParserClient? = null,
    private val imageDataUrlProvider: suspend (String) -> String? = { null },
    /** 商家运行画像（锁定规则 + ACTIVE 推测规律）双区上下文；未注入时不附加画像段。 */
    private val operatingProfile: MerchantOperatingProfileService? = null,
    /** 常用取餐点仓库；用于正文显式取餐点匹配与上下文点位名称解析（ADR-0019）。 */
    private val pickupPoints: PickupPointRepository? = null,
    /** 已屏蔽的未绑定群名集合；命中群的通知静默丢弃，已绑定发团来源不受影响。 */
    private val mutedUnboundGroupsProvider: suspend () -> Set<String> = { emptySet() },
    /** 待重跑上下文持久化接缝；未注入时不暂存降级标记。 */
    private val hostedRerunStore: UserPreferencesRepository? = null,
    /** 托管重试退避延迟接缝；默认零延迟，测试可注入确定性退避。 */
    private val hostedRetryDelay: suspend (attempt: Int) -> Unit = { },
    private val ignoredSourcesProvider: suspend () -> List<String> = { emptyList() },
    private val captureAudit: CaptureAuditLogRepository? = null,
) : NotificationCaptureSink {

    /** 同来源 30 秒内的重复横幅合并，避免群消息连发刷屏。 */
    private val lastAlertAtBySource = mutableMapOf<String, Long>()
    private val aggregateSources = mutableMapOf<String, WatchSource?>()
    private val hostedReruns = Mutex()
    private val mealRelayTitle = Regex(
        """(?:[^：:\n]+[：:])?\s*(?:今天|今日|明天|明日|后天|(?:周|星期)[一二三四五六日天])\s*[早午晚][餐饭]\s*接龙[。！!]?""",
    )

    /** 截屏快捷导入：图片只由用户授权的视觉模型识别，失败如实反馈、不回退本地 OCR。 */
    suspend fun analyzeScreenshot(imageUri: String): Result<GroupBuyCaptureResult> {
        val env = resolveVision?.invoke()
            ?: VisionEnvironment(visionEnabled = false, configured = false, support = VisionSupport.UNKNOWN, isOnline = false)
        return when (val decision = VisionRecognitionPolicy.decideImage(env)) {
            is VisionDecision.EntryDisabled ->
                Result.failure(VisionEntryDisabledException(decision.reason))

            VisionDecision.EntryHidden ->
                Result.failure(VisionEntryDisabledException(com.campuseats.core.VisionEntryDisabledReason.NOT_ENABLED))

            VisionDecision.DirectUpload -> parseImage(imageUri)
        }
    }

    private suspend fun parseImage(imageUri: String, merchantId: String? = null): Result<GroupBuyCaptureResult> {
        val client = l2Client ?: return Result.failure(IllegalStateException("AI 客户端未装配"))
        val dataUrl = readVisionImage(imageUri, imageDataUrlProvider)
            ?: return Result.failure(IllegalStateException("图片读取失败"))
        val visionContext = buildVisionMerchantContext(merchantId)
        val text = runCatching {
            val result = client.parse(
                ParseInput(
                    systemPrompt = GROUPBUY_SYSTEM_PROMPT,
                    imageUri = dataUrl,
                    text = visionContext,
                    module = AiModule.VISION,
                ),
            )
            result.getOrThrow()
        }.getOrElse { return Result.failure(it) }
        val outcome = process(
            text = text,
            source = CaptureLeadSource.SCREENSHOT_OCR,
            channelTarget = null,
            imageUri = imageUri,
            requireActionSignal = false,
            activeImport = true,
        )
        val suggestion = evaluateSuggestionForOutcome(outcome, fromActiveVision = true)
        return Result.success(
            GroupBuyCaptureResult(
                outcome = outcome,
                windowSuggestion = suggestion,
            ),
        )
    }

    /** 评估活动落盘后是否需要弹出预订窗口轻量建议（#241）。 */
    suspend fun evaluateSuggestionForOutcome(
        outcome: GroupBuyCaptureOutcome,
        fromActiveVision: Boolean,
    ): BookingWindowSuggestion? {
        val promoted = (outcome as? GroupBuyCaptureOutcome.AutoPromoted)?.activities?.firstOrNull() ?: return null
        val merchantId = promoted.merchantId ?: return null
        val merchant = merchants.getMerchant(merchantId) ?: return null
        val recent = groupBuyRepository.observeActivities().first().filter { it.merchantId == merchantId }
        return BookingWindowSuggestionEvaluator.evaluate(
            merchant = merchant,
            landedActivity = promoted,
            recentMerchantActivities = recent,
            fromActiveVision = fromActiveVision,
            zoneId = clock.zoneId(),
        )
    }

    /** 主动 AI 识图外发上下文：注入商家的预订窗口摘要与发团规律说明，绝不注入商家私人备注。 */
    internal suspend fun buildVisionMerchantContext(merchantId: String? = null): String {
        val targets = if (merchantId != null) {
            listOfNotNull(merchants.getMerchant(merchantId))
        } else {
            merchants.observeMerchants().first().filter { profile ->
                profile.merchant.bookingWindowRules.isNotEmpty() ||
                    !profile.merchant.ruleNote.isNullOrBlank() ||
                    profile.merchant.defaultPickupPointIds.isNotEmpty()
            }.take(10)
        }
        if (targets.isEmpty()) return ""
        val pointNamesById = pickupPoints?.listAll().orEmpty().associate { it.id to it.name }
        return buildString {
            appendLine("【已知商家预订窗口与发团规律（仅供参考，不覆盖图内明确时间）】")
            targets.forEach { profile ->
                val summary = formatMerchantRuleSummary(profile, pointNamesById)
                if (summary.isNotEmpty()) {
                    appendLine("- ${profile.merchant.name}：$summary")
                }
            }
        }.trim()
    }

    /**
     * 通知消息入口：同一来源 90 秒滑动窗口内的连续载荷先聚合，再合并解析。
     *
     * 通知链路上必须命中开团 / 接龙 / 截单特征才允许落线索，避免普通私聊被持久化。
     */
    override suspend fun ingestNotification(
        groupKey: String,
        messageId: String,
        text: String,
        epochMillis: Long,
        channelTarget: String?,
        isOwnMessage: Boolean,
    ): GroupBuyCaptureOutcome = ingestNotification(
        groupKey, messageId, text, epochMillis, channelTarget, isOwnMessage,
        watch = resolveSource(groupKey),
    )

    override suspend fun ingestQueuedNotification(
        entry: DurableInboxEntry,
        expectedWatchSourceId: String?,
    ): GroupBuyCaptureOutcome {
        val watch = resolveSource(entry.sourceKey)
        if (watch?.id != expectedWatchSourceId || entry.expiresAt <= clock.nowEpochMillis()) {
            aggregator.evict(entry.sourceKey)
            return GroupBuyCaptureOutcome.Ignored
        }
        return ingestNotification(
            entry.sourceKey, entry.id, entry.rawBody, entry.receivedAt, entry.channelTarget, entry.isOwnMessage, watch,
        )
    }

    private suspend fun resolveSource(groupKey: String): WatchSource? =
        (watchSources?.resolveBound(groupKey) as? BoundSourceMatch.Bound)?.source

    /**
     * 配送跟踪旁路：绑定来源存在已跟团未取餐活动，且本条命中送餐员昵称 / 明确到餐点位词 / 图片线索。
     * 仅用于把消息导向配送分类器；带开团、预订、价格或菜单信号的正文一律不旁路，建团门槛保持不变。
     */
    private suspend fun isDeliveryTrackingBypass(watch: WatchSource, text: String, receivedAt: Long): Boolean {
        if (FulfillmentNoticeDetector.hasBookingOfferSignal(
                text,
                watch.effectiveKeywordList().open + watch.unifiedTriggerKeywords,
            ) || FulfillmentNoticeDetector.hasOfferPriceOrMenu(text)
        ) return false
        val candidates = groupBuyRepository.deliveryCandidates(watch.merchantId, receivedAt)
        if (candidates.isEmpty()) return false
        val pointIds = candidates.flatMap { it.offeredPickupPointIds }.toSet()
        val pointNames = pickupPoints?.listAll().orEmpty()
            .filter { it.id in pointIds }
            .flatMap { listOf(it.name) + it.aliases }
        return DeliveryNoticeClassifier.looksLikeDeliveryClue(
            body = text,
            sender = SourceTriggerPolicy.senderFromBody(text),
            courier = watch.deliveryCourier,
            pointNames = pointNames,
        )
    }

    private suspend fun ingestNotification(
        groupKey: String,
        messageId: String,
        text: String,
        epochMillis: Long,
        channelTarget: String?,
        isOwnMessage: Boolean,
        watch: WatchSource?,
    ): GroupBuyCaptureOutcome {
        // 团购小程序订单状态回执（下单 / 提交 / 支付 / 付款 / 发货）：平台来源与订单模板
        // 同时命中才静默丢弃；普通群聊 / 私聊同类字样不走此闸门，也不进全局屏蔽词表。
        // 闸门先于聚合：噪声正文不进入滑动窗口，也不并入后续开团正文；同时清掉同来源挂起的旧载荷。
        if (OrderStatusTemplate.isOrderStatusNotification(groupKey, text)) {
            aggregator.evict(groupKey)
            return GroupBuyCaptureOutcome.Ignored
        }
        // 已屏蔽的未绑定群：在未绑定来源入口闸门之前直接静默丢弃，不落线索、不写捕获日志；
        // 已绑定为发团来源的群即使同名也不命中此名单。
        if (watch == null && isMutedUnboundGroup(groupKey)) {
            aggregator.evict(groupKey)
            return GroupBuyCaptureOutcome.Ignored
        }
        // 隐私边界：未绑定来源的通知，只有本条正文命中开团 / 接龙 / 截单（停接 / 倒计时）
        // 特征，或带 @所有人 这类明确召集信号，才进入捕获链路；纯闲聊不进滑动聚合窗口、不落线索、
        // 不写捕获日志。判定复用既有 L1 动作解析与生效词表，不另造一套词表，也不复用来源级条件配置
        //（未绑定来源没有来源行）；未绑定来源这条路径不触达任何 AI 客户端。
        if (watch == null) {
            val entryKeywords = resolveKeywords(globalKeywordsProvider(), null)
            val entryAction = parser.parse(text, clock, entryKeywords, null).action
            if (entryAction == CaptureAction.NEUTRAL && !WatchSignals.isAtAll(text)) {
                return GroupBuyCaptureOutcome.Ignored
            }
        }
        if (sourceIsIgnored(groupKey)) {
            aggregator.evict(groupKey)
            return GroupBuyCaptureOutcome.Ignored
        }
        if (aggregateSources.put(groupKey, watch) != watch) aggregator.evict(groupKey)
        // 被屏蔽的原文不能留在聚合窗口里，避免误伤紧接着的正常开团。
        if (watch?.blocksMessage(text) == true) {
            return GroupBuyCaptureOutcome.Ignored
        }
        if (watch != null && !isOwnMessage && isDeliveryTrackingBypass(watch, text, epochMillis)) {
            aggregator.evict(groupKey)
            return GroupBuyCaptureOutcome.FulfillmentIgnored
        }
        if (watch?.hasEmptyCondition == true) {
            return GroupBuyCaptureOutcome.Ignored
        }
        if (watch != null && (isOwnMessage || !SignalMessageEligibility.hasNotificationContent(text) ||
                SignalMessageEligibility.attachmentOnly(text))
        ) return GroupBuyCaptureOutcome.Ignored
        // 履约消息不能借用窗口内上一条开团的正文，也不能污染后续开团。
        if (watch != null && FulfillmentNoticeDetector.isPureFulfillment(
                text,
                clock,
                watch.effectiveKeywordList().open + watch.unifiedTriggerKeywords,
            )
        ) {
            return fulfillmentOutcome(watch, text, epochMillis)
        }
        // 独立接龙、停接、倒计时与未来截单预告不能借用窗口中上一场的正文，
        // 也不向后续无归属的消息传递场次（否则未来截单会吸收前一条倒计时误走倒计时链路）。
        val entryKeywords = resolveKeywords(globalKeywordsProvider(), watch?.effectiveKeywordList())
        val statusNotice = watch != null && (
            BookingStatusNotice.matches(text) ||
                entryKeywords.hitStop(text) != null ||
                CountdownCutoffDetector.minutes(text) != null ||
                FutureCutoffDetector.hasCutoffMoment(text)
            )
        // 补充只用当前通知判断触发和归属，不把前后聊天写入活动时间线。
        val supplementNotice = watch?.sourceType == WatchSourceType.GROUP_CHAT &&
            WatchSignals.isAtAll(text) && SUPPLEMENT_CUE.containsMatchIn(text)
        val payloadText = if (statusNotice || supplementNotice || watch != null && GroupBuyTimeParser.relayDate(text, clock.today()) != null &&
            merchants.getMerchant(watch.merchantId)?.merchant?.supplyMode == SupplyMode.ONLINE_BAKERY
        ) {
            aggregator.evict(groupKey)
            text
        } else {
            aggregator.ingest(MessageAggregator.IncomingMessage(groupKey, messageId, text, epochMillis)).text
        }
        if (OrderStatusTemplate.isOrderStatusNotification(groupKey, payloadText)) {
            aggregator.evict(groupKey)
            return GroupBuyCaptureOutcome.Ignored
        }
        val acceptedBySource = watch?.acceptsMessage(payloadText) == true
        val triggerMissed = watch != null && watch.parseMode != ParseMode.AI_HOSTED && !acceptedBySource
        if (!statusNotice && triggerMissed && watch?.parseMode != ParseMode.LOCAL_ONLY) return GroupBuyCaptureOutcome.Ignored
        // 来源级 AI 托管统一走持久化收件箱消费段：采集段入队，消费段 `ingestHostedBatch`
        // 组装滑动上下文执行 `actions[]` 多动作；这里不再保留内存防抖合批路径，避免同一来源
        // 被内存防抖与持久化队列两条路径重复消费。本方法收到的托管消息仅为失败兜底，降级本地规则。
        return process(
            text = payloadText,
            source = CaptureLeadSource.NOTIFICATION,
            channelTarget = channelTarget,
            imageUri = null,
            requireActionSignal = true,
            watchType = watch?.sourceType,
            watchMerchantId = watch?.merchantId,
            watchSignalCreates = watch?.triggerMode == TriggerMode.ANY_NOTIFICATION || watch?.signalCreatesActivity == true,
            sourceKey = groupKey,
            watchKeywords = watch?.effectiveKeywordList(),
            isOwnMessage = isOwnMessage,
            stopClosureContextText = text,
            watchId = watch?.id,
            statusOnly = triggerMissed,
            supplementNotice = supplementNotice && !statusNotice && acceptedBySource,
            receivedAt = epochMillis,
        )
    }

    private suspend fun fulfillmentOutcome(watch: WatchSource, body: String, receivedAt: Long) =
        applyDeliveryChange(watch, body, receivedAt)?.let { GroupBuyCaptureOutcome.DeliveryUpdated(it) }
            ?: GroupBuyCaptureOutcome.FulfillmentIgnored

    /**
     * 识别「今晚配菜换成…」「红豆沙牛乳断货改用…」这类群补充情报，并挂到同店同日同餐段的
     * 唯一未结束活动上。只追加时间线，不改摘要，因此已跟团 / 关注中的活动也能收到补充。
     */
    private suspend fun tryCaptureGroupSupplement(
        merchantId: String,
        body: String,
        receivedAt: Long,
    ): GroupBuyActivity? {
        if (SourceTriggerPolicy.detectAttachments(body).isNotEmpty() ||
            NON_SUPPLEMENT.containsMatchIn(body)
        ) return null
        val today = receivedDay(receivedAt)
        if (!GroupBuyTimeParser.isSameDaySupplement(body, today)) return null
        val normalized = body.replace("今晚", "晚餐").replace("今早", "早餐")
            .replace("中午", "午餐").replace("晚上", "晚餐")
        val slots = MealIdentity.declaredMeals(normalized)
        if (slots.size > 1) return null
        return groupBuyRepository.appendGroupSupplement(merchantId, today.toEpochDay(), slots.singleOrNull(), body, receivedAt)
    }

    private suspend fun applyDeliveryChange(watch: WatchSource, body: String, receivedAt: Long): GroupBuyActivity? {
        if (!FulfillmentNoticeDetector.isDeliveryChange(body)) return null
        val meal = declaredMeal(body) ?: return null
        // 队列跨午夜重放时，「明天」以通知送达时刻为准。
        val slot = GroupBuyTimeParser.parse(body, receiptClock(receivedAt)).singleOrNull() ?: return null
        val minute = slot.pickupMinuteOfDay ?: return null
        if (!slot.hasExplicitDate || slot.deliveryStartMinute != null || slot.pickupNeedsReview) return null
        return groupBuyRepository.updateUniqueDelivery(
            watch.merchantId, slot.dateEpochDay, meal, slot.millis(clock.zoneId(), minute),
        )
    }

    private suspend fun sourceIsIgnored(source: String?): Boolean {
        val policy = com.campuseats.notify.NotificationChannelPolicy()
        val key = policy.normalize(source)
        return key.isNotEmpty() && ignoredSourcesProvider().any { policy.normalize(it) == key }
    }

    private fun WatchSource.acceptsMessage(body: String): Boolean {
        if (blocksMessage(body)) return false
        return SourceTriggerPolicy.shouldTrigger(
            mode = triggerMode,
            triggerAtAll = triggerAtAll,
            triggerSenders = triggerSenders,
            triggerAttachments = triggerAttachments,
            triggerKeywords = unifiedTriggerKeywords,
            context = TriggerContext(
                body = body,
                senderName = SourceTriggerPolicy.senderFromBody(body),
                attachments = SourceTriggerPolicy.detectAttachments(body),
            ),
        )
    }

    /** 群名归一化后与静默名单比较；空白 / 大小写差异不能绕开屏蔽。 */
    private suspend fun isMutedUnboundGroup(groupKey: String): Boolean {
        val target = BoundSourceMatcher.normalizeName(groupKey)
        if (target.isEmpty()) return false
        return mutedUnboundGroupsProvider().any { BoundSourceMatcher.normalizeName(it) == target }
    }

    private suspend fun process(
        text: String,
        source: CaptureLeadSource,
        channelTarget: String?,
        imageUri: String?,
        requireActionSignal: Boolean,
        watchType: WatchSourceType? = null,
        watchMerchantId: String? = null,
        watchSignalCreates: Boolean = false,
        sourceKey: String? = null,
        watchKeywords: StoredKeywordList? = null,
        isOwnMessage: Boolean = false,
        /** 主动识图 / 主动文本导入：彻底跳过停接判定，落开团活动或待确认草稿。 */
        activeImport: Boolean = false,
        /**
         * 停接资格判定所依据的当前消息原文；通知链路传入本次收到的消息，
         * 避免滑动窗口内此前开团正文的挂起内容把开团词 / 时间结构并入纯状态停接短句。
         * 为空时按整条解析正文判定。
         */
        stopClosureContextText: String? = null,
        watchId: String? = null,
        statusOnly: Boolean = false,
        supplementNotice: Boolean = false,
        receivedAt: Long = clock.nowEpochMillis(),
    ): GroupBuyCaptureOutcome {
        val keywords = resolveKeywords(globalKeywordsProvider(), watchKeywords)
        var result = parser.parse(text, clock, keywords, watchType)
        if (result.isNoise) return GroupBuyCaptureOutcome.Ignored

        // 「信号即开团」排除项：撤回 / 系统提示 / 纯表情 / 红包转账 / 自己发出 / 命中屏蔽词，
        // 不开场、不落活动；屏蔽词取自生效词表（全局 + 本群，含历史 ignoredKeywords）。
        val openWords = keywords.entries(LocalKeywordCategory.OPEN).map { it.keyword }
        val blockedEntries = keywords.entries(LocalKeywordCategory.BLOCK)
            .filter { FulfillmentNoticeDetector.shouldBlockKeywordApply(it.keyword, text, openWords) }
        val eligibility = SignalMessageEligibility.evaluate(
            SignalMessageContext(
                text = text,
                isOwnMessage = isOwnMessage,
                globalBlockedKeywords = blockedEntries
                    .filter { it.origin == com.campuseats.parser.KeywordOrigin.GLOBAL }
                    .map { it.keyword },
                sourceIgnoredKeywords = blockedEntries
                    .filter { it.origin == com.campuseats.parser.KeywordOrigin.GROUP }
                    .map { it.keyword },
            ),
        )
        if (eligibility is SignalEligibility.Excluded) {
            return GroupBuyCaptureOutcome.Ignored
        }
        // 纯履约到货 / 存柜通知：无开团动作、价格商品与截单时刻，直接忽略，不新建开团活动。
        if (FulfillmentNoticeDetector.isPureFulfillment(text, clock, openWords)) {
            return GroupBuyCaptureOutcome.FulfillmentIgnored
        }
        val openHit = keywords.hitOpen(text)
        val hasOpenKeyword = openHit != null
        // 当来源的 open 词表为空时（常见于 ANY_NOTIFICATION 且未继承 OPEN 的配置），
        // 仅在区分 OPEN 与 FUTURE_CUTOFF 时兜底参考全局/默认开团词，不放宽 CONDITIONAL 触发闸门。
        val effectiveOpenHit = openHit ?: if (keywords.open.isEmpty()) {
            resolveKeywords(globalKeywordsProvider(), null).hitOpen(text)
        } else {
            null
        }
        val hasExplicitOpenSlot = result.slots.any { it.openMinuteOfDay != null }

        val evidence = OpenIntentClassifier.examine(
            text = text,
            keywords = keywords,
            slots = result.slots,
            explicitDate = result.explicitDate,
            specificTime = result.specificTime,
        )
        // 主动导入不做停接判定；通知链路里带开团词 / 价格商品 / 时间结构 / 时间字段标签的消息
        // 也不算纯状态停接短句。两类都不进入停接联动，停接词不作为线索命中类别落库。
        val eligibilityText = stopClosureContextText ?: text
        val contextParse = parser.parse(eligibilityText, clock, keywords, watchType)
        val contextEvidence = OpenIntentClassifier.examine(
            eligibilityText, keywords, contextParse.slots,
            contextParse.explicitDate, contextParse.specificTime,
        )
        val notification = !activeImport && watchMerchantId != null
        val continuing = notification && BookingStatusNotice.continues(eligibilityText)
        if (notification && !continuing && BookingStatusNotice.personal(eligibilityText)) return GroupBuyCaptureOutcome.Ignored
        val unclearStop = notification && BookingStatusNotice.ambiguousStop(eligibilityText) && contextParse.futureCutoff == null
        val explicitStop = notification && !continuing && BookingStatusNotice.stops(eligibilityText)
        if (explicitStop) result = contextParse.copy(action = CaptureAction.STOP_CLOSED)
        // 已绑定来源携带严格未来截单预告且无独立开团词/开团时刻时，不被降级为 NEUTRAL，改走截单更新 / 待核实建团链路。
        if (!activeImport && watchMerchantId != null && result.action == CaptureAction.STOP_CLOSED &&
            result.futureCutoff != null && effectiveOpenHit == null && !hasExplicitOpenSlot
        ) {
            result = result.copy(action = CaptureAction.FUTURE_CUTOFF, matchedHit = null)
        }
        val stopClosureEligible = explicitStop || result.action == CaptureAction.STOP_CLOSED &&
            StopClosureEligibility.isPureStatusStop(eligibilityText, contextEvidence, contextParse.slots)
        if ((activeImport || !stopClosureEligible) && result.action == CaptureAction.STOP_CLOSED) {
            val promotesToOpen = effectiveOpenHit != null || hasExplicitOpenSlot
            result = result.copy(
                action = if (promotesToOpen) CaptureAction.OPEN else CaptureAction.NEUTRAL,
                matchedHit = effectiveOpenHit,
            )
        }
        // 纯状态停接里携带严格未来截单预告、且无明确开团词/开团时刻的，不走关单 / 停接线索，改走截单更新链路。
        if (result.action == CaptureAction.STOP_CLOSED && result.futureCutoff != null &&
            effectiveOpenHit == null && !hasExplicitOpenSlot
        ) {
            result = result.copy(action = CaptureAction.FUTURE_CUTOFF, matchedHit = null)
        }
        // 本地按条件来源的截单与停接独立于开团触发词，未命中时禁止走普通建团路径。
        if (!unclearStop && !continuing && statusOnly && (result.action == CaptureAction.OPEN || result.action == CaptureAction.NEUTRAL)) {
            return GroupBuyCaptureOutcome.Ignored
        }
        // 群内补充情报（配菜更换、菜单/供应说明）：不是新开团，但触发已放行且能唯一定位到
        // 本店当日餐段活动时，只追加到本场变动时间线，不动摘要与已跟团等处置状态。
        // @所有人本身会让一级解析返回 OPEN，真正的开团词和开团时刻仍走原流程。
        if (supplementNotice && watchMerchantId != null &&
            (result.action == CaptureAction.NEUTRAL || result.action == CaptureAction.OPEN) &&
            !continuing && !unclearStop && !explicitStop && !hasOpenKeyword && !hasExplicitOpenSlot &&
            !evidence.previewWord && merchants.getMerchant(watchMerchantId)?.merchant?.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL
        ) {
            if (evidence.question) return GroupBuyCaptureOutcome.Ignored
            val updated = tryCaptureGroupSupplement(watchMerchantId, text, receivedAt)
                ?: return GroupBuyCaptureOutcome.Ignored
            return GroupBuyCaptureOutcome.AutoPromoted(listOf(updated), createdCount = 0)
        }

        // 正式预告携带明确场次时，允许穿过「无开团动作」的早退门，后续按预告门控判定。
        val previewSignalPassesGate = evidence.previewWord && evidence.explicitDate
        // 正文是否携带可定位场次 / 商品的实质证据（日期、时刻、餐段、价格菜单片段）；
        // 只有 @ 提示、卡片链接等载体旁证不算有效上下文。
        val hasBodyEvidence = evidence.explicitDate || evidence.specificTime ||
            evidence.mealBucket || evidence.priceOrMenu
        if (!unclearStop && !continuing && requireActionSignal && !previewSignalPassesGate) {
            when {
                // 未绑定来源：纯寒暄 / 无动作词片段先不落线索，等窗口内正文合并后再解析。
                // 例外是 @所有人 这类明确召集：即便本条没有动作词也允许落线索（#210 入口闸门口径）。
                watchType == null -> if (result.action == CaptureAction.NEUTRAL && !evidence.atAll) {
                    return GroupBuyCaptureOutcome.Ignored
                }
                // 已绑定来源：只发 @ 提示、通用小程序卡片或宽泛弱词、且未开「信号即开团」时，
                // 暂缓等待正文；无有效上下文不建活动、不落线索、不推送开订提醒。
                // 停接 / 倒计时走各自专属产线，不参与开订弱信号闸门。
                !hasOpenKeyword && !watchSignalCreates && !hasBodyEvidence &&
                    result.action != CaptureAction.STOP_CLOSED &&
                    result.action != CaptureAction.COUNTDOWN_CUTOFF &&
                    result.action != CaptureAction.FUTURE_CUTOFF ->
                    return GroupBuyCaptureOutcome.Ignored
            }
        }
        // 群友提问语气（即使夹带开团词）只作弱信号：不建活动、不提醒、不落线索。
        // 带 @所有人 的群发公告同时命中开团词时按公告处理，不因口语里的提问词被吞。
        if (evidence.question && result.action != CaptureAction.STOP_CLOSED &&
            !(evidence.atAll && evidence.openKeywordHit != null)
        ) {
            return GroupBuyCaptureOutcome.Ignored
        }

        val allMerchants = merchants.observeMerchants().first()
        val match = matcher.match(result.candidateMerchantName, channelTarget, allMerchants)
        // 缺发言人 / 只写客服名的绑定来源：正文没提取到候选名、且动作不是纯寒暄（NEUTRAL）时，
        // 用已绑定会话归属的商家兜底归属；纯闲聊仍按片段丢弃。
        // 精确命中（渠道绑定 / 名称别名）优先；弱模糊候选不覆盖已知绑定，兜底也不自动把客服名写成别名。
        val watchProfile = watchMerchantId?.let { merchants.observeMerchant(it).first() }
        val preciseMatch = match?.takeIf { it.tier != MerchantMatchTier.FUZZY }
        // 「[小程序] 晚餐团 12月31日」是有明确用餐日的邀约。只在已通过来源触发条件、
        // 且绑定校园团餐时采用，不让纯卡片、停接、提问或普通群聊新增活动。
        val datedMealCard = watchProfile?.merchant?.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL &&
            !statusOnly && !evidence.question && result.action in listOf(CaptureAction.OPEN, CaptureAction.NEUTRAL) &&
            DATED_MEAL_CARD.containsMatchIn(text) && result.slots.singleOrNull()?.hasExplicitDate == true &&
            GroupBuyTimeParser.declaredMealDay(text, receivedDay(receivedAt)) != null
        val watchProfileFallback = watchProfile?.takeIf {
            // 信号即开团路径允许纯闲聊兜底归属绑定商家；其余路径仍要求动作非 NEUTRAL。
            result.action != CaptureAction.NEUTRAL || watchSignalCreates || continuing || unclearStop || datedMealCard
        }?.let { profile ->
            MerchantMatch(profile, MerchantMatchTier.CHANNEL_BINDING, sourceKey ?: profile.merchant.name)
        }
        val effectiveMatch: MerchantMatch? = preciseMatch ?: watchProfileFallback ?: match

        if (unclearStop || continuing && effectiveMatch?.profile?.merchant?.id != watchMerchantId) {
            val lead = persistLead(text, result.candidateMerchantName, source, imageUri, effectiveMatch, allMerchants, result.slots, result.matchedHit)
            return GroupBuyCaptureOutcome.LeadCreated(lead, "接单状态待核实", silent = true)
        }
        if (continuing && effectiveMatch != null) {
            val merchant = effectiveMatch.profile.merchant
            val scope = resolveScope(contextParse, merchant, eligibilityText)
            if (BookingStatusNotice.reopens(eligibilityText)) {
                val day = GroupBuyTimeParser.declaredMealDay(eligibilityText, receivedDay(receivedAt))
                val reopened = groupBuyRepository.restoreAutomaticClosure(
                    merchant.id, day, declaredMeal(eligibilityText),
                    BookingIdentityKey.onlineRelay(eligibilityText, receivedDay(receivedAt)), receivedAt,
                )
                if (reopened != null) {
                    activitySavedPort.onActivitySaved(reopened.id)
                    return GroupBuyCaptureOutcome.AutoPromoted(listOf(reopened), createdCount = 0)
                }
            }
            val unique = groupBuyRepository.locateOpenActivities(merchant.id, scope.dateEpochDay, scope.mealSlot, scope.bookingKey).singleOrNull()
            if (unique != null) {
                val resumed = groupBuyRepository.resumeOnlinePeriod(unique.id, receivedAt, eligibilityText)
                return GroupBuyCaptureOutcome.AutoPromoted(listOf(resumed ?: unique), createdCount = 0)
            }
            val lead = persistLead(text, result.candidateMerchantName, source, imageUri, effectiveMatch, allMerchants, result.slots, result.matchedHit)
            return GroupBuyCaptureOutcome.LeadCreated(lead, "继续接单场次待核实", silent = true)
        }
        // 空壳上新模板：无匹配 / 候选商家、无时间槽位且正文只剩通用模板文案时直接丢弃，
        // 不落捕获线索（ADR-0008 通知降噪）；携带商家名 / 开团词 / 时间槽位的推送不受影响。
        if (effectiveMatch == null &&
            result.candidateMerchantName.isNullOrBlank() &&
            result.slots.isEmpty() &&
            GenericShellTemplates.isGenericShellBody(text)
        ) {
            return GroupBuyCaptureOutcome.Ignored
        }

        // 残缺片段（无场次、无动作、未命中商家，如无时间的小程序卡片）先不落线索，
        // 等窗口内的正文消息合并后再解析，避免拆成两条残缺记录。
        if (result.slots.isEmpty() && result.action == CaptureAction.NEUTRAL && effectiveMatch == null) {
            return GroupBuyCaptureOutcome.Ignored
        }

        if (result.action == CaptureAction.COUNTDOWN_CUTOFF) {
            return handleCountdownCutoff(
                text, source, imageUri, effectiveMatch, allMerchants, result, sourceKey,
            )
        }

        if (result.action == CaptureAction.FUTURE_CUTOFF) {
            return handleFutureCutoff(
                text, source, imageUri, effectiveMatch, allMerchants, result, sourceKey,
            )
        }

        if (result.action == CaptureAction.STOP_CLOSED) {
            return handleStopClosure(
                text, source, imageUri, effectiveMatch, allMerchants, result, evidence,
            )
        }

        val previewSlot = futurePreviewSlot(result.slots)
        val previewPromotable = effectiveMatch != null &&
            supportsActivity(effectiveMatch) &&
            effectiveMatch.autoPromotable &&
            evidence.previewWord &&
            previewSlot != null &&
            (isOnlineSupply(effectiveMatch) || evidence.priceOrMenu)

        if (previewPromotable) {
            val target = effectiveMatch!!
            val write = groupBuyRepository.upsertPreviewCapturedWithStatus(
                buildPreviewDraft(target, previewSlot!!, text)
            )
            if (write != null) {
                val activity = write.activity
                leadRepository.markAutoCaptured(activity)
                if (write.created) notifyAlert(
                    sourceKey = sourceKey,
                    newActivity = true,
                    title = "预告捕获 · ${target.profile.merchant.name}",
                    body = activity.summary.ifBlank { "已登记正式预告，到点可订" },
                    activityId = activity.id,
                )
                return GroupBuyCaptureOutcome.AutoPromoted(
                    activities = listOf(activity),
                    createdCount = if (write.created) 1 else 0,
                    reason = previewReason(target, evidence),
                    hit = evidence.openKeywordHit ?: result.matchedHit,
                )
            }
        }

        // 来源与触发条件只决定是否处理。单独的提及、提醒标记、时间或裸词都不足以开团。
        if (watchType != null && effectiveMatch != null && supportsActivity(effectiveMatch) &&
            !OpenIntentClassifier.hasOffer(text, evidence)
        ) {
            return GroupBuyCaptureOutcome.Ignored
        }
        val merchantConsistent = watchMerchantId == null ||
            effectiveMatch?.profile?.merchant?.id == watchMerchantId
        val keywordPromotable = watchType != null &&
            effectiveMatch != null &&
            supportsActivity(effectiveMatch) &&
            effectiveMatch.autoPromotable &&
            hasOpenKeyword &&
            merchantConsistent
        val signalPromotable = watchSignalCreates &&
            watchType != null &&
            effectiveMatch != null &&
            supportsActivity(effectiveMatch) &&
            effectiveMatch.autoPromotable &&
            merchantConsistent
        // 具体时刻锚定的强证据层：不再要求明确日期 / 单槽位 / 场次可定位；
        // 日期缺失时草稿回退当日、餐段按 13:00 边界推断，多槽位各自归场。
        val evidencePromotable = watchType != null &&
            effectiveMatch != null &&
            supportsActivity(effectiveMatch) &&
            effectiveMatch.autoPromotable &&
            merchantConsistent &&
            (result.specificTime || datedMealCard)
        val boundPromotable = keywordPromotable || signalPromotable || evidencePromotable

        if (boundPromotable) {
            val target = effectiveMatch!!
            // 多餐段按「日期 + 餐段」（线上团购只按日期）分组，每组各建 / 各并一条；
            // 同组内多个候选由仓储合并补缺、估算→精确单向升级、截单取最早。
            val drafts = watchDrafts(
                match = target,
                slots = result.slots,
                rawText = text,
                signalFallback = signalPromotable,
                watchId = watchId,
            )
            val relayDate = if (target.profile.merchant.supplyMode == SupplyMode.ONLINE_BAKERY) {
                GroupBuyTimeParser.relayDate(text, receivedDay(receivedAt))
            } else null
            val writes = drafts.mapNotNull { draft ->
                val missingTimes = relayDate != null && !result.specificTime && draft.cutoffAtEpochMillis == null
                val keyed = if (relayDate == null) draft else draft.copy(
                    bookingKey = draft.bookingKey ?: BookingIdentityKey.forRelayDate(relayDate),
                    openAtEpochMillis = draft.openAtEpochMillis.takeUnless { missingTimes },
                    pendingVerification = draft.pendingVerification || missingTimes,
                )
                groupBuyRepository.upsertWatchCapturedWithStatus(keyed)
            }
            writes.forEach { syncReminder(it) }
            val activities = writes.associate { it.activity.id to it.activity }.values.toList()
            if (activities.isNotEmpty()) {
                // 同身份、同用餐日的待核实线索随成场转为已自动捕获，离开收件箱但保留回溯证据。
                activities.forEach { leadRepository.markAutoCaptured(it) }
                val newActivities = writes.filter { it.created }.map { it.activity }
                if (newActivities.isNotEmpty()) {
                    notifyAlert(
                        sourceKey = sourceKey,
                        newActivity = true,
                        title = "开团捕获 · ${target.profile.merchant.name}",
                        body = activitySummary(newActivities),
                        activityId = newActivities.first().id,
                    )
                }
                return GroupBuyCaptureOutcome.AutoPromoted(
                    activities = activities,
                    createdCount = newActivities.size,
                    createdActivityIds = newActivities.mapTo(mutableSetOf()) { it.id },
                    reason = activityReason(target, evidence) + hitClue(openHit),
                    hit = evidence.openKeywordHit ?: result.matchedHit,
                )
            }
        }

        // 未绑定来源（即使正文精确命中商家）静默留线索，由既有核实流程确认归属后再绑定来源。
        val silent = watchType == null || effectiveMatch == null || !effectiveMatch.autoPromotable
        val beforeLeadIds = leadRepository.observePendingLeads().first().map { it.id }.toSet()
        val lead = persistLead(
            text, result.candidateMerchantName, source, imageUri, effectiveMatch, allMerchants, result.slots,
            result.matchedHit,
            // 已绑定来源在 NEUTRAL 等非自动路径下 effectiveMatch 为空时，仍按渠道绑定保留 merchantId。
            leadMatch = effectiveMatch ?: watchProfile?.let {
                MerchantMatch(it, MerchantMatchTier.CHANNEL_BINDING, sourceKey ?: it.merchant.name)
            },
        )
        val isNewLead = lead.id !in beforeLeadIds
        val reason = when {
            silent ->
                "未绑定到已收录商家：暂归线索收件箱，可就地绑定发团来源；商家别名需手动确认后写入"
            else -> evidence.describe()
        }
        val reasonWithHits = reason + hitClue(openHit)
        // 未绑定 / 模糊命中的明确开团消息静默留线索；绑定商家的待确认线索只在新建时提示一次。
        if (!silent && isNewLead) {
            notifyAlert(
                sourceKey = sourceKey,
                title = "新捕获线索",
                body = lead.candidateMerchantName?.let { "$it：${text.lineSequence().firstOrNull().orEmpty().take(30)}" }
                    ?: text.lineSequence().firstOrNull().orEmpty().take(30),
                activityId = null,
            )
        }
        return GroupBuyCaptureOutcome.LeadCreated(
            lead,
            reason = reasonWithHits,
            silent = silent,
            hit = result.matchedHit,
        )
    }

    /**
     * 持久化收件箱消费段入口：已绑定 AI 托管来源的批次在此组装滑动上下文并执行 `actions[]` 多动作。
     * 批次落地构造只含结构化事实的外发载荷，经 [L2ParserClient]（AuditedL2Transport 出口，
     * 自动写审计与 Token 统计）取回结构化动作并落到既有落盘路径；断网 / 未配齐 / 模型报错 /
     * 结构化结果不可用 → 无感降级本地规则兜底，通知不丢。
     */
    override suspend fun ingestHostedBatch(request: HostedBatchRequest): GroupBuyCaptureOutcome =
        ingestHostedBatchWithResults(request).outcome

    override suspend fun ingestHostedBatchWithResults(request: HostedBatchRequest): HostedBatchResult =
        ingestHostedBatchWithResults(request, rerunActivityId = null)

    private suspend fun ingestHostedBatchWithResults(
        request: HostedBatchRequest,
        rerunActivityId: String?,
    ): HostedBatchResult {
        val ignored = HostedBatchResult(GroupBuyCaptureOutcome.Ignored)
        val bound = watchSources?.resolveBound(request.sourceKey) ?: return ignored
        val watch = (bound as? BoundSourceMatch.Bound)?.source ?: return ignored
        if (request.expectedSourceId != null && request.expectedSourceId != watch.id) return ignored
        if (!watch.parseMode.usesAi || watch.needsAiReview || sourceIsIgnored(request.sourceKey)) {
            return ignored
        }
        // 当前批次与历史使用同一隐私边界，任何模式都不能把已屏蔽的原文发给模型。
        val now = clock.nowEpochMillis()
        fun eligible(message: HostedBatchMessage) =
            message.expiresAt > now && !message.isOwnMessage && !watch.blocksMessage(message.text) &&
                SignalMessageEligibility.hasNotificationContent(message.text) &&
                (rerunActivityId == null || message.epochMillis >= watch.createdAtEpochMillis)
        val eligibleCurrent = request.current.filter(::eligible)
        val bypassIds = eligibleCurrent.filter {
            !FulfillmentNoticeDetector.isPureFulfillment(it.text, clock) &&
                isDeliveryTrackingBypass(watch, it.text, it.epochMillis)
        }.map { it.id }.toSet()
        if (watch.hasEmptyCondition && bypassIds.isEmpty()) return ignored
        val (fulfillment, otherCandidates) = eligibleCurrent.partition {
            it.id in bypassIds || FulfillmentNoticeDetector.isPureFulfillment(it.text, clock)
        }
        val other = if (watch.hasEmptyCondition) emptyList() else otherCandidates
        val eligibleHistory = if (watch.hasEmptyCondition) emptyList() else request.history.filter {
            eligible(it) && !FulfillmentNoticeDetector.isPureFulfillment(it.text, clock)
        }
        val (selected, history) = watch.selectModelMessages(other, eligibleHistory)
        val current = selected.takeUnless { messages ->
            messages.all { SignalMessageEligibility.attachmentOnly(it.text) }
        }.orEmpty()
        val batch = if (current.isEmpty()) {
            ignored
        } else {
            executeHostedBatch(watch, request.sourceKey, current, history, rerunActivityId)
        }
        // 同批次先落开团，再本地更新配送。无触发词的配送变更不会扩大智能增强外发范围。
        val byMessage = mutableMapOf<String, GroupBuyCaptureOutcome>()
        request.current.forEach { byMessage[it.id] = GroupBuyCaptureOutcome.Ignored }
        current.forEachIndexed { index, message ->
            if (message.id !in batch.failedMessageIds) {
                byMessage[message.id] = batch.byMessage[message.id] ?: batch.outcome.forMessage(index)
            }
        }
        var primary = batch.outcome
        if (rerunActivityId == null && fulfillment.isNotEmpty() && watchSources.resolveBound(request.sourceKey) == bound &&
            !sourceIsIgnored(request.sourceKey)
        ) {
            for (message in fulfillment) {
                if (message.expiresAt <= clock.nowEpochMillis()) continue
                val result = fulfillmentOutcome(watch, message.text, message.epochMillis)
                byMessage[message.id] = result
                if (batch.outcome == GroupBuyCaptureOutcome.Ignored && result is GroupBuyCaptureOutcome.DeliveryUpdated) {
                    primary = result
                }
            }
        }
        return batch.copy(outcome = primary, byMessage = byMessage)
    }

    // 同场连续消息共享活动回指，只有第一条记为新增，避免每条都计一次。
    private fun GroupBuyCaptureOutcome.forMessage(index: Int): GroupBuyCaptureOutcome =
        if (index > 0 && this is GroupBuyCaptureOutcome.AutoPromoted) copy(createdCount = 0, createdActivityIds = emptySet()) else this

    private fun receiptClock(receivedAt: Long) = object : Clock {
        override fun nowEpochMillis() = receivedAt
        override fun zoneId() = clock.zoneId()
    }

    private fun receivedDay(epochMillis: Long): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(clock.zoneId()).toLocalDate()

    private fun HostedBatchMessage.relayDate(): LocalDate? =
        GroupBuyTimeParser.onlineRelayDate(text, receivedDay(epochMillis))

    private suspend fun applyRelayGroups(
        groups: Map<LocalDate?, List<HostedBatchMessage>>,
        actions: List<HostedAction>,
        apply: suspend (List<HostedBatchMessage>, List<HostedAction>) -> GroupBuyCaptureOutcome,
    ): HostedBatchResult {
        val results = mutableMapOf<String, GroupBuyCaptureOutcome>()
        val failed = mutableSetOf<String>()
        val landed = mutableListOf<GroupBuyActivity>()
        val created = mutableSetOf<String>()
        for ((date, messages) in groups) {
            if (date == null) {
                // 未标明场次的同批补充不归给任何一场。
                messages.forEach { results[it.id] = GroupBuyCaptureOutcome.Ignored }
                continue
            }
            val anchor = receivedDay(messages.first().epochMillis)
            val matching = actions.filter { GroupBuyTimeParser.onlineRelayDate(it.summary.orEmpty(), anchor) == date }
            // 动作顺序不保证与消息顺序相同。没有可靠回指的场次只用该场原文作本地判断。
            val outcome = try {
                apply(messages, matching)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed.addAll(messages.map { it.id })
                continue
            }
            messages.forEachIndexed { index, message -> results[message.id] = outcome.forMessage(index) }
            if (outcome is GroupBuyCaptureOutcome.AutoPromoted) {
                landed += outcome.activities
                created += outcome.createdActivityIds
            }
        }
        val primary = if (landed.isEmpty()) {
            results.values.firstOrNull { it != GroupBuyCaptureOutcome.Ignored } ?: GroupBuyCaptureOutcome.Ignored
        } else {
            GroupBuyCaptureOutcome.AutoPromoted(landed.distinctBy { it.id }, createdCount = created.size, createdActivityIds = created)
        }
        return HostedBatchResult(primary, results, failed)
    }

    private fun WatchSource.selectModelMessages(
        current: List<HostedBatchMessage>,
        history: List<HostedBatchMessage>,
    ): Pair<List<HostedBatchMessage>, List<HostedBatchMessage>> {
        if (parseMode == ParseMode.AI_HOSTED) return current to history

        // 智能增强按时间重放触发条件。身份不明的消息即使自身命中，也不能授权任何续报。
        val timeline = (history + current).sortedBy { it.epochMillis }
        fun sender(message: HostedBatchMessage) = SourceTriggerPolicy.senderFromBody(message.text)
        val acceptedIds = timeline.filter { acceptsMessage(it.text) }.mapTo(mutableSetOf()) { it.id }
        val upcomingAnchors = mutableMapOf<String, MutableList<Long>>()
        timeline.forEach { message ->
            if (message.id !in acceptedIds) return@forEach
            val name = sender(message) ?: return@forEach
            upcomingAnchors.getOrPut(name) { mutableListOf() } += message.epochMillis
        }

        val anchors = mutableMapOf<String, Long>()
        val includedIds = mutableSetOf<String>()
        timeline.forEach { message ->
            val name = sender(message)
            if (message.id in acceptedIds) {
                if (name != null) anchors[name] = message.epochMillis
                includedIds += message.id
                return@forEach
            }
            if (name == null) return@forEach
            val afterTrigger = anchors[name]?.let { message.epochMillis - it in 0L..DurableInboxRepository.CONTEXT_WINDOW_MILLIS } == true
            // 开团卡片常在触发词消息之前单独送达；同一发送人、窗口内且带卡片/明确日期的前置消息
            // 是本次开团的上下文，不能因自身未命中触发词而被丢掉。
            val beforeTrigger = !afterTrigger && looksLikePreTriggerContext(message) &&
                upcomingAnchors[name].orEmpty().any { it - message.epochMillis in 0L..DurableInboxRepository.CONTEXT_WINDOW_MILLIS }
            if (afterTrigger || beforeTrigger) includedIds += message.id
        }
        val currentIds = current.mapTo(mutableSetOf()) { it.id }
        val historyIds = history.mapTo(mutableSetOf()) { it.id }
        return timeline.filter { it.id in includedIds && it.id in currentIds } to
            timeline.filter { it.id in includedIds && it.id in historyIds }
    }

    private fun looksLikePreTriggerContext(message: HostedBatchMessage): Boolean {
        val text = message.text
        if (PRE_TRIGGER_ATTACHMENT_MARKERS.any { text.contains(it, ignoreCase = true) }) return true
        return GroupBuyTimeParser.parse(text, receiptClock(message.epochMillis)).any { it.hasExplicitDate }
    }

    private suspend fun executeHostedBatch(
        watch: WatchSource,
        sourceKey: String,
        current: List<HostedBatchMessage>,
        history: List<HostedBatchMessage>,
        rerunActivityId: String?,
    ): HostedBatchResult {
        val ignored = HostedBatchResult(GroupBuyCaptureOutcome.Ignored)
        val watchType = watch.sourceType
        val watchMerchantId = watch.merchantId
        val watchSignalCreates = watch.signalCreatesActivity
        val watchKeywords = watch.effectiveKeywordList()
        val sourceName = watch.sourceName

        val mergedCurrent = mergeBatchText(current)
        suspend fun fallback(messages: List<HostedBatchMessage>): GroupBuyCaptureOutcome {
            val text = mergeBatchText(messages)
            if (rerunActivityId != null) return GroupBuyCaptureOutcome.Ignored
            val outcome = process(
                text = text,
                source = CaptureLeadSource.NOTIFICATION,
                channelTarget = messages.first().channelTarget,
                imageUri = null,
                requireActionSignal = true,
                watchType = watchType,
                watchMerchantId = watchMerchantId,
                watchSignalCreates = watchSignalCreates,
                sourceKey = sourceKey,
                watchKeywords = watchKeywords,
                isOwnMessage = messages.any { it.isOwnMessage },
                stopClosureContextText = text,
                receivedAt = messages.maxOf { it.epochMillis },
                watchId = watch.id,
            )
            persistHostedRerunMarker(watch, sourceKey, messages, history, outcome)
            return outcome
        }
        val profile = watchMerchantId?.let { merchants.getMerchant(it) }
        val l2 = l2Client
        val redactEnabled = redactBeforeSendProvider()
        val validUntil = minOf(current.minOf { it.expiresAt }, history.minOfOrNull { it.expiresAt } ?: Long.MAX_VALUE)
        val stillAuthorized: suspend () -> Boolean = {
            val currentSource = watchSources?.resolveBound(sourceKey) as? BoundSourceMatch.Bound
            currentSource?.source == watch && !sourceIsIgnored(sourceKey) &&
                redactBeforeSendProvider() == redactEnabled && clock.nowEpochMillis() < validUntil
        }
        if (rerunActivityId == null && current.size == 1 && BookingStatusNotice.matches(mergedCurrent)) {
            return if (stillAuthorized()) HostedBatchResult(fallback(current)) else ignored
        }
        val relays = if (profile?.merchant?.supplyMode == SupplyMode.ONLINE_BAKERY && rerunActivityId == null) {
            current.groupBy { it.relayDate() }.takeIf { groups -> groups.keys.count { it != null } > 1 }
        } else null
        if (profile == null || l2 == null) {
            if (!stillAuthorized()) return ignored
            if (relays != null) return applyRelayGroups(relays, emptyList()) { messages, _ ->
                if (stillAuthorized()) fallback(messages) else GroupBuyCaptureOutcome.Ignored
            }
            return HostedBatchResult(fallback(current))
        }
        if (rerunActivityId != null) {
            val target = groupBuyRepository.getActivity(rerunActivityId)
            if (target == null || target.merchantId != profile.merchant.id || target.isClosed) {
                return ignored
            }
        }

        val outboundCurrent = if (redactEnabled) Redactor.redact(mergedCurrent).redactedText else mergedCurrent
        val outboundHistory = if (redactEnabled) {
            history.joinToString("\n") { Redactor.redact(it.text).redactedText }
        } else {
            history.joinToString("\n") { it.text }
        }
        val allPoints = pickupPoints?.listAll().orEmpty()
        val pointNamesById = allPoints.associate { it.id to it.name }
        val supportedPointIds = watchSources?.listSupportedPointIds(watch.id).orEmpty()
            .ifEmpty { profile.merchant.defaultPickupPointIds }
        val supportedPoints = watchSources?.listSupportedPoints(watch.id).orEmpty().ifEmpty {
            supportedPointIds.mapNotNull { id -> allPoints.firstOrNull { it.id == id } }
        }
        val openActivities = groupBuyRepository.locateOpenActivities(profile.merchant.id, null, null, null)
            .filterNot { ActivityStageRules.derive(it, clock.nowEpochMillis(), clock.zoneId()) == ActivityStage.ENDED }
        val todayClosedActivities = groupBuyRepository.listTodayClosedOrCutoffActivities(profile.merchant.id)
        val profileContext = operatingProfile?.buildContextText(profile.merchant.id).orEmpty()

        val inferredHistorySlot = inferHostedHistorySlot(
            mergedCurrent = mergedCurrent,
            watch = watch,
            rules = profile.merchant.bookingWindowRules,
            supportsMealSlot = profile.merchant.supplyMode.supportsMealSlot,
        )
        val recentConfirmedActivities = if (inferredHistorySlot != null) {
            groupBuyRepository.listRecentConfirmedByMerchantAndSlot(profile.merchant.id, inferredHistorySlot, 3)
        } else {
            emptyList()
        }
        val candidatePointIds = supportedPoints.map { it.id }.toSet()
        val lastPickedPointId = groupBuyRepository.resolveLastPickedPointId(
            merchantId = profile.merchant.id,
            watchSourceId = watch.id,
            candidateIds = candidatePointIds,
        )
        val lastPickupPointName = lastPickedPointId?.let { id ->
            supportedPoints.firstOrNull { it.id == id }?.name ?: pointNamesById[id]
        }

        val contextText = buildHostedContext(
            profile = profile,
            supportedPoints = supportedPoints,
            openActivities = openActivities,
            todayClosedActivities = todayClosedActivities,
            redactedHistory = outboundHistory,
            redactedBody = outboundCurrent,
            receivedAt = current.maxOf { it.epochMillis },
            profileContext = profileContext,
            recentConfirmedActivities = recentConfirmedActivities,
            lastPickupPointName = lastPickupPointName,
            pointNamesById = pointNamesById,
        )
        // 私人备注只经 Guard 在出口兜底剔除；不进上下文拼装（ADR-0012 / ADR-0019）。
        val privateNotes = listOfNotNull(profile.merchant.notes?.trim()).filter { it.isNotEmpty() }

        val result = runHostedParse(
            l2 = l2,
            stillAuthorized = stillAuthorized,
            contextText = contextText,
            privateNotes = privateNotes,
            redactEnabled = redactEnabled,
            sourceLabel = sourceName,
        ) ?: return ignored
        val actions = result.getOrNull()?.let { HostedActionParser.parseActions(it, clock) }.orEmpty()
        suspend fun apply(messages: List<HostedBatchMessage>, scopedActions: List<HostedAction>): GroupBuyCaptureOutcome {
            if (!stillAuthorized()) return GroupBuyCaptureOutcome.Ignored
            if (scopedActions.isEmpty()) return fallback(messages)
            return applyHostedActions(
                actions = scopedActions,
                profile = profile,
                mergedText = mergeBatchText(messages),
                receivedAt = messages.maxOf { it.epochMillis },
                sourceKey = sourceKey,
                openActivities = openActivities,
                fallback = { fallback(messages) },
                stillAuthorized = stillAuthorized,
                rerunActivityId = rerunActivityId,
                effectiveDefaultPointIds = supportedPointIds,
                allPoints = allPoints,
            )
        }
        if (relays != null && (actions.isEmpty() || actions.any { it.type != HostedActionType.SKIP })) {
            return applyRelayGroups(relays, actions, ::apply)
        }
        return HostedBatchResult(apply(current, actions))
    }

    /**
     * 托管单轮解析：可重试的瞬时网络异常按注入退避延迟重试（初始一次 + 最多两次额外尝试）；
     * 认证 / 配额 / 未配置等不可重试错误立即返回。每次真实请求都经 L2 出口如实记审计与 Token 统计，
     * 重试不合并调用，也不绕过传输层。
     */
    private suspend fun runHostedParse(
        l2: L2ParserClient,
        stillAuthorized: suspend () -> Boolean,
        contextText: String,
        privateNotes: List<String>,
        redactEnabled: Boolean,
        sourceLabel: String?,
    ): Result<String>? {
        var lastFailure: Throwable? = null
        repeat(MAX_HOSTED_ATTEMPTS) { attempt ->
            // 上下文组装和退避期间可能已撤权。原配置变化后不得重发旧请求。
            if (!stillAuthorized()) return null
            val result = try {
                l2.parse(
                    ParseInput(
                        systemPrompt = HOSTED_ACTION_PROMPT,
                        text = contextText,
                        module = AiModule.NOTIFY_HOSTED,
                        sourceLabel = sourceLabel,
                        redacted = redactEnabled,
                        privateNotes = privateNotes,
                        stillAuthorized = stillAuthorized,
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
            val failure = result.exceptionOrNull()
            if (failure is CancellationException) throw failure
            if (failure is L2AuthorizationRevokedException) return null
            lastFailure = failure
            // 请求已在途时也可能撤权，迟到的成功和失败都不能再落地。
            if (!stillAuthorized()) return null
            if (result.isSuccess) return result
            val retryable = lastFailure?.let { RetryPolicy.isRetryable(it) } ?: false
            if (!retryable || attempt == MAX_HOSTED_ATTEMPTS - 1) {
                return Result.failure(lastFailure ?: IllegalStateException("AI 解析失败"))
            }
            hostedRetryDelay(attempt + 1)
        }
        return Result.failure(lastFailure ?: IllegalStateException("AI 解析失败"))
    }

    /**
     * 托管瞬断全部重试失败后，把本地规则安全兜底落到的活动记为待重跑；
     * 落停接线索 / 忽略 / 已关单的结果不产生重跑标记。
     */
    private suspend fun persistHostedRerunMarker(
        watch: WatchSource,
        sourceKey: String,
        current: List<HostedBatchMessage>,
        history: List<HostedBatchMessage>,
        outcome: GroupBuyCaptureOutcome,
    ) {
        val store = hostedRerunStore ?: return
        val activityIds = when (outcome) {
            is GroupBuyCaptureOutcome.AutoPromoted -> outcome.activities.map { it.id }
            is GroupBuyCaptureOutcome.CutoffUpdated -> listOf(outcome.activity.id)
            else -> return
        }
        fun HostedBatchMessage.snapshot() = HostedRerunMessage(id, text, epochMillis)
        val latestReceipt = current.maxOf { it.epochMillis }
        val currentMessages = current.map { it.snapshot() }
        val historyMessages = history.map { it.snapshot() }
        activityIds.distinct().forEach { id ->
            store.saveHostedRerun(
                HostedRerunMarker(
                    activityId = id,
                    sourceKey = sourceKey,
                    sourceName = watch.sourceName,
                    capturedAtEpochMillis = latestReceipt,
                    sourceId = watch.id,
                    current = currentMessages,
                    history = historyMessages,
                ),
            )
        }
    }

    /**
     * 单场活动一键重跑 AI 托管：从已暂存的降级上下文重建批次请求，复用同一托管落地链路；
     * 成功落地后清除待重跑标记，仍失败则保留标记并回传结果供界面温和提示稍后重试。
     */
    suspend fun retryHostedActivity(activityId: String): GroupBuyCaptureOutcome = hostedReruns.withLock {
        val store = hostedRerunStore ?: return@withLock GroupBuyCaptureOutcome.Ignored
        val marker = store.getHostedRerun(activityId) ?: return@withLock GroupBuyCaptureOutcome.Ignored
        // 旧标记缺来源授权和逐条收件元数据，不能用于重发。
        if (marker.sourceId == null || marker.current.isEmpty()) {
            store.clearHostedRerun(activityId, expected = marker)
            return@withLock GroupBuyCaptureOutcome.Ignored
        }
        fun HostedRerunMessage.restore() = HostedBatchMessage(
            id, text, receivedAt, null, false,
            expiresAt = receivedAt + UserPreferencesRepository.HOSTED_RERUN_TTL_MILLIS,
        )
        val oldestReceipt = clock.nowEpochMillis() - UserPreferencesRepository.HOSTED_RERUN_TTL_MILLIS
        val request = HostedBatchRequest(
            sourceKey = marker.sourceKey,
            current = marker.current.filter { it.receivedAt > oldestReceipt }.map { it.restore() },
            history = marker.history.filter { it.receivedAt > oldestReceipt }.map { it.restore() },
            expectedSourceId = marker.sourceId,
        )
        val outcome = ingestHostedBatchWithResults(request, rerunActivityId = activityId).outcome
        if (outcome is GroupBuyCaptureOutcome.AutoPromoted) {
            store.clearHostedRerun(activityId, expected = marker)
        }
        outcome
    }

    private suspend fun inferHostedHistorySlot(
        mergedCurrent: String,
        watch: WatchSource,
        rules: List<BookingWindowRule>,
        supportsMealSlot: Boolean,
    ): CampusMealSlot? {
        if (!supportsMealSlot) return null
        val keywords = resolveKeywords(globalKeywordsProvider(), watch.effectiveKeywordList())
        val parsed = parser.parse(mergedCurrent, clock, keywords, watch.sourceType)
        return declaredMeal(mergedCurrent)
            ?: BookingWindowResolver.resolve(clock.nowEpochMillis(), clock.zoneId(), rules)?.slot
            ?: parsed.slots.mapNotNull { MealIdentity.pickupSlot(it.pickupMinuteOfDay) }.distinct().singleOrNull()
    }

    /** 合并批次内连发消息：按行指纹去重，保留互补的菜单 / 卡片 / 取餐点片段。 */
    private fun mergeBatchText(messages: List<HostedBatchMessage>): String =
        messages.map { it.text }
            .reduceOrNull { acc, item -> MessageLineDedupe.mergeDistinct(acc, item) ?: acc }
            .orEmpty()

    /**
     * 组装托管上下文（ADR-0019）：商家基本信息 + 预订窗口（含常规取餐时刻与默认取餐点）与发团规律 +
     * 来源常用取餐点 + 上次选点记忆 + 画像规律 + 进行中活动 + 今日已截团摘要 + 同店近期已确认活动；私人备注绝不出现。
     */
    internal fun buildHostedContext(
        profile: MerchantProfile,
        supportedPoints: List<PickupPoint>,
        openActivities: List<GroupBuyActivity>,
        todayClosedActivities: List<GroupBuyActivity>,
        redactedHistory: String,
        redactedBody: String,
        receivedAt: Long = clock.nowEpochMillis(),
        profileContext: String = "",
        recentConfirmedActivities: List<GroupBuyActivity> = emptyList(),
        lastPickupPointName: String? = null,
        pointNamesById: Map<String, String> = supportedPoints.associate { it.id to it.name },
    ): String {
        val zone = clock.zoneId()
        val pointNames = supportedPoints.map { it.name }.filter { it.isNotBlank() }
        val activityLines = openActivities.map { activity ->
            val date = activity.mealDateEpochDay
                ?.let { LocalDate.ofEpochDay(it) }
                ?.toString() ?: "日期待补"
            val slot = activity.mealSlot?.displayName.orEmpty()
            val summary = activity.summary.ifBlank { "未填摘要" }
            val pending = if (ActivityStageRules.derive(activity, clock.nowEpochMillis(), zone) ==
                ActivityStage.PENDING_VERIFICATION
            ) "（待核实）" else ""
            "· [${activity.id}] $date $slot$pending：$summary"
        }
        val closedLines = todayClosedActivities.map { activity ->
            val slot = activity.mealSlot?.displayName.orEmpty()
            val cutoffStr = activity.cutoffAtEpochMillis?.let { formatHHmm(it, zone) } ?: "已关闭"
            val summary = activity.summary.ifBlank { "未填摘要" }
            "· [${activity.id}] 今日$slot（截单 $cutoffStr）：$summary"
        }
        val recentLines = recentConfirmedActivities.take(3).map { activity ->
            val date = activity.mealDateEpochDay?.let { LocalDate.ofEpochDay(it).toString() } ?: "日期待补"
            val slot = activity.mealSlot?.displayName.orEmpty()
            val timeParts = buildList {
                activity.openAtEpochMillis?.let { add("开订 ${formatHHmm(it, zone)}") }
                activity.cutoffAtEpochMillis?.let { add("截单 ${formatHHmm(it, zone)}") }
                activity.pickupAtEpochMillis?.let { add("取餐 ${formatHHmm(it, zone)}") }
            }
            val timesText = if (timeParts.isEmpty()) "时间待补" else timeParts.joinToString(" ")
            val recentPointNames = activity.offeredPickupPointIds
                .mapNotNull { id -> pointNamesById[id]?.takeIf { it.isNotBlank() } }
            val pointsText = if (recentPointNames.isEmpty()) "" else " 取餐点：${recentPointNames.joinToString("、")}"
            val slotSegment = if (slot.isNotEmpty()) " $slot" else ""
            "· $date$slotSegment：$timesText$pointsText"
        }
        val ruleSummary = formatMerchantRuleSummary(profile, pointNamesById)
        return buildString {
            append("已知商家：").append(profile.merchant.name)
            append("（").append(profile.merchant.supplyMode.displayName).append("）\n")
            if (ruleSummary.isNotEmpty()) {
                append("商家预订窗口与发团规律：").append(ruleSummary).append("\n")
            }
            append("常用取餐点：").append(if (pointNames.isEmpty()) "无" else pointNames.joinToString("、")).append("\n")
            if (!lastPickupPointName.isNullOrBlank()) {
                append("上次常选取餐点：").append(lastPickupPointName).append("\n")
            }
            if (profileContext.isNotEmpty()) {
                append(profileContext).append("\n")
            }
            append("进行中活动：").append(if (activityLines.isEmpty()) "无" else "\n" + activityLines.joinToString("\n"))
            if (closedLines.isNotEmpty()) {
                append("\n今日已截团/已结束活动：\n").append(closedLines.joinToString("\n"))
            }
            if (recentLines.isNotEmpty()) {
                append("\n同店近期已确认活动（仅供参考）：\n").append(recentLines.joinToString("\n"))
            }
            if (redactedHistory.isNotBlank()) {
                append("\n历史上下文（此前通知，仅供参考）：\n").append(redactedHistory)
            }
            append("\n通知收到时间：").append(receivedDay(receivedAt)).append(' ').append(formatHHmm(receivedAt, zone))
            append("\n本次待处理新消息：\n").append(redactedBody)
        }
    }

    private fun formatHHmm(epochMillis: Long, zone: java.time.ZoneId): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalTime()
            .let { t -> "%02d:%02d".format(t.hour, t.minute) }

    internal fun formatMerchantRuleSummary(
        profile: MerchantProfile,
        pointNamesById: Map<String, String> = emptyMap(),
    ): String {
        val parts = mutableListOf<String>()
        val rules = profile.merchant.bookingWindowRules.filter { it.isConfigured }
        if (rules.isNotEmpty()) {
            val winText = rules.joinToString("；") { r ->
                val open = MealBookingWindow.formatMinute(r.openMinuteOfDay)
                val cutoff = MealBookingWindow.formatMinute(r.cutoffMinuteOfDay)
                val pickup = MealBookingWindow.formatMinute(r.pickupMinuteOfDay)
                val offset = when (r.openDayOffset) {
                    0 -> "当日"
                    1 -> "前一天"
                    else -> "提前${r.openDayOffset}天"
                }
                val repeat = when (r.repeat) {
                    BookingRepeat.DAILY -> "每天"
                    BookingRepeat.WEEKLY -> "每周"
                    BookingRepeat.MONTHLY -> "每月"
                }
                val timing = buildString {
                    append(repeat)
                    if (open.isNotEmpty()) append(' ').append(offset).append(' ').append(open).append(" 开订")
                    if (cutoff.isNotEmpty()) {
                        append(if (open.isNotEmpty()) "→" else " ")
                        if (r.cutoffDayOffset > 0) append("提前").append(r.cutoffDayOffset).append("天 ")
                        append(cutoff).append(" 截单")
                    }
                    if (pickup.isNotEmpty()) {
                        append(if (open.isNotEmpty() || cutoff.isNotEmpty()) " · 取餐 " else " 取餐 ")
                        append(pickup)
                    }
                }
                "${r.slot.displayName}($timing)"
            }
            parts += "预订窗口：$winText"
        }
        val defaultPointIds = profile.merchant.defaultPickupPointIds
        if (defaultPointIds.isNotEmpty()) {
            val defaultPointLabels = defaultPointIds.map { id ->
                pointNamesById[id]?.takeIf { it.isNotBlank() } ?: id
            }
            parts += "默认取餐点：${defaultPointLabels.joinToString("、")}"
        }
        profile.merchant.ruleNote?.trim()?.takeIf { it.isNotEmpty() }?.let {
            parts += "发团规律说明：$it"
        }
        return parts.joinToString("｜")
    }

    /** 多群且本条没有场次标识时，只认本机创建审计可追溯到当前来源的活动。 */
    private suspend fun sameHostedSource(activity: GroupBuyActivity, sourceKey: String?): Boolean {
        val sources = watchSources?.listForMerchant(activity.merchantId).orEmpty()
        if (sources.size <= 1) return true
        val audit = captureAudit?.findLatestByActivityId(activity.id) ?: return false
        val origin = audit.title ?: return false
        val source = (BoundSourceMatcher.resolve(origin, sources.filter { it.enabled }) as? BoundSourceMatch.Bound)
            ?.source ?: return false
        return source.createdAtEpochMillis <= audit.createdAtEpochMillis &&
            BoundSourceMatcher.normalizeName(origin) == BoundSourceMatcher.normalizeName(sourceKey.orEmpty())
    }

    /**
     * 按顺序原子执行托管动作列表：新建 / 合并更新 / 纯停接关单走既有仓储与关单链路；跳过不落库。
     * 同一批次内按目标活动 id 与归场键去重；重复消费 / 重试由仓储作用域归并兜底，不产生重复开团活动。
     */
    private suspend fun applyHostedActions(
        actions: List<HostedAction>,
        profile: MerchantProfile,
        mergedText: String,
        receivedAt: Long,
        sourceKey: String?,
        openActivities: List<GroupBuyActivity>,
        fallback: suspend () -> GroupBuyCaptureOutcome,
        stillAuthorized: suspend () -> Boolean,
        rerunActivityId: String?,
        effectiveDefaultPointIds: List<String> = profile.merchant.defaultPickupPointIds,
        allPoints: List<PickupPoint> = emptyList(),
    ): GroupBuyCaptureOutcome {
        val knownIds = openActivities.map { it.id }.toSet()
        // 模型猜出的 id 不能代替原文的分场证据，尤其同店有多场进行中的接龙时。
        val online = profile.merchant.supplyMode == SupplyMode.ONLINE_BAKERY
        val scopedActions = if (online) {
            HostedActionEvidenceGuard.constrain(actions, mergedText, receiptClock(receivedAt))
        } else actions
        val relayKey = if (online) {
            BookingIdentityKey.onlineRelay(mergedText, receivedDay(receivedAt))
        } else null
        val relays = openActivities.filter { it.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY }
        val owner = relayKey?.let { key -> relays.singleOrNull { it.bookingKey == key } }
        if (online && rerunActivityId == null && relayKey == null && relays.size > 1) {
            return GroupBuyCaptureOutcome.Ignored
        }
        // 仅用本次原文筛选场次，不把模型回填的摘要、目标 id 或截单日当作分场证据。
        // 调用模型期间其他群也可能新增活动，写入前重新读取。
        val mealDay = GroupBuyTimeParser.declaredMealDay(mergedText, receivedDay(receivedAt))
        val meal = declaredMeal(mergedText)
        val key = BookingIdentityKey.fromText(mergedText)
        val campus = if (!online && rerunActivityId == null) {
            groupBuyRepository.locateOpenActivities(profile.merchant.id, mealDay, meal, key)
                .filter { activity ->
                    activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL &&
                        (key == null || activity.bookingKey == key) &&
                        (meal == null || activity.mealSlot == meal) &&
                        ActivityStageRules.derive(activity, clock.nowEpochMillis(), clock.zoneId()) !in
                        setOf(ActivityStage.CUTOFF, ActivityStage.ENDED)
                }
        } else emptyList()
        val session = campus.singleOrNull()
        val identified = key != null || mealDay != null && meal != null
        // 只有场次标题、没有对应锁定窗口时，模型不能擅自把收到时间或历史截单当作本期事实。
        val titleOnly = !online && meal != null && mealRelayTitle.matches(mergedText.trim()) &&
            profile.merchant.bookingWindowRules.none { it.isConfigured && it.slot == meal }
        val ambiguous = campus.size > 1 || session != null && !identified && !sameHostedSource(session, sourceKey)
        val pending = session?.takeIf {
            it.id in knownIds && ActivityStageRules.derive(it, clock.nowEpochMillis(), clock.zoneId()) ==
                ActivityStage.PENDING_VERIFICATION
        }
        // 送达与处理可能跨截单甚至跨日；明确写出的截止日期优先于模型顺延的日期。
        val statedCutoff = if (pending != null && scopedActions.size == 1) {
            GroupBuyTimeParser.parse(mergedText, receiptClock(receivedAt)).mapNotNull { slot ->
                slot.cutoffMinuteOfDay?.takeIf { slot.hasExplicitDate }?.let { slot.millis(clock.zoneId(), it) }
            }.distinct().singleOrNull()
        } else null
        val landed = linkedMapOf<String, GroupBuyActivity>()
        val createdIds = mutableSetOf<String>()
        val closed = mutableListOf<GroupBuyActivity>()
        val appliedTargets = mutableSetOf<String>()

        for (parsed in scopedActions) {
            if (!stillAuthorized()) break
            val action = if (titleOnly) parsed.copy(openAtEpochMillis = null, cutoffAtEpochMillis = null) else parsed
            when (action.type) {
                HostedActionType.SKIP -> continue
                HostedActionType.STOP_CLOSE -> {
                    if (rerunActivityId == null && com.campuseats.parser.FutureCutoffDetector.detect(mergedText, receiptClock(receivedAt)) != null) {
                        return fallback()
                    }
                    if (rerunActivityId != null || BookingStatusNotice.ambiguousStop(mergedText) || BookingStatusNotice.personal(mergedText) ||
                        BookingStatusNotice.continues(mergedText)) continue
                    if (ambiguous) continue
                    // 回指目标只接受上下文中出现过的进行中活动 id；缺失时按唯一定位兜底。
                    val target = when {
                        relayKey != null -> owner
                        action.targetActivityId != null -> groupBuyRepository.getActivity(action.targetActivityId)
                            ?.takeIf { it.id in knownIds }
                        else -> openActivities.singleOrNull()
                    }
                    if (target == null || target.merchantId != profile.merchant.id || target.manuallyEdited) continue
                    if (session != null && target.id != session.id) continue
                    val requested = declaredMeal(mergedText) ?: declaredMeal(action.summary.orEmpty())
                    if (requested != null && target.mealSlot != requested) continue
                    if (!appliedTargets.add(target.id)) continue
                    if (!stillAuthorized()) break
                    val closedActivity = groupBuyRepository.autoCloseActivity(target.id) ?: return fallback()
                    // 与本地停接链路同一关单出口：撤回落出提醒。
                    dismissalPort.dismissActivity(closedActivity.id)
                    closed += closedActivity
                }
                HostedActionType.CREATE, HostedActionType.MERGE_UPDATE -> {
                    if (rerunActivityId != null && action.targetActivityId != null &&
                        action.targetActivityId != rerunActivityId
                    ) continue
                    val update = action.type == HostedActionType.MERGE_UPDATE
                    val openingNotice = mergedText.contains("已开") || mergedText.contains("已经开")
                    val timeOnly = action.pickupAtEpochMillis == null &&
                        (action.cutoffAtEpochMillis != null || openingNotice)
                    if (ambiguous && (update || timeOnly)) continue
                    // 仅在明确同场且有订餐证据时纠正误报的新建；单纯菜单/配送变更不确认开团。
                    val supplement = !update && pending != null && action.pickupAtEpochMillis == null &&
                        action.confidence == HostedConfidence.HIGH && (openingNotice || identified) &&
                        (!action.hasNoBookingTime() || statedCutoff != null)
                    val effectiveAction = if (pending != null && (supplement || update)) {
                        action.copy(
                            type = HostedActionType.MERGE_UPDATE,
                            targetActivityId = action.targetActivityId ?: pending.id,
                            cutoffAtEpochMillis = statedCutoff ?: action.cutoffAtEpochMillis,
                        )
                    } else action
                    val verificationPending = effectiveAction.type == HostedActionType.CREATE &&
                        effectiveAction.hasNoBookingTime()
                    val baseDraft = hostedDraft(
                        profile = profile,
                        action = effectiveAction,
                        rawText = mergedText,
                        receivedAt = receivedAt,
                        verificationPending = verificationPending,
                        effectiveDefaultPointIds = effectiveDefaultPointIds,
                        allPoints = allPoints,
                    )
                    val draft = if (online && scopedActions.count { it.type == HostedActionType.CREATE } > 1 &&
                        effectiveAction.type == HostedActionType.CREATE && baseDraft.bookingKey == null
                    ) {
                        val day = with(HostedActionEvidenceGuard) { effectiveAction.activityDays(receiptClock(receivedAt))?.singleOrNull() }
                        baseDraft.copy(bookingKey = day?.let { BookingIdentityKey.forRelayDate(java.time.LocalDate.ofEpochDay(it)) })
                    } else baseDraft
                    if (!stillAuthorized()) break
                    if (rerunActivityId != null) {
                        val target = groupBuyRepository.getActivity(rerunActivityId)
                        if (target == null || target.isClosed || target.activityMode != draft.activityMode) continue
                        val write = groupBuyRepository.mergeCapturedWithStatus(target.id, draft) ?: continue
                        syncReminder(write)
                        return GroupBuyCaptureOutcome.AutoPromoted(listOf(write.activity), createdCount = 0)
                    }
                    val write = if (effectiveAction.type == HostedActionType.MERGE_UPDATE) {
                        val targetId = owner?.id ?: effectiveAction.targetActivityId ?: session?.id
                        val target = targetId?.let { groupBuyRepository.getActivity(it) }
                        // 未知 / 跨商家 / 已关闭 / 不在上下文内的目标 id 一律视为非法，回退本地兜底。
                        if (targetId == null || target == null ||
                            target.merchantId != profile.merchant.id || target.isClosed || target.id !in knownIds
                        ) return fallback()
                        if (session != null && session.id != target.id) continue
                        if (!appliedTargets.add(target.id)) continue
                        // 前晚开订/截单不改变次日的用餐场次。补菜单和改配送不代表意图已核实。
                        val sameMeal = target.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL &&
                            target.id == session?.id && draft.pickupAtEpochMillis == null
                        val confirmed = !draft.pendingVerification && action.confidence == HostedConfidence.HIGH &&
                            (draft.openAtEpochMillis != null || draft.cutoffAtEpochMillis != null &&
                                (target.bookingState != BookingState.UNCERTAIN_INTENT || openingNotice))
                        val change = draft.copy(
                            mealDateEpochDay = target.mealDateEpochDay.takeIf { sameMeal } ?: draft.mealDateEpochDay,
                            mealSlot = target.mealSlot.takeIf { sameMeal } ?: draft.mealSlot,
                            bookingState = if (confirmed) BookingState.ACCEPTING else draft.bookingState,
                        )
                        // 目标合法但跨场次（同日不同餐段 / 不同接龙）：不并入错误场次，也不丢 AI 解析结果，
                        // 清掉指向错误目标的 id 后按新建走既有去重链路，落到本场次或按作用域新建。
                        groupBuyRepository.mergeCapturedWithStatus(target.id, change)
                            ?: groupBuyRepository.upsertWatchCapturedWithStatus(draft.copy(id = null))
                    } else {
                        groupBuyRepository.upsertWatchCapturedWithStatus(draft.copy(id = null))
                    } ?: return fallback()
                    val activity = write.activity
                    if (write.previous != null && write.previous.cutoffAtEpochMillis != activity.cutoffAtEpochMillis) {
                        notifyCutoffChanged(write.previous, activity, profile.merchant.name, sourceKey)
                    } else {
                        syncReminder(write)
                    }
                    leadRepository.markAutoCaptured(activity)
                    if (write.created) {
                        createdIds += activity.id
                        notifyAlert(
                            sourceKey = sourceKey,
                            newActivity = true,
                            title = "开团捕获 · ${profile.merchant.name}",
                            body = activity.summary.ifBlank { "已登记开团活动" },
                            activityId = activity.id,
                        )
                    }
                    landed[activity.id] = activity
                    appliedTargets += activity.id
                }
            }
        }
        return when {
            landed.isNotEmpty() -> GroupBuyCaptureOutcome.AutoPromoted(landed.values.toList(), createdCount = createdIds.size, createdActivityIds = createdIds)
            closed.isNotEmpty() -> GroupBuyCaptureOutcome.ClosedExisting(closed)
            else -> GroupBuyCaptureOutcome.Ignored
        }
    }

    /** CREATE 动作是否缺开订与截单时刻：仅有取餐或三时间全空才归待核实（ADR-0019）。 */
    private fun HostedAction.hasNoBookingTime(): Boolean =
        openAtEpochMillis == null && cutoffAtEpochMillis == null

    /** 清理模型偶发带出的「AI 推测·待核实：」前缀，摘要正文只保留人话内容。 */
    private fun sanitizeHostedSummary(raw: String): String =
        raw.trim().replace(Regex("^AI\\s*推测\\s*[·:：\\-]\\s*待核实\\s*[:：]?\\s*"), "").trim()

    /** AI 结构化草稿：时间 / 取餐点 / 摘要回填，缺省经 [GroupBuyAutofillResolver] 补全；场次归并与去重仍由仓储完成。 */
    private suspend fun hostedDraft(
        profile: MerchantProfile,
        action: HostedAction,
        rawText: String,
        receivedAt: Long,
        verificationPending: Boolean = false,
        effectiveDefaultPointIds: List<String> = profile.merchant.defaultPickupPointIds,
        allPoints: List<PickupPoint> = emptyList(),
    ): GroupBuyActivityDraft {
        val supplyMode = profile.merchant.supplyMode
        val mode = GroupBuyActivityMode.fromSupplyMode(supplyMode)
        val isCampusMeal = mode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL
        val zone = clock.zoneId()
        val explicitDateEpochDays = GroupBuyTimeParser.parse(rawText, receiptClock(receivedAt))
            .filter { it.hasExplicitDate }
            .map { it.dateEpochDay }
            .distinct()
        // 上下文里出现多个明确日期且 AI 仍低置信度时，不把任意一个日期或绝对时刻写入活动。
        val unresolvedDateConflict = isCampusMeal && explicitDateEpochDays.size > 1 && action.confidence == HostedConfidence.LOW
        val resolvedAction = if (unresolvedDateConflict) {
            action.copy(openAtEpochMillis = null, cutoffAtEpochMillis = null, pickupAtEpochMillis = null)
        } else {
            action
        }
        // 用餐日与餐段优先以取餐/截单时刻为锚点，避免前晚开订（openAt 在前一天）误落到前一天晚餐。
        val anchor = resolvedAction.pickupAtEpochMillis ?: resolvedAction.cutoffAtEpochMillis ?: resolvedAction.openAtEpochMillis
        val declared = if (isCampusMeal) declaredMeal(rawText) ?: declaredMeal(action.summary.orEmpty()) else null
        val window = if (isCampusMeal && !unresolvedDateConflict) {
            BookingWindowResolver.resolve(resolvedAction.openAtEpochMillis ?: clock.nowEpochMillis(), zone, profile.merchant.bookingWindowRules)
                ?.takeIf { declared == null || it.slot == declared }
        } else null
        val mealDate = if (unresolvedDateConflict) null else {
            resolvedAction.pickupAtEpochMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay() }
                ?: GroupBuyTimeParser.declaredMealDay(rawText, receivedDay(receivedAt))
                ?: explicitDateEpochDays.singleOrNull()
                ?: window?.mealDateEpochDay
                ?: anchor?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay() }
        }
        val mealSlot = if (isCampusMeal) declared ?: window?.slot
            ?: MealIdentity.mealSlot(null, null, resolvedAction.pickupAtEpochMillis, zone) else null
        val configuredRules = if (isCampusMeal) {
            profile.merchant.bookingWindowRules.filter { it.isConfigured }
        } else {
            emptyList()
        }
        // 补充消息只提交本次明确给出的字段，避免把默认值或历史时刻写成本场变更。
        val updating = action.type == HostedActionType.MERGE_UPDATE
        val matchedRule = mealSlot?.let { slot -> configuredRules.firstOrNull { it.slot == slot } }
        val recentSameSlot = if (!updating && isCampusMeal && mealSlot != null) {
            groupBuyRepository.listRecentConfirmedByMerchantAndSlot(profile.merchant.id, mealSlot, 3)
        } else {
            emptyList()
        }
        val rawActionPointId = action.pickupPointId?.trim()?.takeIf { it.isNotEmpty() }
        val validatedPickupPointId = rawActionPointId?.takeIf { id -> allPoints.any { it.id == id } }
        val explicitPointIds = when {
            validatedPickupPointId != null -> listOf(validatedPickupPointId)
            allPoints.isNotEmpty() -> {
                val pointMatcher = PickupPointMatcher()
                listOfNotNull(
                    rawActionPointId,
                    action.pickupPointRaw?.takeIf { it.isNotBlank() },
                    rawText.takeIf { it.isNotBlank() },
                )
                    .asSequence()
                    .map { candidate -> pointMatcher.match(candidate, allPoints).map { it.point.id }.distinct() }
                    .firstOrNull { it.isNotEmpty() }
                    .orEmpty()
            }
            else -> emptyList()
        }
        val autofill = GroupBuyAutofillResolver.resolve(
            explicitPickupAt = resolvedAction.pickupAtEpochMillis,
            explicitPointIds = explicitPointIds,
            cutoffAtEpochMillis = resolvedAction.cutoffAtEpochMillis,
            mealDateEpochDay = if (isCampusMeal) mealDate else null,
            matchedRule = matchedRule.takeUnless { updating },
            effectiveDefaultPointIds = if (updating) emptyList() else effectiveDefaultPointIds,
            recentConfirmedSameSlot = if (isCampusMeal) recentSameSlot else emptyList(),
            zoneId = zone,
            mealSlot = mealSlot,
        )
        val rawSummary = action.summary?.takeIf { it.isNotBlank() }
            ?: if (updating) "" else rawText.lineSequence().firstOrNull().orEmpty()
        // 不再往摘要正文拼接「AI 推测·待核实：」前缀，界面以独立轻量徽章展示。
        val summary = sanitizeHostedSummary(rawSummary)
        val opening = resolvedAction.openAtEpochMillis?.let { proposed ->
            val local = Instant.ofEpochMilli(proposed).atZone(zone)
            val copiedWindow = proposed > receivedAt && configuredRules.any { rule ->
                rule.slot == mealSlot && rule.openMinuteOfDay == local.hour * 60 + local.minute &&
                    BookingWindowResolver.resolve(proposed, zone, listOf(rule))?.mealDateEpochDay == mealDate
            }
            if (copiedWindow && com.campuseats.parser.GroupBuyTimeParser.parse(rawText, clock).none { slot ->
                    slot.openMinuteOfDay?.let { slot.millis(zone, it) > receivedAt } == true
                }
            ) receivedAt else proposed
        }
        return GroupBuyActivityDraft(
            id = action.targetActivityId,
            merchantId = profile.merchant.id,
            activityMode = mode,
            channelEntryId = profile.preferredChannel?.id,
            openAtEpochMillis = opening?.takeIf { it <= (resolvedAction.cutoffAtEpochMillis ?: resolvedAction.pickupAtEpochMillis ?: Long.MAX_VALUE) },
            cutoffAtEpochMillis = resolvedAction.cutoffAtEpochMillis,
            cutoffIsEstimated = false,
            pickupAtEpochMillis = if (isCampusMeal) autofill.pickupAtEpochMillis else resolvedAction.pickupAtEpochMillis,
            deliveryStartEpochMillis = action.deliveryStartEpochMillis,
            deliveryEndEpochMillis = action.deliveryEndEpochMillis,
            summary = summary,
            pickupPointId = validatedPickupPointId ?: autofill.providedPickupPointIds.firstOrNull(),
            pickupPointRaw = action.pickupPointRaw,
            providedPickupPointIds = autofill.providedPickupPointIds,
            timeSource = TimeSource.AI,
            mealDateEpochDay = mealDate,
            mealSlot = mealSlot,
            mealDateResolved = resolvedAction.openAtEpochMillis != null,
            mealSlotResolved = mealSlot != null,
            bookingKey = if (isCampusMeal) BookingIdentityKey.fromText(rawText) else {
                BookingIdentityKey.onlineRelay(rawText, receivedDay(receivedAt))
            },
            bookingState = if (action.openingIntentUncertain) BookingState.UNCERTAIN_INTENT else BookingState.UNKNOWN,
            pendingVerification = action.openingIntentUncertain || unresolvedDateConflict || verificationPending ||
                (isCampusMeal && resolvedAction.pickupAtEpochMillis != null && autofill.pickupAtEpochMillis == null),
            autoCaptured = true,
        )
    }

    /** 命中开团词的可解释线索：命中词 + 来源词表（全局 / 本群）。 */
    private fun hitClue(hit: KeywordHit?): String =
        if (hit == null) "" else "；命中开团词“${hit.keyword}”(${hit.origin.displayName})"

    private data class ResolvedScope(
        val dateEpochDay: Long?,
        val mealSlot: CampusMealSlot?,
        val bookingKey: String?,
    )

    /**
     * 倒计时 / 停接消息的场次定位：正文明确日期 / 餐段优先；缺失时用商家预订窗口推断；
     * 仍不足则保留待确认线索，不静默猜测。线上团购无餐段与用餐日归场，只按商家 + 接龙标识定位。
     */
    private fun resolveScope(result: L1ParseResult, merchant: com.campuseats.storage.Merchant, text: String): ResolvedScope {
        if (!merchant.supplyMode.supportsMealSlot) {
            // 线上团购既有的接龙标识优先；带明确日期的接龙 / 停接句沿用同一日期归场键，
            // 否则同商家多场并存时无法唯一定位，停接只能落到普通待核实线索。
            val relayKey = BookingIdentityKey.onlineRelay(text, clock.today())
                ?: explicitOnlineSessionDates(result.slots).singleOrNull()
                    ?.let { BookingIdentityKey.forRelayDate(LocalDate.ofEpochDay(it)) }
            return ResolvedScope(null, null, relayKey)
        }
        val slot = result.slots.firstOrNull()
        val inferred = BookingWindowResolver.resolve(
            clock.nowEpochMillis(),
            clock.zoneId(),
            merchant.bookingWindowRules,
        )
        val date = when {
            slot?.hasExplicitDate == true -> slot.dateEpochDay
            else -> slot?.dateEpochDay ?: inferred?.mealDateEpochDay
        }
        val mealSlot = slot?.bucket?.toMealSlot() ?: inferred?.slot
        return ResolvedScope(date, mealSlot, BookingIdentityKey.fromText(text))
    }

    /** 停接场次定位结论：唯一定位到一场可关闭活动，或给出不可唯一定位的原因。 */
    private sealed interface StopClosureDecision {
        data class Located(val activity: GroupBuyActivity) : StopClosureDecision
        data class NotLocated(val reason: StopClosureLocatability) : StopClosureDecision
    }

    /**
     * 明确停接联动：唯一未结束活动才关闭并同步提醒；来源未绑定 / 场次身份残缺 / 多场并存 /
     * 无可关闭活动时只落待核实线索，不新建活动、不改人工开团 / 截单 / 取餐时间。
     */
    private suspend fun handleStopClosure(
        text: String,
        source: CaptureLeadSource,
        imageUri: String?,
        match: MerchantMatch?,
        allMerchants: List<MerchantProfile>,
        result: L1ParseResult,
        evidence: OpenEvidence,
    ): GroupBuyCaptureOutcome {
        val decision = evaluateStopClosure(result, evidence, match, text)
        if (decision is StopClosureDecision.Located) {
            val closed = groupBuyRepository.autoCloseActivity(decision.activity.id)
            if (closed != null) {
                // 关单后立即撤回这些活动尚未触发的闹钟，并删除已同步的日历事件。
                dismissalPort.dismissActivity(closed.id)
                return GroupBuyCaptureOutcome.ClosedExisting(listOf(closed))
            }
        }
        val reason = (decision as? StopClosureDecision.NotLocated)?.reason
            ?: StopClosureLocatability.NO_MATCHING_ACTIVITY
        val stopLead = persistLead(
            text, result.candidateMerchantName, source, imageUri, match, allMerchants, result.slots,
            result.matchedHit,
        )
        return GroupBuyCaptureOutcome.LeadCreated(
            lead = stopLead,
            reason = "停接线索：${reason.confirmationHint}；${evidence.describe()}",
            silent = match == null || !match.autoPromotable,
            reasonCode = reason,
            hit = result.matchedHit,
        )
    }

    private suspend fun evaluateStopClosure(
        result: L1ParseResult,
        evidence: OpenEvidence,
        match: MerchantMatch?,
        text: String,
    ): StopClosureDecision {
        // 仅 ① 渠道精确绑定 / ② 名称别名两级可参与停接关单；③ 模糊命中与未归属只落线索，绝不自动关单。
        if (match == null || !match.autoPromotable) {
            return StopClosureDecision.NotLocated(StopClosureLocatability.SOURCE_NOT_BOUND)
        }
        val scope = resolveScope(result, match.profile.merchant, text)
        val targets = groupBuyRepository.locateOpenActivities(
            match.profile.merchant.id,
            scope.dateEpochDay,
            scope.mealSlot,
            scope.bookingKey,
        )
        // 同作用域多场并存：不能静默选一场关闭，其他场次与独立接龙保留原状态。
        if (targets.size > 1) {
            return StopClosureDecision.NotLocated(StopClosureLocatability.MULTIPLE_MATCHING_ACTIVITIES)
        }
        // 线上团购不按用餐日 / 餐段归场，日期或餐段单侧缺失不构成身份残缺。
        val campusMeal = match.profile.merchant.supplyMode.supportsMealSlot
        val identityReason = when {
            !campusMeal -> null
            result.explicitDate && !evidence.mealBucket -> StopClosureLocatability.DATE_ONLY_NO_MEAL_SLOT
            !result.explicitDate && evidence.mealBucket -> StopClosureLocatability.MEAL_SLOT_ONLY_NO_DATE
            !result.explicitDate && !evidence.mealBucket -> StopClosureLocatability.NO_SLOT_IDENTITY
            else -> null
        }
        // 日期 / 餐段只给一端时不自动归场；两者都缺沿用商家预订窗口推断的定位基线。
        if (identityReason == StopClosureLocatability.DATE_ONLY_NO_MEAL_SLOT ||
            identityReason == StopClosureLocatability.MEAL_SLOT_ONLY_NO_DATE
        ) {
            return StopClosureDecision.NotLocated(identityReason)
        }
        return if (targets.size == 1) {
            StopClosureDecision.Located(targets.first())
        } else {
            StopClosureDecision.NotLocated(identityReason ?: StopClosureLocatability.NO_MATCHING_ACTIVITY)
        }
    }

    private suspend fun handleCountdownCutoff(
        text: String,
        source: CaptureLeadSource,
        imageUri: String?,
        match: MerchantMatch?,
        allMerchants: List<MerchantProfile>,
        result: L1ParseResult,
        sourceKey: String?,
    ): GroupBuyCaptureOutcome {
        if (match == null || !match.autoPromotable) {
            val lead = persistLead(
                text, result.candidateMerchantName, source, imageUri, match, allMerchants, result.slots,
                result.matchedHit,
            )
            return GroupBuyCaptureOutcome.LeadCreated(
                lead = lead,
                reason = "截单倒计时：未绑定到可自动处理的商家",
                silent = true,
                hit = result.matchedHit,
            )
        }
        val merchant = match.profile.merchant
        val scope = resolveScope(result, merchant, text)
        val candidates = groupBuyRepository.locateOpenActivities(
            merchant.id, scope.dateEpochDay, scope.mealSlot, scope.bookingKey,
        )
        if (candidates.size != 1) {
            val lead = persistLead(
                text, result.candidateMerchantName, source, imageUri, match, allMerchants, result.slots,
                result.matchedHit,
            )
            return GroupBuyCaptureOutcome.LeadCreated(
                lead = lead,
                reason = "截单倒计时：场次待确认，其他场次保留原状态",
                silent = false,
                hit = result.matchedHit,
            )
        }
        val target = candidates.first()
        val minutes = result.countdownCutoffMinutes ?: 0
        val cutoffAt = clock.nowEpochMillis() + minutes.coerceAtLeast(0) * 60_000L
        val updated = groupBuyRepository.applyCountdownCutoff(target.id, cutoffAt)
        if (updated == null) {
            val lead = persistLead(
                text, result.candidateMerchantName, source, imageUri, match, allMerchants, result.slots,
                result.matchedHit,
            )
            return GroupBuyCaptureOutcome.LeadCreated(
                lead = lead,
                reason = "人工确认场次：倒计时不覆盖截单时间",
                silent = true,
                hit = result.matchedHit,
            )
        }
        notifyCutoffChanged(target, updated, merchant.name, sourceKey)
        return GroupBuyCaptureOutcome.CutoffUpdated(
            activity = updated,
            reason = "倒计时 ${minutes} 分钟截单；场次仍在接单",
        )
    }

    /**
     * 未来截单预告：唯一定位到进行中活动时补齐 / 更新 cutoffAt；人工锁定不覆盖；
     * 0 场 / 多场 / 受保护时落待核实开团活动并保留原文。全程不关闭活动、不取消提醒。
     */
    private suspend fun handleFutureCutoff(
        text: String,
        source: CaptureLeadSource,
        imageUri: String?,
        match: MerchantMatch?,
        allMerchants: List<MerchantProfile>,
        result: L1ParseResult,
        sourceKey: String?,
    ): GroupBuyCaptureOutcome {
        val futureCutoff = result.futureCutoff ?: return GroupBuyCaptureOutcome.Ignored
        if (match == null || !match.autoPromotable) {
            val lead = persistLead(
                text, result.candidateMerchantName, source, imageUri, match, allMerchants, result.slots,
                result.matchedHit,
            )
            return GroupBuyCaptureOutcome.LeadCreated(
                lead = lead,
                reason = "未来截单预告：未绑定到可自动处理的商家",
                silent = true,
                hit = result.matchedHit,
            )
        }
        val merchant = match.profile.merchant
        val scope = resolveScope(result, merchant, text)
        val candidates = groupBuyRepository.locateOpenActivities(
            merchant.id, scope.dateEpochDay, scope.mealSlot, scope.bookingKey,
        )
        if (candidates.size == 1) {
            val target = candidates.first()
            val updated = groupBuyRepository.applyCountdownCutoff(target.id, futureCutoff.atEpochMillis)
            if (updated != null) {
                notifyCutoffChanged(target, updated, merchant.name, sourceKey)
                return GroupBuyCaptureOutcome.CutoffUpdated(
                    activity = updated,
                    reason = "未来截单 ${formatHHmm(futureCutoff.atEpochMillis, clock.zoneId())}；场次仍在接单",
                )
            }
            // 人工锁定：不覆盖，落到待核实活动保留原文。
        }
        val draft = buildWatchDraft(
            match = match,
            slot = result.slots.firstOrNull(),
            rawText = text,
            watchId = null,
        ).copy(
            cutoffAtEpochMillis = futureCutoff.atEpochMillis,
            pendingVerification = true,
            timeSource = TimeSource.LOCAL_RULE,
        )
        // 0 场 / ≥2 场无法唯一定位，或人工锁定不覆盖：不并入既有进行中场次，
        // 单独落一条待核实活动保留原文，避免含糊预告被静默归并进错误场次。
        val activity = groupBuyRepository.upsert(draft.copy(autoCaptured = true, id = null))
        leadRepository.markAutoCaptured(activity)
        notifyAlert(
            sourceKey = sourceKey,
            newActivity = true,
            title = "截单预告 · ${merchant.name}",
            body = activity.summary.ifBlank { "截单时间待核实，保留原文" },
            activityId = activity.id,
        )
        return GroupBuyCaptureOutcome.AutoPromoted(
            activities = listOf(activity),
            reason = "未来截单预告：场次待核实，保留原文",
            hit = result.matchedHit,
        )
    }

    private fun isOnlineSupply(match: MerchantMatch): Boolean =
        !match.profile.merchant.supplyMode.supportsMealSlot

    private fun MealSession.toMealSlot(): CampusMealSlot =
        if (this == MealSession.LUNCH) CampusMealSlot.LUNCH else CampusMealSlot.DINNER

    /** 仅「校园团餐 / 线上团购」形态可成场；常驻外卖、零售品牌只落线索。 */
    private fun supportsActivity(match: MerchantMatch): Boolean =
        match.profile.merchant.supplyMode.supportsGroupBuyActivity

    private fun activityReason(match: MerchantMatch, evidence: OpenEvidence): String = buildString {
        append("正文明确开订")
        val clues = mutableListOf<String>()
        evidence.openKeywordHit?.let { clues += "开团词“${it.keyword}”(${it.origin.displayName})" }
        if (evidence.atAll) clues += "@所有人"
        if (evidence.explicitDate) clues += "明确日期"
        if (evidence.specificTime) clues += "具体时刻"
        if (evidence.mealBucket) clues += "餐段线索"
        if (evidence.priceOrMenu) clues += "价格/菜单片段"
        if (clues.isNotEmpty()) append("；依据：" + clues.joinToString("、"))
        append("；归属商家：" + match.profile.merchant.name)
    }

    private suspend fun syncReminder(write: GroupBuyRepository.WatchCaptureWrite) {
        if (write.reminderChanged) activitySavedPort.onActivitySaved(write.activity.id)
    }

    private suspend fun notifyCutoffChanged(
        original: GroupBuyActivity,
        updated: GroupBuyActivity,
        merchantName: String,
        sourceKey: String?,
    ) {
        if (original.cutoffAtEpochMillis == updated.cutoffAtEpochMillis &&
            original.cutoffIsEstimated == updated.cutoffIsEstimated &&
            original.bookingState == updated.bookingState &&
            original.timeSource == updated.timeSource
        ) return
        activitySavedPort.onActivitySaved(updated.id)
        if (ActivityStageRules.derive(updated, clock.nowEpochMillis(), clock.zoneId()) != ActivityStage.BOOKABLE) return
        notifyAlert(
            sourceKey = sourceKey,
            title = "截单更新 · $merchantName",
            body = updated.summary.ifBlank { "已更新截单时间，场次仍在接单" },
            activityId = updated.id,
        )
    }

    private suspend fun notifyAlert(
        sourceKey: String?,
        title: String,
        body: String,
        activityId: String?,
        newActivity: Boolean = false,
    ) {
        if (newActivity && coroutineContext[ManagedOpenReminder] != null) return
        if (!alertsEnabled()) return
        val key = sourceKey?.takeIf { it.isNotBlank() } ?: DEFAULT_ALERT_KEY
        val now = clock.nowEpochMillis()
        val last = lastAlertAtBySource[key]
        if (last != null && now - last < ALERT_COOLDOWN_MILLIS) return
        lastAlertAtBySource[key] = now
        alerts.show(CaptureAlert(title = title, body = body, sourceKey = key, activityId = activityId))
    }

    /**
     * 已绑定发团来源自动建活动的时间填充：
     * - 校园团餐：消息没写时刻时沿用同场次最近一次历史活动的开团 / 截单 / 取餐时刻并标「参考上次」；
     *   同场次无历史则不跨场次套用另一场的时间，按当前时刻建活动，取餐 / 截单留空，界面以群通知为准；
     * - 线上团购 / 常驻外卖：不填取餐时刻，缺截单时留空，界面以群通知为准；
     * - 全新商家无历史：按当前时刻已开团创建。
     */
    private suspend fun buildWatchDraft(
        match: MerchantMatch,
        slot: ParsedSlot?,
        rawText: String,
        signalFallback: Boolean = false,
        watchId: String? = null,
    ): GroupBuyActivityDraft {
        val zone = clock.zoneId()
        val merchant = match.profile.merchant
        val mode = GroupBuyActivityMode.fromSupplyMode(merchant.supplyMode)
        val isCampusMeal = mode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL
        val explicitTextSlot = if (isCampusMeal) {
            declaredMeal(slot?.rawText.orEmpty()) ?: declaredMeal(rawText)
        } else null
        // 未写明日期时，前晚开订并截单的窗口也按次日归场。
        val rawWindowMatch = if (isCampusMeal && merchant.bookingWindowRules.isNotEmpty()) {
            BookingWindowResolver.resolve(clock.nowEpochMillis(), zone, merchant.bookingWindowRules)
        } else null
        val windowMatch = rawWindowMatch?.takeIf {
            explicitTextSlot == null || it.slot == explicitTextSlot
        }
        val today = slot?.takeIf { it.hasExplicitDate }?.dateEpochDay ?: windowMatch?.mealDateEpochDay ?: slot?.dateEpochDay ?: clock.today().toEpochDay()
        val reuse = slot == null ||
            (slot.openMinuteOfDay == null && slot.cutoffMinuteOfDay == null && slot.pickupMinuteOfDay == null)

        val rawMealSlot = if (isCampusMeal) {
            explicitTextSlot
                ?: windowMatch?.slot
                ?: MealIdentity.pickupSlot(slot?.pickupMinuteOfDay)
                ?: inferMissingMealSlotFromRules(
                    nowMillis = clock.nowEpochMillis(),
                    zone = zone,
                    targetEpochDay = today,
                    rules = merchant.bookingWindowRules,
                )
        } else null
        val matchedRule = merchant.bookingWindowRules.singleOrNull { it.isConfigured && it.slot == rawMealSlot }
        val matchedBookingRule = matchedRule?.takeIf {
            slot?.openMinuteOfDay == null && slot?.cutoffMinuteOfDay == null
        }
        val inferredMealSlot = matchedRule?.slot ?: rawMealSlot
        val recentConfirmedSameSlot = if (isCampusMeal && inferredMealSlot != null) {
            groupBuyRepository.listRecentConfirmedByMerchantAndSlot(merchant.id, inferredMealSlot, 3)
        } else {
            emptyList()
        }

        fun minuteOf(millis: Long?): Int? = millis?.let {
            java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalTime().let { time -> time.hour * 60 + time.minute }
        }
        fun at(minute: Int?, daysBefore: Int = 0): Long? = minute?.let {
            java.time.LocalDate.ofEpochDay(today).minusDays(daysBefore.toLong())
                .atTime((it / 60).coerceIn(0, 23), (it % 60).coerceIn(0, 59))
                .atZone(zone).toInstant().toEpochMilli()
        }

        // 收到明确开团通知且原文无未来开订时刻时，开订时刻取收到当下（立即进入可订中），
        // 不再照抄上次开订时刻拖成未来的「待开订」。
        val explicitParsedOpenAt = at(slot?.openMinuteOfDay, slot?.openDayOffset ?: 0)
        val provisionalOpenAt = explicitParsedOpenAt ?: clock.nowEpochMillis()
        val explicitPickupAt = if (isCampusMeal) at(slot?.pickupMinuteOfDay) else null
        val ruleCutoffAt = matchedBookingRule?.let { at(it.cutoffMinuteOfDay, it.cutoffDayOffset) }?.takeIf { cutoff ->
            cutoff > provisionalOpenAt && (explicitPickupAt == null || cutoff <= explicitPickupAt)
        }
        val reusedCutoff = if (reuse) recentConfirmedSameSlot.firstNotNullOfOrNull { history ->
            at(minuteOf(history.cutoffAtEpochMillis))?.takeIf { it > provisionalOpenAt }
        } else null
        val explicitOrRuleCutoffAt = at(slot?.cutoffMinuteOfDay, slot?.cutoffDayOffset ?: 0)
            ?: ruleCutoffAt
            ?: reusedCutoff

        val allPoints = pickupPoints?.listAll().orEmpty()
        val explicitPointIds = if (allPoints.isNotEmpty()) {
            PickupPointMatcher().match(rawText, allPoints).map { it.point.id }.distinct()
        } else {
            emptyList()
        }
        val effectiveDefaultPointIds = when {
            watchId != null && watchSources != null ->
                watchSources.listSupportedPointIds(watchId).ifEmpty { merchant.defaultPickupPointIds }
            watchSources != null -> {
                val sources = watchSources.listForMerchant(merchant.id)
                if (sources.isEmpty()) {
                    merchant.defaultPickupPointIds
                } else {
                    sources.flatMap { it.pickupPointIds.ifEmpty { merchant.defaultPickupPointIds } }.distinct()
                }
            }
            else -> merchant.defaultPickupPointIds
        }

        val autofill = GroupBuyAutofillResolver.resolve(
            explicitPickupAt = explicitPickupAt,
            explicitPointIds = explicitPointIds,
            cutoffAtEpochMillis = explicitOrRuleCutoffAt,
            mealDateEpochDay = today,
            matchedRule = matchedRule,
            effectiveDefaultPointIds = effectiveDefaultPointIds,
            recentConfirmedSameSlot = if (isCampusMeal) recentConfirmedSameSlot else emptyList(),
            zoneId = zone,
            mealSlot = inferredMealSlot,
        )
        val pickupAt = if (isCampusMeal) autofill.pickupAtEpochMillis else explicitPickupAt
        val estimatedCutoff = if (isCampusMeal && slot?.deliveryStartMinute == null && explicitOrRuleCutoffAt == null && pickupAt != null) {
            (pickupAt - ESTIMATED_CUTOFF_LEAD_MILLIS).takeIf { it > provisionalOpenAt }
        } else null
        val cutoffAt = explicitOrRuleCutoffAt ?: estimatedCutoff

        // 迟到的已截单通知不拿当前时刻充当开订时刻，避免产生 openAt > cutoffAt 倒挂。
        val ruleOpenAt = matchedRule?.openMinuteOfDay?.let { openMin ->
            val explicitOffset = matchedRule.openDayOffset.coerceAtLeast(0)
            val offset = if (explicitOffset > 0) {
                explicitOffset
            } else if (matchedRule.cutoffMinuteOfDay != null && openMin > matchedRule.cutoffMinuteOfDay) {
                1
            } else {
                0
            }
            LocalDate.ofEpochDay(today).minusDays(offset.toLong())
                .atTime((openMin / 60).coerceIn(0, 23), (openMin % 60).coerceIn(0, 59))
                .atZone(zone).toInstant().toEpochMilli()
        }
        val openAt = when {
            cutoffAt != null && cutoffAt <= clock.nowEpochMillis() ->
                explicitParsedOpenAt?.takeIf { it <= cutoffAt }
                    ?: ruleOpenAt?.takeIf { it <= cutoffAt }
            cutoffAt != null && provisionalOpenAt > cutoffAt ->
                ruleOpenAt?.takeIf { it <= cutoffAt }
            pickupAt != null && provisionalOpenAt > pickupAt -> null
            else -> provisionalOpenAt
        }

        val cutoffFromHistory = explicitOrRuleCutoffAt != null &&
            slot?.cutoffMinuteOfDay == null &&
            ruleCutoffAt == null &&
            reuse &&
            reusedCutoff != null
        val rulePickupCandidate = matchedRule?.pickupMinuteOfDay?.let { at(it) }?.takeIf { candidate ->
            explicitOrRuleCutoffAt == null || candidate >= explicitOrRuleCutoffAt
        }
        val pickupFromHistory = isCampusMeal &&
            explicitPickupAt == null &&
            rulePickupCandidate == null &&
            pickupAt != null
        val usedHistory = cutoffFromHistory || pickupFromHistory
        val summary = buildString {
            append(rawText.lineSequence().firstOrNull().orEmpty())
            if (usedHistory) append("（参考上次）")
            if (slot?.pickupNeedsReview == true || explicitPickupAt != null && pickupAt == null) {
                append("（取餐时间与餐段冲突，请核实）")
            }
        }

        val cutoffEstimated = explicitOrRuleCutoffAt == null && cutoffAt != null
        val source = when {
            cutoffEstimated -> TimeSource.ESTIMATE
            usedHistory -> TimeSource.HISTORY
            else -> TimeSource.LOCAL_RULE
        }
        // 日期 / 餐段只采信正文证据：商家预订窗口是供给能力，不能补缺并据此新建场次；
        // 开关层兜底：连日期都推不出时落「今日 + 待补时间」，同日同商家只保留一条，
        // 后续闲聊经同一 upsert 合并更新；日期仍为派生值，不提供日期编辑入口。
        val fallbackDateEpochDay = if (signalFallback && slot?.dateEpochDay == null) {
            clock.today().toEpochDay()
        } else {
            null
        }
        val resolvedDate = slot?.takeIf { it.hasExplicitDate }?.dateEpochDay ?: windowMatch?.mealDateEpochDay ?: slot?.dateEpochDay ?: fallbackDateEpochDay
        return GroupBuyActivityDraft(
            merchantId = merchant.id,
            activityMode = mode,
            channelEntryId = match.profile.preferredChannel?.id,
            openAtEpochMillis = openAt,
            cutoffAtEpochMillis = cutoffAt,
            cutoffIsEstimated = cutoffEstimated || cutoffFromHistory,
            pickupAtEpochMillis = pickupAt,
            deliveryStartEpochMillis = at(slot?.deliveryStartMinute),
            deliveryEndEpochMillis = at(slot?.deliveryEndMinute) ?: pickupAt.takeIf { slot?.deliveryStartMinute != null },
            summary = summary,
            pickupPointId = autofill.providedPickupPointIds.firstOrNull(),
            providedPickupPointIds = autofill.providedPickupPointIds,
            timeSource = source,
            // 线上团购：取餐时刻与餐段恒空，日期只作分组 / 去重键，不是「用餐日期」语义。
            mealDateEpochDay = resolvedDate,
            mealSlot = inferredMealSlot,
            mealDateResolved = slot?.hasExplicitDate == true || windowMatch != null,
            mealSlotResolved = inferredMealSlot != null,
            bookingKey = BookingIdentityKey.fromText(rawText),
        )
    }

    private suspend fun persistLead(
        text: String,
        candidateName: String?,
        source: CaptureLeadSource,
        imageUri: String?,
        match: MerchantMatch?,
        allMerchants: List<MerchantProfile>,
        slots: List<ParsedSlot>,
        hit: KeywordHit?,
        leadMatch: MerchantMatch? = match,
    ): CaptureLead {
        val boundMerchantId = leadMatch?.profile?.merchant?.id?.takeIf { leadMatch.autoPromotable }
        val fuzzyIds = buildList {
            leadMatch?.takeIf { it.tier == MerchantMatchTier.FUZZY }?.let { add(it.profile.merchant.id) }
            addAll(matcher.fuzzyCandidates(candidateName, allMerchants).map { it.merchant.id })
        }.distinct()
        return leadRepository.createLead(
            source = source,
            rawText = text,
            imageUri = imageUri,
            merchantId = boundMerchantId,
            candidateMerchantName = leadMatch?.profile?.merchant?.name ?: candidateName,
            matchTier = leadMatch?.tier,
            candidateMerchantIds = fuzzyIds,
            slots = slots.map { it.toLeadSlot() },
            hitKeyword = hit?.keyword,
            hitOrigin = hit?.origin?.name,
            hitCategory = hit?.category?.name,
        )
    }

    // 单餐公告可在前一天开订、截单。多场或多个同类时刻仍走原分组。
    private fun singleMealSlot(slots: List<ParsedSlot>): ParsedSlot? {
        val header = slots.filter { declaredMeal(it.rawText) != null }.distinctBy { it.dateEpochDay }.singleOrNull()
            ?: return null
        val opens = slots.filter { it.openMinuteOfDay != null }
        val cutoffs = slots.filter { it.cutoffMinuteOfDay != null }
        val pickups = slots.filter { it.pickupMinuteOfDay != null }
        if (opens.size > 1 || cutoffs.size > 1 || pickups.size > 1) return null
        val pickup = pickups.singleOrNull()
        val day = pickup?.takeIf { it.hasExplicitDate }?.dateEpochDay ?: header.dateEpochDay
        if (header.hasExplicitDate && header.dateEpochDay != day) return null
        val open = opens.singleOrNull()
        val cutoff = cutoffs.singleOrNull()
        val openDay = open?.dateEpochDay ?: day
        val cutoffDay = cutoff?.takeIf { it.hasExplicitDate }?.dateEpochDay ?: openDay
        return header.copy(
            dateEpochDay = day,
            openMinuteOfDay = open?.openMinuteOfDay,
            cutoffMinuteOfDay = cutoff?.cutoffMinuteOfDay,
            pickupMinuteOfDay = pickup?.pickupMinuteOfDay,
            deliveryStartMinute = pickup?.deliveryStartMinute,
            openDayOffset = (day - openDay).toInt(),
            cutoffDayOffset = (day - cutoffDay).toInt(),
            hasExplicitDate = header.hasExplicitDate || pickup?.hasExplicitDate == true,
            hasSpecificTime = slots.any { it.hasSpecificTime },
            pickupNeedsReview = slots.any { it.pickupNeedsReview },
        )
    }

    /**
     * 线上团购明确日期的独立接龙 / 停接只认开团、接龙、取餐等场次锚点日期，
     * 不把仅用于截单的另行日期当成一场新接龙（「12月14日开团，今晚12点截单」仍是一场）。
     */
    private fun explicitOnlineSessionDates(slots: List<ParsedSlot>): Set<Long> =
        slots.filter { slot ->
            slot.hasExplicitDate && (
                slot.openMinuteOfDay != null ||
                    slot.pickupMinuteOfDay != null ||
                    slot.cutoffMinuteOfDay == null
                )
        }.map { it.dateEpochDay }.toSet()

    private suspend fun watchDrafts(
        match: MerchantMatch,
        slots: List<ParsedSlot>,
        rawText: String,
        signalFallback: Boolean,
        watchId: String? = null,
    ): List<GroupBuyActivityDraft> {
        if (slots.isEmpty()) {
            return listOf(buildWatchDraft(match, null, rawText, signalFallback, watchId))
        }
        // A single delivery announcement may span several clauses (header, cutoff and pickup).
        // Do not manufacture sessions from the inferred time buckets of those clauses.
        if (Regex("(?:周|星期)[一二三四五六日天]\\s*(?:配送|派送|自提|送达)").containsMatchIn(rawText) &&
            slots.map { it.dateEpochDay }.distinct().size == 1 &&
            slots.mapNotNull { declaredMeal(it.rawText) }.distinct().size <= 1 &&
            slots.mapNotNull { it.pickupMinuteOfDay }.distinct().size <= 1 &&
            slots.mapNotNull { it.openMinuteOfDay }.distinct().size <= 1
        ) return listOf(buildWatchDraft(match, representativeSlot(slots), rawText, signalFallback, watchId))
        if (!isOnlineSupply(match) && declaredMeal(rawText) != null) {
            singleMealSlot(slots)?.let { meal ->
                return listOf(buildWatchDraft(match, meal, rawText, signalFallback, watchId))
            }
        }
        val online = isOnlineSupply(match)
        // 线上团购明确日期的独立接龙必须持日期归场键：否则商家已有多场活跃活动时会被
        // 无标识补充保护阻断，或反过来被任意并入第一场。只收开团 / 接龙 / 取餐等场次锚点日期，
        // 不把仅用于截单的另行日期当成新接龙（「12月14日开团，今晚12点截单」仍是一场）。
        val explicitSessionDates = if (online) {
            explicitOnlineSessionDates(slots)
        } else {
            emptySet()
        }
        val singleSessionDate = explicitSessionDates.singleOrNull()
        return groupSlots(match, slots)
            .map { group ->
                val draft = buildWatchDraft(match, representativeSlot(group), rawText, signalFallback, watchId)
                val keyDate = draft.mealDateEpochDay?.takeIf { it in explicitSessionDates } ?: singleSessionDate
                if (online && draft.bookingKey.isNullOrBlank() && keyDate != null) {
                    draft.copy(bookingKey = BookingIdentityKey.forRelayDate(LocalDate.ofEpochDay(keyDate)))
                } else {
                    draft
                }
            }
    }

    /**
     * 场次分组键：校园团餐按「日期 + 餐段」；线上团购只按日期（餐段恒空，不参与分组）。
     * 同组内的多个候选留给仓储合并补缺与截单取最早。
     */
    private fun groupSlots(
        match: MerchantMatch,
        slots: List<ParsedSlot>,
    ): List<List<ParsedSlot>> {
        val online = isOnlineSupply(match)
        return slots.groupBy { slot ->
            if (online) slot.dateEpochDay else slot.dateEpochDay to slot.bucket.name
        }.values.toList()
    }

    /** 合并同组候选：时刻补缺，截单取最早；餐段取首个非全天桶。 */
    private fun representativeSlot(group: List<ParsedSlot>): ParsedSlot {
        if (group.size == 1) return group.first()
        val openMinute = group.mapNotNull { it.openMinuteOfDay }.firstOrNull()
        val cutoffMinute = group.mapNotNull { it.cutoffMinuteOfDay }.minOrNull()
        val delivery = group.firstOrNull { it.deliveryStartMinute != null && it.pickupMinuteOfDay != null }
        val pickupMinute = group.firstOrNull { it.deliveryStartMinute == null && it.pickupMinuteOfDay != null }
            ?.pickupMinuteOfDay ?: delivery?.pickupMinuteOfDay
        val bucket = group.firstOrNull { it.bucket != TimeBucket.ALL_DAY }?.bucket ?: group.first().bucket
        return group.first().copy(
            openMinuteOfDay = openMinute,
            cutoffMinuteOfDay = cutoffMinute,
            pickupMinuteOfDay = pickupMinute,
            deliveryStartMinute = delivery?.deliveryStartMinute,
            deliveryEndMinute = delivery?.pickupMinuteOfDay,
            bucket = bucket,
            hasExplicitDate = group.any { it.hasExplicitDate },
            hasSpecificTime = group.any { it.hasSpecificTime },
        )
    }

    private fun activitySummary(activities: List<GroupBuyActivity>): String {
        if (activities.size == 1) {
            return activities.first().summary.ifBlank { "已创建今日开团活动，点开看时间与截单" }
        }
        return "已登记 ${activities.size} 场开团，点开核对时间与截单"
    }

    /** 待开团预告场次：日期在未来，或同日但开订时刻仍在当前之后。 */
    private fun futurePreviewSlot(slots: List<ParsedSlot>): ParsedSlot? {
        val todayEpochDay = clock.today().toEpochDay()
        return slots.firstOrNull { slot ->
            slot.dateEpochDay > todayEpochDay || run {
                val openMillis = slot.openMinuteOfDay?.let { slot.millis(clock.zoneId(), it) }
                openMillis != null && openMillis > clock.nowEpochMillis()
            }
        }
    }

    private fun buildPreviewDraft(
        match: MerchantMatch,
        slot: ParsedSlot,
        rawText: String,
    ): GroupBuyActivityDraft {
        // 预告正文不一定带「开团 / 下单」动作词：时刻槽位可能被误归到取餐，回退取任一已解析分钟。
        val openMinute = slot.openMinuteOfDay ?: slot.pickupMinuteOfDay ?: slot.cutoffMinuteOfDay
        val openAt = openMinute?.let { slot.millis(clock.zoneId(), it) }
        return GroupBuyActivityDraft(
            merchantId = match.profile.merchant.id,
            activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
            channelEntryId = match.profile.preferredChannel?.id,
            openAtEpochMillis = openAt,
            summary = rawText.lineSequence().firstOrNull().orEmpty(),
            timeSource = TimeSource.LOCAL_RULE,
            mealDateEpochDay = slot.dateEpochDay,
            // 线上团购：餐段恒空；取餐时刻不写入、也不由开团时间反推。
            mealSlot = null,
            bookingState = BookingState.UNKNOWN,
            bookingKey = BookingIdentityKey.fromText(rawText),
        )
    }

    private fun previewReason(match: MerchantMatch, evidence: OpenEvidence): String {
        val clues = buildList {
            add("正式预告")
            if (evidence.explicitDate) add("明确场次日期")
            if (evidence.specificTime) add("明确开订时刻")
            if (evidence.priceOrMenu) add("选品 / 价格片段")
            if (evidence.mealBucket) add("餐段")
        }
        return "（${clues.joinToString("、")}）归属商家“${match.profile.merchant.name}”"
    }

    private fun ParsedSlot.millis(zone: java.time.ZoneId, minuteOfDay: Int): Long {
        val time = java.time.LocalTime.of((minuteOfDay / 60).coerceIn(0, 23), (minuteOfDay % 60).coerceIn(0, 59))
        return java.time.LocalDate.ofEpochDay(dateEpochDay).atTime(time).atZone(zone).toInstant().toEpochMilli()
    }

    /** 人工关联到商家时，把消息里的候选名记为别名（默认勾选记住别名）。 */
    suspend fun rememberAlias(merchantId: String, alias: String) {
        val cleaned = alias.trim()
        if (cleaned.isEmpty()) return
        val existing = merchants.observeMerchant(merchantId).first() ?: return
        if (existing.merchant.aliases.any { it.equals(cleaned, ignoreCase = true) }) return
        if (existing.merchant.name.equals(cleaned, ignoreCase = true)) return
        merchants.updateMerchant(
            com.campuseats.storage.MerchantDraft(
                id = existing.merchant.id,
                name = existing.merchant.name,
                aliases = existing.merchant.aliases + cleaned,
                supplyMode = existing.merchant.supplyMode,
                stance = existing.merchant.stance,
                noteUrl = existing.merchant.noteUrl,
                groupIds = existing.groups.map { it.id }.toSet(),
                channels = existing.channels.map { entry ->
                    ChannelEntryDraft(
                        id = entry.id,
                        platform = entry.platform,
                        label = entry.label,
                        rawTarget = entry.rawTarget,
                        isPreferred = entry.isPreferred,
                    )
                },
            )
        )
    }

    private fun inferMissingMealSlotFromRules(
        nowMillis: Long,
        zone: java.time.ZoneId,
        targetEpochDay: Long,
        rules: List<BookingWindowRule>,
    ): CampusMealSlot? {
        val configured = rules.filter { it.isConfigured }
        if (configured.isEmpty()) return null
        val receivedZdt = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val dayOffset = (targetEpochDay - receivedZdt.toLocalDate().toEpochDay()).toInt()
        val nowMinute = receivedZdt.hour * 60 + receivedZdt.minute
        val offsetMatches = configured.filter { rule ->
            val open = rule.openMinuteOfDay ?: return@filter false
            val cutoff = rule.cutoffMinuteOfDay ?: return@filter false
            val effectiveOffset = if (rule.openDayOffset > 0) rule.openDayOffset else if (open > cutoff) 1 else 0
            effectiveOffset == dayOffset
        }
        offsetMatches.map { it.slot }.distinct().singleOrNull()?.let { return it }
        val pool = offsetMatches.ifEmpty { configured }
        val best = pool.mapNotNull { rule ->
            val open = rule.openMinuteOfDay ?: return@mapNotNull null
            val distance = kotlin.math.abs(open - nowMinute).let { minOf(it, 1440 - it) }
            if (distance <= 90) rule to distance else null
        }
        if (best.isEmpty()) return null
        val minDistance = best.minOf { it.second }
        return best.filter { it.second == minDistance }.map { it.first.slot }.distinct().singleOrNull()
    }

    private companion object {
        private const val GROUPBUY_SYSTEM_PROMPT =
            "从团购 / 接龙 / 开团截图中提取商家名、开团时间、截单时间、取餐时间、商品与数量。" +
                "只输出可被本地解析器识别的纯文本；不要编造价格、时间或商家名。"

        const val ESTIMATED_CUTOFF_LEAD_MILLIS = 30 * 60_000L
        const val ALERT_COOLDOWN_MILLIS = 30_000L
        const val DEFAULT_ALERT_KEY = "capture"
        private val DATED_MEAL_CARD = Regex(
            """\[小程序]\s*(?:早|午|晚)餐团(?:\[表情]|\s)*(?:\d{1,2}月\d{1,2}日?|明天|今天|后天|周[一二三四五六日天])(?:[（(](?:周|星期)[一二三四五六日天][）)])?[~～!！\s]*$"""
        )
        val PRE_TRIGGER_ATTACHMENT_MARKERS = listOf("[小程序]", "[链接]", "[图片]", "小程序", "https://", "http://")
        private val NON_SUPPLEMENT = Regex("请问|[?？]|吗|能不能|可不可以|有没有|是不是|https?://")
        private val SUPPLEMENT_CUE = Regex(
            "配菜|菜品|菜单更新|菜式调整|主食更换|售罄|断货|卖完|估清|沽清|停售|加料|配料|口味调整"
        )
    }
}
