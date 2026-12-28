package com.campuseats.ui.eat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.storage.ExplorationLevel
import com.campuseats.storage.MealSlot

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
    val accent = when (slot) {
        MealSlot.BREAKFAST, MealSlot.BRUNCH -> Color(0xFFFFB538)
        MealSlot.LUNCH -> Color(0xFF41B68B)
        MealSlot.SNACK -> Color(0xFFDC83AB)
        MealSlot.DINNER -> Color(0xFFF27E51)
        MealSlot.LATE_NIGHT -> Color(0xFF8893ED)
        null -> colors.primary
    }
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
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("eat_recommendation_card"),
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        Column {
            Surface(color = accent.copy(alpha = 0.14f), contentColor = colors.onSurface) {
                Column(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "查看详情", onClick = onDetail)
                        .testTag("food_poster_body").padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RecommendationArt(card, Modifier.size(144.dp).graphicsLayer { rotationY = tilt.value })
                    Text(
                        card.merchantName, style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(card.posterSource(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium)
                        if (card.session != null && card.currentMenu == null && card.referencePriceCents == null) {
                            Text("暂无本场菜单", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (fact != null) Text(
                        fact, modifier = Modifier.testTag("flip_fact_reason"), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val padding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
                val shape = RoundedCornerShape(12.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onNext, Modifier.weight(1f).testTag("eat_next_button"),
                        shape = shape, contentPadding = padding) { Text("换一个") }
                    OutlinedButton(onAskAi, Modifier.weight(1f).testTag("eat_ask_ai_button"),
                        shape = shape, contentPadding = padding) { Text("AI 帮我选") }
                }
                Button(onChoose, Modifier.fillMaxWidth().testTag("eat_choose_button"),
                    shape = shape) { Text("就吃这个") }
            }
        }
    }
}
