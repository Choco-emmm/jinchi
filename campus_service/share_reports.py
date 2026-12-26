"""Share moderation. Reporter messages are visible to administrators only."""
import json
import re
import secrets

import catalog
import private_shares
import publication
import reports
import restrictions
import share_overview
from publication import ApiError, check

SCHEMA = """
CREATE TABLE IF NOT EXISTS share_reports (
    id TEXT PRIMARY KEY, code TEXT NOT NULL, complaint TEXT NOT NULL, created INTEGER NOT NULL,
    state TEXT NOT NULL DEFAULT 'submitted', reason TEXT NOT NULL DEFAULT '',
    field TEXT NOT NULL DEFAULT '', ref TEXT NOT NULL DEFAULT '', appeal TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS share_reports_by_code ON share_reports(code, state);
"""


def owner(db, data, now):
    code = data["code"]
    key = data["management"]
    check(isinstance(code, str) and re.fullmatch(r"[PMRSBIA][A-Za-z0-9_-]{22}", code))
    check(isinstance(key, str))
    row = db.execute("SELECT management FROM public_forwards WHERE code=? UNION ALL "
                     "SELECT management FROM private_shares WHERE code=? AND expires>?", (code, code, now)).fetchone()
    if not row or not secrets.compare_digest(row["management"], private_shares.digest(key)):
        raise ApiError(403, "not_owner")
    return code


def fields(db, code, now):
    if code[0] in "PMR":
        target = catalog.resolve_shop_code(db, dict(code=code))
        refs = target.get("sources") or [dict(id=target["id"], entryId=i)
                                         for i in target.get("entryIds", [target.get("entryId")])]
        shops = [private_shares._original(db, dict(workId=r["id"], entryId=r["entryId"]), set())[0]["merchant"]
                 for r in refs]
    else:
        row = db.execute("SELECT content FROM private_shares WHERE code=? AND expires>?", (code, now)).fetchone()
        if not row:
            return []
        content = json.loads(row["content"])
        shops = [content.get("merchant", {})]
        if "entries" in content:
            items = private_shares._batch(db, content, set(), range(len(content["entries"])))
            shops = [item["merchant"] for item in items["entries"]]
    return [dict(shop=shop.get("name"), field=field, ref=ref, value=contact[field])
            for shop in shops for contact in shop.get("contacts", [])
            for field, ref in publication.contact_refs(contact).items() if field in ("wechatId", "phone", "joinInstructions")]


def handle(db, route, data, now):
    if route == "shares/report":
        check(set(data) == {"code", "message"})
        code = data["code"]
        message = reports.clean_text(data["message"], 500)
        share_overview.handle(db, dict(code=code), now)
        if db.execute("SELECT COUNT(*) FROM share_reports WHERE code=? AND created>?", (code, now-60)).fetchone()[0] >= 5:
            raise ApiError(429, "report_limit")
        db.execute("INSERT INTO share_reports(id,code,complaint,created) VALUES(?,?,?,?)",
                   (secrets.token_urlsafe(18), code, message, now))
        return dict(submitted=True)
    if route == "shares/decisions":
        code = owner(db, data, now)
        rows = db.execute("SELECT id,state,reason,field FROM share_reports WHERE code=? AND state IN "
                          "('blocked','appealed','upheld','restored') ORDER BY created DESC", (code,))
        return dict(decisions=[dict(r) for r in rows])
    if route == "shares/appeal":
        code = owner(db, data, now)
        message = reports.clean_text(data["message"], 500)
        changed = db.execute("UPDATE share_reports SET state='appealed',appeal=? WHERE id=? AND code=? AND state='blocked'",
                             (message, data["id"], code))
        if not changed.rowcount:
            raise ApiError(409, "stale")
        return dict(submitted=True)
    if route == "admin/share-reports":
        result = []
        for row in db.execute("SELECT * FROM share_reports WHERE state IN ('submitted','appealed') ORDER BY created"):
            try:
                contacts = fields(db, row["code"], now) if row["state"] == "submitted" else []
            except ApiError:
                contacts = []
            result.append(dict(row, contacts=contacts))
        return dict(reports=result)
    check(route == "admin/share-reports/review")
    row = db.execute("SELECT * FROM share_reports WHERE id=?", (data["id"],)).fetchone()
    if not row or row["state"] != data["state"] or row["state"] not in ("submitted", "appealed"):
        raise ApiError(409, "stale")
    reason = reports.clean_text(data["reason"], 500)
    action = data["action"]
    field, ref = row["field"], row["ref"]
    if row["state"] == "appealed":
        check(action in ("restored", "upheld"))
        state = action
        if state == "restored" and field:
            db.execute("DELETE FROM disabled_contacts WHERE field=? AND ref=? AND report_id=?", (field, ref, row["id"]))
    else:
        check(action in ("reject", "block", "disable"))
        state = "rejected" if action == "reject" else "blocked"
        if action == "disable":
            field, ref = data["field"], data["ref"]
            check(any(item["field"] == field and item["ref"] == ref for item in fields(db, row["code"], now)))
            if (field, ref) in publication.disabled_refs(db):
                raise ApiError(409, "stale")
            restrictions.disable(db, [dict(field=field, ref=ref)], row["id"], reason, "修改联系方式或申请复核", now)
    db.execute("UPDATE share_reports SET state=?, reason=?, field=?, ref=? WHERE id=?",
               (state, reason, field, ref, row["id"]))
    return dict(state=state)
