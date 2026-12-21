"""Anonymous reads only use the current, moderated snapshot."""
import json

import publication
from import_counts import counts_by_work
from publication import ApiError, check


def snapshot(row):
    content = json.loads(row["content"])
    # Project before validation so later author-only fields never reach readers.
    public = {key: content[key] for key in
              ("school", "campus", "name", "author", "note", "schemaVersion", "senderAppVersion")}
    if "derivedFrom" in content:
        origin = content["derivedFrom"]
        public["derivedFrom"] = {key: origin[key] for key in ("workId", "version", "author", "name")}
    keys = ("name", "supplyMode", "aliases", "groups", "ruleNote",
            "bookingWindowRules", "groupTemplates", "pickupPoints", "messageAccess")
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


def select(db, data):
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
    return dict(id=row["work_id"], contentVersion=version, updated=row["published"],
                importCount=publication.import_count(db, row["work_id"]), entryIds=ids, content=content)
