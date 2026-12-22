package com.campuseats.ui.settings

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import com.campuseats.storage.orderHomeSections
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import com.campuseats.storage.MealHomeSection
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.ui.components.JinchiSectionCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MealPlanningPreferencesScreen(
    initial: MealPlanningPreferences,
    onUpdate: (MealPlanningPreferences) -> Unit,
    onBack: () -> Unit,
    onReplay: () -> Unit = {},
) {
    var preferences by remember(initial) { mutableStateOf(initial) }

    fun update(next: MealPlanningPreferences) {
        preferences = next.copy(onboardingCompleted = true)
        onUpdate(preferences)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = { Text("首页设置", fontWeight = FontWeight.Bold) },
            )
        },
    ) { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "开关首页模块并调整顺序，关闭不会删数据。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PreferenceSection(title = "常用场景") {
                MealPlanningScene.entries.forEach { scene ->
                    ToggleRow(
                        title = scene.title,
                        description = scene.description,
                        checked = scene in preferences.enabledScenes,
                        tag = "meal_scene_${scene.name.lowercase()}",
                    ) { checked ->
                        update(preferences.copy(enabledScenes = preferences.enabledScenes.toggle(scene, checked)))
                    }
                }
            }
            PreferenceSection(title = "首页显示") {
                MealHomeSection.entries.forEach { section ->
                    ToggleRow(
                        title = section.title,
                        description = null,
                        checked = section in preferences.homeSections,
                        tag = "meal_home_section_${section.name.lowercase()}",
                    ) { checked ->
                        update(preferences.copy(homeSections = preferences.homeSections.toggle(section, checked)))
                    }
                }
            }
            TextButton(onClick = onReplay, modifier = Modifier.testTag("replay_onboarding")) {
                Text("重看新手引导")
            }
            PreferenceSection(title = "首页排序") {
                HomeOrderEditor(preferences) { update(it) }
            }
            OutlinedButton(
                onClick = {
                    update(preferences.copy(onboardingCompleted = true))
                    onBack()
                },
                modifier = Modifier.fillMaxWidth().testTag("meal_preferences_done"),
            ) {
                Text("完成设置")
            }
        }
    }
}

@Composable
private fun PreferenceSection(title: String, content: @Composable () -> Unit) {
    JinchiSectionCard(title = title) { content() }
}

@Composable
private fun ToggleRow(
    title: String,
    description: String?,
    checked: Boolean,
    tag: String,
    trailing: (@Composable () -> Unit)? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            description?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing?.invoke()
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(tag))
    }
}

private fun <T> Set<T>.toggle(value: T, checked: Boolean): Set<T> =
    if (checked) this + value else this - value

@Composable
private fun HomeOrderEditor(prefs: MealPlanningPreferences, save: (MealPlanningPreferences) -> Unit) {
    ToggleRow("固定翻牌在最上方", "取消固定后恢复原来的位置", prefs.flipCardsPinned, "pin_flip") {
        save(prefs.copy(flipCardsPinned = it))
    }
    Text(
        if (prefs.smartHomeOrder) "按使用频率自动排，长按或点按钮可手动调。"
        else "手动排序中。",
        style = MaterialTheme.typography.bodySmall,
    )
    val order = orderHomeSections(
        MealHomeSection.entries.toSet(), prefs.homeSectionOrder, prefs.homeSectionUsage,
        prefs.smartHomeOrder, prefs.flipCardsPinned,
    )
    val first = if (prefs.flipCardsPinned) 1 else 0
    fun move(index: Int, destination: Int) {
        if (index < first || destination !in first..order.lastIndex || index == destination) return
        val moved = order.toMutableList().apply { add(destination, removeAt(index)) }
        if (prefs.flipCardsPinned) {
            val original = prefs.homeSectionOrder.indexOf(MealHomeSection.FLIP_CARDS).coerceIn(0, moved.lastIndex)
            moved.add(original, moved.removeAt(0))
        }
        save(prefs.copy(homeSectionOrder = moved, smartHomeOrder = false))
    }
    order.forEachIndexed { index, section ->
        val onDrop by rememberUpdatedState<(Int) -> Unit> { delta ->
            move(index, (index + delta).coerceIn(first, order.lastIndex))
        }
        Row(
            modifier = Modifier.fillMaxWidth().testTag("order_${section.name}")
                .pointerInput(section, first) {
                    if (index < first) return@pointerInput
                    var distance = 0f
                    detectDragGesturesAfterLongPress(
                        onDragStart = { distance = 0f },
                        onDragEnd = { onDrop((distance / size.height.coerceAtLeast(1)).toInt()) },
                        onDragCancel = { distance = 0f },
                    ) { change, offset ->
                        change.consume()
                        distance += offset.y
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(section.title, Modifier.weight(1f))
            if (index < first) Text("已固定") else {
                TextButton(enabled = index > first, onClick = { move(index, index - 1) }) { Text("上移") }
                TextButton(enabled = index < order.lastIndex, onClick = { move(index, index + 1) }) { Text("下移") }
            }
        }
    }
    OutlinedButton(onClick = { save(prefs.copy(smartHomeOrder = true)) }, enabled = !prefs.smartHomeOrder) {
        Text("恢复智能排序")
    }
}
