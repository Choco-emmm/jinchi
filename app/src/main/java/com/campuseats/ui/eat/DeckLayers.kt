package com.campuseats.ui.eat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.storage.ExplorationLevel
import com.campuseats.storage.MealSlot
import com.campuseats.ui.theme.mealPosterAccent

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

private fun Recommendation.posterSource(): String {
    val price = pantryItem?.referencePriceCents ?: referencePriceCents
    return when {
        price != null && price > 0 -> "参考 ${Money.formatYuan(price)}"
        pantryItem != null -> "家里囤货"
        session != null -> "校园团餐"
        else -> profile.merchant.supplyMode.displayName
    }
}

@Composable
internal fun FoodPoster(
    card: Recommendation,
    slot: MealSlot?,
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
    val ink = PosterPalette.ink
    val paper = PosterPalette.posterPaper
    val yellow = PosterPalette.posterYellow
    val green = PosterPalette.posterGreen
    val orange = PosterPalette.posterOrange
    val priceCents = card.pantryItem?.referencePriceCents ?: card.referencePriceCents
    val subtitle = listOfNotNull(
        slot?.displayName,
        card.session?.summary?.takeIf { it.isNotBlank() }
            ?: card.currentMenu
            ?: card.profile.merchant.supplyMode.displayName,
    ).joinToString(" · ")
    Surface(
        modifier = Modifier.fillMaxWidth().padding(end = 5.dp, bottom = 5.dp)
            .testTag("eat_recommendation_card"),
        shape = RoundedCornerShape(20.dp),
        color = paper,
        contentColor = ink,
        border = BorderStroke(2.dp, ink),
        shadowElevation = 0.dp,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(192.dp)
                    .background(yellow)
                    .clickable(onClickLabel = "查看详情", onClick = onDetail)
                    .testTag("food_poster_body"),
            ) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(168.dp)
                        .graphicsLayer { rotationY = tilt.value },
                ) {
                    RecommendationArt(card, Modifier.fillMaxSize())
                }
                Row(
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "今吃推荐",
                        color = paper,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(ink)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    Icon(
                        imageVector = Icons.Default.FavoriteBorder,
                        contentDescription = null,
                        tint = ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(8.dp).align(Alignment.BottomCenter),
                ) {
                    repeat(18) { index ->
                        Box(
                            Modifier.weight(1f).fillMaxHeight()
                                .background(if (index % 2 == 0) ink else paper),
                        )
                    }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "查看详情", onClick = onDetail),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        card.merchantName,
                        modifier = Modifier.weight(1f).testTag("eat_recommendation_name"),
                        fontSize = 23.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (priceCents != null && priceCents > 0) {
                        Text(
                            if (priceCents % 100 == 0L) "¥${priceCents / 100}" else Money.formatYuan(priceCents),
                            fontSize = 21.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = ink,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                Text(
                    subtitle,
                    fontSize = 12.5.sp,
                    color = PosterPalette.posterCaption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (card.session != null && card.currentMenu == null && card.referencePriceCents == null) {
                    Text(
                        "暂无本场菜单",
                        fontSize = 12.5.sp,
                        color = PosterPalette.posterCaption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (fact != null) Text(
                    fact,
                    modifier = Modifier.testTag("flip_fact_reason"),
                    fontSize = 12.sp,
                    color = PosterPalette.posterCaption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(7.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    val padding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                    val shape = RoundedCornerShape(10.dp)
                    OutlinedButton(
                        onNext,
                        Modifier.weight(1f).testTag("eat_next_button"),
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
                        Modifier.weight(1f).testTag("eat_ask_ai_button"),
                        shape = shape,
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
                        Modifier.weight(1f).testTag("eat_choose_button"),
                        shape = shape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = orange,
                            contentColor = PosterPalette.onAction,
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
