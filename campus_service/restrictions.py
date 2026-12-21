"""Single contact-field disablement, author appeal workflow, and notification preference."""
import json
import secrets

import publication
from publication import ApiError, check

SCHEMA = """
CREATE TABLE IF NOT EXISTS disabled_contacts (
    field TEXT NOT NULL,
    ref TEXT NOT NULL,
    report_id TEXT NOT NULL DEFAULT '',
    reason TEXT NOT NULL,
    next_step TEXT NOT NULL,
    created INTEGER NOT NULL,
    updated INTEGER NOT NULL,
    PRIMARY KEY(field, ref)
);
CREATE TABLE IF NOT EXISTS contact_appeals (
    id TEXT PRIMARY KEY,
    author_id TEXT NOT NULL REFERENCES authors,
    work_id TEXT NOT NULL REFERENCES works,
    entry_id TEXT NOT NULL,
    field TEXT NOT NULL,
    ref TEXT NOT NULL,
    message TEXT NOT NULL,
    status TEXT NOT NULL,
    resolution TEXT NOT NULL,
    created INTEGER NOT NULL,
    updated INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS contact_appeals_ref ON contact_appeals(field, ref, status);
CREATE TABLE IF NOT EXISTS author_preferences (
    author_id TEXT PRIMARY KEY REFERENCES authors,
    email_notifications INTEGER NOT NULL DEFAULT 1
);
"""

CONTACT_FIELDS = ("wechatId", "phone", "joinInstructions", "qrBase64")


def clean_text(value, limit, required=True):
    check(isinstance(value, str))
    trimmed = value.strip()
    check(len(trimmed) <= limit)
    if required:
        check(bool(trimmed))
    return trimmed


def mask_value(field, value):
    value = str(value or "")
    if field == "qrBase64":
        return "二维码（已脱敏）"
    if field == "phone":
        digits = "".join(ch for ch in value if ch.isdigit())
        if len(digits) >= 7:
            return digits[:3] + "****" + digits[-2:]
        return "***"
    if field == "joinInstructions":
        return (value[:2] + "***") if len(value) > 2 else "***"
    if len(value) >= 4:
        return value[:2] + "***" + value[-2:]
    return "***"


def is_disabled(db, field, ref):
    return db.execute(
        "SELECT 1 FROM disabled_contacts WHERE field=? AND ref=? LIMIT 1", (field, ref),
    ).fetchone() is not None


def disable(db, items, report_id, reason, next_step, now):
    for item in items:
        db.execute(
            "INSERT INTO disabled_contacts(field, ref, report_id, reason, next_step, created, updated) "
            "VALUES (?,?,?,?,?,?,?) "
            "ON CONFLICT(field, ref) DO UPDATE SET report_id=excluded.report_id, reason=excluded.reason, "
            "next_step=excluded.next_step, updated=excluded.updated",
            (item["field"], item["ref"], report_id, reason, next_step, now, now),
        )


def email_notifications_enabled(db, author_id):
    row = db.execute(
        "SELECT email_notifications FROM author_preferences WHERE author_id=?", (author_id,),
    ).fetchone()
    return True if row is None else bool(row["email_notifications"])


def get_notifications(db, author_id):
    return dict(enabled=email_notifications_enabled(db, author_id))


def set_notifications(db, author_id, data):
    check(isinstance(data, dict) and data.keys() == {"enabled"} and isinstance(data["enabled"], bool))
    db.execute(
        "INSERT INTO author_preferences(author_id, email_notifications) VALUES (?,?) "
        "ON CONFLICT(author_id) DO UPDATE SET email_notifications=excluded.email_notifications",
        (author_id, 1 if data["enabled"] else 0),
    )
    return dict(enabled=data["enabled"])


def _latest_appeal(db, work_id, entry_id, field, ref):
    row = db.execute(
        "SELECT * FROM contact_appeals WHERE work_id=? AND entry_id=? AND field=? AND ref=? "
        "ORDER BY created DESC, id DESC LIMIT 1",
        (work_id, entry_id, field, ref),
    ).fetchone()
    if not row:
        return None
    return dict(
        id=row["id"], status=row["status"], message=row["message"],
        resolution=row["resolution"], created=row["created"], updated=row["updated"],
    )


def author_list(db, owner):
    """Only the owning author's works, with masked contact values and no reporter data."""
    disabled = {
        (row["field"], row["ref"]): dict(row)
        for row in db.execute("SELECT * FROM disabled_contacts")
    }
    if not disabled:
        return dict(restrictions=[], emailNotifications=email_notifications_enabled(db, owner))
    items = {}
    works = db.execute(
        "SELECT * FROM works WHERE author_id=? ORDER BY updated DESC", (owner,),
    ).fetchall()
    for work in works:
        releases = db.execute(
            "SELECT version, content, entries FROM releases WHERE work_id=? ORDER BY version DESC",
            (work["id"],),
        ).fetchall()
        for release in releases:
            content = json.loads(release["content"])
            entries = json.loads(release["entries"])
            for entry_id, merchant in zip(entries, content["merchants"]):
                for contact in merchant.get("contacts", []):
                    refs = publication.contact_refs(contact)
                    for field, ref in refs.items():
                        restricted = disabled.get((field, ref))
                        if not restricted:
                            continue
                        key = (work["id"], entry_id, field, ref)
                        item = items.get(key)
                        if item is None:
                            item = dict(
                                workId=work["id"], workName=content["name"], entryId=entry_id,
                                merchantName=merchant["name"], field=field, ref=ref,
                                maskedValue=mask_value(field, contact.get(field, "")),
                                reason=restricted["reason"], nextStep=restricted["next_step"],
                                versions=[], updated=restricted["updated"],
                            )
                            items[key] = item
                        if release["version"] not in item["versions"]:
                            item["versions"].append(release["version"])
    restrictions = []
    for item in items.values():
        item["versions"].sort()
        item["appeal"] = _latest_appeal(
            db, item["workId"], item["entryId"], item["field"], item["ref"],
        )
        restrictions.append(item)
    restrictions.sort(key=lambda item: (-item["updated"], item["workId"], item["entryId"], item["field"]))
    return dict(
        restrictions=restrictions,
        emailNotifications=email_notifications_enabled(db, owner),
    )


def submit_appeal(db, owner, data, now):
    allowed = {"workId", "entryId", "field", "ref", "message"}
    check(isinstance(data, dict) and data.keys() <= allowed)
    for key in allowed:
        check(key in data)
    work_id = clean_text(data["workId"], 128)
    entry_id = clean_text(data["entryId"], 128)
    field = data["field"]
    check(field in CONTACT_FIELDS)
    ref = clean_text(data["ref"], 128)
    message = clean_text(data["message"], 500)

    work = db.execute(
        "SELECT * FROM works WHERE id=? AND author_id=?", (work_id, owner),
    ).fetchone()
    if not work:
        raise ApiError(404, "not_found")
    if not is_disabled(db, field, ref):
        raise ApiError(404, "not_disabled")
    used = db.execute(
        "SELECT 1 FROM release_contacts rc JOIN releases r ON r.work_id=rc.work_id AND r.version=rc.version "
        "WHERE rc.work_id=? AND rc.entry_id=? AND rc.field=? AND rc.ref=? LIMIT 1",
        (work_id, entry_id, field, ref),
    ).fetchone()
    check(used is not None)
    pending = db.execute(
        "SELECT 1 FROM contact_appeals WHERE author_id=? AND work_id=? AND entry_id=? AND field=? AND ref=? "
        "AND status='pending' LIMIT 1",
        (owner, work_id, entry_id, field, ref),
    ).fetchone()
    if pending:
        raise ApiError(409, "appeal_pending")
    appeal_id = secrets.token_hex(16)
    db.execute(
        "INSERT INTO contact_appeals VALUES (?,?,?,?,?,?,?,?,?,?,?)",
        (appeal_id, owner, work_id, entry_id, field, ref, message, "pending", "", now, now),
    )
    row = db.execute("SELECT * FROM contact_appeals WHERE id=?", (appeal_id,)).fetchone()
    return _appeal_api_view(row)


def _appeal_api_view(row, work_name="", merchant_name="", nickname=""):
    result = dict(
        id=row["id"], workId=row["work_id"], entryId=row["entry_id"],
        field=row["field"], ref=row["ref"], message=row["message"],
        status=row["status"], resolution=row["resolution"],
        created=row["created"], updated=row["updated"],
    )
    if work_name:
        result["workName"] = work_name
    if merchant_name:
        result["merchantName"] = merchant_name
    if nickname:
        result["authorNickname"] = nickname
    return result


def admin_list(db, data):
    check(isinstance(data, dict) and data.keys() <= {"appealStatus"})
    import reports as reports_module

    restrictions = []
    masked_by_ref = {}
    for row in db.execute("SELECT * FROM disabled_contacts ORDER BY updated DESC, field, ref"):
        masked_value = ""
        if row["report_id"]:
            report = db.execute("SELECT * FROM reports WHERE id=?", (row["report_id"],)).fetchone()
            if report:
                for contact in reports_module.merchant_contacts(db, report):
                    if contact["refs"].get(row["field"]) == row["ref"]:
                        masked_value = mask_value(row["field"], contact.get(row["field"], ""))
                        break
        masked_by_ref[(row["field"], row["ref"])] = masked_value
        restrictions.append(dict(
            field=row["field"], ref=row["ref"], reportId=row["report_id"],
            maskedValue=masked_value, reason=row["reason"], nextStep=row["next_step"],
            created=row["created"], updated=row["updated"],
        ))
    clauses, params = [], []
    if "appealStatus" in data:
        check(data["appealStatus"] in ("pending", "approved", "rejected"))
        clauses.append("ca.status=?")
        params.append(data["appealStatus"])
    where = f"WHERE {' AND '.join(clauses)} " if clauses else ""
    appeals = []
    rows = db.execute(
        f"SELECT ca.*, a.nickname, w.content AS work_content, w.entries AS work_entries "
        f"FROM contact_appeals ca JOIN authors a ON a.id=ca.author_id JOIN works w ON w.id=ca.work_id "
        f"{where}ORDER BY ca.updated DESC, ca.created DESC",
        params,
    ).fetchall()
    for row in rows:
        work_name = ""
        merchant_name = ""
        try:
            content = json.loads(row["work_content"])
            entries = json.loads(row["work_entries"])
            work_name = content.get("name", "")
            if row["entry_id"] in entries:
                idx = entries.index(row["entry_id"])
                merchant_name = content["merchants"][idx].get("name", "")
        except (ValueError, KeyError, IndexError):
            pass
        appeal = _appeal_api_view(row, work_name, merchant_name, row["nickname"])
        appeal["maskedValue"] = masked_by_ref.get((row["field"], row["ref"]), "")
        appeals.append(appeal)
    return dict(restrictions=restrictions, appeals=appeals)


def review_appeal(db, data, now, outbox=None):
    allowed = {"id", "action", "resolution"}
    check(isinstance(data, dict) and data.keys() <= allowed)
    for key in allowed:
        check(key in data)
    appeal_id = clean_text(data["id"], 128)
    action = data["action"]
    check(action in ("approve", "reject"))
    resolution = clean_text(data["resolution"], 500)
    row = db.execute("SELECT * FROM contact_appeals WHERE id=?", (appeal_id,)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    if row["status"] != "pending":
        raise ApiError(409, "stale")
    status = "approved" if action == "approve" else "rejected"
    if action == "approve":
        disabled = db.execute(
            "SELECT * FROM disabled_contacts WHERE field=? AND ref=?", (row["field"], row["ref"]),
        ).fetchone()
        db.execute("DELETE FROM disabled_contacts WHERE field=? AND ref=?", (row["field"], row["ref"]))
        db.execute(
            "UPDATE contact_appeals SET status='approved', resolution=?, updated=? WHERE field=? AND ref=? AND status='pending'",
            (resolution, now, row["field"], row["ref"]),
        )
        if disabled and disabled["report_id"]:
            report = db.execute("SELECT * FROM reports WHERE id=?", (disabled["report_id"],)).fetchone()
            if report:
                db.execute(
                    "UPDATE reports SET status='restored', reason=?, next_step=?, updated=? WHERE id=?",
                    (resolution, "经复核已恢复该联系方式的在线分发", now, report["id"]),
                )
        if outbox is not None:
            recipients = {}
            rows = db.execute(
                "SELECT DISTINCT a.id, a.email FROM release_contacts rc "
                "JOIN works w ON w.id=rc.work_id JOIN authors a ON a.id=w.author_id "
                "WHERE rc.field=? AND rc.ref=?",
                (row["field"], row["ref"]),
            ).fetchall()
            for affected in rows:
                if email_notifications_enabled(db, affected["id"]):
                    recipients[affected["id"]] = affected["email"]
            appellant = db.execute("SELECT email FROM authors WHERE id=?", (row["author_id"],)).fetchone()
            if appellant and email_notifications_enabled(db, row["author_id"]):
                recipients[row["author_id"]] = appellant["email"]
            for email in recipients.values():
                outbox.append((
                    email, "今吃 · 联系方式复核已通过",
                    f"联系方式 {row['field']} 的复核申请已通过，在线分发已恢复。处理说明：{resolution}",
                ))
    else:
        db.execute(
            "UPDATE contact_appeals SET status='rejected', resolution=?, updated=? WHERE id=?",
            (resolution, now, appeal_id),
        )
        if outbox is not None:
            author = db.execute("SELECT email FROM authors WHERE id=?", (row["author_id"],)).fetchone()
            if author and email_notifications_enabled(db, row["author_id"]):
                outbox.append((
                    author["email"], "今吃 · 联系方式复核结果",
                    f"你对联系方式 {row['field']} 的复核申请未通过，该项继续停用。处理说明：{resolution}",
                ))
    updated = db.execute("SELECT * FROM contact_appeals WHERE id=?", (appeal_id,)).fetchone()
    return _appeal_api_view(updated)


def queue_disable_emails(db, items, reason, next_step, outbox):
    """Queue emails after commit for each affected author (respecting their preference)."""
    if outbox is None:
        return
    authors = {}
    for item in items:
        rows = db.execute(
            "SELECT DISTINCT a.id, a.email, w.id AS work_id, w.content AS work_content "
            "FROM release_contacts rc JOIN works w ON w.id=rc.work_id JOIN authors a ON a.id=w.author_id "
            "WHERE rc.field=? AND rc.ref=?",
            (item["field"], item["ref"]),
        ).fetchall()
        for row in rows:
            entry = authors.setdefault(row["id"], dict(email=row["email"], works=set()))
            try:
                entry["works"].add(json.loads(row["work_content"]).get("name", ""))
            except ValueError:
                entry["works"].add("")
    for author_id, entry in authors.items():
        if not email_notifications_enabled(db, author_id):
            continue
        work_names = "、".join("《" + name + "》" for name in sorted(entry["works"]) if name)
        subject = "今吃 · 清单中一项联系方式已停用"
        body = (
            f"你维护的清单{work_names or ''}中有一项联系方式经核实已停止在线分发。\n"
            f"处理理由：{reason}\n后续建议：{next_step}\n"
            "请登录今吃创作中心查看受影响的商家并修改或申请复核。"
        )
        outbox.append((entry["email"], subject, body))