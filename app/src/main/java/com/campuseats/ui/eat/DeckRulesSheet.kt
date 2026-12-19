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
                "翻牌是本地加权随机：先按本餐条件筛候选，再按店铺印象、近期用餐、快截单等打分，分数越高越容易抽到，但不保证出现。",
                "每轮最多 5 张，同一轮不重复；第一张只在分数最高 20 分以内的候选里抽，避免太离谱。",
                "跨轮优先翻本餐还没翻过的店；全翻完后回到全池重新抽。",
                "「本餐从头再翻」（重新洗牌）会把翻过的店放回牌堆，已留备选和本餐条件不会清空。",
                "翻牌不调用 AI、不需要联网；AI 推荐在下方「AI 帮我选」区，独立于翻牌。",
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