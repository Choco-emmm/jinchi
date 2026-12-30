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
 * - 纯囤货或纯记餐用户跳过选餐偏好、清单导入与追团配置（U01 / 规格 15、Q23）。
 * - 选餐用户进入餐次与口味偏好步骤（保留忌口入口）。
 * - 只想盯团餐或线上团购的用户直接进清单与通知步骤，不强制经过口味和预算。
 * - 通知授权步骤在用户主动开启自动追团后才引导，不开启也能手动使用。
 */
object OnboardingPlanner {

    fun offerGroupSetup(newUser: Boolean, campusSelected: Boolean, seen: Boolean): Boolean =
        newUser && campusSelected && !seen

    fun plan(
        scenes: Set<MealPlanningScene>,
        autoFollow: Boolean,
        wantsMealPrefs: Boolean = MealPlanningScene.DELIVERY in scenes,
    ): List<OnboardingStep> {
        val wantsLists = MealPlanningScene.GROUP_BUYS in scenes
        // 通知步骤只在选择团餐 / 线上团购时出现；是否真正跳转授权由页内自动追团开关门控。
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
