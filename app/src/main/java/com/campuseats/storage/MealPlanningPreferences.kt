package com.campuseats.storage

/** 面向首页推荐与入口的使用场景。与候选池规则分开保存。 */
enum class MealPlanningScene(val title: String, val description: String) {
    GROUP_BUYS("团购与开团追踪", "微信群团餐、线上团购和通知捕获"),
    DELIVERY("日常吃什么与外卖复盘", "翻牌选餐、饮食偏好和用餐复盘"),
    PANTRY("囤货与临期管理", "囤货、采购建议和查价计划"),
}

/** 首页可独立开关的展示区块，不会删除关联业务数据。 */
enum class MealHomeSection(val title: String) {
    FLIP_CARDS("翻牌选餐"),
    GROUP_OVERVIEW("团餐开团概览"),
    ONLINE_GROUP_BUYS("线上团购"),
}

enum class MealPlanningSource(val title: String) {
    DELIVERY("外卖"),
    CAMPUS_GROUP_MEAL("校园团餐"),
    ONLINE_GROUP_BUY("线上团购"),
    PANTRY("家中囤货"),
}

/**
 * 个性化选餐设置。这里的常吃餐次只决定推荐和规划入口，不限制记餐、团餐或提醒餐段。
 * 老版本缺失设置时默认视为已完成引导，升级后不会弹窗打断用户。
 */
@kotlinx.serialization.Serializable
data class MealPlanningPreferences(
    val enabledScenes: Set<MealPlanningScene> = MealPlanningScene.entries.toSet(),
    val homeSections: Set<MealHomeSection> = MealHomeSection.entries.toSet(),
    val homeSectionOrder: List<MealHomeSection> = MealHomeSection.entries,
    val homeSectionUsage: Map<MealHomeSection, Int> = emptyMap(),
    val smartHomeOrder: Boolean = true,
    val flipCardsPinned: Boolean = false,
    val usualMealSlots: Set<MealSlot> = setOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER),
    val decisionTimes: Map<MealSlot, String> = emptyMap(),
    val preferredSources: Set<MealPlanningSource> = MealPlanningSource.entries.toSet(),
    /** 各餐次默认参与翻牌的食堂 ID 集合；缺省或空集合表示纳入全部食堂。 */
    val defaultCanteenIdsBySlot: Map<MealSlot, Set<String>> = emptyMap(),
    val onboardingCompleted: Boolean = true,
)

@kotlinx.serialization.Serializable
data class TentativeMeal(
    val day: Long,
    val slot: MealSlot,
    val merchantId: String,
    val activityId: String? = null,
)

@kotlinx.serialization.Serializable
data class MealAlternative(
    val day: Long,
    val slot: MealSlot,
    val merchantId: String,
    val activityId: String?,
)

/**
 * 本餐「这次不考虑」的开团活动：仅对指定用餐日、餐次与活动 ID 生效。
 * 不修改商家印象、关注记录、活动状态或长期偏好；下一餐或同店下次开团不受影响。
 */
@kotlinx.serialization.Serializable
data class MealDismissedActivity(
    val day: Long,
    val slot: MealSlot,
    val activityId: String,
)

/**
 * 单品临时餐次备选（B06）：只保留选餐需要的快照资料（菜名、来源、位置、参考价），
 * 不要求永久建店；实际选定后再决定是否保存商家。
 * 单独存在偏好键 `meal_dish_alternatives`，旧数据缺键时按空列表处理。
 */
@kotlinx.serialization.Serializable
data class DishAlternative(
    val day: Long,
    val slot: MealSlot,
    val dishName: String,
    val merchantId: String? = null,
    val merchantName: String? = null,
    /** 可选挂靠的场所 ID（食堂或档口）；未关联商家时可直接锚定场所。 */
    val placeId: String? = null,
    val canteen: String? = null,
    val floor: String? = null,
    val stall: String? = null,
    val referencePriceCents: Long? = null,
    val sourceLabel: String? = null,
    val createdAtEpochMillis: Long = 0,
    val sourceKey: String? = null,
) {
    /** 去重身份：同用餐日、同餐次、同菜名与同一来源视为同一条备选。 */
    val identity: String
        get() = identityOf(day, slot, dishName, merchantId, placeId, canteen, floor, stall) +
            sourceKey?.let { "|$it" }.orEmpty()

    companion object {
        fun normalizedDishName(raw: String): String = raw.trim().lowercase()

        fun identityOf(
            day: Long,
            slot: MealSlot,
            dishName: String,
            merchantId: String?,
            placeId: String?,
            canteen: String?,
            floor: String?,
            stall: String?,
        ): String = listOf(
            day.toString(),
            slot.name,
            normalizedDishName(dishName),
            merchantId?.trim().orEmpty(),
            placeId?.trim().orEmpty(),
            canteen?.trim().orEmpty(),
            floor?.trim().orEmpty(),
            stall?.trim().orEmpty(),
        ).joinToString("|")
    }
}

/** 去重并按最近添加排序：同身份只保留后写入的一条。 */
fun List<DishAlternative>.dedupedDishAlternatives(): List<DishAlternative> =
    distinctBy { it.identity }
