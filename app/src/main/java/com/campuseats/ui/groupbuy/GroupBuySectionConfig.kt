package com.campuseats.ui.groupbuy

import com.campuseats.capture.BookingWindowSuggestion
import com.campuseats.capture.IrregularSourceUpgradeHint
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.VisionDecision
import com.campuseats.order.OrderRecognitionService
import com.campuseats.parser.L2AssistOutcome
import com.campuseats.storage.CampusJoinUndoSnapshot
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.LeadSlotSelection
import com.campuseats.storage.MealSlot
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource

/**
 * 待核实线索与来源降噪相关配置，收拢参数以降低组合函数签名与 ART 寄存器压力。
 */
data class GroupBuyLeadSectionConfig(
    val onConvertLead: (CaptureLead, String?, List<LeadSlotSelection>, String?, Boolean, Boolean) -> Unit,
    val onRebindLead: (CaptureLead, String, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
    val onConfirmStopClosure: (CaptureLead, GroupBuyActivity) -> Unit = { _, _ -> },
    val onDiscardLead: (CaptureLead) -> Unit,
    val onDiscardLeads: (List<String>) -> Unit = {},
    val onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)? = null,
    val recentMerchantIds: List<String> = emptyList(),
    val onAssistLead: (CaptureLead) -> Unit = {},
    val leadL2Outcomes: Map<String, L2AssistOutcome> = emptyMap(),
    val leadL2Errors: Map<String, String> = emptyMap(),
    val leadL2NeedsConfig: Set<String> = emptySet(),
    val onOpenByokSettings: () -> Unit = {},
    val leadSourceNames: Map<String, String> = emptyMap(),
    val onIgnoreSource: (String) -> Unit = {},
    val discardCountsBySource: Map<String, Int> = emptyMap(),
    val onMuteGroup: (String) -> Unit = {},
    val onOpenKeywordLexicon: () -> Unit = {},
)

/**
 * 开团活动操作、提醒设置与升级建议相关配置。
 */
data class GroupBuyActivityActions(
    val onOpenActivity: (GroupBuyActivity) -> Unit,
    val onCreateActivity: () -> Unit,
    val onSetDisposition: (GroupBuyActivity, GroupBuyDisposition) -> Unit,
    val onConfirmReceipt: (GroupBuyActivity) -> Unit = {},
    val onCompleteCampus: (GroupBuyActivity) -> Unit = {},
    val onDeleteActivity: (GroupBuyActivity) -> Unit,
    val onFollow: (GroupBuyActivity, Boolean) -> Unit = { _, _ -> },
    val onSetReminder: (GroupBuyActivity, Int?, Long?) -> Unit = { _, _, _ -> },
    val onLaunchChannel: (GroupBuyActivity) -> Unit = {},
    val defaultLeadMinutes: Int = 10,
    val calendarSyncEnabled: Boolean = false,
    val onChangeDefaultLeadMinutes: (Int) -> Unit = {},
    val onToggleCalendarSync: (Boolean) -> Unit = {},
    val sourceNamesByMerchant: Map<String, List<String>> = emptyMap(),
    val windowSuggestion: BookingWindowSuggestion? = null,
    val onApplyWindowSuggestion: (BookingWindowSuggestion) -> Unit = {},
    val onDismissWindowSuggestion: () -> Unit = {},
    val upgradeHintForActivity: (GroupBuyActivity) -> IrregularSourceUpgradeHint? = { null },
    val onUpgradeSourceToAiHosted: (WatchSource) -> Unit = {},
    val onDismissUpgradeHint: (String) -> Unit = {},
    val onPickCampusMeal: (Long, MealSlot) -> Unit = { _, _ -> },
)

/**
 * 跟团订单、自提点记忆与快捷跟团反馈相关配置。
 */
data class GroupBuyOrderAndPickupConfig(
    val ordersByActivity: Map<String, List<GroupBuyOrder>> = emptyMap(),
    val defaultDestinationProvince: String? = null,
    val orderPhotoPort: MealPhotoPort? = null,
    val orderRecognition: OrderRecognitionService? = null,
    val orderAiConfigured: Boolean = false,
    val visionDecision: VisionDecision? = null,
    val onOpenAiSettings: () -> Unit = {},
    val onSaveOrder: (GroupBuyOrderDraft) -> Unit = {},
    val onSaveQuickOrder: (GroupBuyOrderDraft, String) -> Unit = { draft, _ -> onSaveOrder(draft) },
    val onDeleteOrder: (GroupBuyOrder) -> Unit = {},
    val onCheckInOrder: (GroupBuyActivity, GroupBuyOrder, String, Long) -> Unit = { _, _, _, _ -> },
    val todayEpochDay: Int = 0,
    val importedOrderIds: Set<String> = emptySet(),
    val onImportOrder: (GroupBuyActivity, GroupBuyOrder, List<PantryItemDraft>) -> Unit = { _, _, _ -> },
    val pickupPointsForMerchant: (String?) -> List<PickupPoint> = { emptyList() },
    val rememberedPickupPointIdForMerchant: (String?) -> String? = { null },
    val rememberedPickupPointIdForActivity: (GroupBuyActivity) -> String? = { rememberedPickupPointIdForMerchant(it.merchantId) },
    val onJoinCampus: (GroupBuyActivity?, String, String?, String?) -> Unit = { _, _, _, _ -> },
    val onUndoCampusJoin: ((CampusJoinUndoSnapshot) -> Unit)? = null,
    val quickFollowBarSlot: QuickFollowBarSlot? = null,
    val pickupPointName: (String?) -> String? = { null },
)

/**
 * 当前餐次备选与暂不考虑相关配置。
 */
data class GroupBuyMealCandidateConfig(
    val alternativeActivityIds: Set<String> = emptySet(),
    val dismissedActivityIds: Set<String> = emptySet(),
    val onAddAlternative: (GroupBuyActivity) -> Unit = {},
    val onDismissForMeal: (GroupBuyActivity) -> Unit = {},
    val onRestoreForMeal: (GroupBuyActivity) -> Unit = {},
)

/**
 * 空态引导状态与跳转回调配置。
 */
data class GroupBuyEmptyStateConfig(
    val hasEnabledWatchSource: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val hasReceivedNotification: Boolean = false,
    val onAddMerchant: () -> Unit = {},
    val onBindWatchSource: () -> Unit = {},
    val onRequestNotificationPermission: () -> Unit = {},
    val onOpenMessageHealth: () -> Unit = {},
    val onBrowseMerchants: () -> Unit = {},
)
