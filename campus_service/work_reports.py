import hashlib
import json
import secrets

from publication import ApiError, admin_remove, check


SCHEMA = """
CREATE TABLE IF NOT EXISTS work_violation_reports (
    id TEXT PRIMARY KEY, work_id TEXT NOT NULL REFERENCES works,
    reporter_key TEXT NOT NULL, reason_code TEXT NOT NULL, note TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'pending', created_at INTEGER NOT NULL,
    handled_at INTEGER, handle_action TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS work_reports_rate ON work_violation_reports(reporter_key, created_at);
CREATE INDEX IF NOT EXISTS work_reports_target ON work_violation_reports(work_id, status);
"""

REASONS = {"spam": "垃圾广告", "irrelevant": "内容无关", "inappropriate_media": "违规图文", "other": "其他"}


def submit(db, data, now, client_ip):
    key, code = data["workId"], data["reasonCode"]
    note, installation = data.get("note", ""), data.get("installation", "")
    check(isinstance(key, str) and isinstance(code, str) and code in REASONS)
    check(isinstance(note, str) and len(note) <= 200 and isinstance(installation, str))
    if not db.execute("SELECT 1 FROM works WHERE id=? AND status='published'", (key,)).fetchone():
        raise ApiError(404, "not_found")
    identity = "device:" + installation.strip() if installation.strip() else "ip:" + client_ip
    reporter = hashlib.sha256(identity.encode()).hexdigest()
    if db.execute("""
        SELECT 1 FROM work_violation_reports WHERE reporter_key=? AND work_id=?
        AND (status='pending' OR created_at>?) LIMIT 1
    """, (reporter, key, now - 86400)).fetchone():
        raise ApiError(429, "rate_limited", detail="已举报过该食单，请勿重复提交")
    count = db.execute("SELECT COUNT(*) FROM work_violation_reports WHERE reporter_key=? AND created_at>?",
                       (reporter, now - 3600)).fetchone()[0]
    if count >= 5:
        raise ApiError(429, "rate_limited", detail="每小时最多举报 5 次，请稍后再试")
    report_id = secrets.token_hex(16)
    db.execute("""
        INSERT INTO work_violation_reports(id, work_id, reporter_key, reason_code, note, created_at)
        VALUES (?,?,?,?,?,?)
    """, (report_id, key, reporter, code, note.strip(), now))
    return dict(id=report_id, status="pending")


def list_admin(db, data):
    status = data.get("status", "pending")
    check(status in ("pending", "all"))
    rows = db.execute("""
        SELECT r.*, w.content, w.author_id, w.status AS work_status, a.nickname
        FROM work_violation_reports r JOIN works w ON w.id=r.work_id JOIN authors a ON a.id=w.author_id
        WHERE ?='all' OR r.status='pending' ORDER BY r.created_at DESC, r.rowid DESC
    """, (status,))
    reports = []
    for row in rows:
        content = json.loads(row["content"])
        reports.append(dict(
            id=row["id"], workId=row["work_id"], workName=content["name"],
            school=content.get("school", ""), campus=content.get("campus", ""),
            authorId=row["author_id"], authorNickname=row["nickname"], workStatus=row["work_status"],
            reasonCode=row["reason_code"], note=row["note"], status=row["status"],
            createdAt=row["created_at"], handledAt=row["handled_at"], handleAction=row["handle_action"],
        ))
    return {"reports": reports}


def handle(db, data, now):
    key, action, reason = data["id"], data["action"], data.get("reason", "")
    check(isinstance(key, str) and action in ("dismiss", "takedown") and isinstance(reason, str))
    row = db.execute("SELECT * FROM work_violation_reports WHERE id=?", (key,)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    if row["status"] != "pending":
        raise ApiError(409, "stale")
    if action == "takedown":
        admin_remove(db, row["work_id"], reason.strip() or REASONS[row["reason_code"]], now)
    db.execute("""
        UPDATE work_violation_reports SET status='handled', handled_at=?, handle_action=?
        WHERE work_id=? AND status='pending' AND (id=? OR ?='takedown')
    """, (now, action, row["work_id"], key, action))
    return dict(id=key, status="handled", handleAction=action)
