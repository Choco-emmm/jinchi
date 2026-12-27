package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.PickupPoint

/**
 * 校园团餐多取餐点选择底部面板（列表与详情共用同一组件）。
 *
 * - 只展示本场活动支持的有效取餐点；
 * - 上次曾用点仍在本场范围内且无同名歧义时自动预选；
 * - 上次点位失效、多校区同名、无支持点时不错误预选；
 * - 支持手动改选或明确选暂不确定（保存为 null，不把未知点伪装成已确认）；
 * - 取消不写入，编辑仅影响本场跟团记录。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CampusJoinPickupSheet(
    activity: GroupBuyActivity?,
    points: List<PickupPoint>,
    rememberedPointId: String?,
    onDismiss: () -> Unit,
    onConfirm: (pointId: String?, note: String?) -> Unit,
) {
    val isEditingJoin = activity?.disposition == GroupBuyDisposition.JOINED
    val candidates = remember(activity?.id, activity?.offeredPickupPointIds, points) {
        (activity?.let { offeredPickupPointsFor(it, points) } ?: points).distinctBy { it.id }
    }
    val ambiguousNames = remember(candidates) { ambiguousPickupPointNames(candidates) }
    val preselection = remember(activity?.id, activity?.actualPickupPointId, candidates, rememberedPointId) {
        resolveInitialPickupPointSelection(
            candidates = candidates,
            existingSelectedPointId = activity?.actualPickupPointId,
            rememberedPointId = rememberedPointId,
        )
    }
    var selected by remember(activity?.id, preselection.selectedPointId) {
        mutableStateOf(preselection.selectedPointId)
    }
    var note by remember(activity?.id) {
        mutableStateOf(activity?.pickupNote.orEmpty())
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("campus_join_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = if (isEditingJoin) "修改取餐点" else "选择本场取餐点",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            val hintText = when (preselection.reason) {
                PreselectionReason.REMEMBERED_UNAVAILABLE ->
                    "上次选的地点不在本场支持范围，请重新选择"
                PreselectionReason.AMBIGUOUS_NAME ->
                    "本场存在同名取餐点，请确认具体地点"
                else -> null
            }
            if (hintText != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = hintText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("campus_join_preselect_hint"),
                )
            }

            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (candidates.isEmpty()) {
                    Text(
                        text = "本场暂无可选取餐点，可先选暂不确定，稍后再补。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(vertical = 8.dp)
                            .testTag("campus_join_empty_hint"),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                } else {
                    candidates.forEach { point ->
                        val isAmbiguous = normalizePickupPointName(point.name) in ambiguousNames
                        val subtitle = when {
                            isAmbiguous && point.aliases.isNotEmpty() -> point.aliases.first()
                            isAmbiguous -> "同名地点，请确认位置"
                            preselection.reason == PreselectionReason.REMEMBERED &&
                                preselection.selectedPointId == point.id -> "上次使用，可随时改选"
                            else -> null
                        }
                        PickupPointOptionRow(
                            title = point.name,
                            subtitle = subtitle,
                            selected = selected == point.id,
                            onClick = { selected = point.id },
                            tag = "campus_join_point_${point.id}",
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }

                PickupPointOptionRow(
                    title = "暂不确定",
                    subtitle = "先记下已跟团，地点待确认",
                    selected = selected == null,
                    onClick = { selected = null },
                    tag = "campus_join_point_unknown",
                )

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("取餐速记（可选）") },
                    placeholder = { Text("如：贝果，取餐号 23") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("campus_join_note"),
                )
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("campus_join_cancel"),
                ) {
                    Text("取消", maxLines = 1)
                }
                Button(
                    onClick = { onConfirm(selected, note.trim().ifEmpty { null }) },
                    modifier = Modifier.testTag("campus_join_save"),
                ) {
                    Text(
                        text = if (isEditingJoin) "保存" else "确认已跟团",
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PickupPointOptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
            )
            .padding(vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
