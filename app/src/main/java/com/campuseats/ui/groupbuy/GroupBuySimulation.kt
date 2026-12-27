package com.campuseats.ui.groupbuy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campuseats.foodart.FoodArtInput
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.JinchiBowl
import com.campuseats.ui.theme.ToastCocoa
import com.campuseats.ui.theme.ToastGold
import com.campuseats.ui.theme.ToastOrange

internal enum class SimulationStep {
    MESSAGE,
    FOLLOW,
    PICKUP,
}

internal data class SimulatedGroupBuySample(
    val merchantName: String,
    val groupName: String,
    val mealLabel: String,
    val rawMessage: String,
    val cutoffText: String,
    val pickupTimeText: String,
    val pickupPoints: List<String>,
    val summary: String,
    val referenceNote: String,
)

internal val DefaultGroupBuySimulationSample = SimulatedGroupBuySample(
    merchantName = "老王黄焖鸡",
    groupName = "三饭老王黄焖鸡 ② 群（示例）",
    mealLabel = "今天午餐",
    rawMessage = "@所有人 中午黄焖鸡开团啦！广工三饭南门或北门取餐，11:30 截单，预计 12:15 送到，微辣或不辣备注一下。",
    cutoffText = "11:30 截单",
    pickupTimeText = "预计 12:15 到餐",
    pickupPoints = listOf("广工三饭南门", "广工三饭北门"),
    summary = "黄焖鸡饭 · 微辣 / 不辣可选",
    referenceNote = "示例菜品与时间仅作流程演示，不代表实际通知内容。",
)

/**
 * 纯内存模拟开团体验状态。刻意不接入 SavedState、数据库、DataStore 或任何提醒/外跳端口，
 * 退出即销毁，重新进入永远从第一步默认状态开始。
 */
internal class GroupBuySimulationState(
    val sample: SimulatedGroupBuySample = DefaultGroupBuySimulationSample,
) {
    var step by mutableStateOf(SimulationStep.MESSAGE)
        private set

    var selectedPickupPoint by mutableStateOf(sample.pickupPoints.first())
        private set

    var followed by mutableStateOf(false)
        private set

    var pickedUp by mutableStateOf(false)
        private set

    fun selectPickupPoint(point: String) {
        if (point in sample.pickupPoints) {
            selectedPickupPoint = point
        }
    }

    fun proceedToFollow() {
        step = SimulationStep.FOLLOW
    }

    fun recordSimulatedFollow() {
        followed = true
        pickedUp = false
        step = SimulationStep.PICKUP
    }

    fun markSimulatedPickedUp() {
        pickedUp = true
    }

    fun goBack(): Boolean = when (step) {
        SimulationStep.MESSAGE -> false
        SimulationStep.FOLLOW -> {
            step = SimulationStep.MESSAGE
            true
        }
        SimulationStep.PICKUP -> {
            step = SimulationStep.FOLLOW
            true
        }
    }

    fun reset() {
        step = SimulationStep.MESSAGE
        selectedPickupPoint = sample.pickupPoints.first()
        followed = false
        pickedUp = false
    }
}

/**
 * 全屏模拟开团体验弹窗（纯内存）。
 *
 * 从示例群消息看提取结果 → 模拟记录跟团与取餐点 → 查看取餐凭条并模拟已取餐。
 * 每一步都明确标注示例，随时可立即退出，零数据库写入、零提醒调度、零外跳微信。
 */
@Composable
internal fun GroupBuySimulationDialog(
    onDismiss: () -> Unit,
    sample: SimulatedGroupBuySample = DefaultGroupBuySimulationSample,
) {
    val state = remember(sample) { GroupBuySimulationState(sample) }
    val exitAndReset = {
        state.reset()
        onDismiss()
    }

    Dialog(
        onDismissRequest = exitAndReset,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        GroupBuySimulationScreen(
            state = state,
            onExit = exitAndReset,
        )
    }
}

@Composable
internal fun GroupBuySimulationScreen(
    state: GroupBuySimulationState,
    onExit: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val bannerBg = if (isDark) MaterialTheme.colorScheme.secondaryContainer else ToastGold
    val bannerInk = if (isDark) MaterialTheme.colorScheme.onSecondaryContainer else ToastCocoa
    val primaryBg = if (isDark) MaterialTheme.colorScheme.primary else ToastOrange
    val primaryInk = if (isDark) MaterialTheme.colorScheme.onPrimary else ToastCocoa
    val ticketHeaderBg = MaterialTheme.colorScheme.secondary
    val ticketHeaderInk = MaterialTheme.colorScheme.onSecondary

    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("group_buy_simulation_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (state.step != SimulationStep.MESSAGE) {
                        IconButton(
                            onClick = { state.goBack() },
                            modifier = Modifier.testTag("sim_back"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "上一步",
                            )
                        }
                    } else {
                        Spacer(Modifier.width(8.dp))
                        JinchiBowl(modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = "模拟开团体验",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = onExit,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("sim_exit"),
                ) {
                    Text("退出示例", fontWeight = FontWeight.Bold)
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 每一步常驻醒目的示例标记，防止与真实数据混淆
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = bannerBg,
                border = BorderStroke(1.dp, bannerInk.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth().testTag("sim_banner"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val stepNumber = when (state.step) {
                        SimulationStep.MESSAGE -> "1/3"
                        SimulationStep.FOLLOW -> "2/3"
                        SimulationStep.PICKUP -> "3/3"
                    }
                    Text(
                        text = "示例体验 · 第 $stepNumber 步",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Black,
                        color = bannerInk,
                    )
                    Text(
                        text = "仅在内存中演示，不会写入真实记录或设置提醒。",
                        style = MaterialTheme.typography.bodySmall,
                        color = bannerInk,
                    )
                }
            }

            when (state.step) {
                SimulationStep.MESSAGE -> SimulationMessageStep(
                    sample = state.sample,
                    primaryBg = primaryBg,
                    primaryInk = primaryInk,
                    onNext = { state.proceedToFollow() },
                )
                SimulationStep.FOLLOW -> SimulationFollowStep(
                    sample = state.sample,
                    selectedPickupPoint = state.selectedPickupPoint,
                    primaryBg = primaryBg,
                    primaryInk = primaryInk,
                    onSelectPickup = { state.selectPickupPoint(it) },
                    onConfirmFollow = { state.recordSimulatedFollow() },
                )
                SimulationStep.PICKUP -> SimulationPickupStep(
                    sample = state.sample,
                    selectedPickupPoint = state.selectedPickupPoint,
                    pickedUp = state.pickedUp,
                    ticketHeaderBg = ticketHeaderBg,
                    ticketHeaderInk = ticketHeaderInk,
                    primaryBg = primaryBg,
                    primaryInk = primaryInk,
                    onConfirmPickup = { state.markSimulatedPickedUp() },
                    onRestart = { state.reset() },
                    onExit = onExit,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SimulationMessageStep(
    sample: SimulatedGroupBuySample,
    primaryBg: androidx.compose.ui.graphics.Color,
    primaryInk: androidx.compose.ui.graphics.Color,
    onNext: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("sim_step_message"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "从示例群消息提取开团",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black,
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "示例微信群 · ${sample.groupName}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = sample.rawMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "今吃整理出的信息",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            ) {
                FoodArtImage(
                    input = FoodArtInput(merchant = sample.merchantName, dish = sample.summary),
                    modifier = Modifier.size(52.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = sample.merchantName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                    )
                    Text(
                        text = "${sample.mealLabel} · ${sample.summary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            DetailRow(
                icon = Icons.Default.Schedule,
                label = "截单时间",
                value = sample.cutoffText,
            )
            DetailRow(
                icon = Icons.Default.LocationOn,
                label = "可选取餐点",
                value = sample.pickupPoints.joinToString(" / "),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = sample.referenceNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Button(
            onClick = onNext,
            colors = ButtonDefaults.buttonColors(containerColor = primaryBg, contentColor = primaryInk),
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("sim_next_follow"),
        ) {
            Text("体验记跟团", fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun SimulationFollowStep(
    sample: SimulatedGroupBuySample,
    selectedPickupPoint: String,
    primaryBg: androidx.compose.ui.graphics.Color,
    primaryInk: androidx.compose.ui.graphics.Color,
    onSelectPickup: (String) -> Unit,
    onConfirmFollow: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("sim_step_follow"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "模拟记录已下单",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black,
        )
        Text(
            text = "假设你已在微信群里接龙下单，现在回到今吃顺手记一下取餐点。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "${sample.merchantName} · ${sample.cutoffText}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "选择模拟取餐点",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            sample.pickupPoints.forEachIndexed { index, point ->
                val selected = point == selectedPickupPoint
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable(role = Role.RadioButton) { onSelectPickup(point) }
                        .padding(vertical = 8.dp)
                        .testTag("sim_pickup_option_$index"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = point,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            }
        }

        Text(
            text = "点击后仅更新本页示例状态，不会唤起微信、不会发消息，也不会生成真实订单。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Button(
            onClick = onConfirmFollow,
            colors = ButtonDefaults.buttonColors(containerColor = primaryBg, contentColor = primaryInk),
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("sim_confirm_follow"),
        ) {
            Text("模拟我已下单", fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun SimulationPickupStep(
    sample: SimulatedGroupBuySample,
    selectedPickupPoint: String,
    pickedUp: Boolean,
    ticketHeaderBg: androidx.compose.ui.graphics.Color,
    ticketHeaderInk: androidx.compose.ui.graphics.Color,
    primaryBg: androidx.compose.ui.graphics.Color,
    primaryInk: androidx.compose.ui.graphics.Color,
    onConfirmPickup: () -> Unit,
    onRestart: () -> Unit,
    onExit: () -> Unit,
) {
    val dashColor = MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = Modifier.fillMaxWidth().testTag("sim_step_pickup"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = if (pickedUp) "模拟取餐完成" else "查看模拟取餐凭条",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black,
        )

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ticketHeaderBg)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (pickedUp) "已取餐 · 示例演示" else "已到餐 · 示例演示",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = ticketHeaderInk,
                    )
                    Text(
                        text = sample.pickupTimeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = ticketHeaderInk.copy(alpha = 0.9f),
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FoodArtImage(
                            input = FoodArtInput(merchant = sample.merchantName, dish = sample.summary),
                            modifier = Modifier.size(56.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selectedPickupPoint,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Black,
                            )
                            Text(
                                text = sample.merchantName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Canvas(
                    modifier = Modifier.fillMaxWidth().height(2.dp).padding(horizontal = 12.dp),
                ) {
                    drawLine(
                        color = dashColor,
                        start = Offset(0f, size.height / 2f),
                        end = Offset(size.width, size.height / 2f),
                        strokeWidth = 3f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "${sample.mealLabel} · ${sample.summary}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (pickedUp) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.testTag("sim_completed_state"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "已完成本次示例体验，真实数据没有任何改动。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    } else {
                        Text(
                            text = "真实收到群内到餐提醒后，在今日页就能直接点我拿到了。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (!pickedUp) {
            Button(
                onClick = onConfirmPickup,
                colors = ButtonDefaults.buttonColors(containerColor = primaryBg, contentColor = primaryInk),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("sim_confirm_pickup"),
            ) {
                Text("模拟已取餐", fontWeight = FontWeight.Black)
            }
        } else {
            Button(
                onClick = onExit,
                colors = ButtonDefaults.buttonColors(containerColor = primaryBg, contentColor = primaryInk),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("sim_finish_exit"),
            ) {
                Text("返回真实页面", fontWeight = FontWeight.Black)
            }
            OutlinedButton(
                onClick = onRestart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sim_restart"),
            ) {
                Text("再体验一次")
            }
        }
    }
}

@Composable
private fun DetailRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
    }
}
