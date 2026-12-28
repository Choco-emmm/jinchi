package com.campuseats.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.campus.FoodListTemporaryFlip
import com.campuseats.storage.backup.CampusListDraft

/** Pass the reader's visible, applicable FoodListEntry keys. Remove on dismissal. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoodListTemporaryFlipSheet(
    draft: CampusListDraft,
    visibleApplicableKeys: Set<String>,
    onDismiss: () -> Unit,
    onImportMerchant: ((FoodListEntry) -> Unit)? = null,
) {
    var session by remember(draft, visibleApplicableKeys) {
        mutableStateOf(
            FoodListTemporaryFlip.start(
                FoodListSections.orderedEntries(draft),
                visibleApplicableKeys,
                keyOf = FoodListEntry::entryKey,
            ),
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("食单内临时翻牌", style = MaterialTheme.typography.titleLarge)
            val card = session.current
            if (card == null) {
                Text("当前食单范围内没有可翻的条目")
            } else {
                Text(card.displayName, style = MaterialTheme.typography.headlineSmall)
                when (card) {
                    is FoodListEntry.MerchantEntry -> Text("食单商家")
                    is FoodListEntry.RecommendationEntry -> {
                        Text("食单推荐")
                        val source = card.recommendation.run { merchantName.ifBlank { placeName } }
                        if (source.isNotBlank()) Text(source)
                    }
                }
                // List metadata has no live opening evidence, even with a cutoff rule.
                if (card !is FoodListEntry.MerchantEntry || card.merchant.supplyMode != "ON_SITE") {
                    Text("今日开团情况未知")
                }
                if (session.tentativePick == null) {
                    Button(onClick = { session = session.choose() }) { Text("就吃这个") }
                } else {
                    Text("已暂选，退出即清除。未下单、未记餐。")
                }
                if (session.canFlip) {
                    TextButton(onClick = { session = session.flip() }) { Text("再翻一张") }
                }
                if (onImportMerchant != null) {
                    TextButton(onClick = { onImportMerchant(card) }) { Text("导入商家资料") }
                }
            }
            TextButton(onClick = onDismiss) { Text("返回食单") }
        }
    }
}
