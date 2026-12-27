package com.campuseats.campus

import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.PlaceDraft
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.PLACE_ENTRY_SUPPLY_MODE
import com.campuseats.storage.backup.RulePackMerchant
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale

/**
 * 显式分校区配送规则（F18 / Issue #621）。
 *
 * - [school] 允许为空，用于非校园园区食堂或通用场所。
 * - [campus] 必填，表示具体的校区或园区名称。
 * - 商家默认沿用食单展示范围，但配送校区与分校区规则必须显式配置，
 *   绝不从 `REGION` 或展示范围自动反推。
 */
@Serializable
data class CampusDeliveryRule(
    val school: String = "",
    val campus: String,
    val cutoffText: String = "",
    val bookingWindowRules: List<BookingWindowRule> = emptyList(),
    val pickupPoints: List<String> = emptyList(),
    val ruleNote: String = "",
) {
    val key: CampusDeliveryKey get() = CampusDeliveryKey.of(school, campus)

    fun displayLabel(): String = listOfNotNull(
        school.trim().takeIf { it.isNotEmpty() },
        campus.trim().takeIf { it.isNotEmpty() },
    ).joinToString(" · ")

    fun normalizedForSubmission(): CampusDeliveryRule = copy(
        school = cleanCampusLabel(school),
        campus = cleanCampusLabel(campus),
        cutoffText = cutoffText.trim(),
        bookingWindowRules = bookingWindowRules.mapIndexed { index, rule -> rule.copy(id = "r$index") },
        pickupPoints = pickupPoints.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        ruleNote = ruleNote.trim(),
    )

    companion object {
        const val MAX_RULES_PER_MERCHANT = 20
        const val MAX_SCHOOL_LEN = 128
        const val MAX_CAMPUS_LEN = 128
        const val MAX_CUTOFF_TEXT_LEN = 200
        const val MAX_RULE_NOTE_LEN = 2000
    }
}

/** 归一化的 (school, campus) 身份键，用于防重、精准匹配与单校区局部修订。 */
data class CampusDeliveryKey(
    val school: String,
    val campus: String,
) {
    companion object {
        fun of(school: String, campus: String): CampusDeliveryKey = CampusDeliveryKey(
            school = normalizeCampusKeyPart(school),
            campus = normalizeCampusKeyPart(campus),
        )
    }
}

internal fun cleanCampusLabel(value: String): String =
    value.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

internal fun normalizeCampusKeyPart(value: String): String =
    Normalizer.normalize(cleanCampusLabel(value), Normalizer.Form.NFKC).lowercase(Locale.ROOT)

/**
 * 商家在食单中的展示范围与显式配送规则视图。
 * [displayScope] 默认沿用所属食单的展示范围；[explicitDeliveryRules] 仅来自显式配置，
 * 绝不从 [SCOPE_REGION] 或 [displayScope] 推断配送校区。
 */
data class MerchantDeliveryProjection(
    val displayScope: ListScope,
    val explicitDeliveryRules: List<CampusDeliveryRule>,
) {
    val explicitDeliveryCampuses: List<CampusDeliveryKey>
        get() = explicitDeliveryRules.map { it.key }

    /** 仅返回显式匹配的校区规则；未命中返回 null，不回落到其他校区或区域成员。 */
    fun ruleFor(school: String, campus: String): CampusDeliveryRule? {
        val target = CampusDeliveryKey.of(school, campus)
        return explicitDeliveryRules.firstOrNull { it.key == target }
    }
}

fun RulePackMerchant.deliveryProjection(workScope: ListScope): MerchantDeliveryProjection =
    MerchantDeliveryProjection(
        displayScope = workScope,
        explicitDeliveryRules = campusDeliveryRules,
    )

/** 仅返回商家显式配置的配送校区；永不从 REGION 或展示范围反推。 */
fun RulePackMerchant.explicitDeliveryCampuses(): List<CampusDeliveryKey> =
    campusDeliveryRules.map { it.key }

/** 仅返回精确匹配 (school, campus) 的显式规则，避免跨校区串味。 */
fun RulePackMerchant.ruleForCampus(school: String, campus: String): CampusDeliveryRule? {
    val target = CampusDeliveryKey.of(school, campus)
    return campusDeliveryRules.firstOrNull { it.key == target }
}

/** 仅修订指定 (school, campus) 的配送规则，其余校区原样保留。 */
fun RulePackMerchant.reviseCampusDeliveryRule(updated: CampusDeliveryRule): RulePackMerchant {
    val targetKey = updated.key
    require(targetKey.campus.isNotEmpty()) { "配送校区不能为空" }
    var replaced = false
    val next = campusDeliveryRules.map { existing ->
        if (existing.key == targetKey) {
            replaced = true
            updated
        } else {
            existing
        }
    } + if (replaced) emptyList() else listOf(updated)
    return copy(campusDeliveryRules = next)
}

/** 移除指定 (school, campus) 的配送规则，其余校区原样保留。 */
fun RulePackMerchant.removeCampusDeliveryRule(school: String, campus: String): RulePackMerchant {
    val targetKey = CampusDeliveryKey.of(school, campus)
    return copy(campusDeliveryRules = campusDeliveryRules.filterNot { it.key == targetKey })
}

/**
 * 本机商家配送状态：记录用户本机实际选中的取餐点、候选取餐点与已导入的分校区规则。
 */
data class LocalCampusDeliveryState(
    val localSelectedPickupPoint: String? = null,
    val availablePickupPoints: List<String> = emptyList(),
    val appliedCampusRules: List<CampusDeliveryRule> = emptyList(),
)

/**
 * 将食单中的分校区规则导入或更新到本机状态：
 * 1. 仅吸收目标 (targetSchool, targetCampus) 的显式规则，绝不串入其他校区；
 * 2. 修订单一校区后重新导入，其余已导入校区的规则保持不变；
 * 3. 绝不覆盖用户本机实际选择的取餐点 [LocalCampusDeliveryState.localSelectedPickupPoint]。
 */
fun applyCampusDeliveryImport(
    local: LocalCampusDeliveryState,
    incoming: RulePackMerchant,
    targetSchool: String,
    targetCampus: String,
): LocalCampusDeliveryState {
    val matched = incoming.ruleForCampus(targetSchool, targetCampus) ?: return local
    val targetKey = matched.key
    var replaced = false
    val mergedRules = local.appliedCampusRules.map { existing ->
        if (existing.key == targetKey) {
            replaced = true
            matched
        } else {
            existing
        }
    } + if (replaced) emptyList() else listOf(matched)

    val mergedPoints = (local.availablePickupPoints + matched.pickupPoints)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy(::normalizeCampusKeyPart)

    return local.copy(
        localSelectedPickupPoint = local.localSelectedPickupPoint,
        availablePickupPoints = mergedPoints,
        appliedCampusRules = mergedRules,
    )
}

/** 构造非校园园区食堂条目（placeKind=CANTEEN，无需学校，无占位商家）。 */
fun parkCanteenEntry(
    placeId: String,
    name: String,
    floor: String? = null,
    location: String? = null,
    ruleNote: String? = null,
    campusDeliveryRules: List<CampusDeliveryRule> = emptyList(),
): RulePackMerchant = RulePackMerchant(
    name = name.trim(),
    supplyMode = PLACE_ENTRY_SUPPLY_MODE,
    entryKind = ENTRY_KIND_PLACE,
    placeId = placeId.trim(),
    placeKind = PlaceKind.CANTEEN.code,
    floor = floor?.trim()?.takeIf { it.isNotEmpty() },
    location = location?.trim()?.takeIf { it.isNotEmpty() },
    ruleNote = ruleNote?.trim()?.takeIf { it.isNotEmpty() },
    campusDeliveryRules = campusDeliveryRules,
)

/** 构造具名档口条目（placeKind=STALL，无需档口编号或占位商家，保留 floor / location / parentCanteenId）。 */
fun namedStallEntry(
    placeId: String,
    parentCanteenId: String,
    name: String,
    floor: String? = null,
    location: String? = null,
    ruleNote: String? = null,
): RulePackMerchant = RulePackMerchant(
    name = name.trim(),
    supplyMode = PLACE_ENTRY_SUPPLY_MODE,
    entryKind = ENTRY_KIND_PLACE,
    placeId = placeId.trim(),
    placeKind = PlaceKind.STALL.code,
    parentCanteenId = parentCanteenId.trim(),
    floor = floor?.trim()?.takeIf { it.isNotEmpty() },
    location = location?.trim()?.takeIf { it.isNotEmpty() },
    ruleNote = ruleNote?.trim()?.takeIf { it.isNotEmpty() },
)

/** 将非校园园区食堂或具名档口条目转为本机场所草稿：无需学校、档口编号或占位商家。 */
fun RulePackMerchant.toNonCampusPlaceDraft(resolvedParentCanteenId: String? = null): PlaceDraft {
    require(isPlaceEntry) { "仅场所条目可转为场所草稿" }
    val kind = PlaceKind.fromCode(placeKind)
    return PlaceDraft(
        name = name.trim(),
        kind = kind,
        school = null,
        campus = null,
        floor = floor?.trim()?.takeIf { it.isNotEmpty() },
        parentCanteenId = if (kind == PlaceKind.STALL) {
            resolvedParentCanteenId ?: parentCanteenId?.trim()?.takeIf { it.isNotEmpty() }
        } else null,
        merchantId = null,
        stallNumber = null,
        locationNote = location?.trim()?.takeIf { it.isNotEmpty() },
    )
}
