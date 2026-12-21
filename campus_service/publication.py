import json
import secrets

SCHEMA = """
CREATE TABLE IF NOT EXISTS works (
    id TEXT PRIMARY KEY, author_id TEXT NOT NULL REFERENCES authors,
    status TEXT NOT NULL, reason TEXT NOT NULL, updated INTEGER NOT NULL,
    version INTEGER NOT NULL, content TEXT NOT NULL, entries TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS releases (
    work_id TEXT NOT NULL REFERENCES works, version INTEGER NOT NULL,
    published INTEGER NOT NULL, content TEXT NOT NULL, entries TEXT NOT NULL,
    PRIMARY KEY(work_id,version)
);
CREATE VIEW IF NOT EXISTS published AS
    SELECT releases.* FROM releases JOIN works ON works.id=releases.work_id
    WHERE works.version=releases.version AND works.status!='removed';
"""


def work(row):
    return dict(id=row["id"], status=row["status"], reason=row["reason"], updated=row["updated"],
                contentVersion=row["version"], content=json.loads(row["content"]),
                entryIds=json.loads(row["entries"]))


def mine(db, owner):
    return [work(row) for row in db.execute(
        "SELECT * FROM works WHERE author_id=? ORDER BY updated DESC", (owner,))]


def submit(db, owner, data, now):
    content = data["content"]
    key = secrets.token_hex(16)
    entries = [secrets.token_hex(16) for _ in content["merchants"]]
    db.execute("INSERT INTO works VALUES (?,?,'pending','',?,0,?,?)",
               (key, owner, now, json.dumps(content), json.dumps(entries)))
    return work(db.execute("SELECT * FROM works WHERE id=?", (key,)).fetchone())
