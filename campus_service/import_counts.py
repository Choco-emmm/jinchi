"""Anonymous, per-install unique import counts for published campus lists.

Only a one-way digest of the app-generated installation token is stored; no account,
merchant library, or personal data is uploaded. One installation contributes at most
one count per work across all content versions.
"""
import hashlib
import secrets

from publication import ApiError, check

SCHEMA = """
CREATE TABLE IF NOT EXISTS share_deliveries (
    receipt TEXT PRIMARY KEY, code TEXT NOT NULL, work_id TEXT NOT NULL,
    expires INTEGER NOT NULL, used_by TEXT
);
CREATE INDEX IF NOT EXISTS share_delivery_expiry ON share_deliveries(expires);
CREATE TABLE IF NOT EXISTS share_import_counts (
    code TEXT NOT NULL, device_digest TEXT NOT NULL, PRIMARY KEY(code, device_digest)
);
CREATE TABLE IF NOT EXISTS catalog_import_counts (
    work_id TEXT NOT NULL REFERENCES works,
    device_digest TEXT NOT NULL,
    created INTEGER NOT NULL,
    PRIMARY KEY(work_id, device_digest)
);
"""


def _digest(device_token):
    check(isinstance(device_token, str) and 8 <= len(device_token) <= 200)
    return hashlib.sha256(device_token.encode()).hexdigest()


def count_for(db, work_id):
    row = db.execute(
        "SELECT COUNT(*) AS total FROM catalog_import_counts WHERE work_id=?",
        (work_id,),
    ).fetchone()
    return row["total"]


def counts_by_work(db):
    return {
        row["work_id"]: row["total"]
        for row in db.execute(
            "SELECT work_id, COUNT(*) AS total FROM catalog_import_counts GROUP BY work_id"
        )
    }


def record(db, data, now):
    check(isinstance(data, dict) and set(data) == {"workId", "deviceToken"})
    work_id = data["workId"]
    check(isinstance(work_id, str) and 0 < len(work_id) <= 128)
    digest = _digest(data["deviceToken"])
    published = db.execute(
        "SELECT 1 FROM published WHERE work_id=?",
        (work_id,),
    ).fetchone()
    if not published:
        raise ApiError(404, "not_found")
    db.execute(
        "INSERT OR IGNORE INTO catalog_import_counts (work_id, device_digest, created) VALUES (?,?,?)",
        (work_id, digest, now),
    )
    return {"workId": work_id, "importCount": count_for(db, work_id)}

def delivery(db, code, now, work_id=""):
    receipt = secrets.token_urlsafe(24)
    db.execute("DELETE FROM share_deliveries WHERE expires<=?", (now,))
    db.execute("INSERT INTO share_deliveries VALUES (?,?,?,?,NULL)",
               (_digest(receipt), code, work_id, now + 1800))
    return receipt


def record_share(db, data, now):
    check(set(data) == {"receipt", "deviceToken"})
    receipt = _digest(data["receipt"])
    digest = _digest(data["deviceToken"])
    row = db.execute("SELECT * FROM share_deliveries WHERE receipt=? AND expires>?", (receipt, now)).fetchone()
    if not row or row["used_by"] not in (None, digest):
        raise ApiError(403, "delivery_required")
    if not row["used_by"]:
        db.execute("UPDATE share_deliveries SET used_by=? WHERE receipt=?", (digest, receipt))
        db.execute("INSERT OR IGNORE INTO share_import_counts VALUES (?,?)", (row["code"], digest))
        if row["work_id"]:
            db.execute("INSERT OR IGNORE INTO catalog_import_counts VALUES (?,?,?)", (row["work_id"], digest, now))
    return dict(recorded=True)
