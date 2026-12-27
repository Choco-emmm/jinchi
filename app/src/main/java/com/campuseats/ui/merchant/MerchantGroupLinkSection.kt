package com.campuseats.ui.merchant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.core.DAY_MILLIS
import com.campuseats.core.ExternalLaunchPort
import com.campuseats.core.LaunchAttemptResult
import com.campuseats.core.PlatformPackages
import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.MerchantActiveActivitySummary
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 商家群关联阶段：严格区分已收录、已关联等待首条、实际已收信。 */
internal enum class MerchantLinkStage {
    RECORDED,
    LINKED_WAITING,
    LINKED_RECEIVED,
}

internal data class MerchantLinkStatusSummary(
    val stage: MerchantLinkStage,
    val linkedSourceCount: Int,
    val enabledSourceCount: Int,
    val boundSourceNames: List<String>,
    val receivedCount: Int,
    val lastReceivedAtEpochMillis: Long?,
    val hasLongSilence: Boolean,
    val hasContactWay: Boolean,
    val primaryContact: MerchantContact?,
    val activeActivityCount: Int,
)

internal fun buildMerchantLinkStatusSummary(
    merchantId: String,
    contacts: List<MerchantContact>,
    watchSources: List<WatchSource>,
    inboxEntries: List<DurableInboxEntry>,
    activities: List<GroupBuyActivity>,
    ordersByActivity: Map<String, List<GroupBuyOrder>>,
    importedOrderIds: Set<String>,
    nowEpochMillis: Long,
): MerchantLinkStatusSummary {
    val sourcesForMerchant = watchSources.filter { it.merchantId == merchantId }
    val enabledSources = sourcesForMerchant.filter { it.enabled }
    val sourceByNormalizedName = sourcesForMerchant.associateBy {
        BoundSourceMatcher.normalizeName(it.sourceName)
    }

    val matchedArrivals = inboxEntries.filter { entry ->
        if (entry.isOwnMessage || entry.rawBody.isBlank()) return@filter false
        val normalized = BoundSourceMatcher.normalizeName(entry.sourceKey)
        val bound = sourceByNormalizedName[normalized] ?: return@filter false
        entry.receivedAt >= bound.createdAtEpochMillis && entry.expiresAt > nowEpochMillis
    }

    val lastReceivedAt = matchedArrivals.maxOfOrNull { it.receivedAt }
    val earliestEnabledCreatedAt = enabledSources.minOfOrNull { it.createdAtEpochMillis }
    val silenceAnchor = lastReceivedAt ?: earliestEnabledCreatedAt
    val hasLongSilence = enabledSources.isNotEmpty() &&
        silenceAnchor != null &&
        (nowEpochMillis - silenceAnchor) >= DAY_MILLIS

    val primaryContact = contacts.firstOrNull { !it.isEmpty() }
    val activeActivityCount = activities.count { activity ->
        activity.merchantId == merchantId &&
            MerchantActiveActivitySummary.isVisible(
                activity = activity,
                orders = ordersByActivity[activity.id].orEmpty(),
                importedOrderIds = importedOrderIds,
                nowMillis = nowEpochMillis,
            )
    }

    val stage = when {
        sourcesForMerchant.isEmpty() -> MerchantLinkStage.RECORDED
        matchedArrivals.isEmpty() -> MerchantLinkStage.LINKED_WAITING
        else -> MerchantLinkStage.LINKED_RECEIVED
    }

    return MerchantLinkStatusSummary(
        stage = stage,
        linkedSourceCount = sourcesForMerchant.size,
        enabledSourceCount = enabledSources.size,
        boundSourceNames = sourcesForMerchant.map { it.sourceName },
        receivedCount = matchedArrivals.size,
        lastReceivedAtEpochMillis = lastReceivedAt,
        hasLongSilence = hasLongSilence,
        hasContactWay = primaryContact != null,
        primaryContact = primaryContact,
        activeActivityCount = activeActivityCount,
    )
}

internal fun shouldShowMerchantGroupLinkSection(
    supplyMode: SupplyMode,
    watchSources: List<WatchSource>,
): Boolean = supplyMode == SupplyMode.CAMPUS_GROUP_MEAL ||
    supplyMode == SupplyMode.ONLINE_BAKERY ||
    watchSources.isNotEmpty()

private fun formatReceivedTime(epochMillis: Long, nowEpochMillis: Long, zoneId: ZoneId): String {
    val target = Instant.ofEpochMilli(epochMillis).atZone(zoneId)
    val now = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId)
    val timeText = target.format(DateTimeFormatter.ofPattern("HH:mm"))
    return when {
        target.toLocalDate() == now.toLocalDate() -> "今天 $timeText"
        target.toLocalDate() == now.toLocalDate().minusDays(1) -> "昨天 $timeText"
        else -> "${target.monthValue} 月 ${target.dayOfMonth} 日 $timeText"
    }
}

/**
 * 商家详情的入群与群关联状态区：
 * - 未关联时优先展示已有文字联系方式和入群说明，并给已在群用户的直达关联路径；
 * - 已关联后不再反复提示联系老板，转而聚焦开团与收信状态；
 * - 严格区分已收录、已关联、等待首条、实际收到通知（含最近接收时间）与真实开团；
 * - 长时间无消息时不直接断言故障，只提供排查入口；支持随时中断并在之后继续。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MerchantGroupLinkSection(
    merchantId: String,
    supplyMode: SupplyMode,
    contacts: List<MerchantContact>,
    watchSources: List<WatchSource>,
    inboxEntries: List<DurableInboxEntry>,
    activities: List<GroupBuyActivity>,
    ordersByActivity: Map<String, List<GroupBuyOrder>>,
    importedOrderIds: Set<String>,
    nowEpochMillis: Long,
    zoneId: ZoneId,
    launcher: ExternalLaunchPort,
    showMessage: (String) -> Unit,
    onLinkManual: () -> Unit,
    onOpenNotificationWizard: (() -> Unit)?,
    onOpenGroupListImport: (() -> Unit)?,
    onManageSources: () -> Unit,
    onOpenFirstActivity: (() -> Unit)? = null,
) {
    if (!shouldShowMerchantGroupLinkSection(supplyMode, watchSources)) return

    val summary = remember(
        merchantId,
        contacts,
        watchSources,
        inboxEntries,
        activities,
        ordersByActivity,
        importedOrderIds,
        nowEpochMillis,
    ) {
        buildMerchantLinkStatusSummary(
            merchantId = merchantId,
            contacts = contacts,
            watchSources = watchSources,
            inboxEntries = inboxEntries,
            activities = activities,
            ordersByActivity = ordersByActivity,
            importedOrderIds = importedOrderIds,
            nowEpochMillis = nowEpochMillis,
        )
    }

    var showTroubleshootDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("group_link_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        when (summary.stage) {
            MerchantLinkStage.RECORDED -> UnlinkedGroupContent(
                summary = summary,
                launcher = launcher,
                showMessage = showMessage,
                onLinkManual = onLinkManual,
                onOpenNotificationWizard = onOpenNotificationWizard,
                onOpenGroupListImport = onOpenGroupListImport,
                onShowWechatTip = { showTroubleshootDialog = true },
            )
            MerchantLinkStage.LINKED_WAITING,
            MerchantLinkStage.LINKED_RECEIVED,
            -> LinkedGroupContent(
                summary = summary,
                nowEpochMillis = nowEpochMillis,
                zoneId = zoneId,
                onManageSources = onManageSources,
                onOpenTroubleshoot = { showTroubleshootDialog = true },
                onOpenFirstActivity = onOpenFirstActivity,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }

    if (showTroubleshootDialog) {
        WechatNotificationTroubleshootDialog(
            linked = summary.stage != MerchantLinkStage.RECORDED,
            hasLongSilence = summary.hasLongSilence,
            launcher = launcher,
            showMessage = showMessage,
            onManageSources = {
                showTroubleshootDialog = false
                onManageSources()
            },
            onDismiss = { showTroubleshootDialog = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnlinkedGroupContent(
    summary: MerchantLinkStatusSummary,
    launcher: ExternalLaunchPort,
    showMessage: (String) -> Unit,
    onLinkManual: () -> Unit,
    onOpenNotificationWizard: (() -> Unit)?,
    onOpenGroupListImport: (() -> Unit)?,
    onShowWechatTip: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "群关联进度",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        ProgressStepRow(
            title = "已收录商家",
            detail = "商家资料已保存，尚未关联微信群",
            completed = true,
        )
        ProgressStepRow(
            title = "待关联微信群",
            detail = "关联后才会从微信群通知里识别开团",
            completed = false,
        )

        val contact = summary.primaryContact
        if (summary.hasContactWay && contact != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("group_link_contact_box"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "还没进群？先联系老板入群",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (contact.wechatId.isNotBlank()) {
                        Text(
                            text = "微信号：${contact.wechatId}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (contact.phone.isNotBlank()) {
                        Text(
                            text = "电话：${contact.phone}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (contact.joinInstructions.isNotBlank()) {
                        Text(
                            text = contact.joinInstructions,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (contact.wechatId.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    launcher.copyToClipboard("微信号", contact.wechatId)
                                    showMessage("已复制微信号")
                                },
                                modifier = Modifier.testTag("group_link_copy_wechat"),
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("复制微信号")
                            }
                        }
                        if (contact.phone.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    launcher.copyToClipboard("电话", contact.phone)
                                    showMessage("已复制电话")
                                },
                                modifier = Modifier.testTag("group_link_copy_phone"),
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("复制电话")
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = { (onOpenNotificationWizard ?: onLinkManual)() },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("group_link_primary_bind"),
        ) {
            Text("已在群里，去关联")
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            onOpenNotificationWizard?.let { open ->
                TextButton(
                    onClick = open,
                    modifier = Modifier.testTag("group_link_from_notifications"),
                ) {
                    Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("从最近通知选群")
                }
            }
            onOpenGroupListImport?.let { open ->
                TextButton(
                    onClick = open,
                    modifier = Modifier.testTag("group_link_from_screenshot"),
                ) {
                    Text("从群列表截图导入")
                }
            }
            TextButton(
                onClick = onLinkManual,
                modifier = Modifier.testTag("group_link_manual_bind"),
            ) {
                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("手动填群名")
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "可以先逛商家，稍后再配也不会丢失记录。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            TextButton(
                onClick = onShowWechatTip,
                modifier = Modifier.testTag("group_link_troubleshoot_button"),
            ) {
                Text("微信通知设置说明")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkedGroupContent(
    summary: MerchantLinkStatusSummary,
    nowEpochMillis: Long,
    zoneId: ZoneId,
    onManageSources: () -> Unit,
    onOpenTroubleshoot: () -> Unit,
    onOpenFirstActivity: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    summary.activeActivityCount > 0 -> "${summary.activeActivityCount} 场开团进行中"
                    summary.stage == MerchantLinkStage.LINKED_RECEIVED -> "已收到通知，暂未发现新开团"
                    else -> "群已关联，等待首条通知"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onManageSources,
                modifier = Modifier.testTag("group_link_manage_sources"),
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("维护群关联")
            }
        }

        if (summary.activeActivityCount > 0 && onOpenFirstActivity != null) {
            OutlinedButton(
                onClick = onOpenFirstActivity,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("查看当前开团与取餐安排")
            }
        }

        ProgressStepRow(
            title = "已收录商家",
            detail = "商家资料已在本机保存",
            completed = true,
        )
        ProgressStepRow(
            title = "已关联微信群",
            detail = summary.boundSourceNames.joinToString("、"),
            completed = true,
        )
        if (summary.stage == MerchantLinkStage.LINKED_RECEIVED && summary.lastReceivedAtEpochMillis != null) {
            val formatted = formatReceivedTime(summary.lastReceivedAtEpochMillis, nowEpochMillis, zoneId)
            ProgressStepRow(
                title = "已收到通知",
                detail = "最近接收：$formatted · 共 ${summary.receivedCount} 条（普通消息不当作已开团）",
                completed = true,
            )
        } else {
            ProgressStepRow(
                title = "等待关联后的第一条通知",
                detail = "暂时没有新通知也很正常，不用留在这里等",
                completed = false,
            )
        }

        if (summary.hasLongSilence) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("group_link_long_silence_hint"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "超过 24 小时未收到新消息，不一定有故障",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "商家可能只是近期没发团，也可核对微信侧通知开关或系统通知访问权限。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = onOpenTroubleshoot,
                        modifier = Modifier.testTag("group_link_troubleshoot_button"),
                    ) {
                        Text("检查微信通知设置")
                    }
                }
            }
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = onOpenTroubleshoot,
                    modifier = Modifier.testTag("group_link_troubleshoot_button"),
                ) {
                    Text("排查消息接收")
                }
            }
        }
    }
}

@Composable
private fun ProgressStepRow(
    title: String,
    detail: String,
    completed: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(
                    if (completed) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.secondaryContainer,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (completed) Icons.Default.Check else Icons.Default.Schedule,
                contentDescription = null,
                tint = if (completed) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(14.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WechatNotificationTroubleshootDialog(
    linked: Boolean,
    hasLongSilence: Boolean,
    launcher: ExternalLaunchPort,
    showMessage: (String) -> Unit,
    onManageSources: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("group_link_troubleshoot_dialog"),
        title = { Text(if (hasLongSilence) "排查消息接收" else "微信通知设置说明") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "今吃只处理微信实际弹出到系统通知栏的消息，不会自动修改你的微信设置，也不会读取聊天数据库。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "1. 打开微信对应群聊，关闭消息免打扰；或保留免打扰但开启 @我、@所有人或群公告通知。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "2. 在手机系统设置中确认微信允许发送通知，且今吃的通知访问权限处于开启状态。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "3. 群名如与通知标题不完全一致，请在下方发团来源中核对群名。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (launcher.launchApp(PlatformPackages.WECHAT) != LaunchAttemptResult.LAUNCHED) {
                    showMessage("无法打开微信，请手动切换至微信核对设置")
                }
            }) {
                Text("打开微信")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (linked) {
                    TextButton(onClick = onManageSources) {
                        Text("核对群关联")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("知道了")
                }
            }
        },
    )
}
