package com.campuseats.ui.eat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.ui.theme.PosterPalette

/** The receipt owns the primary space until the user chooses to resume this meal. */
internal val LocalCompactMealPoster = staticCompositionLocalOf { false }

@Composable
internal fun CompactMealPoster(
    card: Recommendation,
    meal: String,
    position: Int,
    total: Int,
    pickupLocation: String?,
    onExpand: () -> Unit,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val ink = if (dark) PosterPalette.cream else PosterPalette.ink
    val largeText = LocalDensity.current.fontScale > 1.25f
    val source = when {
        card.pantryItem != null -> "家里囤货 · ${card.pantryItem.storageType.displayName}"
        !pickupLocation.isNullOrBlank() -> "取餐 · $pickupLocation"
        else -> card.profile.merchant.supplyMode.displayName
    }
    val price = (card.pantryItem?.referencePriceCents ?: card.referencePriceCents)?.takeIf { it > 0 }
    Surface(
        onClick = onExpand,
        modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp)
            .drawBehind { drawRect(PosterPalette.ink, topLeft = Offset(0f, 3.dp.toPx()), size = size) }
            .testTag("compact_meal_poster"),
        color = if (dark) PosterPalette.miniDarkPaper else PosterPalette.miniPaper,
        contentColor = ink,
        border = BorderStroke(1.5.dp, if (dark) PosterPalette.miniDarkBorder else ink),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 118.dp).padding(start = 13.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    "${meal}翻牌 · ${position.toString().padStart(2, '0')} / ${total.toString().padStart(2, '0')}",
                    style = MaterialTheme.typography.labelMedium,
                    color = ink.copy(alpha = 0.8f),
                )
                Text(
                    card.merchantName, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (price == null) source else "$source · ${Money.formatYuan(price)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "翻牌选$meal →", modifier = Modifier.padding(top = 4.dp),
                    color = if (dark) PosterPalette.miniDarkLink else PosterPalette.miniLink,
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                )
            }
            RecommendationArt(card, Modifier.size(if (largeText) 76.dp else 106.dp), poster = true)
        }
    }
}
