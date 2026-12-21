"""Per-list correction/supplement feedback from readers to the owning author."""

import json
import secrets

import restrictions
from publication import ApiError, check

SCHEMA = """
CREATE TABLE IF NOT EXISTS work_feedback (
    id TEXT PRIMARY KEY,
    work_id TEXT NOT NULL REFERENCES works,
    work_version INTEGER NOT NULL,
    entry_id TEXT NOT NULL,
    author_id TEXT NOT NULL REFERENCES authors,
    work_name TEXT NOT NULL,
    merchant_name TEXT NOT NULL,
    school TEXT NOT NULL,
    campus TEXT NOT NULL,
    kind TEXT NOT NULL,
    message TEXT NOT NULL,
    status TEXT NOT NULL,
    resolution TEXT NOT NULL,
    created INTEGER NOT NULL,
    updated INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS work_feedback_author ON work_feedback(author_id, status, created);
"""

KINDS = ("correction", "supplement")
STATUSES = ("open", "adopted", "ignored")
MAX_MESSAGE = 500


def _text(value, limit, required=True):
    check(isinstance(value, str))
    trimmed = value.strip()
    check(len(trimmed) <= limit)
    if required:
        check(bool(trimmed))
    return trimmed


def _view(row):
    return dict(
        id=row["id"],
        workId=row["work_id"],
        workVersion=row["work_version"],
        entryId=row["entry_id"],
        workName=row["work_name"],
        merchantName=row["merchant_name"],
        school=row["school"],
        campus=row["campus"],
        kind=row["kind"],
        message=row["message"],
        status=row["status"],
        resolution=row["resolution"],
        created=row["created"],
        updated=row["updated"],
    )


def _email_body(row):
    label = "资料有误" if row["kind"] == "correction" else "补充资料"
    return (
        f"同学对清单《{row['work_name']}》中的商家「{row['merchant_name']}」提交了{label}反馈：\n\n"
        f"{row['message']}\n\n"
        "请登录今吃，在「同校清单 → 创作中心」查看，并选择采纳到草稿或忽略。"
        "采纳只写入草稿，仍需核对并明确提交，按现有发布规则审核。"
    )


def submit(db, data, now, outbox=None):
    """Public feedback intake. Never returns or exposes the author's login email."""
    check(isinstance(data, dict) and data.keys() <= {"workId", "entryId", "kind", "message"})
    check("workId" in data and "entryId" in data and "message" in data)
    work_id = _text(data["workId"], 128)
    entry_id = _text(data["entryId"], 128)
    kind = data.get("kind", "correction")
    check(kind in KINDS)
    message = _text(data["message"], MAX_MESSAGE)

    work = db.execute("SELECT * FROM works WHERE id=?", (work_id,)).fetchone()
    if not work or work["status"] == "removed":
        raise ApiError(404, "not_found")
    release = db.execute("SELECT * FROM published WHERE work_id=?", (work_id,)).fetchone()
    if not release:
        raise ApiError(404, "not_found")
    entries = json.loads(release["entries"])
    content = json.loads(release["content"])
    try:
        index = entries.index(entry_id)
    except ValueError:
        raise ApiError(404, "not_found")
    merchant = content["merchants"][index]
    author = db.execute(
        "SELECT a.id, a.email FROM works w JOIN authors a ON a.id=w.author_id WHERE w.id=?",
        (work_id,),
    ).fetchone()
    if not author:
        raise ApiError(404, "not_found")

    feedback_id = secrets.token_hex(16)
    db.execute(
        "INSERT INTO work_feedback VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        (
            feedback_id, work_id, release["version"], entry_id, work["author_id"],
            content["name"], merchant["name"], content["school"], content["campus"],
            kind, message, "open", "", now, now,
        ),
    )
    row = db.execute("SELECT * FROM work_feedback WHERE id=?", (feedback_id,)).fetchone()
    if outbox is not None and restrictions.email_notifications_enabled(db, work["author_id"]):
        outbox.append((
            author["email"],
            f"今吃 · 《{row['work_name']}》收到清单反馈",
            _email_body(row),
        ))
    # Deliberately excludes author email and token; the submitter only gets a receipt.
    return dict(
        id=row["id"], status=row["status"], workId=row["work_id"], entryId=row["entry_id"],
        workName=row["work_name"], merchantName=row["merchant_name"], workVersion=row["work_version"],
        kind=row["kind"], created=row["created"],
    )


def author_list(db, owner):
    """Only the owning author's feedback; never includes author email or submitter identity."""
    rows = db.execute(
        "SELECT * FROM work_feedback WHERE author_id=? ORDER BY created DESC, id DESC",
        (owner,),
    ).fetchall()
    items = [_view(row) for row in rows]
    items.sort(key=lambda item: 0 if item["status"] == "open" else 1)
    return items


def handle(db, owner, data, now):
    """Adopt/ignore is strictly scoped to the feedback's owning author."""
    check(isinstance(data, dict) and data.keys() == {"id", "action"})
    feedback_id = _text(data["id"], 128)
    action = data["action"]
    check(action in ("adopt", "ignore"))
    row = db.execute("SELECT * FROM work_feedback WHERE id=?", (feedback_id,)).fetchone()
    if not row or row["author_id"] != owner:
        raise ApiError(404, "not_found")
    if row["status"] != "open":
        raise ApiError(409, "already_handled")
    status = "adopted" if action == "adopt" else "ignored"
    db.execute(
        "UPDATE work_feedback SET status=?, updated=? WHERE id=? AND author_id=?",
        (status, now, feedback_id, owner),
    )
    updated = db.execute("SELECT * FROM work_feedback WHERE id=?", (feedback_id,)).fetchone()
    return _view(updated)