package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.campus.SavedHomeLocation
import com.campuseats.campus.SelectedCampus

private const val TAG_ANYWHERE = "browse_anywhere"
private const val TAG_SAVE = "browse_save"
private const val TAG_HOME = "browse_home"
private const val CAMPUS_GENERAL_LABEL = "学校通用"

private data class LocationChip(
    val tag: String,
    val label: String,
    val destination: SavedHomeLocation,
    val selected: Boolean,
)

@Composable
internal fun BrowseLocationRow(
    choices: List<SavedHomeLocation>,
    current: SavedHomeLocation,
    home: SavedHomeLocation,
    onChange: (SavedHomeLocation) -> Unit,
    onSave: () -> Unit,
) {
    val chips = buildChips(choices, current)
    val selectedIndex = chips.indexOfFirst { it.selected }
    val listState = rememberLazyListState()

    // 选中项变化（含切换学校/校区）后，把选中的地点滚到可见区域。
    LaunchedEffect(current, selectedIndex) {
        if (selectedIndex >= 0) {
            listState.scrollToItem(selectedIndex)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            itemsIndexed(items = chips, key = { _, item -> item.tag }) { _, chip ->
                FilterChip(
                    selected = chip.selected,
                    onClick = { onChange(chip.destination) },
                    label = { Text(chip.label) },
                    modifier = Modifier.testTag(chip.tag),
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            if (home != SavedHomeLocation.Unset && current != home) {
                TextButton(
                    onClick = { onChange(home) },
                    modifier = Modifier.testTag(TAG_HOME),
                ) {
                    Text("回常用")
                }
            }
            if (current != home && (current in choices || current == SavedHomeLocation.Anywhere && home != SavedHomeLocation.Unset)) {
                TextButton(
                    onClick = onSave,
                    modifier = Modifier.testTag(TAG_SAVE),
                ) {
                    Text("设为常用")
                }
            }
        }
    }
}

private fun buildChips(
    choices: List<SavedHomeLocation>,
    current: SavedHomeLocation,
): List<LocationChip> = buildList {
    val anywhere = SavedHomeLocation.Anywhere
    add(LocationChip(TAG_ANYWHERE, "不限地点", anywhere, current == anywhere || current == SavedHomeLocation.Unset))
    val schools = choices.filterIsInstance<SavedHomeLocation.Campus>()
    if (current is SavedHomeLocation.Campus) {
        val school = current.selection.school
        val general = SavedHomeLocation.Campus(SelectedCampus(school, null))
        add(LocationChip("campus_school_$school", school, anywhere, current == general && general !in choices))
        (schools + current).distinct().filter { it.selection.school == school }.forEach { choice ->
            val name = choice.selection.campus
            if (name != null || choice in choices) {
                add(LocationChip("campus_campus_${name.orEmpty()}", name ?: CAMPUS_GENERAL_LABEL, choice, current == choice))
            }
        }
    } else {
        schools.map { it.selection.school }.distinct().forEach { name ->
            val destination = SavedHomeLocation.Campus(SelectedCampus(name, null))
            add(LocationChip("campus_school_$name", name, destination, false))
        }
        (choices + current).filterIsInstance<SavedHomeLocation.Region>().distinct().forEach { choice ->
            val region = choice.region
            val label = if (region == REGION_GZ_UNIVERSITY_TOWN) "广州大学城" else region
            add(LocationChip("browse_region_$region", label, choice, current == choice))
        }
    }
}
