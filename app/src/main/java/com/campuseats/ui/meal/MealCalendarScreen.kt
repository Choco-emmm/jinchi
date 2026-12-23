package com.campuseats.ui.meal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealCalendarDay
import com.campuseats.storage.groupByMealDay
import com.campuseats.ui.components.JinchiCard
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 饮食日历（B35 / 规格 132）：按自然月用食物插画回顾本人记录，与群团日历各自独立、互不回写。
 * 点选某天进入日视图；当天无记录时留空，不补造餐。补记按钮按所选日期新建一餐。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MealCalendarScreen(
    records: List<MealRecord>,
    merchantNames: Map<String, String>,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    hideAmounts: Boolean,
    onEditRecord: (MealRecord) -> Unit,
    onCreateRecordForDay: (LocalDate) -> Unit,
    onBack: () -> Unit,
) {
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
    val dayMap = remember(records, zoneId, nowEpochMillis) {
        records.groupByMealDay(zoneId = zoneId, nowEpochMillis = nowEpochMillis)
    }
    var shownMonth by remember { mutableStateOf(YearMonth.from(today)) }
    var selectedDate by remember { mutableStateOf(today) }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = "饮食日历",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("calendar_top_bar_title"),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("calendar_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { shownMonth = shownMonth.minusMonths(1) }, modifier = Modifier.testTag("calendar_prev_month")) {
                        Icon(Icons.Default.ChevronLeft, contentDescription = "上一月")
                    }
                    Text(
                        "${shownMonth.year} 年 ${shownMonth.monthValue} 月",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    IconButton(onClick = { shownMonth = shownMonth.plusMonths(1) }, modifier = Modifier.testTag("calendar_next_month")) {
                        Icon(Icons.Default.ChevronRight, contentDescription = "下一月")
                    }
                }
            }
            item {
                CalendarGrid(
                    shownMonth = shownMonth,
                    dayMap = dayMap,
                    today = today,
                    selectedDate = selectedDate,
                    onSelectDay = { selectedDate = it },
                )
            }

            val selected = dayMap[selectedDate]
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        DateTimeFormatter.ofPattern("M月d日").format(selectedDate),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FilledTonalButton(
                        onClick = { onCreateRecordForDay(selectedDate) },
                        modifier = Modifier.testTag("calendar_add_for_day"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("补记一餐")
                    }
                }
            }

            if (selected == null || selected.records.isEmpty()) {
                item {
                    Text(
                        "这一天还没有记录。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("calendar_day_empty"),
                    )
                }
            } else {
                items(selected.records, key = { it.id }) { record ->
                    CalendarRecordRow(
                        record = record,
                        merchantName = record.merchantId?.let { merchantNames[it] }
                            ?: record.merchantNameSnapshot
                            ?: "未绑定商家",
                        zoneId = zoneId,
                        hideAmounts = hideAmounts,
                        onClick = { onEditRecord(record) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CalendarGrid(
    shownMonth: YearMonth,
    dayMap: Map<LocalDate, MealCalendarDay>,
    today: LocalDate,
    selectedDate: LocalDate,
    onSelectDay: (LocalDate) -> Unit,
) {
    val weekLabels = listOf("一", "二", "三", "四", "五", "六", "日")
    Row(Modifier.fillMaxWidth()) {
        weekLabels.forEach { label ->
            Text(
                label,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    val first = shownMonth.atDay(1)
    val leadingBlank = first.dayOfWeek.value - 1 // Monday = 1
    val daysInMonth = shownMonth.lengthOfMonth()
    val cells = buildList {
        repeat(leadingBlank) { add(null) }
        for (day in 1..daysInMonth) add(shownMonth.atDay(day))
        while (size % 7 != 0) add(null)
    }
    cells.chunked(7).forEach { week ->
        Row(Modifier.fillMaxWidth()) {
            week.forEach { date ->
                Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp)) {
                    if (date != null) {
                        CalendarDayCell(
                            date = date,
                            day = dayMap[date],
                            isToday = date == today,
                            isSelected = date == selectedDate,
                            onClick = { onSelectDay(date) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDayCell(
    date: LocalDate,
    day: MealCalendarDay?,
    isToday: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    JinchiCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxSize()
            .testTag("calendar_day_$date"),
    ) {
        Column(
            Modifier.fillMaxSize().padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                date.dayOfMonth.toString(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal,
                color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            val arts = day?.records.orEmpty().take(3)
            Row(horizontalArrangement = Arrangement.Center) {
                arts.forEach { record ->
                    MealArtwork(record.merchantId, record.itemNames, Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun CalendarRecordRow(
    record: MealRecord,
    merchantName: String,
    zoneId: ZoneId,
    hideAmounts: Boolean,
    onClick: () -> Unit,
) {
    JinchiCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("calendar_record_${record.id}"),
    ) {
        Row(
            Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MealArtwork(record.merchantId, record.itemNames, Modifier.size(40.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(merchantName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                val itemsText = record.itemNames.joinToString("、").take(40)
                if (itemsText.isNotEmpty()) {
                    Text(itemsText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!hideAmounts) {
                Text(
                    record.paidPriceText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
