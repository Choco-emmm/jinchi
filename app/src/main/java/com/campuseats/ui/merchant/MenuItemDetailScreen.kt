package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.storage.MenuItemEntry
import com.campuseats.storage.MenuItemPriceHistory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HISTORY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-M-d HH:mm")

/**
 * 单品档案详情（#560 / ADR-0031）：基础资料（名称、别名、所属商家 / 档口位置、规格与当前参考价）
 * 与参考价历史。后续 #561 实付明细、#564 单品短评在本页预留扩展位；不替代按菜名聚合的 DishDetailScreen。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuItemDetailScreen(
    entry: MenuItemEntry,
    history: List<MenuItemPriceHistory>,
    merchantName: String?,
    placeName: String?,
    zoneId: ZoneId,
    onBack: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("menu_item_detail_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(entry.item.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (entry.item.aliases.isNotEmpty()) {
                        Text("别名：${entry.item.aliases.joinToString("、")}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!merchantName.isNullOrBlank()) {
                        Text("所属商家：$merchantName", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!placeName.isNullOrBlank()) {
                        Text("档口位置：$placeName", style = MaterialTheme.typography.bodyMedium)
                    }
                    val currentPrice = entry.item.referencePriceCents
                    Text(
                        text = if (currentPrice != null) "当前参考价：${Money.formatYuan(currentPrice)}" else "参考价未填",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (entry.variants.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("规格", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        entry.variants.forEach { variant ->
                            Text(
                                text = buildList {
                                    add(variant.name)
                                    variant.referencePriceCents?.let { add(Money.formatYuan(it)) }
                                }.joinToString("："),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("参考价历史", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (history.isEmpty()) {
                        Text("还没有调价记录。", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        history.forEach { record ->
                            val time = Instant.ofEpochMilli(record.recordedAtEpochMillis)
                                .atZone(zoneId).format(HISTORY_FORMATTER)
                            Text(
                                text = "${Money.formatYuan(record.priceCents)} · $time",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}
