"""Anonymous, revocable private shop snapshots. Never joined to the public catalog."""
import hashlib
import json
import re
import secrets

import publication
from publication import ApiError, check

SCHEMA = """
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
    db.execute("DELETE FROM private_confirmations WHERE expires<=?", (now,))
    db.execute("DELETE FROM private_shares WHERE expires<=?", (now,))
    db.execute("DELETE FROM private_issues WHERE created<=?", (now - 60,))


def issue(db, data, now):
    check(data.keys() <= {"merchant", "senderAppVersion", "schemaVersion", "days", "installation"})
    shop = data["merchant"]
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
    days = data.get("days", 7)
    check(type(days) is int and days in (1, 7, 30))
    installation = data["installation"]
    check(isinstance(installation, str) and re.fullmatch(r"[A-Za-z0-9_-]{24,80}", installation))
    owner = digest(installation)
    version = data["senderAppVersion"]
    publication.validate(dict(school="私人", campus="未指定", name="分享", author="匿名", note="",
                              senderAppVersion=version, schemaVersion=data["schemaVersion"], merchants=[validated]))
    if (db.execute("SELECT COUNT(*) FROM private_issues WHERE owner=?", (owner,)).fetchone()[0] >= 5
            or db.execute("SELECT COUNT(*) FROM private_shares WHERE owner=?", (owner,)).fetchone()[0] >= 30
            or db.execute("SELECT COUNT(*) FROM private_issues").fetchone()[0] >= 120):
        raise ApiError(429, "share_limit")
    code = "S" + secrets.token_urlsafe(16)
    management = secrets.token_urlsafe(32)
    expires = now + days * 86400
    clean = publication.filter_disabled_contacts(shop, publication.disabled_refs(db))
    snapshot = dict(merchant=clean, schemaVersion=data["schemaVersion"], senderAppVersion=version)
    db.execute("INSERT INTO private_shares VALUES (?,?,?,?,?,?)",
               (code, owner, digest(management), json.dumps(snapshot, ensure_ascii=False), now, expires))
    db.execute("INSERT INTO private_issues VALUES (?,?)", (owner, now))
    return dict(code=code, management=management, expires=expires, created=now)


def handle(db, route, data, now):
    if route == "shares/private":
        return issue(db, data, now)
    code = data.get("code")
    check(isinstance(code, str) and re.fullmatch(r"S[A-Za-z0-9_-]{22}", code))
    row = db.execute("SELECT * FROM private_shares WHERE code=? AND expires>?", (code, now)).fetchone()
    if not row:
        raise ApiError(410, "share_unavailable")
    if route == "shares/revoke":
        check(set(data) == {"code", "management"} and isinstance(data["management"], str))
        if not secrets.compare_digest(digest(data["management"]), row["management"]):
            raise ApiError(403, "not_owner")
        db.execute("DELETE FROM private_shares WHERE code=?", (code,))
        return {"revoked": True}
    result = json.loads(row["content"])
    result.update(created=row["created"], expires=row["expires"])
    result["merchant"] = publication.filter_disabled_contacts(result["merchant"], publication.disabled_refs(db))
    if route == "shares/preview":
        check(set(data) == {"code"})
        result["hasContacts"] = bool(result["merchant"].pop("contacts", []))
        token = secrets.token_urlsafe(24)
        result["confirmToken"] = token
        db.execute("INSERT INTO private_confirmations VALUES (?,?,?)",
                   (digest(token), code, min(now + 1800, row["expires"])))
        return result
    check(route == "shares/deliver" and set(data) == {"code", "confirmToken"})
    check(isinstance(data["confirmToken"], str))
    token = digest(data["confirmToken"])
    if not db.execute("SELECT 1 FROM private_confirmations WHERE token=? AND code=? AND expires>?",
                      (token, code, now)).fetchone():
        raise ApiError(403, "confirmation_required")
    return result
