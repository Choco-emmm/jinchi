package com.campuseats.storage

/**
 * 新手引导步骤（#496 / 规格 14–21）。步骤顺序由 [OnboardingPlanner] 按已选场景编排，
 * 每一步只问一件事；欢迎页与完成页始终保留。
 */
enum class OnboardingStep {
    WELCOME,
    SCENES,
    MEAL_SLOTS,
    TASTE_LIKES,
    TASTE_TABOOS,
    BUDGET,
    LISTS,
    NOTIFY,
    READY,
}

/**
 * 按场景与自动追团开关编排引导步骤。
 *
 * - 纯囤货用户跳过选餐、清单导入与追团配置（规格 15）。
 * - 选餐 / 团餐用户进入餐次与口味偏好步骤（规格 18）。
 * - 清单导入步骤只在选择团餐 / 线上团购时出现；通知授权步骤在用户主动开启自动追团后才引导（规格 19）。
 */
object OnboardingPlanner {

    fun plan(scenes: Set<MealPlanningScene>, autoFollow: Boolean): List<OnboardingStep> {
        val wantsMealPrefs = scenes.any {
            it == MealPlanningScene.DELIVERY || it == MealPlanningScene.GROUP_BUYS
        }
        val wantsLists = MealPlanningScene.GROUP_BUYS in scenes
        // 通知步骤只在选择团餐 / 线上团购时出现；是否真正跳转授权由页内自动追团开关门控（规格 19）。
        val wantsNotify = wantsLists
        return buildList {
            add(OnboardingStep.WELCOME)
            add(OnboardingStep.SCENES)
            if (wantsMealPrefs) {
                add(OnboardingStep.MEAL_SLOTS)
                add(OnboardingStep.TASTE_LIKES)
                add(OnboardingStep.TASTE_TABOOS)
                add(OnboardingStep.BUDGET)
            }
            if (wantsLists) add(OnboardingStep.LISTS)
            if (wantsNotify) add(OnboardingStep.NOTIFY)
            add(OnboardingStep.READY)
        }
    }
}
