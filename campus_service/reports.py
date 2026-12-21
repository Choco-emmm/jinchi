"""Merchant stop-sharing report intake, verification, and reporter status lookup."""
import base64
import hashlib
import hmac
import json
import secrets

import publication
import restrictions
from publication import ApiError, check

SCHEMA = """
CREATE TABLE IF NOT EXISTS reports (
    id TEXT PRIMARY KEY,
    receipt_digest TEXT NOT NULL,
    work_id TEXT NOT NULL REFERENCES works,
    work_version INTEGER NOT NULL,
    entry_id TEXT NOT NULL,
    merchant_name TEXT NOT NULL,
    work_name TEXT NOT NULL,
    school TEXT NOT NULL,
    campus TEXT NOT NULL,
    source TEXT NOT NULL,
    kind TEXT NOT NULL,
    target_field TEXT NOT NULL,
    reporter_name TEXT NOT NULL,
    reporter_contact TEXT NOT NULL,
    claim TEXT NOT NULL,
    evidence TEXT NOT NULL,
    evidence_images TEXT NOT NULL,
    status TEXT NOT NULL,
    reason TEXT NOT NULL,
    next_step TEXT NOT NULL,
    verified_contacts TEXT NOT NULL,
    created INTEGER NOT NULL,
    updated INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS report_supplements (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    report_id TEXT NOT NULL REFERENCES reports,
    note TEXT NOT NULL,
    evidence_images TEXT NOT NULL,
    created INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS report_supplements_report ON report_supplements(report_id, id);
"""

CONTACT_FIELDS = ("wechatId", "phone", "joinInstructions", "qrBase64")
CORRECTION_KINDS = ("correction", "data_correction", "feedback")
SOURCES = ("web", "app")
STATUSES = ("submitted", "needs_supplement", "verified_ready", "disabled", "restored", "rejected")


def validate_images(images):
    check(isinstance(images, list) and len(images) <= 2)
    for raw in images:
        check(isinstance(raw, str) and bool(raw))
        image = base64.b64decode(raw, validate=True)
        check(len(image) <= 256 * 1024 and base64.b64encode(image).decode() == raw)
        check(image.startswith((b"\xff\xd8\xff", b"\x89PNG\r\n\x1a\n")))
    return images


def clean_text(value, limit, required=True):
    check(isinstance(value, str))
    trimmed = value.strip()
    check(len(trimmed) <= limit)
    if required:
        check(bool(trimmed))
    return trimmed


def load_supplements(db, report_id):
    rows = db.execute(
        "SELECT note, evidence_images, created FROM report_supplements WHERE report_id=? ORDER BY id",
        (report_id,),
    )
    return [
        dict(note=row["note"], evidenceImages=json.loads(row["evidence_images"]), created=row["created"])
        for row in rows
    ]


def review_token(row, supplements):
    snapshot = json.dumps([
        row["id"],
        row["status"],
        row["updated"],
        row["reason"],
        row["next_step"],
        len(supplements),
    ])
    return hashlib.sha256(snapshot.encode()).hexdigest()


def merchant_contacts(db, row):
    # Scope strictly to the exact (work_id, entry_id) to guarantee same-name merchant isolation.
    release = db.execute(
        "SELECT content, entries FROM published WHERE work_id=?",
        (row["work_id"],),
    ).fetchone()
    if release and row["entry_id"] not in json.loads(release["entries"]):
        release = None
    if not release:
        release = db.execute(
            "SELECT content, entries FROM releases WHERE work_id=? AND version=?",
            (row["work_id"], row["work_version"]),
        ).fetchone()
    if not release:
        return []
    entries = json.loads(release["entries"])
    merchants = json.loads(release["content"])["merchants"]
    for key, merchant in zip(entries, merchants):
        if key == row["entry_id"]:
            return [
                dict(contact, index=i, refs=publication.contact_refs(contact))
                for i, contact in enumerate(merchant.get("contacts", []))
            ]
    return []


def reporter_view(row, supplements, receipt_token=None):
    result = dict(
        id=row["id"],
        status=row["status"],
        source=row["source"],
        workId=row["work_id"],
        workName=row["work_name"],
        school=row["school"],
        campus=row["campus"],
        entryId=row["entry_id"],
        merchantName=row["merchant_name"],
        targetField=row["target_field"],
        claim=row["claim"],
        reason=row["reason"],
        nextStep=row["next_step"],
        supplementCount=len(supplements),
        supplements=[
            dict(note=s["note"], imageCount=len(s["evidenceImages"]), created=s["created"])
            for s in supplements
        ],
        created=row["created"],
        updated=row["updated"],
    )
    if receipt_token is not None:
        result["receiptToken"] = receipt_token
    return result


def admin_view(db, row):
    supplements = load_supplements(db, row["id"])
    return dict(
        id=row["id"],
        reviewToken=review_token(row, supplements),
        status=row["status"],
        source=row["source"],
        kind=row["kind"],
        targetField=row["target_field"],
        workId=row["work_id"],
        workVersion=row["work_version"],
        workName=row["work_name"],
        school=row["school"],
        campus=row["campus"],
        entryId=row["entry_id"],
        merchantName=row["merchant_name"],
        reporterName=row["reporter_name"],
        reporterContact=row["reporter_contact"],
        claim=row["claim"],
        evidence=row["evidence"],
        evidenceImages=json.loads(row["evidence_images"]),
        supplements=supplements,
        reason=row["reason"],
        nextStep=row["next_step"],
        verifiedContacts=json.loads(row["verified_contacts"]),
        merchantContacts=merchant_contacts(db, row),
        created=row["created"],
        updated=row["updated"],
    )


def submit(db, data, now):
    allowed = {
        "workId", "entryId", "kind", "source", "targetField",
        "reporterName", "reporterContact", "claim", "evidence", "evidenceImages",
    }
    check(isinstance(data, dict) and data.keys() <= allowed)
    kind = data.get("kind")
    if kind in CORRECTION_KINDS:
        raise ApiError(400, "correction_uses_author_feedback")
    check(kind == "stop_sharing")
    source = data.get("source")
    check(source in SOURCES)
    target_field = data.get("targetField", "")
    check(isinstance(target_field, str) and (target_field == "" or target_field in CONTACT_FIELDS))

    work_id = clean_text(data.get("workId"), 128)
    entry_id = clean_text(data.get("entryId"), 128)
    reporter_name = clean_text(data.get("reporterName"), 100)
    reporter_contact = clean_text(data.get("reporterContact"), 200)
    claim = clean_text(data.get("claim"), 2000)
    evidence = clean_text(data.get("evidence", ""), 4000, required=False)
    images = validate_images(data.get("evidenceImages", []))
    check(bool(evidence) or bool(images))

    pub = db.execute("SELECT * FROM published WHERE work_id=?", (work_id,)).fetchone()
    if not pub:
        raise ApiError(404, "not_found")
    entries = json.loads(pub["entries"])
    content = json.loads(pub["content"])
    merchant = next((m for key, m in zip(entries, content["merchants"]) if key == entry_id), None)
    if merchant is None:
        raise ApiError(404, "not_found")

    report_id = secrets.token_hex(16)
    receipt_token = secrets.token_urlsafe(32)
    receipt_digest = hashlib.sha256(receipt_token.encode()).hexdigest()
    db.execute(
        "INSERT INTO reports VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        (
            report_id,
            receipt_digest,
            work_id,
            pub["version"],
            entry_id,
            merchant["name"],
            content["name"],
            content["school"],
            content["campus"],
            source,
            kind,
            target_field,
            reporter_name,
            reporter_contact,
            claim,
            evidence,
            json.dumps(images),
            "submitted",
            "",
            "",
            "[]",
            now,
            now,
        ),
    )
    row = db.execute("SELECT * FROM reports WHERE id=?", (report_id,)).fetchone()
    return reporter_view(row, [], receipt_token=receipt_token)


def list_admin(db, data):
    allowed = {"reportStatus", "workId"}
    check(isinstance(data, dict) and data.keys() <= allowed)
    clauses = []
    params = []
    if "reportStatus" in data:
        check(data["reportStatus"] in STATUSES)
        clauses.append("status=?")
        params.append(data["reportStatus"])
    if "workId" in data:
        clauses.append("work_id=?")
        params.append(clean_text(data["workId"], 128))
    where = f"WHERE {' AND '.join(clauses)} " if clauses else ""
    rows = db.execute(f"SELECT * FROM reports {where}ORDER BY updated DESC, created DESC", params).fetchall()
    return {"reports": [admin_view(db, row) for row in rows]}


def _authorize_reporter(db, report_id, has_token, token_digest):
    if not has_token:
        raise ApiError(401, "receipt_required")
    row = db.execute("SELECT * FROM reports WHERE id=?", (report_id,)).fetchone()
    if not row or not hmac.compare_digest(row["receipt_digest"], token_digest):
        raise ApiError(403, "forbidden")
    return row


def status(db, data, has_token, token_digest):
    check(isinstance(data, dict) and data.keys() == {"id"})
    report_id = clean_text(data.get("id"), 128)
    row = _authorize_reporter(db, report_id, has_token, token_digest)
    return reporter_view(row, load_supplements(db, row["id"]))


def supplement(db, data, has_token, token_digest, now):
    allowed = {"id", "note", "evidenceImages"}
    check(isinstance(data, dict) and data.keys() <= allowed and "id" in data)
    report_id = clean_text(data.get("id"), 128)
    row = _authorize_reporter(db, report_id, has_token, token_digest)
    if row["status"] not in ("submitted", "needs_supplement"):
        raise ApiError(409, "stale")
    note = clean_text(data.get("note", ""), 4000, required=False)
    images = validate_images(data.get("evidenceImages", []))
    check(bool(note) or bool(images))
    db.execute(
        "INSERT INTO report_supplements (report_id, note, evidence_images, created) VALUES (?,?,?,?)",
        (report_id, note, json.dumps(images), now),
    )
    db.execute(
        "UPDATE reports SET status='submitted', reason='', next_step='', updated=? WHERE id=?",
        (now, report_id),
    )
    updated = db.execute("SELECT * FROM reports WHERE id=?", (report_id,)).fetchone()
    return reporter_view(updated, load_supplements(db, report_id))


def review(db, data, now, outbox=None):
    allowed = {"id", "reviewToken", "action", "reason", "nextStep", "verifiedContacts"}
    check(isinstance(data, dict) and data.keys() <= allowed)
    report_id = clean_text(data.get("id"), 128)
    row = db.execute("SELECT * FROM reports WHERE id=?", (report_id,)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    supplements = load_supplements(db, report_id)
    if data.get("reviewToken") != review_token(row, supplements):
        raise ApiError(409, "stale")

    action = data.get("action")
    check(action in ("request_supplement", "reject", "verify_disable"))
    reason = clean_text(data.get("reason"), 500)
    next_step = clean_text(data.get("nextStep"), 500)

    if action == "request_supplement":
        if row["status"] != "submitted":
            raise ApiError(409, "stale")
        check("verifiedContacts" not in data)
        next_status = "needs_supplement"
        verified_contacts = []
    elif action == "reject":
        if row["status"] not in ("submitted", "needs_supplement"):
            raise ApiError(409, "stale")
        check("verifiedContacts" not in data)
        next_status = "rejected"
        verified_contacts = []
    else:
        if row["status"] not in ("submitted", "needs_supplement"):
            raise ApiError(409, "stale")
        raw_contacts = data.get("verifiedContacts")
        check(isinstance(raw_contacts, list) and bool(raw_contacts))
        seen = set()
        verified_contacts = []
        for item in raw_contacts:
            check(isinstance(item, dict) and item.keys() == {"index", "field", "ref"})
            idx = item["index"]
            field = item["field"]
            ref = item["ref"]
            check(type(idx) is int and idx >= 0 and field in CONTACT_FIELDS and isinstance(ref, str) and bool(ref))
            key = (idx, field, ref)
            check(key not in seen)
            seen.add(key)
            exists = db.execute(
                "SELECT 1 FROM release_contacts WHERE work_id=? AND entry_id=? AND contact_index=? AND field=? AND ref=? LIMIT 1",
                (row["work_id"], row["entry_id"], idx, field, ref),
            ).fetchone()
            check(exists is not None)
            verified_contacts.append(dict(entryId=row["entry_id"], index=idx, field=field, ref=ref))
        restrictions.disable(db, verified_contacts, row["id"], reason, next_step, now)
        restrictions.queue_disable_emails(db, verified_contacts, reason, next_step, outbox)
        next_status = "disabled"

    db.execute(
        "UPDATE reports SET status=?, reason=?, next_step=?, verified_contacts=?, updated=? WHERE id=?",
        (next_status, reason, next_step, json.dumps(verified_contacts), now, report_id),
    )
    updated = db.execute("SELECT * FROM reports WHERE id=?", (report_id,)).fetchone()
    return admin_view(db, updated)

