package com.campuseats.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.campus.SharedActivity
import com.campuseats.foodart.FoodArtInput
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ActivityShareTicket(activity: SharedActivity, zone: ZoneId, sharedAt: String, status: String) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val date = activity.mealDay?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofPattern("M月d日")) }
    val meal = listOfNotNull(date, activity.slot?.displayName).joinToString(" · ")
    LibrarySurface {
        ShareCover(activity.mode.displayName, activity.merchant, meal,
            FoodArtInput(merchant = activity.merchant, merchantView = true))
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TicketFact(Icons.Outlined.Schedule, "截单时间",
                activity.cutoff?.let { displayTime(it, zone) } ?: "待核实")
            if (activity.points.isNotEmpty()) {
                TicketFact(Icons.Outlined.LocationOn, "取餐点", activity.points.joinToString("、"))
            }
            if (activity.summary.isNotBlank()) Text(activity.summary, style = type.bodyLarge)
        }
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val y = size.height / 2
            drawLine(colors.outlineVariant, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
            for (x in listOf(0f, size.width)) drawCircle(colors.background, y, Offset(x, y))
        }
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$sharedAt 分享", style = type.bodySmall, color = colors.onSurfaceVariant)
            Text(status,
                style = type.titleSmall, color = colors.primary)
        }
    }
}

@Composable
private fun TicketFact(icon: ImageVector, label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}
