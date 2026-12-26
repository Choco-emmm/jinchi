"""Read-only browser projection. Do not return delivery DTOs or issue confirmation tokens."""
import json
import re

import catalog
import publication
from publication import ApiError, check


def safe(value):
    if not value:
        return ""
    try:
        publication.text(value)
    except ApiError:
        return ""
    return value.strip()[:160]


def location(item):
    return " · ".join(filter(None, (safe(item.get(key)) for key in ("school", "campus", "canteen", "floor", "stall"))))


def overview(shop, public=False):
    result = dict(name=safe(shop.get("name")), location=location(shop))
    if public:
        result["intro"] = safe(shop.get("publicIntro"))
        dish = shop.get("recommendedDish", {})
        if dish:
            result.update(dish=safe(dish.get("name")), reason=safe(dish.get("reason")), price=safe(dish.get("price")))
        times = []
        for rule in shop.get("bookingWindowRules", []):
            minute = rule.get("cutoffMinuteOfDay")
            if isinstance(minute, int):
                slot = {"BREAKFAST": "早餐", "LUNCH": "午餐", "DINNER": "晚餐"}.get(rule["slot"], "")
                times.append(f"{slot}通常 {minute // 60:02d}:{minute % 60:02d} 截单")
        result["times"] = list(dict.fromkeys(times))[:3]
    return result


def original(db, work_id, entry):
    row = db.execute("SELECT * FROM published WHERE work_id=?", (work_id,)).fetchone()
    if not row or entry not in json.loads(row["entries"]):
        raise ApiError(404, "share_unavailable")
    content = catalog.snapshot(row)
    shop = content["merchants"][json.loads(row["entries"]).index(entry)]
    result = dict(overview(shop, True), author=safe(content["author"]), work=safe(content["name"]),
                  version=row["version"], campus=location(content))
    art = content.get("cover", {}).get("illustration", "")
    if re.fullmatch(r"food_[a-z0-9_]{1,59}", art):
        result["art"] = art
    return result


def handle(db, data, now):
    code = data.get("code")
    check(set(data) == {"code"} and isinstance(code, str) and re.fullmatch(r"[PMRSBIA][A-Za-z0-9_-]{22}", code))
    catalog.check_share_access(db, code)
    if code[0] in "PMR":
        target = catalog.resolve_shop_code(db, data)
        if "sources" in target:
            entries = [original(db, ref["id"], ref["entryId"]) for ref in target["sources"]]
        else:
            ids = target["entryIds"] if "entryIds" in target else [target["entryId"]]
            entries = [original(db, target["id"], entry) for entry in ids]
        return dict(private=False, entries=entries, title=safe(target.get("name")))
    row = db.execute("SELECT content, expires FROM private_shares WHERE code=? AND expires>?", (code, now)).fetchone()
    if row is None:
        raise ApiError(410, "share_unavailable")
    snapshot = json.loads(row["content"])
    if "activity" in snapshot:
        entries = [dict(name=safe(snapshot["activity"]["merchant"]), location="开团快照")]
    elif "items" in snapshot:
        entries = [dict(overview(item), art=item.get("art", "")) for item in snapshot["items"]]
    elif "entries" in snapshot:
        entries = []
        for entry in snapshot["entries"]:
            if "original" in entry:
                ref = entry["original"]
                entries.append(original(db, ref["workId"], ref["entryId"]))
            else:
                entries.append(overview(entry["merchant"]))
    else:
        entries = [overview(snapshot["merchant"])]
    return dict(private=True, expires=row["expires"], entries=entries)
