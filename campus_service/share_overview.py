"""Read-only browser projection. Do not return delivery DTOs or issue confirmation tokens."""
import json
import re

import catalog
import publication
from publication import ApiError, check


def safe(value):
    if not isinstance(value, str) or not value or re.search(r"data\s*:\s*image/|iVBORw0KGgo|/9j/", value, re.I):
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
        places = (result["location"], safe(shop.get("location")), safe(dish.get("location")))
        result["location"] = " · ".join(dict.fromkeys(filter(None, places)))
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


def project(row, selected, disabled):
    content = catalog.snapshot(row)
    ids = json.loads(row["entries"])
    entries = {}
    art = content.get("cover", {}).get("illustration", "")
    for index, (key, shop) in enumerate(zip(ids, content["merchants"])):
        if selected and key not in selected:
            continue
        shop = publication.filter_disabled_contacts(shop, disabled)
        kind = "stall" if shop.get("placeKind") == "STALL" else shop.get("entryKind", "MERCHANT").lower()
        item = dict(overview(shop, True), kind=kind, section=safe(shop.get("section")))
        if re.fullmatch(r"food_[a-z0-9_]{1,59}", art):
            item["art"] = art
        entries[f"m:{index}"] = item
    if not selected:
        for rec in content.get("recommendations", []):
            entries["r:" + rec["id"]] = dict(
                name=safe(rec["name"]), kind=rec.get("kind", "ITEM").lower(),
                section=safe(rec.get("section")), merchant=safe(rec.get("merchantName")),
                location=safe(rec.get("placeName")), price=safe(rec.get("priceText")), reason=safe(rec.get("reason")))
    for item in entries.values():
        item.update(author=safe(content["author"]), work=safe(content["name"]),
                    version=row["version"], campus=location(content))
    order = dict.fromkeys([*content.get("entryOrder", []), *entries])
    return [entries[key] for key in order if key in entries], content.get("sections", [])


def finish(entries, removed=0, sections=(), **result):
    if not entries:
        raise ApiError(404, "removed")
    used = dict.fromkeys(e["section"] for e in entries if e.get("section"))
    names = dict.fromkeys(filter(None, map(safe, sections)))
    if names or used:
        result["sections"] = list(names | used)
    if removed:
        result["removedCount"] = removed
    return dict(result, entries=entries)


def published(db, work):
    return db.execute("SELECT * FROM published WHERE work_id=?", (work,)).fetchone()


def check_access(db, code):
    try:
        catalog.check_share_access(db, code)
    except ApiError as error:
        raise ApiError(error.status, "removed") from error


def public_view(db, code, disabled):
    forward = db.execute("SELECT original FROM public_forwards WHERE code=?", (code,)).fetchone()
    if forward:
        code = forward[0]
        check_access(db, code)
    if code.startswith("R"):
        record = db.execute("SELECT target FROM public_opinions WHERE code=?", (code,)).fetchone()
        if not record:
            raise ApiError(404, "share_unavailable")
        try:
            target = catalog.resolve_shop_code(db, dict(code=code))
        except ApiError as error:
            raise ApiError(error.status, "removed") from error
        entries = []
        for ref in target["sources"]:
            entries.extend(project(published(db, ref["id"]), [ref["entryId"]], disabled)[0])
        missing = len(json.loads(record[0])[2]) - sum(ref["original"] for ref in target["sources"])
        return finish(entries, missing, private=False, title=safe(target["name"]))
    selection = code.startswith("M")
    sql = ("SELECT work_id,selection FROM public_selection_codes WHERE code=?" if selection else
           "SELECT work_id,entry_id FROM public_shop_codes WHERE code=?")
    record = db.execute(sql, (code,)).fetchone()
    if not record:
        raise ApiError(404, "share_unavailable")
    row = published(db, record[0])
    if not row:
        raise ApiError(404, "removed")
    selected = json.loads(record[1]) if selection else [record[1]]
    entries, sections = project(row, selected, disabled)
    if selected:
        sections = [name for name in sections if any(e.get("section") == safe(name) for e in entries)]
    return finish(entries, len(set(selected) - set(json.loads(row["entries"]))), sections, private=False, title="")


def private_batch(db, snapshot, created, disabled):
    entries = []
    for item in snapshot["entries"]:
        if "original" not in item:
            shop = publication.filter_disabled_contacts(item["merchant"], disabled)
            entries.append(dict(overview(shop), kind="merchant"))
            continue
        ref = item["original"]
        current = published(db, ref["workId"])
        if not current or ref["entryId"] not in json.loads(current["entries"]):
            continue
        if "webVersion" in item:
            row = db.execute("SELECT * FROM releases WHERE work_id=? AND version=?",
                             (ref["workId"], item["webVersion"])).fetchone()
        else:
            row = db.execute("SELECT * FROM releases WHERE work_id=? AND published<=? ORDER BY version DESC LIMIT 1",
                             (ref["workId"], created)).fetchone()
        if row:
            entries.extend(project(row, [ref["entryId"]], disabled)[0])
    return entries


def handle(db, data, now):
    code = data.get("code")
    check(set(data) == {"code"} and isinstance(code, str) and re.fullmatch(r"[PMRSBIA][A-Za-z0-9_-]{22}", code))
    check_access(db, code)
    ended = db.execute("SELECT reason FROM share_endings WHERE code=?", (code,)).fetchone()
    if ended:
        raise ApiError(404 if code[0] in "PMR" else 410, ended[0])
    disabled = publication.disabled_refs(db)
    if code[0] in "PMR":
        return public_view(db, code, disabled)
    row = db.execute("SELECT * FROM private_shares WHERE code=?", (code,)).fetchone()
    if row is None:
        raise ApiError(404, "share_unavailable")
    if row["expires"] <= now:
        raise ApiError(410, "expired")
    snapshot = json.loads(row["content"])
    removed = 0
    if "activity" in snapshot:
        activity = snapshot["activity"]
        deadline = activity.get("cutoff")
        today = (now + 8 * 3600) // 86400
        bookable = (not activity["closed"] and deadline is not None and deadline > now * 1000
                    and activity.get("mealDay", today) >= today)
        entries = [dict(name=safe(activity["merchant"]), location="开团快照", kind="activity",
                        sharedAt=row["created"], deadline=deadline, bookable=bookable)]
    elif "items" in snapshot:
        entries = []
        for item in snapshot["items"]:
            entry = dict(overview(item), kind="stall" if item["kind"] == "STALL" else "item",
                         reason=safe(item.get("reason")), merchant=safe(item.get("merchant")),
                         art=item.get("art", "") if re.fullmatch(r"food_[a-z0-9_]{1,59}", item.get("art", "")) else "")
            if "priceCents" in item:
                entry["price"] = f'{item["priceCents"] / 100:.2f} 元'
            if item.get("groupBuyInfo"):
                entry["groupInfo"] = safe(item["groupBuyInfo"])
            entries.append(entry)
    elif "entries" in snapshot:
        entries = private_batch(db, snapshot, row["created"], disabled)
        removed = len(snapshot["entries"]) - len(entries)
    else:
        entries = [overview(publication.filter_disabled_contacts(snapshot["merchant"], disabled))]
    return finish(entries, removed, private=True, expires=row["expires"])
