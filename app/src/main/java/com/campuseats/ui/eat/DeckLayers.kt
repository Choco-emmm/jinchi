package com.campuseats.ui.eat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.storage.ExplorationLevel

internal fun deckBackLayerCount(candidateCount: Int): Int {
    return when {
        candidateCount <= 1 -> 0
        candidateCount == 2 -> 1
        else -> 2
    }
}

internal fun MealDeck.nextPoster(pool: List<Recommendation>) {
    if (cursor < history.lastIndex) {
        cursor++
        return
    }
    val remaining = queue.choices(pool.filter { candidate -> history.none { it.key == candidate.key } })
    if (history.size >= 5 || remaining.isEmpty()) {
        cursor = history.size
        finishRound()
        return
    }
    val level = when (preference) {
        "熟悉" -> ExplorationLevel.CAUTIOUS
        "尝新" -> ExplorationLevel.ADVENTUROUS
        else -> ExplorationLevel.BALANCED
    }
    val choices = remaining.filter { it.key !in seen }.ifEmpty { remaining }
    val pick = drawMealCard(choices, history, aiOrder, level)
    history += pick
    seen += pick.key
    cursor = history.lastIndex
}

private fun Modifier.printShadow(color: Color, radius: Int, depth: Int) = drawBehind {
    drawRoundRect(color, Offset(0f, depth.dp.toPx()), size, CornerRadius(radius.dp.toPx()))
}

private fun DrawScope.sparkle(x: Float, y: Float, arm: Float, color: Color) {
    val shape = Path().apply {
        moveTo(x, y - arm)
        quadraticTo(x, y, x + arm, y)
        quadraticTo(x, y, x, y + arm)
        quadraticTo(x, y, x - arm, y)
        quadraticTo(x, y, x, y - arm)
        close()
    }
    drawPath(shape, color)
}

@Composable
private fun PosterBackdrop(ink: Color, dark: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val dot = if (dark) ink.copy(alpha = 0.12f) else PosterPalette.posterDot
        val pitch = 6.dp.toPx()
        for (row in 0..(size.height / pitch).toInt()) {
            for (col in 0..(size.width / pitch).toInt()) {
                drawCircle(dot, 0.9.dp.toPx(), Offset(col * pitch, row * pitch))
            }
        }
        // The prototype crops the lower arc behind the checker strip.
        val radius = minOf(size.width * 0.36f, size.height * 0.59f)
        val center = Offset(size.width / 2, size.height * 0.105f + radius)
        val rim = 7.dp.toPx()
        drawCircle(if (dark) PosterPalette.posterDarkRim else PosterPalette.posterRim, radius + rim, center)
        drawCircle(if (dark) PosterPalette.darkPaper else PosterPalette.posterPlate, radius, center)
        drawCircle(ink, radius, center, style = Stroke(2.dp.toPx()))
        sparkle(center.x - radius * 0.94f, size.height * 0.39f, 11.dp.toPx(), ink)
        sparkle(center.x - radius * 1.17f, size.height * 0.46f, 6.dp.toPx(), ink)
        sparkle(center.x + radius, size.height * 0.63f, 15.dp.toPx(), if (dark) PosterPalette.posterOrange else PosterPalette.posterSpark)
    }
}

@Composable
internal fun FoodPoster(
    card: Recommendation,
    position: Int,
    total: Int,
    pickupLocation: String?,
    kept: Boolean,
    onToggleKeep: () -> Unit,
    fact: String?,
    onDetail: () -> Unit,
    onNext: () -> Unit,
    onAskAi: () -> Unit,
    onChoose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    // Compose's animation clock applies the system duration scale, including zero.
    // Only the artwork tilts. The live body and actions never leave the hit tree.
    val tilt = remember { Animatable(0f) }
    LaunchedEffect(card.key) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) {
            tilt.snapTo(0f)
            return@LaunchedEffect
        }
        tilt.snapTo(-32f)
        tilt.animateTo(0f, tween(180))
    }
    val dark = colors.surface.luminance() < 0.5f
    val ink = if (dark) PosterPalette.cream else PosterPalette.ink
    val paper = if (dark) PosterPalette.darkPaper else PosterPalette.framePaper
    val caption = if (dark) PosterPalette.darkMuted else PosterPalette.posterCaption
    val yellow = if (dark) PosterPalette.darkArtBackground else PosterPalette.frameYellow
    val green = PosterPalette.posterGreen
    val orange = PosterPalette.frameOrange
    val priceCents = card.pantryItem?.referencePriceCents ?: card.referencePriceCents
    val subtitle = when {
        card.pantryItem != null -> "家里囤货 · ${card.pantryItem.storageType.displayName}"
        !pickupLocation.isNullOrBlank() -> "取餐 · $pickupLocation"
        card.session != null && card.currentMenu == null && priceCents == null -> "暂无本场菜单"
        else -> card.currentMenu ?: card.profile.merchant.supplyMode.displayName
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
            .printShadow(PosterPalette.ink, 12, 4).testTag("eat_recommendation_card"),
        shape = RoundedCornerShape(12.dp),
        color = paper,
        contentColor = ink,
        border = BorderStroke(2.dp, ink),
        shadowElevation = 0.dp,
    ) {
        Column {
            val largeText = LocalDensity.current.fontScale > 1.25f
            val screen = LocalConfiguration.current
            BoxWithConstraints(
                Modifier.fillMaxWidth().clipToBounds().background(yellow)
                    .clickable(onClickLabel = "查看详情", onClick = onDetail)
                    .testTag("food_poster_body"),
            ) {
                val compact = largeText || screen.screenHeightDp < 740
                val artHeight = (maxWidth * if (compact) 0.55f else 0.64f).coerceAtMost(240.dp)
                Spacer(Modifier.height(artHeight))
                Box(Modifier.matchParentSize()) { PosterBackdrop(ink, dark) }
                Box(
                    Modifier.align(Alignment.Center).offset(y = artHeight * 0.04f)
                        .size(minOf(artHeight * 0.82f, maxWidth * 0.57f))
                        .graphicsLayer { rotationY = tilt.value },
                    contentAlignment = Alignment.Center,
                ) {
                    RecommendationArt(card, Modifier.fillMaxSize(), poster = true)
                }
                Text(
                    "${position.toString().padStart(2, '0')} / ${total.toString().padStart(2, '0')}",
                    color = paper,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                        .background(ink)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
                IconButton(
                    onClick = onToggleKeep,
                    modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).testTag("eat_keep_button"),
                ) {
                    Icon(
                        imageVector = if (kept) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = if (kept) "已留备选" else "留备选",
                        tint = ink,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Canvas(Modifier.fillMaxWidth().height(14.dp).align(Alignment.BottomCenter)) {
                    drawRect(ink)
                    val cell = size.width / 27f
                    for (i in 0..26 step 2) {
                        drawRect(paper, Offset(i * cell, 0f), Size(cell, size.height - 1.6.dp.toPx()))
                    }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "查看详情", onClick = onDetail),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        card.merchantName,
                        modifier = Modifier.weight(1f).testTag("eat_recommendation_name"),
                        fontSize = if (card.merchantName.length > 9) 19.sp else 26.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (priceCents != null && priceCents > 0) {
                        Text(
                            if (priceCents % 100 == 0L) "¥${priceCents / 100}" else Money.formatYuan(priceCents),
                            fontSize = 23.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = ink,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        subtitle,
                        fontSize = 12.5.sp,
                        color = caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (fact != null) Text(
                        fact,
                        modifier = Modifier.testTag("flip_fact_reason"),
                        fontSize = 12.sp,
                        color = caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    val padding = PaddingValues(horizontal = 2.dp, vertical = 9.dp)
                    val shape = RoundedCornerShape(6.dp)
                    OutlinedButton(
                        onNext,
                        Modifier.weight(0.87f).heightIn(min = 48.dp).printShadow(PosterPalette.ink, 6, 2).testTag("eat_next_button"),
                        shape = shape,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = paper,
                            contentColor = ink,
                        ),
                        border = BorderStroke(1.3.dp, ink),
                        contentPadding = padding,
                    ) {
                        Text("换一个", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Button(
                        onAskAi,
                        Modifier.weight(1.12f).heightIn(min = 48.dp).printShadow(PosterPalette.ink, 6, 2).testTag("eat_ask_ai_button"),
                        shape = shape,
                        border = BorderStroke(1.5.dp, ink),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = green,
                            contentColor = PosterPalette.onAction,
                        ),
                        contentPadding = padding,
                    ) {
                        Text("AI 帮我选", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Button(
                        onChoose,
                        Modifier.weight(1f).heightIn(min = 48.dp).printShadow(PosterPalette.ink, 6, 2).testTag("eat_choose_button"),
                        shape = shape,
                        border = BorderStroke(1.5.dp, ink),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = orange,
                            contentColor = PosterPalette.ink,
                        ),
                        contentPadding = padding,
                    ) {
                        Text("就吃这个", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}
