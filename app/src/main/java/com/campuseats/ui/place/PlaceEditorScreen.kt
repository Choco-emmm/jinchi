@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.campuseats.ui.place

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceDraft
import com.campuseats.storage.PlaceKind

private val FLOOR_QUICK_OPTIONS = listOf("一楼", "二楼", "三楼")

/**
 * 场所录入 / 编辑（ADR-0029 / #560）：从食堂页进入时默认「添加档口」，
 * 名称、所属食堂、楼层、档口号、位置说明、别名；档口名称与档口号至少一项，
 * 只填档口号由系统生成展示名，保存档口不要求先有菜品。
 */
@Composable
fun PlaceEditorScreen(
    existing: Place?,
    initialParentCanteenId: String?,
    canteens: List<Place>,
    onBack: () -> Unit,
    onSave: (PlaceDraft) -> Unit,
    onAddMenuItem: ((PlaceDraft) -> Unit)? = null,
    startAsCanteen: Boolean = false,
) {
    val initialKind = existing?.kind ?: when {
        !initialParentCanteenId.isNullOrBlank() -> PlaceKind.STALL
        startAsCanteen -> PlaceKind.CANTEEN
        else -> PlaceKind.GENERIC
    }
    var name by rememberSaveable(existing?.id, initialParentCanteenId) { mutableStateOf(existing?.name ?: "") }
    var kind by rememberSaveable(existing?.id, initialParentCanteenId) {
        mutableStateOf(initialKind)
    }
    var school by rememberSaveable(existing?.id, initialParentCanteenId) { mutableStateOf(existing?.school ?: "") }
    var campus by rememberSaveable(existing?.id, initialParentCanteenId) { mutableStateOf(existing?.campus ?: "") }
    var floor by rememberSaveable(existing?.id, initialParentCanteenId) { mutableStateOf(existing?.floor ?: "") }
    var parentCanteenId by rememberSaveable(existing?.id, initialParentCanteenId) {
        mutableStateOf(existing?.parentCanteenId ?: initialParentCanteenId)
    }
    var stallNumber by rememberSaveable(existing?.id, initialParentCanteenId) { mutableStateOf(existing?.stallNumber ?: "") }
    var locationNote by rememberSaveable(existing?.id, initialParentCanteenId) { mutableStateOf(existing?.locationNote ?: "") }
    var aliases by rememberSaveable(existing?.id, initialParentCanteenId) { mutableStateOf(existing?.aliases?.joinToString("、").orEmpty()) }

    val dirty = name != existing?.name.orEmpty() || kind != initialKind ||
        school != existing?.school.orEmpty() || campus != existing?.campus.orEmpty() ||
        floor != existing?.floor.orEmpty() || parentCanteenId != (existing?.parentCanteenId ?: initialParentCanteenId) ||
        stallNumber != existing?.stallNumber.orEmpty() || locationNote != existing?.locationNote.orEmpty() ||
        aliases != existing?.aliases?.joinToString("、").orEmpty()
    var confirmingExit by rememberSaveable(existing?.id, initialParentCanteenId) { mutableStateOf(false) }
    val requestExit: () -> Unit = { if (dirty) confirmingExit = true else onBack() }
    BackHandler(enabled = dirty && !confirmingExit, onBack = requestExit)
    if (confirmingExit) {
        AlertDialog(
            onDismissRequest = { confirmingExit = false },
            title = { Text("要放弃这次修改吗？") },
            text = { Text("离开后，刚才填写的场所信息将不会保存。") },
            confirmButton = {
                TextButton(onClick = { confirmingExit = false }) { Text("继续编辑") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingExit = false; onBack() }) { Text("放弃修改") }
            },
        )
    }

    val isStall = kind == PlaceKind.STALL
    val showSchoolCampus = kind == PlaceKind.CANTEEN
    val effectiveSchool = if (showSchoolCampus) school else ""
    val effectiveCampus = if (showSchoolCampus) campus else ""
    val trimmedName = name.trim()
    val trimmedNumber = stallNumber.trim()
    // 档口名称与档口号至少一项；档口必须归属食堂。
    val valid = (trimmedName.isNotEmpty() || trimmedNumber.isNotEmpty()) &&
        (!isStall || !parentCanteenId.isNullOrBlank())
    val buildDraft: () -> PlaceDraft = {
        PlaceDraft(
            id = existing?.id,
            name = trimmedName,
            kind = kind,
            school = effectiveSchool.trim().takeIf { it.isNotEmpty() },
            campus = effectiveCampus.trim().takeIf { it.isNotEmpty() },
            floor = floor.trim().takeIf { it.isNotEmpty() },
            parentCanteenId = parentCanteenId,
            stallNumber = trimmedNumber.takeIf { it.isNotEmpty() },
            locationNote = locationNote.trim().takeIf { it.isNotEmpty() },
            aliases = aliases.split("、", ",", "，").map { it.trim() }.filter { it.isNotEmpty() },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = when {
                existing != null -> "编辑场所"
                isStall -> "添加档口"
                else -> "新增场所"
            },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("place_editor_title"),
        )

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(if (isStall) "档口名称" else "场所名称") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("place_field_name"),
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("场所类型", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlaceKind.entries.forEach { candidate ->
                            FilterChip(
                                selected = kind == candidate,
                                onClick = { kind = candidate },
                                label = { Text(candidate.displayName) },
                                modifier = Modifier.testTag("place_kind_${candidate.code}"),
                            )
                        }
                    }
                }

                if (isStall) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "所属食堂",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.testTag("place_parent_label"),
                        )
                        if (canteens.isEmpty()) {
                            Text(
                                "还没有可归属的食堂，可先新增一个食堂。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            canteens.forEach { canteen ->
                                FilterChip(
                                    selected = parentCanteenId == canteen.id,
                                    onClick = { parentCanteenId = canteen.id },
                                    label = { Text(canteen.name) },
                                    modifier = Modifier.testTag("place_parent_${canteen.id}"),
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("楼层", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FLOOR_QUICK_OPTIONS.forEach { option ->
                                FilterChip(
                                    selected = floor == option,
                                    onClick = { floor = if (floor == option) "" else option },
                                    label = { Text(option) },
                                    modifier = Modifier.testTag("place_floor_$option"),
                                )
                            }
                            FilterChip(
                                selected = floor !in FLOOR_QUICK_OPTIONS && floor.isNotEmpty(),
                                onClick = { floor = "" },
                                label = { Text("其他") },
                                modifier = Modifier.testTag("place_floor_other"),
                            )
                        }
                        OutlinedTextField(
                            value = floor,
                            onValueChange = { floor = it },
                            label = { Text("楼层（自定义）") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("place_field_floor"),
                        )
                    }

                    OutlinedTextField(
                        value = stallNumber,
                        onValueChange = { stallNumber = it },
                        label = { Text("档口号") },
                        placeholder = { Text("例如 12、A03") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("place_field_stall_number"),
                    )
                    OutlinedTextField(
                        value = locationNote,
                        onValueChange = { locationNote = it },
                        label = { Text("位置说明（选填）") },
                        placeholder = { Text("上扶梯左手边") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("place_field_location_note"),
                    )
                }

                if (showSchoolCampus) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = school,
                            onValueChange = { school = it },
                            label = { Text("学校") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("place_field_school"),
                        )
                        OutlinedTextField(
                            value = campus,
                            onValueChange = { campus = it },
                            label = { Text("校区") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("place_field_campus"),
                        )
                    }
                }
                OutlinedTextField(
                    value = aliases,
                    onValueChange = { aliases = it },
                    label = { Text("别名（顿号分隔，选填）") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("place_field_aliases"),
                )
            }
        }

        if (onAddMenuItem != null && isStall) {
            TextButton(
                onClick = { if (valid) onAddMenuItem(buildDraft()) },
                enabled = valid,
                modifier = Modifier.testTag("place_add_menu_item"),
            ) {
                Text("＋ 添加菜品")
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = requestExit, modifier = Modifier.testTag("place_editor_back")) {
                Text("取消")
            }
            Button(
                onClick = { if (valid) onSave(buildDraft()) },
                enabled = valid,
                modifier = Modifier.testTag("place_editor_save"),
            ) {
                Text("保存")
            }
        }
    }
}
