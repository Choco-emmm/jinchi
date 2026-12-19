package com.campuseats.ui.purchase

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/**
 * 「开团·囤货」顶栏的单一采购建议入口：开团 / 囤货两个子页签共用同一个弹层，
 * 不再各自在内容顶部保留整张引导卡。
 */
@Composable
fun PurchaseAdviceTopBarAction(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.testTag("topbar_purchase_advice"),
    ) {
        Icon(
            imageVector = Icons.Default.AutoAwesome,
            contentDescription = "采购建议",
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}