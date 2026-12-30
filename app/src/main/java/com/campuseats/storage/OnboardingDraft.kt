package com.campuseats.storage

import kotlinx.serialization.Serializable

/**
 * 未完成引导的本地草稿（#496 / 规格 2、20）。
 *
 * 进程死亡、退出重进后按草稿续接，已完成的场景、餐次、口味选择不丢失，也不会重复授权或导入。
 * 草稿仅在引导未完成时存在；完成、跳过并退出后清除。旧数据缺字段时按默认值回落，坏 JSON 不落库。
 */
@Serializable
data class OnboardingDraft(
    /** 引导页勾选的场景选项（UI 口径，含校园 / 线上细分）；旧数据缺省回落空集。 */
    val sceneOptions: List<String> = emptyList(),
    val scenes: Set<MealPlanningScene> = emptySet(),
    val usualMealSlots: Set<MealSlot> = emptySet(),
    val likes: List<String> = emptyList(),
    val hardTaboos: List<String> = emptyList(),
    val budgetCents: Long? = null,
    val autoFollow: Boolean = false,
    val activeStep: String = OnboardingStep.SCENES.name,
    val importedMerchantCount: Int = 0,
    val importedRuleCount: Int = 0,
    /** 最近一次清单导入中可直接联系老板进群的商家名单（按选择顺序去重）；缺省为空。 */
    val contactableMerchants: List<String> = emptyList(),
    val groupSetupSeen: Boolean = false,
)
