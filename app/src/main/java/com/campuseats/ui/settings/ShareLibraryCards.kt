package com.campuseats.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.foodart.FoodArtInput
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.theme.PosterPalette

@Composable
internal fun ShareCover(kicker: String, title: String, subtitle: String, art: FoodArtInput) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.45f
    val type = MaterialTheme.typography
    val accent = if (dark) PosterPalette.ticketDarkLink else PosterPalette.ticketLink
    Surface(
        color = if (dark) PosterPalette.miniDarkPaper else PosterPalette.miniPaper,
        contentColor = if (dark) PosterPalette.cream else PosterPalette.ink,
    ) {
        Row(Modifier.fillMaxWidth().drawBehind {
            val step = 7.dp.toPx()
            for (x in 0..(size.width / step).toInt()) {
                for (y in 0..(size.height / step).toInt()) {
                    drawCircle(accent.copy(alpha = 0.14f), 0.7.dp.toPx(), Offset(x * step, y * step))
                }
            }
        }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(kicker, style = type.labelLarge, color = accent, fontWeight = FontWeight.Bold)
                Text(title, Modifier.semantics { heading() }, style = type.headlineSmall, fontWeight = FontWeight.Black)
                if (subtitle.isNotBlank()) Text(subtitle, style = type.bodyMedium)
            }
            Surface(Modifier.padding(start = 8.dp).size(86.dp), shape = CircleShape,
                color = PosterPalette.framePaper, border = BorderStroke(2.dp, PosterPalette.posterRim)) {
                FoodArtImage(art, Modifier.fillMaxSize().padding(4.dp))
            }
        }
    }
}

@Composable
internal fun LibrarySurface(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        color = colors.surfaceContainer, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(content = content)
    }
}

@Composable
internal fun ImportSummary(imported: Int, followed: Int, updates: Int, status: String, busy: Boolean, check: () -> Unit) {
    LibrarySurface {
        ShareCover("我的食单", if (updates > 0) "$updates 份食单有更新" else "已导入 $imported 份",
            if (updates > 0) "已导入 $imported 份 · 关注 $followed 份" else "关注 $followed 份",
            FoodArtInput(item = "可颂"))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(status, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(enabled = !busy, onClick = check) {
                Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("检查更新")
            }
        }
    }
}

@Composable
internal fun LibraryCard(title: String, subtitle: String, badge: String, content: @Composable ColumnScope.() -> Unit) {
    LibrarySurface {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(badge, Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
internal fun LibraryDisclosure(label: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            if (expanded) "收起" else "展开")
    }
    if (expanded) content()
}
