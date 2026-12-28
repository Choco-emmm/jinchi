package com.campuseats.ui.lists

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.campuseats.ui.theme.FoodListCoverPalette
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.R
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.foodPictures
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.ui.components.LocalFoodArt

/**
 * 5 套内置暖调扁平插画封面主题的显式稳定编码。
 * 禁止使用 `::class.simpleName`、AI 生成、照片上传或原始编码输入框。
 */
object FoodListCoverTheme {
    const val STICKER_COLLAGE = "STICKER_COLLAGE"
    const val MENU_CHALKBOARD = "MENU_CHALKBOARD"
    const val RETRO_POSTER = "RETRO_POSTER"
    const val WRAPPING_PAPER = "WRAPPING_PAPER"
    const val JUBAO_THEME = "JUBAO_THEME"

    val all: List<String> = listOf(
        STICKER_COLLAGE,
        MENU_CHALKBOARD,
        RETRO_POSTER,
        WRAPPING_PAPER,
        JUBAO_THEME,
    )

    fun label(code: String): String = when (code) {
        STICKER_COLLAGE -> "食品贴纸拼贴"
        MENU_CHALKBOARD -> "菜单黑板"
        RETRO_POSTER -> "复古海报"
        WRAPPING_PAPER -> "包装纸"
        JUBAO_THEME -> "橘饱主题"
        else -> "食品贴纸拼贴"
    }

    fun subtitle(code: String): String = when (code) {
        STICKER_COLLAGE -> "明快暖黄 · 贴纸拼贴"
        MENU_CHALKBOARD -> "深墨绿底 · 粉笔菜单"
        RETRO_POSTER -> "暖橘珊瑚 · 复古刊头"
        WRAPPING_PAPER -> "浅薰衣草 · 礼袋纹样"
        JUBAO_THEME -> "抹茶青绿 · 橘饱伴食"
        else -> "明快暖黄 · 贴纸拼贴"
    }

    fun tagline(code: String): String = when (code) {
        STICKER_COLLAGE -> "Jinchi Special"
        MENU_CHALKBOARD -> "Jinchi Canteen"
        RETRO_POSTER -> "Jinchi Express"
        WRAPPING_PAPER -> "Jinchi Walks"
        JUBAO_THEME -> "Jinchi Jubao"
        else -> "Jinchi Special"
    }

    fun next(current: String): String {
        val index = all.indexOf(current)
        return if (index < 0) all.first() else all[(index + 1) % all.size]
    }
}

/**
 * 在浅色与烘焙咖啡深色主题下均保留封面辨识色与高对比度文字。
 */
fun coverPaletteFor(themeCode: String, darkTheme: Boolean): FoodListCoverPalette = when (themeCode) {
    FoodListCoverTheme.MENU_CHALKBOARD -> FoodListCoverPalette.menuChalkboard(darkTheme)
    FoodListCoverTheme.RETRO_POSTER -> FoodListCoverPalette.retroPoster(darkTheme)
    FoodListCoverTheme.WRAPPING_PAPER -> FoodListCoverPalette.wrappingPaper(darkTheme)
    FoodListCoverTheme.JUBAO_THEME -> FoodListCoverPalette.jubao(darkTheme)
    else -> FoodListCoverPalette.stickerCollage(darkTheme)
}

/**
 * 读取草稿当前生效的封面主题编码：优先保留已选有效主题，否则使用确定性自动推荐。
 */
fun resolveCoverThemeCode(draft: CampusListDraft): String {
    val persisted = draft.cover?.illustration
    if (persisted != null && persisted in FoodListCoverTheme.all) {
        return persisted
    }
    return FoodListAutoMetadata.generate(draft).defaultCoverTheme
}

@Composable
fun rememberCoverDrawables(draft: CampusListDraft, themeCode: String): List<Int> {
    val choices = LocalFoodArt.current
    return remember(draft.merchants, draft.recommendations, themeCode, choices) {
        if (themeCode == FoodListCoverTheme.JUBAO_THEME) {
            listOf(R.drawable.jubao_pick, R.drawable.jubao_loaf)
        } else {
            val fromEntries = buildList {
                draft.merchants.values.forEach { merchant ->
                    val dishName = merchant.recommendedDish?.name.orEmpty()
                    val input = FoodArtInput(
                        dish = dishName,
                        item = dishName,
                        merchant = merchant.name,
                        aliases = merchant.aliases,
                        merchantView = dishName.isBlank(),
                    )
                    val resolved = choices.resolve(input)
                    if (resolved.id != "food_g01_plate") {
                        foodPictures[resolved.id]?.drawable?.let { add(it) }
                    }
                }
                draft.recommendations.forEach { rec ->
                    val input = FoodArtInput(
                        item = rec.name,
                        merchant = rec.merchantName,
                    )
                    val resolved = choices.resolve(input)
                    if (resolved.id != "food_g01_plate") {
                        foodPictures[resolved.id]?.drawable?.let { add(it) }
                    }
                }
            }.distinct().take(3)
            val fallback = when (themeCode) {
                FoodListCoverTheme.WRAPPING_PAPER -> listOf(
                    R.drawable.food_w02_sandwich,
                    R.drawable.food_g02_bowl,
                    R.drawable.food_b10_croissant,
                )
                FoodListCoverTheme.RETRO_POSTER -> listOf(
                    R.drawable.food_b10_croissant,
                    R.drawable.food_r03_thai_basil_rice,
                    R.drawable.food_d01_boba,
                )
                else -> listOf(
                    R.drawable.food_r03_thai_basil_rice,
                    R.drawable.food_g02_bowl,
                    R.drawable.food_w02_sandwich,
                )
            }
            (fromEntries + fallback).distinct().take(3)
        }
    }
}

@Composable
fun rememberFoodEntryCoverDrawables(draft: CampusListDraft): List<Int> =
    rememberCoverDrawables(draft, FoodListCoverTheme.STICKER_COLLAGE)

internal fun resolveCoverPickerThumbnail(
    themeCode: String,
    entryDrawables: List<Int>,
): Int = if (themeCode == FoodListCoverTheme.JUBAO_THEME) {
    R.drawable.jubao_pick
} else {
    entryDrawables.firstOrNull() ?: R.drawable.jubao_pick
}

/**
 * A 版暖调扁平插画封面卡：
 * 突出标题与作者，无仿真书脊、无叠页、无持续倾斜；
 * 在浅色与烘焙咖啡深色主题下都保留封面原色与高对比度文本。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FoodListCoverCard(
    title: String,
    authorLabel: String,
    itemCountLabel: String,
    themeCode: String,
    drawables: List<Int>,
    modifier: Modifier = Modifier,
    categories: List<String> = emptyList(),
    showActions: Boolean = false,
    onCycleCover: (() -> Unit)? = null,
    onOpenPicker: (() -> Unit)? = null,
    onEditTitle: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    compact: Boolean = false,
    showTicket: Boolean = false,
    showTagline: Boolean = true,
    taglineOverride: String? = null,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val palette = remember(themeCode, isDark) { coverPaletteFor(themeCode, isDark) }
    val shape = RoundedCornerShape(if (compact) 14.dp else 18.dp)
    val cardClickable = if (onClick != null) {
        Modifier.clip(shape).clickable(onClick = onClick)
    } else {
        Modifier
    }

    Surface(
        shape = shape,
        color = palette.background,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier
            .fillMaxWidth()
            .then(cardClickable)
            .testTag("food_list_cover_card"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (compact) Modifier.heightIn(min = 118.dp) else Modifier),
        ) {
            // 底部装饰棋盘条（平面几何纹理，无书脊/叠页/倾斜）。
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 8.dp else 14.dp)
                    .align(Alignment.BottomCenter),
            ) {
                val cell = 9.dp.toPx()
                val cols = (size.width / cell).toInt() + 1
                val rows = (size.height / cell).toInt() + 1
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        if ((r + c) % 2 == 0) {
                            drawRect(
                                color = palette.stripeAccent,
                                topLeft = Offset(c * cell, r * cell),
                                size = Size(cell, cell),
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (compact) 12.dp else 18.dp,
                        end = if (compact) 8.dp else 14.dp,
                        top = if (compact) 10.dp else 18.dp,
                        bottom = if (compact) 16.dp else 24.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (onEditTitle != null) {
                                    Modifier.clickable(onClick = onEditTitle)
                                } else {
                                    Modifier
                                },
                            ),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp),
                    ) {
                        if (!compact && showTagline) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(18.dp)
                                        .height(2.dp)
                                        .background(palette.content),
                                )
                                Text(
                                    text = taglineOverride ?: FoodListCoverTheme.tagline(themeCode),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    fontStyle = FontStyle.Italic,
                                    color = palette.content,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Text(
                            text = title,
                            fontSize = if (compact) 19.sp else 30.sp,
                            lineHeight = if (compact) 21.sp else 33.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = palette.content,
                            maxLines = if (compact) 2 else 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("food_list_cover_title"),
                        )

                        if (!compact) {
                            Text(
                                text = "$authorLabel · $itemCountLabel",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.content.copy(alpha = 0.88f),
                                modifier = Modifier.testTag("food_list_cover_meta"),
                            )
                        }
                    }

                    Spacer(Modifier.width(if (compact) 2.dp else 8.dp))

                    // 右侧大幅食品插画区（无倾斜、无投影堆叠）
                    Box(
                        modifier = Modifier.size(
                            width = if (compact) 88.dp else 150.dp,
                            height = if (compact) 86.dp else 122.dp,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "✦",
                            color = palette.sparkle,
                            fontSize = if (compact) 13.sp else 18.sp,
                            modifier = Modifier.align(Alignment.TopStart),
                        )
                        val primary = drawables.firstOrNull()
                            ?: R.drawable.food_r03_thai_basil_rice
                        val secondary = drawables.getOrNull(1)
                        val tertiary = drawables.getOrNull(2)
                        if (secondary != null) {
                            Image(
                                painter = painterResource(secondary),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(if (compact) 44.dp else 66.dp)
                                    .align(Alignment.BottomStart),
                            )
                        }
                        if (tertiary != null && !compact) {
                            Image(
                                painter = painterResource(tertiary),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(52.dp)
                                    .align(Alignment.TopStart)
                                    .padding(start = 12.dp),
                            )
                        }
                        Image(
                            painter = painterResource(primary),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(if (compact) 78.dp else 112.dp)
                                .align(Alignment.CenterEnd),
                        )
                    }
                }

                if (!compact && categories.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        categories.take(4).forEach { category ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = palette.badgeBackground,
                            ) {
                                Text(
                                    text = category,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.badgeContent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }

                if (showActions && (onCycleCover != null || onOpenPicker != null)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (onCycleCover != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = palette.badgeBackground,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onCycleCover)
                                    .testTag("food_list_cover_cycle"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = null,
                                        tint = palette.badgeContent,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = "换一张",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.badgeContent,
                                    )
                                }
                            }
                        }
                        if (onOpenPicker != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = palette.badgeBackground,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onOpenPicker)
                                    .testTag("food_list_cover_picker_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Palette,
                                        contentDescription = null,
                                        tint = palette.badgeContent,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = FoodListCoverTheme.label(themeCode),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.badgeContent,
                                    )
                                }
                            }
                        }
                    }
                }

                if (showTicket && !compact) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.badgeBackground,
                    ) {
                        Text(
                            text = "查看食单 →",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = palette.badgeContent,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 可视化封面主题选择器：仅展示 5 套内置插画主题卡片，无原始编码输入框、无照片上传、无 AI 生成。
 */
@Composable
fun FoodListCoverPickerSheet(
    selectedTheme: String,
    drawables: List<Int>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_cover_picker_sheet"),
        title = { Text("选择封面插画") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "点选即可切换，手动选择后不会在添加推荐时被自动覆盖。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FoodListCoverTheme.all.forEach { code ->
                    val palette = coverPaletteFor(code, isDark)
                    val isSelected = code == selectedTheme
                    val thumb = resolveCoverPickerThumbnail(code, drawables)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.background,
                        border = BorderStroke(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else palette.border,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(code) }
                            .testTag("food_list_cover_option_$code"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Image(
                                painter = painterResource(thumb),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(44.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = FoodListCoverTheme.label(code),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.content,
                                )
                                Text(
                                    text = FoodListCoverTheme.subtitle(code),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.content.copy(alpha = 0.85f),
                                )
                            }
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(palette.badgeBackground),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "已选中",
                                        tint = palette.badgeContent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("food_list_cover_picker_done"),
            ) {
                Text("完成")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
    )
}
