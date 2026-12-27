"""食单适用范围（F16）：四种范围、广州大学城映射、地点建议。

范围代码是持久化的稳定字符串，不得改名。
- SINGLE_CAMPUS：单个校区（旧数据缺 scopeKind 且 school 非空时按此处理）。
- MULTI_CAMPUS：作者明确勾选的若干校区，只匹配被选中的校区。
- REGION：一个区域。区域只用于发现，**不承诺跨校区送达**。
- ANYWHERE：不限地点。必须显式声明；旧数据“缺 scopeKind 且 school 为空”不是 ANYWHERE。
"""
import re
import secrets

SCOPE_SINGLE_CAMPUS = "SINGLE_CAMPUS"
SCOPE_MULTI_CAMPUS = "MULTI_CAMPUS"
SCOPE_REGION = "REGION"
SCOPE_ANYWHERE = "ANYWHERE"
SCOPE_KINDS = (SCOPE_SINGLE_CAMPUS, SCOPE_MULTI_CAMPUS, SCOPE_REGION, SCOPE_ANYWHERE)
# 仅用于内部：缺 scopeKind 且 school 为空的历史数据。它不等于 ANYWHERE。
LEGACY_UNSCOPED = "LEGACY_UNSCOPED"

# 使用新范围的作品携带该最低范围版本；旧客户端读不懂，应提示升级而不是误过滤。
SCOPE_VERSION = 2
MAX_TARGETS = 20

REGION_GZ_UNIVERSITY_TOWN = "GZ_UNIVERSITY_TOWN"
TOWN_CAMPUS = "大学城校区"
REGIONS = {REGION_GZ_UNIVERSITY_TOWN: "广州大学城"}

# 大学城十校：每校的大学城校区与其他校区分开匹配。
UNIVERSITY_TOWN_CAMPUSES = {
    "中山大学": (TOWN_CAMPUS, ("南校园", "东校园", "北校园", "珠海校区", "深圳校区")),
    "华南理工大学": (TOWN_CAMPUS, ("五山校区", "国际校区")),
    "华南师范大学": (TOWN_CAMPUS, ("石牌校区", "南海校区")),
    "广东工业大学": (TOWN_CAMPUS, ("东风路校区", "龙洞校区")),
    "广东外语外贸大学": (TOWN_CAMPUS, ("北校区", "南校区")),
    "广州大学": (TOWN_CAMPUS, ("桂花岗校区", "黄埔校区")),
    "广州中医药大学": (TOWN_CAMPUS, ("三元里校区", "滨江校区")),
    "广东药科大学": (TOWN_CAMPUS, ("中山校区", "云浮校区")),
    "广州美术学院": (TOWN_CAMPUS, ("昌岗校区", "美术馆校区")),
    "星海音乐学院": (TOWN_CAMPUS, ("中山路校区",)),
}

SCHEMA = """
CREATE TABLE IF NOT EXISTS location_suggestions (
    id TEXT PRIMARY KEY, author_id TEXT NOT NULL, kind TEXT NOT NULL,
    school TEXT NOT NULL, campus TEXT NOT NULL, name TEXT NOT NULL,
    region TEXT NOT NULL, note TEXT NOT NULL, status TEXT NOT NULL,
    created INTEGER NOT NULL, reviewed INTEGER NOT NULL DEFAULT 0
);
"""


def _api():
    import publication  # 延迟导入，避免与 publication 循环依赖
    return publication


def _clean(value):
    return " ".join((value or "").split())


def town_members():
    return {(school, spec[0]) for school, spec in UNIVERSITY_TOWN_CAMPUSES.items()}


def builtin_members():
    return {REGION_GZ_UNIVERSITY_TOWN: town_members()}


def load_extra(db):
    """已批准建议。未批准的建议绝不进入这里，因此不会扩大可搜索范围。"""
    regions, members = {}, {}
    if db is None:
        return dict(regions=regions, members=members)
    for row in db.execute("SELECT * FROM location_suggestions WHERE status='approved'"):
        if row["kind"] == "REGION" and row["region"]:
            regions[row["region"]] = row["name"]
        elif row["kind"] == "CAMPUS" and row["region"]:
            members.setdefault(row["region"], set()).add((row["school"], row["campus"]))
    return dict(regions=regions, members=members)


def known_regions(extra=None):
    return {**REGIONS, **((extra or {}).get("regions") or {})}


def region_members(region, extra=None):
    found = set(builtin_members().get(region, ()))
    found |= set(((extra or {}).get("members") or {}).get(region, ()))
    return found


def effective_kind(work):
    kind = work.get("scopeKind")
    if kind:
        return kind
    return SCOPE_SINGLE_CAMPUS if (work.get("school") or "").strip() else LEGACY_UNSCOPED


def validate_scope(content, check):
    """校验并规范化范围字段（原地补全 school/campus 与 minScopeVersion）。"""
    for key in ("scopeKind", "scopeTargets", "region", "minScopeVersion"):
        if key in content and content[key] is None:
            del content[key]  # 客户端序列化出的 null 等同于缺省
    kind = content.get("scopeKind")
    targets = content.get("scopeTargets")
    region = content.get("region")
    if kind is None:
        # 旧数据形态：不得携带任何新字段，school/campus 必填。
        check(targets is None and region is None and "minScopeVersion" not in content, "scopeKind", "scope_required")
        for key in ("school", "campus"):
            check(isinstance(content.get(key), str) and content[key].strip(), key, "invalid_text")
        return
    check(isinstance(kind, str) and kind in SCOPE_KINDS, "scopeKind", "unknown_scope_kind")
    school, campus = content.get("school", ""), content.get("campus", "")
    check(isinstance(school, str) and isinstance(campus, str), "school", "invalid_text")
    if kind == SCOPE_SINGLE_CAMPUS:
        check(school.strip() and campus.strip() and targets is None and region is None, "school", "invalid_scope")
        check("minScopeVersion" not in content, "minScopeVersion", "invalid_scope")
        return
    # 其余三种新范围：打上最低范围版本。
    check(content.get("minScopeVersion", SCOPE_VERSION) == SCOPE_VERSION and
          type(content.get("minScopeVersion", SCOPE_VERSION)) is int, "minScopeVersion", "invalid_scope")
    content["minScopeVersion"] = SCOPE_VERSION
    check(not school.strip() and not campus.strip(), "school", "scope_forbids_school")
    content["school"], content["campus"] = "", ""
    if kind == SCOPE_MULTI_CAMPUS:
        check(region is None, "region", "invalid_scope")
        check(isinstance(targets, list) and 2 <= len(targets) <= MAX_TARGETS, "scopeTargets", "invalid_scope")
        seen = set()
        for i, target in enumerate(targets):
            prefix = f"scopeTargets[{i}]"
            _api().fields(target, "school campus", "school campus", prefix)
            pair = (_clean(target["school"]), _clean(target["campus"]))
            check(len(pair[0]) <= 128 and len(pair[1]) <= 128, prefix, "invalid_text")
            check(pair not in seen, prefix, "duplicate_scope_target")
            seen.add(pair)
    elif kind == SCOPE_REGION:
        check(targets is None, "scopeTargets", "invalid_scope")
        check(isinstance(region, str) and re.fullmatch(r"[A-Z0-9_]{2,40}", region), "region", "invalid_scope")
    else:
        check(targets is None and region is None, "scopeTargets", "invalid_scope")


def check_region_known(db, content, check):
    if content.get("scopeKind") == SCOPE_REGION:
        check(content["region"] in known_regions(load_extra(db)), "region", "unknown_region")


def scope_fields(content):
    """读者可见的范围字段。"""
    out = {}
    for key in ("scopeKind", "scopeTargets", "region", "minScopeVersion"):
        if key in content:
            out[key] = content[key]
    if content.get("scopeKind") == SCOPE_REGION:
        # 区域只用于发现，不承诺跨校区送达。
        out["crossCampusDelivery"] = False
        out["scopeNote"] = "REGION_NO_CROSS_CAMPUS_DELIVERY"
    return out


def requires_upgrade(work, query):
    return (work.get("minScopeVersion") or 1) > (query.get("scopeVersion") or 1)


def scope_key(work):
    kind = effective_kind(work)
    if kind == SCOPE_MULTI_CAMPUS:
        pairs = sorted(f"{_clean(t['school'])}/{_clean(t['campus'])}" for t in work["scopeTargets"])
        return f"{kind}:{'+'.join(pairs)}"
    if kind == SCOPE_REGION:
        return f"{kind}:{work['region']}"
    if kind == SCOPE_ANYWHERE:
        return kind
    return None


def matches(work, query, extra=None):
    """作品范围是否匹配查询（school / campus / region）。未给出的查询键不限制。"""
    kind = effective_kind(work)
    if kind == SCOPE_ANYWHERE:
        return True
    school = query.get("school") if "school" in query else None
    campus = query.get("campus") if "campus" in query else None
    region = query.get("region") if "region" in query else None
    if kind in (SCOPE_SINGLE_CAMPUS, LEGACY_UNSCOPED):
        if school is not None and school != work["school"]:
            return False
        if campus is not None and campus != work["campus"]:
            return False
        if region is not None:
            return (work["school"], work["campus"]) in region_members(region, extra)
        return True
    if kind == SCOPE_MULTI_CAMPUS:
        pairs = {(t["school"], t["campus"]) for t in work["scopeTargets"]}
        if school is not None or campus is not None:
            if not any((school is None or s == school) and (campus is None or c == campus) for s, c in pairs):
                return False
        if region is not None:
            return bool(pairs & region_members(region, extra))
        return True
    if kind == SCOPE_REGION:
        members = region_members(work["region"], extra)
        if region is not None and region != work["region"]:
            return False
        if school is not None or campus is not None:
            return any((school is None or s == school) and (campus is None or c == campus) for s, c in members)
        return True
    return False


# ---- 地点建议 ----

def suggest(db, owner, data, now):
    p = _api()
    check = p.check
    check(isinstance(data, dict) and data.keys() <= {"kind", "school", "campus", "name", "region", "note"})
    kind = data.get("kind")
    check(kind in ("CAMPUS", "REGION"), "kind", "unknown_suggestion_kind")
    row = {}
    for key, limit in (("school", 128), ("campus", 128), ("name", 128), ("region", 40), ("note", 500)):
        value = data.get(key, "")
        check(isinstance(value, str), key, "invalid_text")
        row[key] = _clean(value) if key != "note" else value.strip()
        check(len(row[key]) <= limit, key, "invalid_text")
        p.text(row[key], key)
    if kind == "CAMPUS":
        check(row["school"] and row["campus"], "school", "invalid_text")
    else:
        check(row["name"], "name", "invalid_text")
    check(not row["region"] or re.fullmatch(r"[A-Z0-9_]{2,40}", row["region"]), "region", "invalid_scope")
    pending = db.execute("SELECT COUNT(*) FROM location_suggestions WHERE author_id=? AND status='pending'",
                         (owner,)).fetchone()[0]
    if pending >= 10:
        raise p.ApiError(429, "too_many_suggestions")
    key = secrets.token_hex(16)
    db.execute("INSERT INTO location_suggestions VALUES (?,?,?,?,?,?,?,?,'pending',?,0)",
               (key, owner, kind, row["school"], row["campus"], row["name"], row["region"], row["note"], now))
    return _suggestion(db.execute("SELECT * FROM location_suggestions WHERE id=?", (key,)).fetchone())


def _suggestion(row):
    return dict(id=row["id"], kind=row["kind"], school=row["school"], campus=row["campus"], name=row["name"],
                region=row["region"], note=row["note"], status=row["status"], created=row["created"])


def mine(db, owner):
    rows = db.execute("SELECT * FROM location_suggestions WHERE author_id=? ORDER BY created DESC", (owner,))
    return {"suggestions": [_suggestion(r) for r in rows]}


def admin_list(db, data):
    rows = db.execute("SELECT * FROM location_suggestions WHERE status='pending' ORDER BY created")
    return {"suggestions": [_suggestion(r) for r in rows]}


def admin_review(db, data, now):
    p = _api()
    check = p.check
    check(isinstance(data, dict) and data.keys() <= {"id", "action", "region", "name"} and
          data.get("action") in ("approve", "reject"))
    row = db.execute("SELECT * FROM location_suggestions WHERE id=?", (data.get("id"),)).fetchone()
    if not row:
        raise p.ApiError(404, "not_found")
    if row["status"] != "pending":
        raise p.ApiError(409, "stale")
    if data["action"] == "reject":
        db.execute("UPDATE location_suggestions SET status='rejected',reviewed=? WHERE id=?", (now, row["id"]))
    else:
        region = data.get("region") or row["region"]
        name = data.get("name") or row["name"]
        if row["kind"] == "REGION":
            check(isinstance(region, str) and re.fullmatch(r"[A-Z0-9_]{2,40}", region), "region", "invalid_scope")
            check(region not in REGIONS, "region", "invalid_scope")
        elif region:
            check(region in known_regions(load_extra(db)), "region", "unknown_region")
        db.execute("UPDATE location_suggestions SET status='approved',region=?,name=?,reviewed=? WHERE id=?",
                   (region, name, now, row["id"]))
    return _suggestion(db.execute("SELECT * FROM location_suggestions WHERE id=?", (row["id"],)).fetchone())
