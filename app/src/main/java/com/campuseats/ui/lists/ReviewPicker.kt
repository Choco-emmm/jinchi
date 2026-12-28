package com.campuseats.ui.lists

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.storage.MealRecord
import com.campuseats.storage.backup.ListRecommendation
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun ReviewPicker(
    records: List<MealRecord>,
    subject: ReviewSubject?,
    zone: ZoneId,
    onQuote: (String) -> Unit,
) {
    val choices = remember(records, subject) { records.reviewsFor(subject) }
    if (choices.isEmpty()) return
    var expanded by remember(subject) { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.testTag("recommendation_review_picker"),
    ) {
        Text(if (expanded) "收起历史评价" else "引用历史评价（${choices.size}）")
    }
    if (expanded) {
        Text("选择一条填入推荐理由，可继续修改。", style = MaterialTheme.typography.bodySmall)
        choices.forEachIndexed { index, review ->
            val date = Instant.ofEpochMilli(review.time).atZone(zone).toLocalDate()
            TextButton(
                onClick = {
                    onQuote(review.text.take(ListRecommendation.MAX_REASON))
                    expanded = false
                },
                modifier = Modifier.testTag("recommendation_quote_$index"),
            ) {
                Text("$date · ${review.text}")
            }
        }
    }
}
