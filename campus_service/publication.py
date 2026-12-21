import json
import re
import unicodedata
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


class ApiError(Exception):
    def __init__(self, status, reason):
        self.status, self.reason = status, reason


def check(valid):
    if not valid:
        raise ApiError(400, "invalid_content")


def text(value):
    check(isinstance(value, str) and len(value) <= 2000)
    compact = re.sub(r"[^\w@]|_", "", unicodedata.normalize("NFKC", value))
    check(not re.search(
        r"[\d零〇幺一二三四五六七八九]{6}|微信|微讯|加微|加v|v信|v号|wx|vx|weixin|wechat|"
        r"加群|进群|入群|群号|群聊|二维码|扫码|电话|手机|联系我|qq|https?|@",
        compact, re.I))


def fields(obj, allowed, required=""):
    check(isinstance(obj, dict) and obj.keys() <= set(allowed.split()))
    for field in required.split():
        text(obj[field])
        check(obj[field].strip())


def items(obj, key):
    values = obj.get(key, [])
    check(isinstance(values, list))
    return values


def validate(content):
    fields(content, "school campus name author note schemaVersion senderAppVersion merchants",
           "school campus name author")
    text(content["note"])
    check(content["schemaVersion"] == 2 and type(content["schemaVersion"]) is int)
    app = content["senderAppVersion"]
    fields(app, "name code", "name")
    check(type(app["code"]) is int and 0 < app["code"] < 2**31)
    merchants = items(content, "merchants")
    check(merchants)
    for merchant in merchants:
        fields(merchant, "name supplyMode aliases groups ruleNote bookingWindowRules groupTemplates pickupPoints", "name")
        check(merchant["supplyMode"] in ("CAMPUS_GROUP_MEAL", "ONLINE_BAKERY", "DELIVERY", "RETAIL_BRAND"))
        text(merchant.get("ruleNote", ""))
        for key in ("aliases", "groups", "pickupPoints"):
            for value in items(merchant, key):
                text(value)
        for template in items(merchant, "groupTemplates"):
            fields(template, "referenceName triggerAtAll triggerAttachments triggerKeywords open stop block",
                   "referenceName")
            check(type(template.get("triggerAtAll", False)) is bool)
            for kind in items(template, "triggerAttachments"):
                check(kind in ("IMAGE", "LINK", "MINI_PROGRAM"))
            for key in ("triggerKeywords", "open", "stop", "block"):
                for value in items(template, key):
                    text(value)
        for i, rule in enumerate(items(merchant, "bookingWindowRules")):
            fields(rule, "id slot repeat weekDays monthDays openMinuteOfDay cutoffMinuteOfDay "
                   "pickupMinuteOfDay openDayOffset cutoffDayOffset")
            check(rule["id"] == f"r{i}")
            check(rule["slot"] in ("BREAKFAST", "LUNCH", "DINNER"))
            check(rule.get("repeat", "DAILY") in ("DAILY", "WEEKLY", "MONTHLY"))
            for key, limit in (("weekDays", 7), ("monthDays", 31)):
                for day in items(rule, key):
                    check(type(day) is int and 1 <= day <= limit)
            for key in ("openMinuteOfDay", "cutoffMinuteOfDay", "pickupMinuteOfDay", "openDayOffset", "cutoffDayOffset"):
                value = rule.get(key, 0)
                check(type(value) is int and 0 <= value < 1440)


def submit(db, owner, data, now):
    content = data["content"]
    validate(content)
    entries = [secrets.token_hex(16) for _ in content["merchants"]]
    if "id" in data:
        key = data["id"]
        row = db.execute("SELECT * FROM works WHERE id=? AND author_id=?", (key, owner)).fetchone()
        if not row:
            raise ApiError(404, "not_found")
        if row["status"] != "returned":
            raise ApiError(409, "stale")
        db.execute("UPDATE works SET status='pending',reason='',updated=?,content=?,entries=? WHERE id=?",
                   (now, json.dumps(content), json.dumps(entries), key))
    else:
        key = secrets.token_hex(16)
        db.execute("INSERT INTO works VALUES (?,?,'pending','',?,0,?,?)",
                   (key, owner, now, json.dumps(content), json.dumps(entries)))
    return work(db.execute("SELECT * FROM works WHERE id=?", (key,)).fetchone())


def review(db, data, now):
    key = data["id"]
    row = db.execute("SELECT * FROM works WHERE id=?", (key,)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    if data["entryIds"] != json.loads(row["entries"]):
        raise ApiError(409, "stale")
    action = data["action"]
    status = {"approve": "published", "return": "returned", "remove": "removed"}[action]
    if row["status"] != ("published" if action == "remove" else "pending"):
        raise ApiError(409, "stale")
    version = row["version"]
    reason = ""
    if action == "approve":
        validate(json.loads(row["content"]))
        version += 1
        db.execute("INSERT INTO releases VALUES (?,?,?,?,?)",
                   (key, version, now, row["content"], row["entries"]))
    else:
        reason = data["reason"].strip()
        check(reason and len(reason) <= 500)
    db.execute("UPDATE works SET status=?,reason=?,updated=?,version=? WHERE id=?",
               (status, reason, now, version, key))
    return work(db.execute("SELECT * FROM works WHERE id=?", (key,)).fetchone())
