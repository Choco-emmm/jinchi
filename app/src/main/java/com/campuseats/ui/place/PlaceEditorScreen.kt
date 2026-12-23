package com.campuseats.ui.place

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceDraft
import com.campuseats.storage.PlaceKind

/**
 * 场所录入 / 编辑（ADR-0029 / #559）：名称、类型、学校、校区、楼层；
 * 档口必须从已有食堂中选择所属食堂（稳定 ID），不能手填食堂名；档口不可下辖档口。
 */
@Composable
fun PlaceEditorScreen(
    existing: Place?,
    initialParentCanteenId: String?,
    canteens: List<Place>,
    onBack: () -> Unit,
    onSave: (PlaceDraft) -> Unit,
) {
    var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var kind by remember(existing?.id) { mutableStateOf(existing?.kind ?: PlaceKind.GENERIC) }
    var school by remember(existing?.id) { mutableStateOf(existing?.school ?: "") }
    var campus by remember(existing?.id) { mutableStateOf(existing?.campus ?: "") }
    var floor by remember(existing?.id) { mutableStateOf(existing?.floor ?: "") }
    var parentCanteenId by remember(existing?.id) {
        mutableStateOf(existing?.parentCanteenId ?: initialParentCanteenId)
    }

    val isStall = kind == PlaceKind.STALL
    val trimmedName = name.trim()
    val valid = trimmedName.isNotEmpty() && (!isStall || !parentCanteenId.isNullOrBlank())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = if (existing == null) "新增场所" else "编辑场所",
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
                    label = { Text("场所名称") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("place_field_name"),
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("场所类型", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                }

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
                OutlinedTextField(
                    value = floor,
                    onValueChange = { floor = it },
                    label = { Text("楼层") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("place_field_floor"),
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack, modifier = Modifier.testTag("place_editor_back")) {
                Text("取消")
            }
            Button(
                onClick = {
                    if (!valid) return@Button
                    onSave(
                        PlaceDraft(
                            id = existing?.id,
                            name = trimmedName,
                            kind = kind,
                            school = school.trim().takeIf { it.isNotEmpty() },
                            campus = campus.trim().takeIf { it.isNotEmpty() },
                            floor = floor.trim().takeIf { it.isNotEmpty() },
                            parentCanteenId = parentCanteenId,
                        ),
                    )
                },
                enabled = valid,
                modifier = Modifier.testTag("place_editor_save"),
            ) {
                Text("保存")
            }
        }
    }
}
