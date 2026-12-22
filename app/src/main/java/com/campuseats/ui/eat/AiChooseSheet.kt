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

/**
 * 「AI 帮我选」底部面板：从翻牌卡直接打开，展示目标餐次、可留空的单次要求、
 * 饮食偏好入口与推荐操作。面板内容复用 [DailyRecommendationSection]，沿用既有授权与
 * 模型配置，不另写模型调用或伪造结果；打开面板与本地翻牌都不额外发起请求。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiChooseSheet(
    targetMealLabel: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("ai_choose_sheet"),
    ) {
        AiChooseSheetContent(targetMealLabel, content)
    }
}

/**
 * 面板内容主体：标题（餐次）+ 推荐区块。抽出独立组合函数便于视觉证据在同一棵组合树下绘制。
 */
@Composable
internal fun AiChooseSheetContent(
    targetMealLabel: String,
    content: @Composable () -> Unit,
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
            text = "AI 帮我选 · $targetMealLabel",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        content()
    }
}
