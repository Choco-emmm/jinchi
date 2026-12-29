package com.campuseats.ui.pantry

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.ui.components.StatusPill
import com.campuseats.storage.InflightOrderEntry
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantrySpaceStatus
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.ZoneSpaceSummary
import com.campuseats.storage.capComparisonText

/**
 * 囤货视图顶部的紧凑可折叠「空间与在途排单」概览条：
 * 折叠时只给现货 / 在途件数概览；展开后可切换三温区状态、填写件数上限与容积备注，
 * 并查看待收货线上团购排单。聚合结果由上层服务注入，界面层不做统计计算。
 */
@Composable
fun SpaceInflightOverviewBar(
    snapshot: PantrySpaceSnapshot,
    onOpenActivity: (String) -> Unit,
    onSetStatus: (PantryStorageType, PantrySpaceStatus) -> Unit,
    onSetCap: (PantryStorageType, Int?) -> Unit,
    onSetNote: (PantryStorageType, String?) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "space_overview_bar",
    initiallyExpanded: Boolean = false,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val totalStock = snapshot.zones.sumOf { it.currentItemCount }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = if (expanded) 12.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val summaryText = buildString {
                    append("现货 $totalStock 件")
                    if (snapshot.pendingShipmentItemCount > 0) {
                        append(" · 待发货 ${snapshot.pendingShipmentItemCount} 件")
                    }
                    if (snapshot.inflightItemCount > 0) {
                        append(" · 运输中 ${snapshot.inflightItemCount} 件")
                    }
                    if (snapshot.awaitingImportItemCount > 0) {
                        append(" · 待入库 ${snapshot.awaitingImportItemCount} 件")
                    }
                }
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "空间",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("space_overview_toggle"),
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "收起" else "展开",
                    )
                }
            }

            if (expanded) {
                snapshot.zones.forEach { zone ->
                    ZoneSpaceRow(
                        zone = zone,
                        onSetStatus = onSetStatus,
                        onSetCap = onSetCap,
                        onSetNote = onSetNote,
                    )
                }

                if (snapshot.pendingShipmentOrders.isNotEmpty()) {
                    Text(
                        text = "待发货（${snapshot.pendingShipmentOrders.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    snapshot.pendingShipmentOrders.forEach { entry ->
                        InflightOrderCard(entry) { onOpenActivity(entry.activityId) }
                    }
                }
                if (snapshot.inflightOrders.isNotEmpty()) {
                    Text(
                        text = "运输中（${snapshot.inflightOrders.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    snapshot.inflightOrders.forEach { entry ->
                        InflightOrderCard(entry) { onOpenActivity(entry.activityId) }
                    }
                }
                if (snapshot.receivedOrders.isNotEmpty()) {
                    Text(
                        text = "待入库（${snapshot.receivedOrders.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    snapshot.receivedOrders.forEach { entry ->
                        InflightOrderCard(entry) { onOpenActivity(entry.activityId) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoneSpaceRow(
    zone: ZoneSpaceSummary,
    onSetStatus: (PantryStorageType, PantrySpaceStatus) -> Unit,
    onSetCap: (PantryStorageType, Int?) -> Unit,
    onSetNote: (PantryStorageType, String?) -> Unit,
) {
    var capText by rememberSaveable(zone.storageType) {
        mutableStateOf(zone.softItemCap?.toString().orEmpty())
    }
    var noteText by rememberSaveable(zone.storageType) {
        mutableStateOf(zone.capacityNote.orEmpty())
    }
    var capFocused by remember { mutableStateOf(false) }
    var noteFocused by remember { mutableStateOf(false) }
    var lastSavedCap by remember(zone.storageType) { mutableStateOf(zone.softItemCap) }
    var lastSavedNote by remember(zone.storageType) { mutableStateOf(zone.capacityNote.orEmpty()) }
    var capError by remember { mutableStateOf<String?>(null) }
    fun saveCap() {
        val raw = capText.trim()
        val parsed = if (raw.isEmpty()) null else raw.toIntOrNull()
        if (raw.isNotEmpty() && (parsed == null || parsed <= 0)) {
            capError = "请输入大于 0 的整数，原上限已保留。"
            capText = lastSavedCap?.toString().orEmpty()
            return
        }
        capError = null
        if (parsed != lastSavedCap) {
            lastSavedCap = parsed
            onSetCap(zone.storageType, parsed)
        }
    }

    fun saveNote() {
        val normalized = noteText.trim()
        if (normalized != lastSavedNote) {
            lastSavedNote = normalized
            onSetNote(zone.storageType, normalized.ifBlank { null })
        }
    }

    DisposableEffect(zone.storageType) {
        onDispose { saveCap(); saveNote() }
    }
    LaunchedEffect(zone.softItemCap) {
        if (!capFocused) {
            lastSavedCap = zone.softItemCap
            capText = zone.softItemCap?.toString().orEmpty()
        }
    }
    LaunchedEffect(zone.capacityNote) {
        if (!noteFocused) {
            lastSavedNote = zone.capacityNote.orEmpty()
            noteText = zone.capacityNote.orEmpty()
        }
    }
    LaunchedEffect(capText, capFocused) {
        if (capText != lastSavedCap?.toString().orEmpty()) {
            if (capFocused) delay(350)
            saveCap()
        }
    }
    LaunchedEffect(noteText, noteFocused) {
        if (noteText.trim() != lastSavedNote) {
            if (noteFocused) delay(350)
            saveNote()
        }
    }
    var editorExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("space_zone_${zone.storageType.name}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = zone.storageType.displayName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = zone.capComparisonText(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 手动状态与备注优先展示；仅在已设上限时显示件数对比，不从件数推断体积。
        if (zone.manualStatus != PantrySpaceStatus.UNSET || !zone.capacityNote.isNullOrBlank()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (zone.manualStatus != PantrySpaceStatus.UNSET) {
                    Text(
                        text = zone.manualStatus.displayName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                zone.capacityNote?.takeIf { it.isNotBlank() }?.let { note ->
                    Text(
                        text = "备注：$note",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PantrySpaceStatus.entries.forEach { status ->
                FilterChip(
                    selected = zone.manualStatus == status,
                    onClick = { onSetStatus(zone.storageType, status) },
                    label = { Text(status.displayName) },
                    modifier = Modifier.testTag("space_status_${zone.storageType.name}_${status.name}"),
                )
            }
        }

        TextButton(
            onClick = { if (editorExpanded) { saveCap(); saveNote() }; editorExpanded = !editorExpanded },
            modifier = Modifier.testTag("space_editor_toggle_${zone.storageType.name}"),
        ) {
            Text("件数上限 / 容积备注")
        }

        if (editorExpanded) {
            OutlinedTextField(
                value = capText,
                onValueChange = { value ->
                    capText = value
                    capError = null
                },
                label = { Text("建议件数上限（选填）") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { capFocused = it.isFocused }
                    .testTag("space_cap_input_${zone.storageType.name}"),
            )
            capError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            OutlinedTextField(
                value = noteText,
                onValueChange = { value ->
                    noteText = value
                },
                label = { Text("容积备注（选填）") },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { noteFocused = it.isFocused }
                    .testTag("space_note_input_${zone.storageType.name}"),
            )
        }
    }
}

@Composable
private fun InflightOrderCard(entry: InflightOrderEntry, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("space_inflight_card_${entry.orderId}"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = entry.merchantName ?: "未知商家",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(
                        text = entry.state.shortLabel,
                        containerColor = if (entry.awaitingImport) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        contentColor = if (entry.awaitingImport) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Text(
                        text = "${entry.totalItemCount} 件",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            PurchaseItemArt(entry.merchantId, entry.itemNames)
            Text(
                text = entry.itemNames.joinToString("、"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            entry.shipLabel?.let { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!entry.notes.isNullOrBlank()) {
                Text(
                    text = "备注：${entry.notes}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
