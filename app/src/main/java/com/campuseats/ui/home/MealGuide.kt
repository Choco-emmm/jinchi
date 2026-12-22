package com.campuseats.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.R
import com.campuseats.storage.*
import com.campuseats.ui.components.InfoHintIcon
import com.campuseats.ui.components.JinchiBowl
import com.campuseats.ui.components.jinchiBrush
import com.campuseats.ui.theme.ToastCocoa
import com.campuseats.ui.theme.ToastGold
import com.campuseats.ui.theme.ToastOrange

private fun Modifier.paperDots(color: androidx.compose.ui.graphics.Color) = drawBehind {
    val gap = 12.dp.toPx()
    var y = gap / 2
    while (y < size.height) {
        var x = gap / 2
        while (x < size.width) {
            drawCircle(color, 0.9.dp.toPx(), Offset(x, y))
            x += gap
        }
        y += gap
    }
}

@Composable
private fun Welcome() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.widthIn(max = 340.dp).fillMaxWidth().aspectRatio(1.24f)) {
            Surface(
                Modifier.fillMaxSize(.8f).align(Alignment.Center),
                color = ToastGold.copy(alpha = .8f),
                shape = CircleShape,
            ) { Box(Modifier.paperDots(MaterialTheme.colorScheme.surface.copy(alpha = .42f))) }
            Image(painterResource(R.drawable.jubao_pick), null, Modifier.fillMaxSize())
            Image(painterResource(R.drawable.food_b10_croissant), null,
                Modifier.fillMaxWidth(.24f).aspectRatio(1f).align(Alignment.TopStart))
            Image(painterResource(R.drawable.food_r03_thai_basil_rice), null,
                Modifier.fillMaxWidth(.24f).aspectRatio(1f).align(Alignment.BottomEnd))
        }
        Spacer(Modifier.height(24.dp))
        val heading = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
        Text("你好呀，我是", style = heading)
        Text("橘饱！", Modifier.jinchiBrush(), style = heading, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(14.dp))
        Text(
            "住在你手机里的饭搭子。\n帮你挑午饭、盯开团，记住冰箱里还有啥。",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 26.sp,
        )
    }
}

@Composable
private fun GuideButton(text: String, tag: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(bottom = 3.dp)) {
        Box(Modifier.matchParentSize().offset(2.dp, 3.dp).background(ToastCocoa, CircleShape))
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(tag),
            colors = ButtonDefaults.buttonColors(containerColor = ToastOrange, contentColor = ToastCocoa),
            border = BorderStroke(2.dp, ToastCocoa),
        ) {
            Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
            Spacer(Modifier.width(12.dp))
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null)
        }
    }
}


private enum class Step(val title: String, val hint: String) {
    WELCOME("", ""),
    SCENES("你平时怎么吃？", "可以多选，以后随时能改。"),
    MEALS("常吃哪几餐？", "选好常用餐段，翻牌时更好找。"),
    SHOPS("先收几家店？", "也可以先跳过，以后在商家页添加。"),
    NOTIFY("想及时知道开团吗？", "只有授权并绑定发团来源后，才能自动识别。不开也能手动追团。"),
    READY("准备好啦！", "不用登录，离线也能用。以后可以在「我的」里调整首页。"),
}

@Composable
internal fun MealGuide(
    initial: MealPlanningPreferences,
    onFinish: (MealPlanningPreferences) -> Unit,
    onRestore: () -> Unit,
    onSkip: () -> Unit,
    onDiscover: () -> Unit,
    onAddMerchant: (SupplyMode) -> Unit,
    onNotify: () -> Unit,
    onModel: () -> Unit,
    replay: Boolean = false,
) {
    var scenes by rememberSaveable { mutableStateOf(initial.enabledScenes.toList()) }
    var meals by rememberSaveable { mutableStateOf(initial.usualMealSlots.toList()) }
    var step by rememberSaveable { mutableStateOf(Step.WELCOME) }
    val daily = MealPlanningScene.DELIVERY in scenes
    val group = MealPlanningScene.GROUP_BUYS in scenes
    val steps = buildList {
        add(Step.WELCOME)
        add(Step.SCENES)
        if (daily || group) add(Step.MEALS)
        if (daily || group) add(Step.SHOPS)
        if (group) add(Step.NOTIFY)
        add(Step.READY)
    }
    val index = steps.indexOf(step)
    val welcome = step == Step.WELCOME
    fun back() {
        if (welcome) onSkip() else step = steps[index - 1]
    }
    BackHandler(enabled = !welcome || replay, onBack = ::back)
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize().testTag("meal_planning_onboarding"), color = colors.background) {
        Column(
            (if (welcome) Modifier.paperDots(colors.primary.copy(alpha = .13f)) else Modifier)
                .safeDrawingPadding().imePadding().padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (welcome) {
                    JinchiBowl()
                    Text(" 今吃 Jinchi", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                } else {
                    IconButton(onClick = ::back, modifier = Modifier.testTag("onboarding_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(steps.lastIndex) {
                            Box(Modifier.weight(1f).height(6.dp)
                                .background(if (it < index) ToastOrange else colors.outlineVariant, CircleShape))
                        }
                    }
                }
                TextButton(onClick = onSkip, modifier = Modifier.testTag("meal_planning_onboarding_skip")) {
                    Text(if (replay) "退出" else "先逛逛", color = colors.onSurface)
                }
            }
            Box(Modifier.weight(1f)) {
                if (welcome) Welcome() else key(step) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(step.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
                                Text(step.hint, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            }
                            Image(painterResource(R.drawable.jubao_loaf), null, Modifier.width(92.dp))
                        }
                        when (step) {
                            Step.SCENES -> MealPlanningScene.entries.forEach { scene ->
                                val art = when (scene) {
                                    MealPlanningScene.DELIVERY -> R.drawable.food_n01_noodle_soup
                                    MealPlanningScene.GROUP_BUYS -> R.drawable.food_r03_thai_basil_rice
                                    MealPlanningScene.PANTRY -> R.drawable.food_d04_yogurt
                                }
                                Choice(scene.title, scene.description, art, "meal_scene_${scene.name.lowercase()}", scene in scenes) {
                                    scenes = if (it) scenes + scene else scenes - scene
                                }
                            }
                            Step.MEALS -> MealSlot.entries.forEach { slot ->
                                val art = when (slot) {
                                    MealSlot.BREAKFAST -> R.drawable.food_b10_croissant
                                    MealSlot.BRUNCH -> R.drawable.food_w02_sandwich
                                    MealSlot.LUNCH -> R.drawable.food_r02_egg_fried_rice
                                    MealSlot.SNACK -> R.drawable.food_d06_tart
                                    MealSlot.DINNER -> R.drawable.food_r04_curry_rice
                                    MealSlot.LATE_NIGHT -> R.drawable.food_n01_noodle_soup
                                }
                                Choice(slot.displayName, null, art, "usual_meal_slot_${slot.name.lowercase()}", slot in meals) {
                                    meals = if (it) meals + slot else meals - slot
                                }
                            }
                            Step.SHOPS -> {
                                OutlinedButton(onClick = onDiscover, modifier = Modifier.fillMaxWidth().testTag("onboarding_campus_lists")) {
                                    Text("在线选校，导入同校清单")
                                }
                                OutlinedButton(
                                    onClick = { onAddMerchant(if (daily) SupplyMode.DELIVERY else SupplyMode.CAMPUS_GROUP_MEAL) },
                                    modifier = Modifier.fillMaxWidth().testTag("onboarding_add_merchant"),
                                ) { Text("手动添加商家") }
                            }
                            Step.NOTIFY -> Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(onClick = onNotify, modifier = Modifier.weight(1f).testTag("onboarding_notify")) {
                                    Text("设置群消息识别")
                                }
                                InfoHintIcon(
                                    title = "免打扰也能追团",
                                    text = "群可继续开免打扰，在微信群开启 @我、@所有人、群公告通知，或把团长加入“关注的群成员”，让开团消息出现在系统通知栏。",
                                    tag = "onboarding_notify_info",
                                )
                            }
                            Step.READY -> {
                                scenes.forEach { Text("✓  " + it.title, color = colors.secondary) }
                                LocalHelpEntry(onModel, onNotify, onSkip)
                            }
                            Step.WELCOME -> Unit
                        }
                    }
                }
            }
            when (step) {
                Step.WELCOME -> {
                    GuideButton("开始使用今吃", "meal_planning_onboarding_setup") { step = Step.SCENES }
                    TextButton(onClick = onRestore, modifier = Modifier.fillMaxWidth().testTag("onboarding_restore")) {
                        Text("已有备份？去恢复", color = colors.onSurface)
                    }
                }
                Step.READY -> GuideButton(if (replay) "保存设置" else "进入今吃", "onboarding_finish") {
                    onFinish(initial.copy(
                        enabledScenes = scenes.toSet(),
                        usualMealSlots = if (Step.MEALS in steps) meals.toSet() else initial.usualMealSlots,
                        onboardingCompleted = true,
                    ))
                }
                else -> GuideButton("下一步", "onboarding_next") { step = steps[index + 1] }
            }
        }
    }
}

@Composable
private fun Choice(
    title: String, detail: String?, art: Int, tag: String, checked: Boolean, toggle: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (checked) colors.secondaryContainer else colors.surface,
        border = BorderStroke(1.dp, if (checked) colors.secondary else colors.outline),
    ) {
        Row(
            Modifier.fillMaxWidth().testTag(tag).toggleable(checked, role = Role.Checkbox, onValueChange = toggle)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Image(painterResource(art), null, Modifier.size(42.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            if (checked) Icon(Icons.Filled.CheckCircle, null, tint = colors.secondary)
            else Box(Modifier.size(22.dp).border(1.dp, colors.outline, CircleShape))
        }
    }
}
