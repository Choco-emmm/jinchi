package com.campuseats.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.ui.theme.LocalSemanticColors
import com.campuseats.ui.theme.ToastCocoa
import com.campuseats.ui.theme.ToastOrange

/** 官网笑脸碗的 52 × 48 画布，蒸汽和碗沿随页面墨色变化。 */
@Composable
fun JinchiBowl(modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.size(32.dp)) {
        scale(size.minDimension / 52f, pivot = Offset.Zero) {
            val stroke = Stroke(3.5f, cap = StrokeCap.Round)
            val bowl = Path().apply {
                moveTo(4f, 19f)
                quadraticTo(5f, 41f, 26f, 41f)
                quadraticTo(47f, 41f, 48f, 19f)
                close()
            }
            drawPath(bowl, ToastOrange)
            drawPath(bowl, ink, style = stroke)
            drawPath(Path().apply {
                moveTo(20f, 44f)
                lineTo(32f, 44f)
                for (x in listOf(15f, 24f, 33f)) {
                    moveTo(x, 13f)
                    quadraticTo(x - 4f, 9f, x + 1f, 4f)
                }
            }, ink, style = stroke)
            drawPath(Path().apply {
                moveTo(18f, 26f)
                lineTo(18f, 28f)
                moveTo(34f, 26f)
                lineTo(34f, 28f)
                moveTo(22f, 30f)
                quadraticTo(26f, 36f, 30f, 30f)
            }, ToastCocoa, style = stroke)
        }
    }
}

@Composable
fun Modifier.jinchiBrush(): Modifier {
    val gold = LocalSemanticColors.current.brush
    return drawBehind {
        val (w, h) = size
        drawPath(Path().apply {
            moveTo(0f, h * .77f)
            lineTo(w, h * .71f)
            lineTo(w * .96f, h * .92f)
            lineTo(w * .02f, h * .98f)
            lineTo(w * .06f, h * .87f)
            close()
        }, gold)
    }
}

@Composable
fun JinchiTitle(title: String, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        JinchiBowl()
        Spacer(Modifier.width(8.dp))
        Text(
            title,
            modifier = modifier.jinchiBrush(),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Black,
        )
    }
}
