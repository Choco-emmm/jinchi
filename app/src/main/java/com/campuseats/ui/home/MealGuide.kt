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
import com.campuseats.campus.*
import kotlinx.coroutines.launch
import com.campuseats.storage.*
import com.campuseats.ui.settings.GroupMealNotificationSetup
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

/** 引导页场景选项：按生活目标多选，覆盖盯团餐、选餐、囤货、线上团购与记餐；不宣传未验收的自动外卖跟踪（ADR-0030）。 */
private enum class SceneOption(val title: String, val detail: String, val art: Int) {
    CAMPUS("盯校园团餐", "微信群开团、取餐提醒", R.drawable.food_r03_thai_basil_rice),
    PICK_MEAL("今天吃什么", "翻牌挑餐、记住口味偏好", R.drawable.food_n01_noodle_soup),
    PANTRY("自己囤点吃的", "囤货、临期和采购清单", R.drawable.food_d04_yogurt),
    ONLINE("参加线上团购", "接龙拼团、订单跟踪", R.drawable.food_r04_curry_rice),
    LOG_MEAL("记一餐和复盘", "随手记花费、回看常吃", R.drawable.food_r02_egg_fried_rice),
}

private fun parseSceneOption(raw: String): SceneOption? = when (raw) {
    "DELIVERY" -> SceneOption.PICK_MEAL
    else -> runCatching { SceneOption.valueOf(raw) }.getOrNull()
}

private fun List<SceneOption>.toScenes(): Set<MealPlanningScene> = buildSet {
    if (SceneOption.PICK_MEAL in this@toScenes || SceneOption.LOG_MEAL in this@toScenes) {
        add(MealPlanningScene.DELIVERY)
    }
    if (SceneOption.CAMPUS in this@toScenes || SceneOption.ONLINE in this@toScenes) {
        add(MealPlanningScene.GROUP_BUYS)
    }
    if (SceneOption.PANTRY in this@toScenes) add(MealPlanningScene.PANTRY)
}

private fun List<SceneOption>.toSources(): Set<MealPlanningSource> = buildSet {
    if (SceneOption.PICK_MEAL in this@toSources || SceneOption.LOG_MEAL in this@toSources) {
        add(MealPlanningSource.DELIVERY)
    }
    if (SceneOption.CAMPUS in this@toSources) add(MealPlanningSource.CAMPUS_GROUP_MEAL)
    if (SceneOption.ONLINE in this@toSources) add(MealPlanningSource.ONLINE_GROUP_BUY)
    if (SceneOption.PANTRY in this@toSources) add(MealPlanningSource.PANTRY)
}

internal val likeOptions = listOf(
    "米饭", "面食", "猪肉", "牛肉", "鸡肉", "海鲜", "蔬菜", "鸡蛋",
    "甜品", "辣", "汤面", "烧烤", "水果", "奶茶",
)

internal val likeOptionArts: Map<String, Int> = mapOf(
    "米饭" to R.drawable.food_rice_plain,
    "面食" to R.drawable.food_n02_stir_fried_noodles,
    "猪肉" to R.drawable.food_braised_pork_rice,
    "牛肉" to R.drawable.food_beef_noodle_soup,
    "鸡肉" to R.drawable.food_r08_chicken,
    "海鲜" to R.drawable.food_c01_shumai,
    "蔬菜" to R.drawable.food_w05_salad,
    "鸡蛋" to R.drawable.food_tomato_egg_rice,
    "甜品" to R.drawable.food_d05_cake,
    "辣" to R.drawable.food_r03_thai_basil_rice,
    "汤面" to R.drawable.food_n01_noodle_soup,
    "烧烤" to R.drawable.food_w04_chicken,
    "水果" to R.drawable.food_b02_apple,
    "奶茶" to R.drawable.food_d01_boba,
)

internal val tabooOptions = listOf(
    "辣", "香菜", "葱蒜", "海鲜", "牛羊肉", "猪肉", "甜", "油腻", "奶制品", "坚果",
)

internal val tabooOptionArts: Map<String, Int> = mapOf(
    "辣" to R.drawable.food_r03_thai_basil_rice,
    "香菜" to R.drawable.food_scallion_pancake,
    "葱蒜" to R.drawable.food_c11_jianbing,
    "海鲜" to R.drawable.food_c01_shumai,
    "牛羊肉" to R.drawable.food_beef_noodle_soup,
    "猪肉" to R.drawable.food_braised_pork_rice,
    "甜" to R.drawable.food_d06_tart,
    "油腻" to R.drawable.food_w04_chicken,
    "奶制品" to R.drawable.food_d04_yogurt,
    "坚果" to R.drawable.food_b15_cinnamon,
)

internal val budgetOptions: List<Pair<Long?, String>> = listOf(
    null to "不设预算",
    1000L to "10 元以内",
    1500L to "15 元以内",
    2000L to "20 元以内",
    3000L to "30 元以内",
)

internal val budgetOptionArts: Map<Long?, Int> = mapOf(
    null to R.drawable.food_g01_plate,
    1000L to R.drawable.food_c02_baozi_plain,
    1500L to R.drawable.food_r02_egg_fried_rice,
    2000L to R.drawable.food_r03_thai_basil_rice,
    3000L to R.drawable.food_w03_pizza,
)

@Composable
internal fun MealGuide(
    initial: MealPlanningPreferences,
    draft: OnboardingDraft? = null,
    onDraftChange: (OnboardingDraft?) -> Unit = {},
    onFinish: (MealPlanningPreferences) -> Unit,
    onStartPantryAdd: () -> Unit = {},
    onStartMealRecord: () -> Unit = {},
    onSaveOnboardingTaste: (List<String>, List<String>, Long?) -> Unit = { _, _, _ -> },
    onRestore: () -> Unit,
    onSkip: () -> Unit,
    onDiscover: () -> Unit,
    onAddMerchant: (SupplyMode) -> Unit,
    onNotify: () -> Unit,
    onModel: () -> Unit,
    replay: Boolean = false,
    pendingShareCount: Int = 0,
    groupSetup: @Composable (() -> Unit) -> Unit = { close -> GroupMealNotificationSetup(close) },
    onPendingShares: () -> Unit = onDiscover,
) {
    val allOptions = SceneOption.entries
    val initialOptionNames = remember(draft, initial) {
        val fromDraft = draft?.sceneOptions.orEmpty()
        if (fromDraft.isNotEmpty()) fromDraft.mapNotNull { parseSceneOption(it)?.name }.distinct()
        else allOptions.filter { option ->
            when (option) {
                SceneOption.PICK_MEAL -> MealPlanningScene.DELIVERY in initial.enabledScenes
                SceneOption.CAMPUS, SceneOption.ONLINE -> MealPlanningScene.GROUP_BUYS in initial.enabledScenes
                SceneOption.PANTRY -> MealPlanningScene.PANTRY in initial.enabledScenes
                SceneOption.LOG_MEAL -> false
            }
        }.map { it.name }
    }
    var optionNames by rememberSaveable { mutableStateOf(initialOptionNames) }
    var meals by rememberSaveable { mutableStateOf((draft?.usualMealSlots ?: initial.usualMealSlots).toList()) }
    var likes by rememberSaveable { mutableStateOf(draft?.likes ?: emptyList()) }
    var taboos by rememberSaveable { mutableStateOf(draft?.hardTaboos ?: emptyList()) }
    var budgetCents by rememberSaveable { mutableStateOf(draft?.budgetCents) }
    var autoFollow by rememberSaveable { mutableStateOf(draft?.autoFollow ?: false) }
    var showSimulation by remember { mutableStateOf(false) }

    val selectedOptions = optionNames.mapNotNull(::parseSceneOption).distinct()
    val scenes = selectedOptions.toScenes()
    val wantsMealPrefs = SceneOption.PICK_MEAL in selectedOptions
    val singlePantryOnly = !replay && selectedOptions == listOf(SceneOption.PANTRY)
    val singleLogMealOnly = !replay && selectedOptions == listOf(SceneOption.LOG_MEAL)
    val plan = OnboardingPlanner.plan(scenes, autoFollow, wantsMealPrefs = wantsMealPrefs)

    val initialStepName = draft?.activeStep ?: OnboardingStep.WELCOME.name
    var stepName by rememberSaveable { mutableStateOf(initialStepName) }
    val step = plan.find { it.name == stepName } ?: plan.first()
    val index = plan.indexOf(step)
    val welcome = step == OnboardingStep.WELCOME
    var groupSetupSeen by rememberSaveable { mutableStateOf(draft?.groupSetupSeen == true) }
    val offerSetup = step == OnboardingStep.NOTIFY && OnboardingPlanner.offerGroupSetup(
        newUser = !replay && !initial.onboardingCompleted,
        campusSelected = SceneOption.CAMPUS in selectedOptions,
        seen = groupSetupSeen,
    )

    if (showSimulation) {
        com.campuseats.ui.groupbuy.GroupBuySimulationDialog(
            onDismiss = { showSimulation = false },
        )
    }

    fun persist(nextStep: OnboardingStep = step) {
        onDraftChange(
            OnboardingDraft(
                sceneOptions = optionNames,
                scenes = scenes,
                usualMealSlots = meals.toSet(),
                likes = likes,
                hardTaboos = taboos,
                budgetCents = budgetCents,
                autoFollow = autoFollow,
                activeStep = nextStep.name,
                groupSetupSeen = groupSetupSeen,
                importedMerchantCount = draft?.importedMerchantCount ?: 0,
                importedRuleCount = draft?.importedRuleCount ?: 0,
                contactableMerchants = draft?.contactableMerchants ?: emptyList(),
            ),
        )
    }

    fun goTo(next: OnboardingStep) {
        if (offerSetup) groupSetupSeen = true
        stepName = next.name
        persist(next)
    }

    fun back() {
        if (welcome) onSkip() else goTo(plan[index - 1])
    }

    BackHandler(enabled = !welcome || replay, onBack = ::back)
    val colors = MaterialTheme.colorScheme

    fun toggleOption(option: SceneOption, checked: Boolean) {
        val current = selectedOptions.toMutableList()
        if (checked) {
            if (option !in current) current.add(option)
        } else {
            current.remove(option)
        }
        optionNames = current.map { it.name }
        persist(step)
    }

    fun toggleSlot(slot: MealSlot, checked: Boolean) {
        meals = if (checked) meals + slot else meals - slot
        persist(step)
    }

    fun toggleLike(tag: String, checked: Boolean) {
        likes = if (checked) likes + tag else likes - tag
        persist(step)
    }

    fun toggleTaboo(tag: String, checked: Boolean) {
        taboos = if (checked) taboos + tag else taboos - tag
        persist(step)
    }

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
                        repeat(plan.lastIndex) {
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
                if (welcome) Welcome() else key(step.name) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stepTitle(step), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
                                Text(stepHint(step), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            }
                            Image(painterResource(R.drawable.jubao_loaf), null, Modifier.width(92.dp))
                        }
                        if (step == OnboardingStep.SCENES && !replay) {
                            LocalOnboardingLocations.current?.let { OnboardingLocation(it) }
                        }
                        when (step) {
                            OnboardingStep.SCENES -> allOptions.forEach { option ->
                                Choice(
                                    option.title, option.detail, option.art,
                                    "scene_option_${option.name.lowercase()}",
                                    option in selectedOptions,
                                ) { toggleOption(option, it) }
                            }
                            OnboardingStep.MEAL_SLOTS -> MealSlot.entries.forEach { slot ->
                                val art = when (slot) {
                                    MealSlot.BREAKFAST -> R.drawable.food_b10_croissant
                                    MealSlot.BRUNCH -> R.drawable.food_w02_sandwich
                                    MealSlot.LUNCH -> R.drawable.food_r02_egg_fried_rice
                                    MealSlot.SNACK -> R.drawable.food_d06_tart
                                    MealSlot.DINNER -> R.drawable.food_r04_curry_rice
                                    MealSlot.LATE_NIGHT -> R.drawable.food_n01_noodle_soup
                                }
                                Choice(slot.displayName, null, art, "usual_meal_slot_${slot.name.lowercase()}", slot in meals) {
                                    toggleSlot(slot, it)
                                }
                            }
                            OnboardingStep.TASTE_LIKES -> likeOptions.forEach { tag ->
                                Choice(tag, null, likeOptionArts.getValue(tag), "taste_like_$tag", tag in likes) {
                                    toggleLike(tag, it)
                                }
                            }
                            OnboardingStep.TASTE_TABOOS -> tabooOptions.forEach { tag ->
                                Choice(tag, null, tabooOptionArts.getValue(tag), "taste_taboos_$tag", tag in taboos) {
                                    toggleTaboo(tag, it)
                                }
                            }
                            OnboardingStep.BUDGET -> budgetOptions.forEach { (cents, label) ->
                                Choice(label, null, budgetOptionArts.getValue(cents), "budget_${cents ?: "none"}", budgetCents == cents) {
                                    budgetCents = cents
                                    persist(step)
                                }
                            }
                            OnboardingStep.LISTS -> {
                                if (pendingShareCount > 0) {
                                    Button(
                                        onClick = onPendingShares,
                                        modifier = Modifier.fillMaxWidth().testTag("onboarding_pending_share"),
                                    ) { Text("先处理待处理食单分享（$pendingShareCount）") }
                                }
                                OutlinedButton(onClick = onDiscover, modifier = Modifier.fillMaxWidth().testTag("onboarding_campus_lists")) {
                                    Text("在线选校，导入食单")
                                }
                                OutlinedButton(
                                    onClick = { onAddMerchant(if (SceneOption.PICK_MEAL in selectedOptions) SupplyMode.DELIVERY else SupplyMode.CAMPUS_GROUP_MEAL) },
                                    modifier = Modifier.fillMaxWidth().testTag("onboarding_add_merchant"),
                                ) { Text("手动添加商家") }
                            }
                            OnboardingStep.NOTIFY -> {
                                com.campuseats.ui.settings.ShareClipboardSetting()
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("自动追团", style = MaterialTheme.typography.titleSmall)
                                        Text("及时知道开团和到餐，不开也能手动追团。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    }
                                    Switch(
                                        checked = autoFollow,
                                        onCheckedChange = {
                                            autoFollow = it
                                            persist(step)
                                        },
                                        modifier = Modifier.testTag("onboarding_auto_follow"),
                                    )
                                }
                                if (autoFollow) {
                                    OutlinedButton(onClick = onNotify, modifier = Modifier.fillMaxWidth().testTag("onboarding_notify")) {
                                        Text("设置群消息识别")
                                    }
                                }
                                if (offerSetup) groupSetup { goTo(OnboardingStep.READY) }
                            }
                            OnboardingStep.READY -> {
                                ReadyOutcomes(
                                    meals = meals,
                                    likes = likes,
                                    taboos = taboos,
                                    budgetCents = budgetCents,
                                    importedMerchantCount = draft?.importedMerchantCount ?: 0,
                                    importedRuleCount = draft?.importedRuleCount ?: 0,
                                    contactableMerchants = draft?.contactableMerchants ?: emptyList(),
                                    autoFollow = autoFollow,
                                )
                                TextButton(
                                    onClick = { showSimulation = true },
                                    modifier = Modifier.testTag("onboarding_try_simulation"),
                                ) {
                                    Text("看看示例开团")
                                }
                                LocalHelpEntry(onModel, onNotify, onSkip)
                            }
                            OnboardingStep.WELCOME -> Unit
                        }
                    }
                }
            }
            when (step) {
                OnboardingStep.WELCOME -> {
                    GuideButton("开始使用今吃", "meal_planning_onboarding_setup") { goTo(OnboardingStep.SCENES) }
                    TextButton(onClick = onRestore, modifier = Modifier.fillMaxWidth().testTag("onboarding_restore")) {
                        Text("已有备份？去恢复", color = colors.onSurface)
                    }
                }
                OnboardingStep.READY -> GuideButton(if (replay) "保存设置" else "进入今吃", "onboarding_finish") {
                    onSaveOnboardingTaste(likes, taboos, budgetCents)
                    onFinish(
                        initial.copy(
                            enabledScenes = scenes,
                            usualMealSlots = if (OnboardingStep.MEAL_SLOTS in plan) meals.toSet() else initial.usualMealSlots,
                            preferredSources = selectedOptions.toSources(),
                            onboardingCompleted = true,
                        ),
                    )
                }
                OnboardingStep.SCENES -> when {
                    singlePantryOnly -> GuideButton("去添加第一件囤货", "onboarding_finish") {
                        onFinish(
                            initial.copy(
                                enabledScenes = scenes,
                                preferredSources = selectedOptions.toSources(),
                                onboardingCompleted = true,
                            ),
                        )
                        onStartPantryAdd()
                    }
                    singleLogMealOnly -> GuideButton("去记第一餐", "onboarding_finish") {
                        onFinish(
                            initial.copy(
                                enabledScenes = scenes,
                                preferredSources = selectedOptions.toSources(),
                                onboardingCompleted = true,
                            ),
                        )
                        onStartMealRecord()
                    }
                    else -> GuideButton("下一步", "onboarding_next") { goTo(plan[index + 1]) }
                }
                else -> GuideButton(if (offerSetup) "跳过团餐通知设置" else "下一步", "onboarding_next") {
                    goTo(plan[index + 1])
                }
            }
        }
    }
}

private fun stepTitle(step: OnboardingStep): String = when (step) {
    OnboardingStep.WELCOME -> "你好呀，我是橘饱！"
    OnboardingStep.SCENES -> "你平时怎么吃？"
    OnboardingStep.MEAL_SLOTS -> "常吃哪几餐？"
    OnboardingStep.TASTE_LIKES -> "喜欢吃什么？"
    OnboardingStep.TASTE_TABOOS -> "有什么忌口？"
    OnboardingStep.BUDGET -> "每餐大概预算？"
    OnboardingStep.LISTS -> "先收几家店？"
    OnboardingStep.NOTIFY -> "想及时知道开团吗？"
    OnboardingStep.READY -> "准备好啦！"
}

private fun stepHint(step: OnboardingStep): String = when (step) {
    OnboardingStep.WELCOME -> "住在你手机里的饭搭子。"
    OnboardingStep.SCENES -> "可以多选，以后随时能改。"
    OnboardingStep.MEAL_SLOTS -> "选好常用餐段，翻牌时更好找。"
    OnboardingStep.TASTE_LIKES -> "挑几个常吃的口味，推荐更对你胃口。"
    OnboardingStep.TASTE_TABOOS -> "明确避开的食材或口味，长期保留。"
    OnboardingStep.BUDGET -> "不设也行，只作推荐参考。"
    OnboardingStep.LISTS -> "也可以先跳过，以后在商家页添加。"
    OnboardingStep.NOTIFY -> "说明用途和隐私边界后再授权，不开也能手动追团。"
    OnboardingStep.READY -> "不用登录，离线也能用。以后可以在我的里调整首页。"
}

@Composable
private fun ReadyOutcomes(
    meals: List<MealSlot>,
    likes: List<String>,
    taboos: List<String>,
    budgetCents: Long?,
    importedMerchantCount: Int,
    importedRuleCount: Int,
    contactableMerchants: List<String>,
    autoFollow: Boolean,
) {
    val outcomes = buildList {
        if (meals.isNotEmpty()) add("常吃：" + meals.joinToString("、") { it.displayName })
        if (likes.isNotEmpty()) add("喜欢：" + likes.joinToString("、"))
        if (taboos.isNotEmpty()) add("忌口：" + taboos.joinToString("、"))
        if (budgetCents != null) add("每餐预算 ≤ ¥${budgetCents / 100}")
        if (importedMerchantCount > 0) add("已导入 $importedMerchantCount 家商家")
        if (importedRuleCount > 0) add("已识别 $importedRuleCount 条规则")
        if (contactableMerchants.isNotEmpty()) {
            add("可联系老板进群：" + contactableMerchants.joinToString("、"))
        }
        if (autoFollow) add("自动追团需通知送达并完成授权")
    }
    val colors = MaterialTheme.colorScheme
    outcomes.forEach { Text("✓  $it", color = colors.secondary) }
    if (outcomes.isEmpty()) {
        Text("先逛逛也可以，需要时再从我的里补充偏好。", color = colors.onSurfaceVariant)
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

@Composable
internal fun OnboardingLocation(store: BrowseLocationStore) {
    var home by remember(store) { mutableStateOf<SavedHomeLocation?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(store) {
        try {
            home = store.open().location
        } catch (_: java.io.IOException) {
            error = true
        }
    }
    if (error) Text("地点读写失败，可稍后在发现页设置")
    val current = home ?: return
    val label = when (current) {
        SavedHomeLocation.Unset -> "选择常用地点（可选）"
        SavedHomeLocation.Anywhere -> "只看不限地点的食单"
        is SavedHomeLocation.Campus -> listOfNotNull(current.selection.school, current.selection.campus).joinToString(" · ")
        is SavedHomeLocation.Region -> if (current.region == REGION_GZ_UNIVERSITY_TOWN) "广州大学城" else current.region
    }
    OutlinedButton(
        onClick = { editing = true },
        modifier = Modifier.fillMaxWidth().testTag("onboarding_location"),
    ) { Text(label) }
    if (!editing) return

    var school by rememberSaveable { mutableStateOf("") }
    var campus by rememberSaveable { mutableStateOf("") }
    var region by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf("") }
    fun save(value: SavedHomeLocation) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                store.updateHomeLocation(value)
                home = value
                error = false
                editing = false
            } catch (_: java.io.IOException) {
                error = true
                editing = false
            } finally {
                saving = false
            }
        }
    }
    AlertDialog(
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f),
        onDismissRequest = { if (!saving) editing = false },
        title = { Text("在哪里找食单？") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text("跳过后只看不限地点的食单，之后可在发现页补选。")
                TextButton(onClick = { mode = SCOPE_SINGLE_CAMPUS }) { Text("学校 + 具体校区") }
                TextButton(onClick = { mode = SCOPE_REGION }) { Text("其他地域") }
                when (mode) {
                    SCOPE_SINGLE_CAMPUS -> {
                        OutlinedTextField(school, { school = it; campus = "" }, singleLine = true,
                            label = { Text("学校") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(campus, { campus = it }, singleLine = true,
                            label = { Text("具体校区") }, modifier = Modifier.fillMaxWidth())
                        if (school.trim() in GuangzhouUniversityTown.schools) {
                            val choices = listOf(UNIVERSITY_TOWN_CAMPUS) +
                                GuangzhouUniversityTown.otherCampuses[school.trim()].orEmpty()
                            choices.forEach { name ->
                                TextButton(onClick = { campus = name }) { Text(name) }
                            }
                        } else {
                            GuangzhouUniversityTown.schools.filter { it.contains(school.trim()) }.forEach { name ->
                                TextButton(onClick = { school = name; campus = "" }) { Text(name) }
                            }
                        }
                    }
                    SCOPE_REGION -> {
                        OutlinedTextField(region, { region = it }, singleLine = true,
                            label = { Text("自定义地域") }, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = { region = "广州大学城" }) { Text("广州大学城") }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = { save(SavedHomeLocation.Anywhere) }) { Text("暂时跳过") }
        },
        confirmButton = {
            val choice = when {
                mode == SCOPE_SINGLE_CAMPUS && school.isNotBlank() && campus.isNotBlank() ->
                    SavedHomeLocation.Campus(SelectedCampus(school.trim(), campus.trim()))
                mode == SCOPE_REGION && region.isNotBlank() ->
                    SavedHomeLocation.Region(if (region.trim() == "广州大学城") REGION_GZ_UNIVERSITY_TOWN else region.trim())
                else -> null
            }
            Button(enabled = !saving && choice != null, onClick = { choice?.let(::save) }) { Text("保存地点") }
        },
    )
}
