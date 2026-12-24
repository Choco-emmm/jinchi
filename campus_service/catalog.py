"""Anonymous reads only use the current, moderated snapshot."""
import json
import secrets

import publication
from import_counts import counts_by_work
from publication import ApiError, check

SCHEMA = """
CREATE TABLE IF NOT EXISTS catalog_confirmations (
    token TEXT PRIMARY KEY,
    work_id TEXT NOT NULL,
    version INTEGER NOT NULL,
    entry_ids TEXT NOT NULL,
    created INTEGER NOT NULL,
    expires INTEGER NOT NULL
);
"""

CONFIRM_TTL = 1800
MAX_NOTICE_ITEMS = 100


def snapshot(row):
    content = json.loads(row["content"])
    # Project before validation so later author-only fields never reach readers.
    public = {key: content[key] for key in
              ("school", "campus", "name", "author", "note", "schemaVersion", "senderAppVersion")}
    if "derivedFrom" in content:
        origin = content["derivedFrom"]
        public["derivedFrom"] = {key: origin[key] for key in ("workId", "version", "author", "name")}
    if "themes" in content:
        public["themes"] = content["themes"]
    if "cover" in content:
        public["cover"] = content["cover"]
    keys = ("name", "supplyMode", "aliases", "groups", "ruleNote",
            "bookingWindowRules", "groupTemplates", "pickupPoints", "messageAccess",
            "entryKind", "placeId", "placeKind", "parentCanteenId", "recommendedDish")
    public["merchants"] = [{key: m[key] for key in keys if key in m} for m in content["merchants"]]
    publication.validate(public)
    return public


def catalog(db, data):
    ranked = []
    import_totals = counts_by_work(db)
    for row in db.execute("SELECT * FROM published"):
        try:
            content = snapshot(row)
        except ApiError:
            continue
        if any(key in data and data[key] != content[key] for key in ("school", "campus")):
            continue
        merchants = content.pop("merchants")
        coverage = sum(bool(m.get("pickupPoints") or m.get("groupTemplates") or m.get("bookingWindowRules"))
                       for m in merchants) / len(merchants)
        rank = (row["published"], bool(content["note"].strip()), coverage, row["work_id"])
        entries = [dict(id=key, name=m["name"]) for key, m in zip(json.loads(row["entries"]), merchants)]
        disabled = publication.disabled_refs(db)
        for entry, merchant in zip(entries, json.loads(row["content"])["merchants"]):
            available = publication.filter_disabled_contacts(merchant, disabled)
            if available.get("contacts"):
                entry["hasContacts"] = True
        if count := sum("hasContacts" in entry for entry in entries):
            content["contactMerchantCount"] = count
        ranked.append((rank, dict(content, id=row["work_id"], contentVersion=row["version"],
                                  updated=row["published"], importCount=import_totals.get(row["work_id"], 0),
                                  merchants=entries)))
    return {"works": [work for _, work in sorted(ranked, reverse=True)]}


def select(db, data, now):
    version = data["contentVersion"]
    check(type(version) is int and 0 < version < 2**63)
    row = db.execute("SELECT * FROM published WHERE work_id=? AND version=?", (data["id"], version)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    content = snapshot(row)
    available = dict(zip(json.loads(row["entries"]), content["merchants"]))
    ids = data["entryIds"]
    check(isinstance(ids, list) and ids and all(isinstance(i, str) and i in available for i in ids))
    check(len(set(ids)) == len(ids))
    content["merchants"] = [available[i] for i in ids]
    token = secrets.token_urlsafe(24)
    db.execute("DELETE FROM catalog_confirmations WHERE expires<=?", (now,))
    db.execute(
        "INSERT INTO catalog_confirmations VALUES (?,?,?,?,?,?)",
        (token, row["work_id"], version, json.dumps(ids), now, now + CONFIRM_TTL),
    )
    return dict(id=row["work_id"], contentVersion=version, updated=row["published"],
                importCount=publication.import_count(db, row["work_id"]), entryIds=ids,
                confirmToken=token, content=content)


def _scope(data):
    work_id = data.get("id")
    version = data.get("contentVersion")
    ids = data.get("entryIds")
    check(isinstance(work_id, str) and 0 < len(work_id) <= 128)
    check(type(version) is int and 0 < version < 2**63)
    check(isinstance(ids, list) and ids and all(isinstance(i, str) and 0 < len(i) <= 128 for i in ids))
    check(len(set(ids)) == len(ids))
    return work_id, version, ids


def deliver(db, data, now):
    """Return contacts only for a preview-scoped confirmation, rechecking per-field disablement."""
    check(set(data.keys()) == {"id", "contentVersion", "entryIds", "confirmToken"})
    work_id, version, ids = _scope(data)
    token = data["confirmToken"]
    check(isinstance(token, str) and 0 < len(token) <= 128)
    confirmation = db.execute("SELECT * FROM catalog_confirmations WHERE token=?", (token,)).fetchone()
    if not confirmation:
        raise ApiError(403, "confirmation_required")
    if confirmation["expires"] <= now:
        db.execute("DELETE FROM catalog_confirmations WHERE token=?", (token,))
        raise ApiError(403, "confirmation_expired")
    if (
        confirmation["work_id"] != work_id
        or confirmation["version"] != version
        or json.loads(confirmation["entry_ids"]) != ids
    ):
        raise ApiError(403, "confirmation_mismatch")
    row = db.execute("SELECT * FROM published WHERE work_id=? AND version=?", (work_id, version)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    content = snapshot(row)
    entries = json.loads(row["entries"])
    public_by_id = dict(zip(entries, content["merchants"]))
    raw_by_id = dict(zip(entries, json.loads(row["content"])["merchants"]))
    check(all(i in public_by_id and i in raw_by_id for i in ids))
    disabled = publication.disabled_refs(db)
    delivered = []
    for entry_id in ids:
        merchant = dict(public_by_id[entry_id])
        filtered = publication.filter_disabled_contacts(raw_by_id[entry_id], disabled)
        contacts = [
            {key: contact[key] for key in ("wechatId", "phone", "joinInstructions", "qrBase64") if key in contact}
            for contact in filtered.get("contacts", [])
        ]
        if contacts:
            merchant["contacts"] = contacts
        delivered.append(merchant)
    content["merchants"] = delivered
    publication.validate(content)
    return dict(id=work_id, contentVersion=version, updated=row["published"],
                importCount=publication.import_count(db, work_id), entryIds=ids, content=content)


def notices(db, data):
    """Tell already-imported clients which imported fields are disabled, without values or reasons."""
    check(set(data.keys()) == {"items"})
    items = data["items"]
    check(isinstance(items, list) and len(items) <= MAX_NOTICE_ITEMS)
    results = []
    seen = set()
    for item in items:
        check(isinstance(item, dict) and item.keys() == {"workId", "entryId"})
        work_id, entry_id = item["workId"], item["entryId"]
        check(isinstance(work_id, str) and 0 < len(work_id) <= 128)
        check(isinstance(entry_id, str) and 0 < len(entry_id) <= 128)
        if (work_id, entry_id) in seen:
            continue
        seen.add((work_id, entry_id))
        rows = db.execute(
            "SELECT DISTINCT rc.field, MIN(d.updated) AS updated FROM release_contacts rc "
            "JOIN disabled_contacts d ON d.field=rc.field AND d.ref=rc.ref "
            "WHERE rc.work_id=? AND rc.entry_id=? GROUP BY rc.field ORDER BY rc.field",
            (work_id, entry_id),
        ).fetchall()
        for row in rows:
            results.append(dict(workId=work_id, entryId=entry_id, field=row["field"], updated=row["updated"]))
    return dict(notices=results)
