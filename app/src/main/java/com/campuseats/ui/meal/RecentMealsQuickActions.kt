package com.campuseats.ui.meal

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campuseats.CampusEatsApplication
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MealLine
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Only copy names. Even a single old line can carry payment, review and stock links.
internal fun MealRecord.repeatDraft(activeIds: Set<String>): MealRecordDraft {
    val names = dishNames()
    return MealRecordDraft(
        merchantId = merchantId?.takeIf { it in activeIds },
        merchantNameSnapshot = merchantNameSnapshot,
        itemNames = names,
        items = names.map(MealLine::fromLegacyName),
    )
}

internal fun recentMeals(records: List<MealRecord>, now: Long): List<MealRecord> =
    records.filter { !it.gifted && (it.eatenAtEpochMillis ?: it.createdAtEpochMillis) <= now }
        .sortedByDescending { it.eatenAtEpochMillis ?: it.createdAtEpochMillis }
        .take(5)

@Composable
internal fun frequentMealNames(merchantId: String?, now: Long): List<String> {
    val app = LocalContext.current.applicationContext as? CampusEatsApplication ?: return emptyList()
    val records by remember(app, merchantId) {
        val repo = app.container.mealRecordRepository
        if (merchantId == null) repo.observeAllRecords() else repo.observeRecords(merchantId)
    }.collectAsState(initial = emptyList())
    return remember(records, now) { MealSuggestions.from(emptyList(), records, now).take(4) }
}

@Composable
internal fun RecentMealsQuickActions(
    merchants: List<MerchantProfile>,
    target: Pair<Long, MealSlot>?,
    alternatives: List<DishAlternative>,
    onOpenMerchant: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? CampusEatsApplication ?: return
    if (!RecentMealsToggle()) return
    val container = app.container
    val scope = rememberCoroutineScope()
    val records by remember(container) {
        container.mealRecordRepository.observeAllRecords()
    }.collectAsState(initial = emptyList())
    val recent = remember(records) { recentMeals(records, container.clock.nowEpochMillis()) }
    var draft by remember { mutableStateOf<MealRecordDraft?>(null) }
    var saving by remember { mutableStateOf(false) }
    fun notifyUser(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    RecentMealRows(
        recent, merchants, target, alternatives, onOpenMerchant,
        onRepeat = { draft = it },
        onAdd = { dish ->
            scope.launch {
                try {
                    container.preferencesRepository.addDishAlternative(
                        dish.copy(createdAtEpochMillis = container.clock.nowEpochMillis()),
                    )
                    notifyUser("已加入本餐备选")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notifyUser("加入失败，请重试")
                }
            }
        },
    )
    draft?.let { initial ->
        val now = remember(initial) { container.clock.nowEpochMillis() }
        val dismiss = { if (!saving) draft = null }
        Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            MealRecordEditorScreen(
                existing = null,
                prefill = initial,
                nowEpochMillis = now,
                zoneId = container.clock.zoneId(),
                availableMerchants = merchants,
                photoPort = container.mealPhotoPort,
                onBack = dismiss,
                onSave = { edited ->
                    if (!saving) {
                        saving = true
                        scope.launch {
                            try {
                                container.mealRecordRepository.upsert(edited)
                                draft = null
                                notifyUser("已记一餐")
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                notifyUser("保存失败，请检查后重试")
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
            )
        }
    }
}

@Composable
internal fun RecentMealsToggle(): Boolean {
    var expanded by remember { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().testTag("recent_meals_toggle").semantics {
            stateDescription = if (expanded) "已展开" else "已收起"
        },
    ) {
        Text("最近吃过")
        Text(if (expanded) "  收起" else "  展开")
    }
    return expanded
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecentMealRows(
    records: List<MealRecord>,
    merchants: List<MerchantProfile>,
    target: Pair<Long, MealSlot>?,
    alternatives: List<DishAlternative>,
    onOpenMerchant: (String) -> Unit,
    onRepeat: (MealRecordDraft) -> Unit,
    onAdd: (DishAlternative) -> Unit,
) {
    val active = merchants.map { it.merchant }.filter { !it.isArchived && it.deletedAtEpochMillis == null }
        .associateBy { it.id }
    Column(Modifier.fillMaxWidth()) {
        if (records.isEmpty()) Text("暂无用餐记录")
        records.forEach { record ->
            val draft = record.repeatDraft(active.keys)
            val merchant = draft.merchantId?.let { active[it] }
            val shop = merchant?.name ?: draft.merchantNameSnapshot
            val name = draft.itemNames.joinToString("、")
            val title = listOfNotNull(name, shop).filter { it.isNotBlank() }.joinToString(" · ")
            HorizontalDivider()
            Text(title.ifBlank { "未记菜名" }, style = MaterialTheme.typography.titleMedium)
            FlowRow(Modifier.fillMaxWidth()) {
                TextButton(onClick = { onRepeat(draft) }) { Text("再吃一次") }
                if (merchant != null) {
                    TextButton(onClick = { onOpenMerchant(merchant.id) }) { Text("看商家") }
                }
                if (target != null && title.isNotBlank()) {
                    val dish = DishAlternative(
                        day = target.first, slot = target.second,
                        dishName = name.ifBlank { title },
                        merchantId = merchant?.id, merchantName = shop,
                        sourceLabel = "最近吃过",
                    )
                    val added = alternatives.any { it.identity == dish.identity }
                    TextButton(enabled = !added, onClick = { onAdd(dish) }) {
                        Text(if (added) "已加入本餐备选" else "加入本餐备选")
                    }
                }
            }
        }
    }
}

