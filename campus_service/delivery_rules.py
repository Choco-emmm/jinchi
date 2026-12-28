"""分校区配送规则与非校园园区食堂支持（F18 / Issue #621）。

核心不变量：
1. 商家默认沿用所属食单的展示范围，但「配送校区与分校区规则」必须显式配置，
   绝不从 REGION 或食单展示范围反推。
2. 同一商家在同一食单内可配置多个校区，各校区截单文案、预订窗口、多取餐点、
   规则说明完全隔离，预览 / 导入 / 重开不串校区。
3. 只修订其中一个校区时，其余校区规则原样保留。
4. 非校园园区食堂（placeKind=CANTEEN，school 可为空）不要求学校；
   具名档口（placeKind=STALL）不要求编号或占位商家，保留 floor / location / parentCanteenId。
"""
import copy
import unicodedata

CAMPUS_DELIVERY_RULE_FIELDS = (
    "school",
    "campus",
    "cutoffText",
    "bookingWindowRules",
    "pickupPoints",
    "ruleNote",
)
BOOKING_WINDOW_FIELDS = (
    "id slot repeat weekDays monthDays openMinuteOfDay cutoffMinuteOfDay "
    "pickupMinuteOfDay openDayOffset cutoffDayOffset"
)

MAX_CAMPUS_DELIVERY_RULES = 20
MAX_SCHOOL_LEN = 128
MAX_CAMPUS_LEN = 128
MAX_CUTOFF_TEXT_LEN = 200
MAX_LOCATION_LEN = 200
MAX_WINDOW_ID_LEN = 64


def clean_label(value):
    return " ".join((value or "").split())


def campus_key(school, campus):
    """归一化的 (school, campus) 键；允许 school 为空（园区食堂/通用场所）。"""
    return (
        unicodedata.normalize("NFKC", clean_label(school)).casefold(),
        unicodedata.normalize("NFKC", clean_label(campus)).casefold(),
    )


def validate_booking_window_rule(rule, prefix, check, fields, items):
    fields(rule, BOOKING_WINDOW_FIELDS, "", prefix)
    rule_id = rule.get("id")
    check(isinstance(rule_id, str) and 0 < len(rule_id.strip()) <= MAX_WINDOW_ID_LEN,
          f"{prefix}.id", "invalid_text")
    check(rule.get("slot") in ("BREAKFAST", "LUNCH", "DINNER"),
          f"{prefix}.slot", "invalid_window")
    check(rule.get("repeat", "DAILY") in ("DAILY", "WEEKLY", "MONTHLY"),
          f"{prefix}.repeat", "invalid_window")
    for key, limit in (("weekDays", 7), ("monthDays", 31)):
        for day in items(rule, key):
            check(type(day) is int and 1 <= day <= limit, f"{prefix}.{key}", "invalid_window")
    for key in ("openMinuteOfDay", "cutoffMinuteOfDay", "pickupMinuteOfDay"):
        value = rule.get(key)
        if value is not None:
            check(type(value) is int and 0 <= value < 1440, f"{prefix}.{key}", "invalid_window")
    for key in ("openDayOffset", "cutoffDayOffset"):
        value = rule.get(key, 0)
        if value is not None:
            check(type(value) is int and 0 <= value <= 14, f"{prefix}.{key}", "invalid_window")


def validate_place_location(merchant, prefix, check, text):
    """校验场所/档口的自由位置说明（如「扶梯上来左手边」），不要求档口编号。"""
    if "location" not in merchant or merchant["location"] is None:
        return
    location = merchant["location"]
    check(isinstance(location, str) and len(location) <= MAX_LOCATION_LEN,
          f"{prefix}.location", "invalid_text")
    text(location, f"{prefix}.location")


def validate_campus_delivery_rules(merchant, prefix, check, text, fields, items):
    """校验商家显式配置的分校区配送规则；同一商家内 (school, campus) 不得重复。"""
    if "campusDeliveryRules" not in merchant or merchant["campusDeliveryRules"] is None:
        return
    rules = items(merchant, "campusDeliveryRules")
    check(len(rules) <= MAX_CAMPUS_DELIVERY_RULES,
          f"{prefix}.campusDeliveryRules", "too_many_campus_rules")
    seen = set()
    for rule_index, rule in enumerate(rules):
        rule_prefix = f"{prefix}.campusDeliveryRules[{rule_index}]"
        fields(rule, " ".join(CAMPUS_DELIVERY_RULE_FIELDS), "campus", rule_prefix)
        school = rule.get("school", "")
        check(isinstance(school, str) and len(school) <= MAX_SCHOOL_LEN,
              f"{rule_prefix}.school", "invalid_text")
        text(school, f"{rule_prefix}.school")
        campus = rule["campus"]
        check(len(campus) <= MAX_CAMPUS_LEN, f"{rule_prefix}.campus", "invalid_text")
        key = campus_key(school, campus)
        check(key not in seen, rule_prefix, "duplicate_campus_rule")
        seen.add(key)
        cutoff_text = rule.get("cutoffText", "")
        check(isinstance(cutoff_text, str) and len(cutoff_text) <= MAX_CUTOFF_TEXT_LEN,
              f"{rule_prefix}.cutoffText", "invalid_text")
        text(cutoff_text, f"{rule_prefix}.cutoffText")
        text(rule.get("ruleNote", ""), f"{rule_prefix}.ruleNote")
        for point_index, point in enumerate(items(rule, "pickupPoints")):
            text(point, f"{rule_prefix}.pickupPoints[{point_index}]")
        for window_index, window in enumerate(items(rule, "bookingWindowRules")):
            validate_booking_window_rule(
                window, f"{rule_prefix}.bookingWindowRules[{window_index}]", check, fields, items
            )


def project_campus_delivery_rule(rule):
    """投影单条分校区规则，仅保留公开允许字段并做深拷贝，避免跨校区可变引用串味。"""
    return {
        field: copy.deepcopy(rule[field])
        for field in CAMPUS_DELIVERY_RULE_FIELDS
        if field in rule and rule[field] is not None
    }


def project_merchant_delivery(merchant):
    """投影商家的分校区配送规则；绝不从 REGION 或食单范围自动推导或补填。"""
    if not isinstance(merchant, dict):
        return merchant
    if "location" in merchant and merchant["location"] is None:
        merchant.pop("location", None)
    if "campusDeliveryRules" in merchant:
        raw = merchant["campusDeliveryRules"]
        if raw is None:
            merchant.pop("campusDeliveryRules", None)
        elif isinstance(raw, list):
            merchant["campusDeliveryRules"] = [
                project_campus_delivery_rule(rule) for rule in raw if isinstance(rule, dict)
            ]
    return merchant


def explicit_delivery_campuses(merchant):
    """仅返回商家显式配置的配送校区列表；永远不从 REGION 或展示范围推断。"""
    return [
        (clean_label(rule.get("school", "")), clean_label(rule.get("campus", "")))
        for rule in merchant.get("campusDeliveryRules", [])
        if isinstance(rule, dict) and clean_label(rule.get("campus", ""))
    ]


def rule_for_campus(merchant, school, campus):
    """按精确 (school, campus) 返回显式规则副本；未命中返回 None，不回落到其他校区。"""
    target = campus_key(school, campus)
    for rule in merchant.get("campusDeliveryRules", []):
        if campus_key(rule.get("school", ""), rule.get("campus", "")) == target:
            return project_campus_delivery_rule(rule)
    return None


def revise_campus_rule(merchant, updated_rule):
    """仅修订指定 (school, campus) 的配送规则，其余校区原样保留且不共享引用。"""
    target = campus_key(updated_rule.get("school", ""), updated_rule.get("campus", ""))
    result = copy.deepcopy(merchant)
    existing = list(result.get("campusDeliveryRules", []))
    replaced = False
    next_rules = []
    for rule in existing:
        if campus_key(rule.get("school", ""), rule.get("campus", "")) == target:
            next_rules.append(project_campus_delivery_rule(updated_rule))
            replaced = True
        else:
            next_rules.append(project_campus_delivery_rule(rule))
    if not replaced:
        next_rules.append(project_campus_delivery_rule(updated_rule))
    result["campusDeliveryRules"] = next_rules
    return result


def remove_campus_rule(merchant, school, campus):
    """移除指定 (school, campus) 的配送规则，其余校区原样保留。"""
    target = campus_key(school, campus)
    result = copy.deepcopy(merchant)
    result["campusDeliveryRules"] = [
        project_campus_delivery_rule(rule)
        for rule in result.get("campusDeliveryRules", [])
        if campus_key(rule.get("school", ""), rule.get("campus", "")) != target
    ]
    return result


def is_non_campus_canteen(merchant):
    """非校园园区食堂：PLACE + CANTEEN，不依赖 school。"""
    return (
        isinstance(merchant, dict)
        and merchant.get("entryKind") == "PLACE"
        and merchant.get("placeKind") == "CANTEEN"
    )


def is_named_stall(merchant):
    """具名档口：PLACE + STALL + 非空名称与 parentCanteenId，无需编号或占位商家。"""
    return (
        isinstance(merchant, dict)
        and merchant.get("entryKind") == "PLACE"
        and merchant.get("placeKind") == "STALL"
        and bool(clean_label(merchant.get("name", "")))
        and bool(clean_label(merchant.get("parentCanteenId", "")))
    )
