"""Anonymous, revocable private shop snapshots. Never joined to the public catalog."""
import hashlib
import json
import re
import secrets

import catalog
import import_counts
import publication
from publication import ApiError, check

SCHEMA = """
CREATE TABLE IF NOT EXISTS share_endings (
    code TEXT PRIMARY KEY, reason TEXT NOT NULL, until_time INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS share_ending_age ON share_endings(until_time);
CREATE TABLE IF NOT EXISTS share_contact_checks (
    field TEXT NOT NULL, ref TEXT NOT NULL, receipt TEXT NOT NULL UNIQUE,
    PRIMARY KEY(field, ref)
);
CREATE TABLE IF NOT EXISTS private_shares (
    code TEXT PRIMARY KEY, owner TEXT NOT NULL, management TEXT NOT NULL,
    content TEXT NOT NULL, created INTEGER NOT NULL, expires INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS private_share_expiry ON private_shares(expires);
CREATE INDEX IF NOT EXISTS private_share_owner ON private_shares(owner);
CREATE TABLE IF NOT EXISTS private_confirmations (
    token TEXT PRIMARY KEY, code TEXT NOT NULL REFERENCES private_shares(code) ON DELETE CASCADE,
    expires INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS private_confirm_expiry ON private_confirmations(expires);
CREATE TABLE IF NOT EXISTS private_issues (
    owner TEXT NOT NULL, created INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS private_issue_age ON private_issues(created);
"""
SHOP_FIELDS = set("name supplyMode canteen floor stall channels venueKind bookingWindowRules groupTemplates pickupPoints contacts".split())


CHANNEL_LABELS = {
    "MEITUAN": "美团", "TAOBAO_SHANGOU": "淘宝闪购", "TAOBAO_TMALL": "淘宝/天猫",
    "JD": "京东", "PDD": "拼多多", "OFFLINE_MARKET": "线下商超",
    "MINI_PROGRAM": "小程序", "WEIDIAN": "微店", "CUSTOM_LINK": "自定义备注外链",
}


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def cleanup(db, now):
    db.execute("DELETE FROM share_endings WHERE until_time<=?", (now,))
    db.execute("INSERT OR IGNORE INTO share_endings SELECT code,'expired',expires+2592000 "
               "FROM private_shares WHERE expires<=? AND expires>?", (now, now - 2592000))
    db.execute("DELETE FROM private_confirmations WHERE expires<=?", (now,))
    db.execute("DELETE FROM private_shares WHERE expires<=?", (now,))
    db.execute("DELETE FROM private_issues WHERE created<=?", (now - 60,))


def _stored_shop(shop, disabled):
    return publication.filter_disabled_contacts({k: v for k, v in shop.items() if k in SHOP_FIELDS}, disabled)


def _private_shop(shop, data, disabled):
    check(isinstance(shop, dict) and shop.keys() <= SHOP_FIELDS)
    check(len(json.dumps(shop, ensure_ascii=False).encode()) <= 32768)
    for field in ("pickupPoints", "contacts", "bookingWindowRules", "groupTemplates"):
        check(isinstance(shop.get(field, []), list) and len(shop.get(field, [])) <= 30)
    check(all(isinstance(c, dict) and not c.get("qrBase64") for c in shop.get("contacts", [])))
    for index, template in enumerate(shop.get("groupTemplates", [])):
        check(isinstance(template, dict) and template.get("referenceName") == f"参考规则 {index + 1}")
    check(shop.get("venueKind", "GENERIC") in ("GENERIC", "CANTEEN", "RESTAURANT", "DRINK_SHOP"))
    channels = shop.get("channels", [])
    check(isinstance(channels, list) and len(channels) <= 30)
    for channel in channels:
        check(isinstance(channel, dict) and set(channel) == {"platform", "label", "rawTarget"})
        check(channel["platform"] in CHANNEL_LABELS and channel["label"] == CHANNEL_LABELS[channel["platform"]])
        url = channel["rawTarget"]
        check(isinstance(url, str) and (not url or re.fullmatch(r"https://[A-Za-z0-9.-]+(/[A-Za-z0-9._/-]*)?", url)))
    validated = {k: v for k, v in shop.items() if k not in ("channels", "venueKind")}
    version = data["senderAppVersion"]
    publication.validate(dict(school="私人", campus="未指定", name="分享", author="匿名", note="",
                              senderAppVersion=version, schemaVersion=data["schemaVersion"], merchants=[validated]))
    return publication.filter_disabled_contacts(shop, disabled)


def _original(db, ref, disabled):
    check(isinstance(ref, dict) and set(ref) == {"workId", "entryId"})
    check(all(isinstance(v, str) and 0 < len(v) <= 128 for v in ref.values()))
    row = db.execute("SELECT * FROM published WHERE work_id=?", (ref["workId"],)).fetchone()
    if not row or ref["entryId"] not in json.loads(row["entries"]):
        raise ApiError(404, "share_unavailable")
    index = json.loads(row["entries"]).index(ref["entryId"])
    content = catalog.snapshot(row)
    shop = content["merchants"][index]
    check(shop.get("entryKind", "MERCHANT") == "MERCHANT")
    shop["contacts"] = catalog._text_contacts(json.loads(row["content"])["merchants"][index], disabled)
    origin = dict(ref, author=content["author"], name=content["name"], version=row["version"],
                  school=content["school"], campus=content["campus"])
    return dict(merchant=shop, origin=origin), content["senderAppVersion"]


def _batch(db, result, disabled, indices):
    items = []
    sender = result["senderAppVersion"]
    for i in indices:
        item = result["entries"][i]
        if "original" in item:
            entry, version = _original(db, item["original"], disabled)
            if version["code"] > sender["code"]:
                sender = version
            if not item.get("includeContacts"):
                entry["merchant"].pop("contacts", None)
        else:
            entry = dict(merchant=_stored_shop(item["merchant"], disabled))
        items.append(dict(entry, index=i))
    return dict(entries=items, senderAppVersion=sender)


def _food_items(items):
    check(isinstance(items, list) and 1 <= len(items) <= 30)
    check(len(json.dumps(items, ensure_ascii=False).encode()) <= 65536)
    for item in items:
        publication.fields(item, "kind name merchant school campus canteen floor stall priceCents reason art groupBuyInfo", "name")
        check(item["kind"] in ("DISH", "STALL", "BAKERY", "RETAIL"))
        if "groupBuyInfo" in item:
            publication.text(item["groupBuyInfo"], "items[].groupBuyInfo")
            check(isinstance(item["groupBuyInfo"], str) and len(item["groupBuyInfo"]) <= 240,
                  "items[].groupBuyInfo", "invalid_text")
        for field in ("name", "merchant", "school", "campus", "canteen", "floor", "stall", "reason"):
            value = item.get(field, "")
            publication.text(value)
            check(len(value) <= (500 if field == "reason" else 120))
            check(not re.search(r"data\s*:\s*image/|(?:iVBORw0KGgo|/9j/)[A-Za-z0-9+/]{12}", value, re.I))
        if item["kind"] == "STALL":
            check(item.get("canteen", "").strip() and item.get("stall", "") == item["name"])
        if item["kind"] in ("BAKERY", "RETAIL"):
            check(item.get("merchant", "").strip())
        if "priceCents" in item:
            check(type(item["priceCents"]) is int and 0 <= item["priceCents"] <= 100000000)
        if "art" in item:
            check(isinstance(item["art"], str) and re.fullmatch(r"food_[a-z0-9_]{1,59}", item["art"]))
    check(len({(item["kind"], item["name"].strip(), item.get("merchant"), item.get("stall"))
               for item in items}) == len(items))
    return items


def _activity(value):
    publication.fields(value, "merchant mode mealDay slot cutoff closed points summary", "merchant")
    check(value["mode"] in ("CAMPUS_GROUP_MEAL", "ONLINE_GROUP_BUY"))
    check(len(value["merchant"]) <= 120 and type(value["closed"]) is bool)
    if "mealDay" in value:
        check(type(value["mealDay"]) is int and 0 <= value["mealDay"] <= 100000)
    if "slot" in value:
        check(value["slot"] in ("BREAKFAST", "LUNCH", "DINNER"))
    if "cutoff" in value:
        check(type(value["cutoff"]) is int and 0 < value["cutoff"] < 10**13)
    summary = value.get("summary", "")
    publication.text(summary)
    check(len(summary) <= 240 and not any(c in summary for c in ("@", "\n", "\r")))
    points = value.get("points", [])
    check(isinstance(points, list) and len(points) <= 30)
    for point in points:
        publication.text(point)
        check(0 < len(point.strip()) <= 120)
    return value


def issue(db, data, now):
    check(data.keys() <= {"merchant", "entries", "items", "activity", "senderAppVersion", "schemaVersion", "days", "installation"})
    check(len({"entries", "merchant", "items", "activity"} & data.keys()) == 1)
    days = data.get("days", 7)
    check(type(days) is int and days in (1, 7, 30))
    installation = data["installation"]
    check(isinstance(installation, str) and re.fullmatch(r"[A-Za-z0-9_-]{24,80}", installation))
    owner = digest(installation)
    if (db.execute("SELECT COUNT(*) FROM private_issues WHERE owner=?", (owner,)).fetchone()[0] >= 5
            or db.execute("SELECT COUNT(*) FROM private_shares WHERE owner=?", (owner,)).fetchone()[0] >= 30
            or db.execute("SELECT COUNT(*) FROM private_issues").fetchone()[0] >= 120):
        raise ApiError(429, "share_limit")
    code = "S" + secrets.token_urlsafe(16)
    management = secrets.token_urlsafe(32)
    expires = now + days * 86400
    disabled = publication.disabled_refs(db)
    snapshot = dict(schemaVersion=data["schemaVersion"], senderAppVersion=data["senderAppVersion"])
    if "activity" in data:
        _private_shop(dict(name="分享", supplyMode="ON_SITE"), data, disabled)
        snapshot["activity"] = _activity(data["activity"])
        code = "A" + secrets.token_urlsafe(16)
    elif "items" in data:
        _private_shop(dict(name="分享", supplyMode="ON_SITE"), data, disabled)
        snapshot["items"] = _food_items(data["items"])
        code = "I" + secrets.token_urlsafe(16)
    elif "entries" in data:
        items = data["entries"]
        check(isinstance(items, list) and 1 <= len(items) <= 50)
        check(len(json.dumps(items, ensure_ascii=False).encode()) <= 524288)
        entries = []
        for item in items:
            check(isinstance(item, dict))
            if "original" in item:
                check(item.keys() <= {"original", "includeContacts"} and type(item.get("includeContacts", False)) is bool)
                entries.append(item)
            else:
                check(set(item) == {"merchant"})
                entries.append(dict(merchant=_private_shop(item["merchant"], data, disabled)))
        snapshot["entries"] = entries
        # Validate the sender even when every entry references an existing work.
        _private_shop(dict(name="食单", supplyMode="ON_SITE"), data, disabled)
        validated = _batch(db, snapshot, disabled, range(len(entries)))
        # Pin the browser edition only. App delivery still checks current confirmation versions.
        for item, resolved in zip(entries, validated["entries"]):
            if "original" in item:
                item["webVersion"] = resolved["origin"]["version"]
        code = "B" + secrets.token_urlsafe(16)
    else:
        snapshot["merchant"] = _private_shop(data["merchant"], data, disabled)
    db.execute("INSERT INTO private_shares VALUES (?,?,?,?,?,?)",
               (code, owner, digest(management), json.dumps(snapshot, ensure_ascii=False), now, expires))
    db.execute("INSERT INTO private_issues VALUES (?,?)", (owner, now))
    return dict(code=code, management=management, expires=expires, created=now)


def forward(db, route, data, now):
    """A creator can revoke only their wrapper, never the stable catalog reference."""
    cleanup(db, now)
    request = dict(data)
    installation = request.pop("installation")
    check(isinstance(installation, str) and re.fullmatch(r"[A-Za-z0-9_-]{24,80}", installation))
    owner = digest(installation)
    if (db.execute("SELECT COUNT(*) FROM private_issues WHERE owner=?", (owner,)).fetchone()[0] >= 5
            or db.execute("SELECT COUNT(*) FROM public_forwards WHERE owner=?", (owner,)).fetchone()[0] >= 100
            or db.execute("SELECT COUNT(*) FROM private_issues").fetchone()[0] >= 120):
        raise ApiError(429, "share_limit")
    if route == "shares/public":
        original = catalog.public_shop_code(db, request)
    elif route == "shares/selection":
        try:
            original = catalog.public_selection_code(db, request, now)
        except ApiError as error:
            # Legacy catalog selection rejects works without merchant IDs.
            if error.status != 404 or not request["whole"]:
                raise
            row = db.execute("SELECT * FROM published WHERE work_id=?", (request["id"],)).fetchone()
            if not row or json.loads(row["entries"]) or not catalog.snapshot(row).get("recommendations"):
                raise
            if row["version"] != request["contentVersion"]:
                raise ApiError(409, "share_version_changed")
            db.execute("INSERT OR IGNORE INTO public_selection_codes VALUES (?,?,?,?)",
                       ("M" + secrets.token_urlsafe(16), request["id"], "[]", now))
            original = db.execute("SELECT code FROM public_selection_codes WHERE work_id=? AND selection='[]'",
                                  (request["id"],)).fetchone()
    else:
        original = catalog.opinion_code(db, request)
    code = original["code"][0] + secrets.token_urlsafe(16)
    management = secrets.token_urlsafe(32)
    db.execute("INSERT INTO public_forwards VALUES (?,?,?,?,?)",
               (code, original["code"], owner, digest(management), now))
    db.execute("INSERT INTO private_issues VALUES (?,?)", (owner, now))
    return dict(code=code, created=now, management=management, expires=0)


def check_receipts(db, data):
    receipts = data["receipts"]
    check(set(data) == {"receipts"} and isinstance(receipts, list) and len(receipts) <= 100)
    check(all(isinstance(r, str) and re.fullmatch(r"[A-Za-z0-9_-]{24}", r) for r in receipts))
    notices = []
    for receipt in set(receipts):
        row = db.execute("SELECT c.field FROM share_contact_checks c JOIN disabled_contacts d "
                         "ON c.field=d.field AND c.ref=d.ref WHERE c.receipt=?", (receipt,)).fetchone()
        if row:
            notices.append(dict(receipt=receipt, field=row["field"]))
    return dict(notices=notices)


def _receipts(db, shop):
    result = []
    for contact in shop.get("contacts", []):
        for field, ref in publication.contact_refs(contact).items():
            db.execute("INSERT OR IGNORE INTO share_contact_checks VALUES (?,?,?)", (field, ref, secrets.token_urlsafe(18)))
            result.append(db.execute("SELECT receipt FROM share_contact_checks WHERE field=? AND ref=?", (field, ref)).fetchone()[0])
    return result


def handle(db, route, data, now):
    if route == "shares/private":
        return issue(db, data, now)
    code = data.get("code")
    if route == "shares/revoke" and isinstance(code, str) and re.fullmatch(r"[PMR][A-Za-z0-9_-]{22}", code):
        check(set(data) == {"code", "management"} and isinstance(data["management"], str))
        row = db.execute("SELECT management FROM public_forwards WHERE code=?", (code,)).fetchone()
        if not row:
            raise ApiError(410, "share_unavailable")
        if not secrets.compare_digest(digest(data["management"]), row["management"]):
            raise ApiError(403, "not_owner")
        db.execute("DELETE FROM public_forwards WHERE code=?", (code,))
        db.execute("INSERT INTO share_endings VALUES (?, 'revoked', ?)", (code, now + 2592000))
        return {"revoked": True}
    check(isinstance(code, str) and re.fullmatch(r"[SBIA][A-Za-z0-9_-]{22}", code))
    row = db.execute("SELECT * FROM private_shares WHERE code=? AND expires>?", (code, now)).fetchone()
    if not row:
        raise ApiError(410, "share_unavailable")
    if route == "shares/revoke":
        check(set(data) == {"code", "management"} and isinstance(data["management"], str))
        if not secrets.compare_digest(digest(data["management"]), row["management"]):
            raise ApiError(403, "not_owner")
        db.execute("DELETE FROM private_shares WHERE code=?", (code,))
        db.execute("INSERT INTO share_endings VALUES (?, 'revoked', ?)", (code, now + 2592000))
        return {"revoked": True}
    catalog.check_share_access(db, code)
    result = json.loads(row["content"])
    result.update(created=row["created"], expires=row["expires"])
    if "items" in result or "activity" in result:
        if "activity" in result and route == "shares/deliver" and data.get("withReceipt") is True:
            check(set(data) == {"code", "withReceipt"})
            result["importReceipt"] = import_counts.delivery(db, code, now)
            return result
        check(route in ("shares/preview", "shares/deliver") and set(data) == {"code"})
        return result
    disabled = publication.disabled_refs(db)
    batch = "entries" in result
    preview = route == "shares/preview"
    if batch:
        indices = list(range(len(result["entries"]))) if preview else data.get("indices")
        check(isinstance(indices, list) and indices and all(type(i) is int and 0 <= i < len(result["entries"]) for i in indices))
        check(len(indices) == len(set(indices)))
        if not preview:
            check(set(data) == {"code", "confirmToken", "indices", "versions"})
            check(isinstance(data["versions"], list) and len(data["versions"]) == len(result["entries"]))
            check(all(type(v) is int for v in data["versions"]))
    if preview:
        check(set(data) == {"code"})
        if batch:
            result.update(_batch(db, result, disabled, indices))
            for item in result["entries"]:
                item["hasContacts"] = bool(item["merchant"].pop("contacts", []))
            versions = [item.get("origin", {}).get("version", 0) for item in result["entries"]]
        else:
            result["merchant"] = _stored_shop(result["merchant"], disabled)
            result["hasContacts"] = bool(result["merchant"].pop("contacts", []))
        token = secrets.token_urlsafe(24)
        result["confirmToken"] = token
        db.execute("INSERT INTO private_confirmations VALUES (?,?,?)",
                   (digest(token + (json.dumps(versions) if batch else "")), code, min(now + 1800, row["expires"])))
        return result
    check(route == "shares/deliver" and (batch or set(data) == {"code", "confirmToken"}))
    check(isinstance(data["confirmToken"], str))
    token = digest(data["confirmToken"] + (json.dumps(data["versions"]) if batch else ""))
    if not db.execute("SELECT 1 FROM private_confirmations WHERE token=? AND code=? AND expires>?",
                      (token, code, now)).fetchone():
        raise ApiError(403, "confirmation_required")
    if batch:
        result.update(_batch(db, result, disabled, indices))
        for item in result["entries"]:
            if data["versions"][item["index"]] != item.get("origin", {}).get("version", 0):
                raise ApiError(409, "share_version_changed")
    else:
        result["merchant"] = _stored_shop(result["merchant"], disabled)
    entries = result["entries"] if batch else [dict(index=0, merchant=result["merchant"])]
    result["importReceipt"] = import_counts.delivery(db, code, now)
    result["checks"] = {str(item["index"]): _receipts(db, item["merchant"]) for item in entries}
    return result
