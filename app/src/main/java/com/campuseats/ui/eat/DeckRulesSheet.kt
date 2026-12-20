package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** 翻牌规则说明面板：点牌组标题行的 info 入口打开，可下滑或点遮罩关闭。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeckRulesSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("eat_deck_rules_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "翻牌规则",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            listOf(
                "本地加权随机：按本餐条件、店铺印象、近期用餐与快截单优先抽选。",
                "每轮最多 5 张不重复；首张从高分候选中抽取。",
                "优先翻未看过的店，全翻完后自动重来。",
                "「重新洗牌」只重置牌堆，保留已选备选与本餐条件。",
                "翻牌纯本地离线；AI 推荐在下方「AI 帮我选」独立触发。",
            ).forEachIndexed { index, line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("eat_deck_rules_line_${index + 1}"),
                )
            }
        }
    }
}