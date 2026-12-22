package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.recommend.BudgetVerdict
import com.campuseats.recommend.DailyRecommendationResult
import com.campuseats.recommend.LastAiRecommendation
import com.campuseats.recommend.RecommendedMerchant
import com.campuseats.recommend.RecommendationSource
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.TemporaryStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 首页「今天吃什么」状态协调器：持有当前推荐结果、上次成功手动 AI 回看快照、
 * 单次当下需求输入与加载态。本地翻牌与 AI 请求走不同 runner，失败 / 降级不覆盖回看快照。
 */
class DailyRecommendationCoordinator(
    private val runner: suspend (MealSlot?, String?, Boolean, Boolean) -> DailyRecommendationResult,
    private val localRunner: suspend (MealSlot?) -> DailyRecommendationResult,
    private val onDirty: () -> Unit,
    private val scope: CoroutineScope,
    private val slot: MealSlot?,
    private val recallSnapshot: suspend () -> LastAiRecommendation? = { null },
) {
    var result by mutableStateOf<DailyRecommendationResult?>(null)
    var lastAi by mutableStateOf<LastAiRecommendation?>(null)
    var oneShotInput by mutableStateOf("")
    var loading by mutableStateOf(false)

    /** AI 路径是否已配置且在线：决定底部换一批走 AI 刷新还是本地翻牌；由宿主装配时回填。 */
    var aiAvailable by mutableStateOf(true)

    private var request: kotlinx.coroutines.Job? = null

    private fun launchRequest(block: suspend () -> DailyRecommendationResult) {
        if (loading) return
        loading = true
        request = scope.launch {
            try {
                val next = block()
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                result = next
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext().isActive) loading = false
            }
        }
    }

    fun load(forceRefresh: Boolean = false) = launchRequest {
        runner(slot, oneShotInput.ifBlank { null }, forceRefresh, false)
    }

    fun refreshLocal() {
        request?.cancel()
        loading = false
        launchRequest { localRunner(slot) }
    }

    fun submitOneShot() = launchRequest { manualRequest() }

    fun refreshBatch() = launchRequest {
        if (aiAvailable) manualRequest() else localRunner(slot)
    }

    private suspend fun manualRequest(): DailyRecommendationResult {
        val next = runner(slot, oneShotInput.ifBlank { null }, true, true)
        if (next.source == RecommendationSource.AI) lastAi = recallSnapshot()
        return next
    }

    fun recallLastAi(snapshot: LastAiRecommendation?) {
        lastAi = snapshot
    }

    fun markDirty() = onDirty()
}

@Composable
fun rememberDailyRecommendationCoordinator(
    runner: suspend (MealSlot?, String?, Boolean, Boolean) -> DailyRecommendationResult,
    localRunner: suspend (MealSlot?) -> DailyRecommendationResult,
    onDirty: () -> Unit,
    slot: MealSlot?,
    recallSnapshot: suspend () -> LastAiRecommendation? = { null },
    scope: CoroutineScope = rememberCoroutineScope(),
): DailyRecommendationCoordinator = remember(runner, localRunner, onDirty, slot) {
    DailyRecommendationCoordinator(
        runner = runner,
        localRunner = localRunner,
        onDirty = onDirty,
        scope = scope,
        slot = slot,
        recallSnapshot = recallSnapshot,
    )
}

private val recallTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * AI 每日推荐区：单次当下需求输入、生效中临时状态只读胶囊、上次 AI 成功回看块、
 * 推荐卡槽位徽标 + 一到两句理由，以及降级时的一行克制提示。
 */
@Composable
fun DailyRecommendationSection(
    coordinator: DailyRecommendationCoordinator,
    activeStatuses: List<TemporaryStatus>,
    onOpenProfile: () -> Unit,
    onMerchantClick: (MerchantProfile) -> Unit,
    modifier: Modifier = Modifier,
    zoneId: ZoneId = ZoneId.systemDefault(),
    onEatPantry: (PantryItem) -> Unit = {},
    nowEpochMillis: Long = Long.MIN_VALUE,
    onOpenAiSettings: () -> Unit = {},
) {
    var historyExpanded by remember(coordinator) { mutableStateOf(false) }
    var pendingPantryEat by remember(coordinator) { mutableStateOf<PantryItem?>(null) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 280.dp || LocalDensity.current.fontScale > 1.25f
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "按长期偏好推荐，与翻牌独立",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("eat_ai_scope"),
                    )
                    TextButton(
                        onClick = onOpenProfile,
                        modifier = Modifier.testTag("eat_profile_shortcut"),
                    ) { Text("饮食偏好") }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "按长期偏好推荐，与翻牌独立",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("eat_ai_scope"),
                    )
                    TextButton(
                        onClick = onOpenProfile,
                        modifier = Modifier.testTag("eat_profile_shortcut"),
                    ) { Text("饮食偏好") }
                }
            }
        }

        if (activeStatuses.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                activeStatuses.forEach { status ->
                    FilterChip(
                        selected = false,
                        onClick = onOpenProfile,
                        label = { Text(status.label) },
                        modifier = Modifier.testTag("eat_status_chip_${status.id}"),
                    )
                }
            }
        }

        OutlinedTextField(
            value = coordinator.oneShotInput,
            onValueChange = { coordinator.oneShotInput = it },
            placeholder = { Text("这一顿想吃点什么，留空也可以") },
            singleLine = true,
            trailingIcon = {
                IconButton(
                    onClick = { coordinator.submitOneShot() },
                    enabled = !coordinator.loading,
                    modifier = Modifier.testTag("eat_oneshot_submit"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "提交单次需求")
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("eat_oneshot_input"),
        )

        coordinator.lastAi?.let { last ->
            TextButton(
                onClick = { historyExpanded = !historyExpanded },
                modifier = Modifier.testTag("eat_last_ai_toggle"),
            ) { Text(if (historyExpanded) "收起上次 AI 推荐" else "回看上次 AI 推荐") }
            if (historyExpanded) {
                LastAiRecallBlock(
                    snapshot = last,
                    zoneId = zoneId,
                    onMerchantClick = onMerchantClick,
                    onPantryClick = { pendingPantryEat = it },
                )
            }
        }

        coordinator.result?.fallbackNotice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("eat_fallback_notice"),
            )
        }

        coordinator.result?.items?.forEach { item ->
            val pantry = item.pantryItem
            RecommendationCard(
                item = item,
                onClick = { onMerchantClick(item.profile) },
                onPantryEat = pantry?.let { { pendingPantryEat = it } },
                reasonOrigin = coordinator.result?.source,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            if (coordinator.aiAvailable) {
                TextButton(
                    onClick = { coordinator.refreshBatch() },
                    enabled = !coordinator.loading,
                    modifier = Modifier.testTag("eat_ai_request_button"),
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (coordinator.loading) "推荐中…" else "让 AI 重新推荐")
                }
            } else {
                TextButton(
                    onClick = { coordinator.refreshBatch() },
                    enabled = !coordinator.loading,
                    modifier = Modifier.testTag("eat_local_flip_button"),
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("换一批（本地）")
                }
                TextButton(
                    onClick = onOpenAiSettings,
                    modifier = Modifier.testTag("eat_ai_settings_entry"),
                ) {
                    Text("配置 AI 助手")
                }
            }
        }
    }
    pendingPantryEat?.let { pantry ->
        val sourceName = (coordinator.result?.items.orEmpty() + coordinator.lastAi?.items.orEmpty())
            .firstOrNull { it.pantryItem?.id == pantry.id }
            ?.profile?.merchant?.aliases?.firstOrNull()
        PantryEatConfirmDialog(
            item = pantry,
            todayEpochDay = todayEpochDayFrom(nowEpochMillis, zoneId),
            sourceName = sourceName,
            onConfirm = {
                pendingPantryEat = null
                onEatPantry(pantry)
            },
            onDismiss = { pendingPantryEat = null },
        )
    }
}

/** 上次成功手动 AI 推荐回看块：原需求快照 + 生成时间 + 当时条目，跨日 / 重启后仍可查看。 */
@Composable
private fun LastAiRecallBlock(
    snapshot: LastAiRecommendation,
    zoneId: ZoneId,
    onMerchantClick: (MerchantProfile) -> Unit,
    onPantryClick: (PantryItem) -> Unit,
) {
    val timeText = recallTimeFormatter.format(
        Instant.ofEpochMilli(snapshot.generatedAtEpochMillis).atZone(zoneId),
    )
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eat_last_ai_block"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "上次 AI 推荐",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    timeText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("eat_last_ai_time"),
                )
            }
            snapshot.demandSnapshot?.takeIf { it.isNotBlank() }?.let { demand ->
                Text(
                    "需求：$demand",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("eat_last_ai_demand"),
                )
            }
            snapshot.items.forEach { item ->
                val pantry = item.pantryItem
                RecommendationCard(
                    item = item,
                    onClick = { onMerchantClick(item.profile) },
                    onPantryEat = pantry?.let { { onPantryClick(it) } },
                    tag = "eat_last_ai_card",
                )
            }
        }
    }
}

@Composable
private fun RecommendationCard(
    item: RecommendedMerchant,
    onClick: () -> Unit,
    tag: String = "eat_ai_card",
    reasonOrigin: RecommendationSource? = RecommendationSource.AI,
    onPantryEat: (() -> Unit)? = null,
) {
    val pantry = item.pantryItem
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
        onClick = onPantryEat ?: onClick,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pantry?.itemName ?: item.profile.merchant.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (pantry != null) "囤货现货" else item.profile.merchant.stance.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .testTag(if (pantry != null) "eat_pantry_badge" else "eat_stance_badge")
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                    Text(
                        text = item.badge,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier
                            .testTag("eat_slot_badge")
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                    if (item.budgetVerdict == BudgetVerdict.SLIGHTLY_OVER) {
                        Text(
                            text = "略超预算",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier
                                .testTag("eat_budget_over")
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (pantry != null) {
                Text(
                    text = "余 ${pantry.quantity}${pantry.unit} · 存放：${pantry.storageType.displayName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("eat_ai_pantry_detail"),
                )
            }
            Text(
                text = if (!item.modelReason || reasonOrigin == RecommendationSource.LOCAL_FALLBACK) "本地依据 · ${item.reason}" else "AI 推荐理由 · ${item.reason}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("eat_ai_reason"),
            )
            if (pantry != null && onPantryEat != null) {
                TextButton(
                    onClick = onPantryEat,
                    modifier = Modifier.testTag("eat_ai_pantry_eat"),
                ) { Text("吃掉一份") }
            }
        }
    }
}
