package com.campuseats.ui.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.R
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.RulePackMerchant
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 第二轮原型「加入食单」面板：列出本机食单，点上即可把当前商家整理进去；
 * 右上「新建」直接创建一份包含该商家的新草稿。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MerchantJoinFoodListSheet(
    container: AppContainer,
    merchantId: String,
    merchantName: String,
    supplyMode: String,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var drafts by remember { mutableStateOf<List<CampusListDraft>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(merchantId) {
        drafts = runCatching { container.campusListDraftStore.list() }.getOrDefault(emptyList())
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PosterPalette.cream,
    ) {
        val ink = PosterPalette.ink
        val muted = PosterPalette.muted
        val orange = PosterPalette.listAction
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
                .testTag("merchant_join_food_list_sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.fillMaxWidth()) {
                Text(
                    "加入食单",
                    fontSize = 21.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.CenterStart).size(32.dp),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = ink)
                }
                Text(
                    "＋ 新建",
                    color = orange,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !busy) {
                            if (busy) return@clickable
                            busy = true
                            scope.launch {
                                val now = container.clock.nowEpochMillis()
                                val draft = CampusListDraft(
                                    id = UUID.randomUUID().toString(),
                                    name = "我的${merchantName}食单",
                                    author = "我",
                                    note = "",
                                    merchants = mapOf(
                                        merchantId to RulePackMerchant(
                                            name = merchantName,
                                            supplyMode = supplyMode,
                                        ),
                                    ),
                                    cover = ListCover(
                                        kind = ListCover.KIND_ILLUSTRATION,
                                        illustration = FoodListCoverTheme.STICKER_COLLAGE,
                                    ),
                                )
                                runCatching { container.campusListDraftStore.save(draft) }
                                    .onSuccess {
                                        onMessage("已新建《${draft.name}》并加入")
                                        onDismiss()
                                    }
                                    .onFailure { onMessage("新建食单失败，请重试") }
                                busy = false
                            }
                        }
                        .testTag("merchant_join_food_list_new")
                        .padding(6.dp),
                )
            }
            Text(merchantName, fontSize = 12.sp, color = muted)
            if (drafts.isEmpty()) {
                Text(
                    "还没有本机食单草稿，点右上角「＋ 新建」把这家店整理进去。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            drafts.forEach { draft ->
                JoinDraftRow(
                    draft = draft,
                    ink = ink,
                    muted = muted,
                    enabled = !busy,
                    onClick = {
                        if (busy) return@JoinDraftRow
                        busy = true
                        scope.launch {
                            val existing = draft.merchants[merchantId]
                            val entry = existing ?: RulePackMerchant(
                                        name = merchantName,
                                        supplyMode = supplyMode,
                                    )
                                val next = draft.copy(
                                    merchants = draft.merchants + (merchantId to entry),
                                    hasRevisionDetails = true,
                                )
                            runCatching { container.campusListDraftStore.save(next) }
                                .onSuccess {
                                    onMessage("已加入《${draft.name}》")
                                    onDismiss()
                                }
                                .onFailure { onMessage("加入食单失败，请重试") }
                            busy = false
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun JoinDraftRow(
    draft: CampusListDraft,
    ink: Color,
    muted: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val theme = draft.cover?.illustration ?: FoodListCoverTheme.STICKER_COLLAGE
    val bg = when (theme) {
        FoodListCoverTheme.WRAPPING_PAPER -> PosterPalette.coverLavender
        FoodListCoverTheme.MENU_CHALKBOARD -> PosterPalette.coverGreen
        FoodListCoverTheme.RETRO_POSTER -> PosterPalette.coverCoral
        FoodListCoverTheme.JUBAO_THEME -> PosterPalette.coverMint
        else -> PosterPalette.posterYellow
    }
    val art = when (theme) {
        FoodListCoverTheme.WRAPPING_PAPER -> R.drawable.food_w02_sandwich
        FoodListCoverTheme.RETRO_POSTER -> R.drawable.food_b10_croissant
        else -> R.drawable.food_r03_thai_basil_rice
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag("merchant_join_draft_${draft.id}")
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 54.dp, height = 46.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bg),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                painter = painterResource(art),
                contentDescription = null,
                modifier = Modifier.size(38.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(draft.name, fontWeight = FontWeight.ExtraBold, color = ink, fontSize = 16.sp)
            Text(
                "${draft.merchants.size} 个推荐",
                fontSize = 12.sp,
                color = muted,
            )
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = muted)
    }
}