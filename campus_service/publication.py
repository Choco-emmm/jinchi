import base64
import hashlib
import json
import re
import sqlite3
import unicodedata
import secrets

import delivery_rules
import locations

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
CREATE TABLE IF NOT EXISTS release_contacts (
    work_id TEXT NOT NULL, version INTEGER NOT NULL, entry_id TEXT NOT NULL,
    contact_index INTEGER NOT NULL, field TEXT NOT NULL, ref TEXT NOT NULL,
    PRIMARY KEY(work_id,version,entry_id,contact_index,field),
    FOREIGN KEY(work_id,version) REFERENCES releases(work_id,version)
);
CREATE INDEX IF NOT EXISTS release_contacts_ref ON release_contacts(field,ref);
CREATE TABLE IF NOT EXISTS work_takedowns (
    work_id TEXT PRIMARY KEY REFERENCES works, removed_by TEXT NOT NULL, reason TEXT NOT NULL
);
INSERT OR IGNORE INTO work_takedowns
    SELECT id,'admin_takedown',reason FROM works WHERE status='removed';
CREATE TABLE IF NOT EXISTS author_bans (
    author_id TEXT PRIMARY KEY REFERENCES authors, reason TEXT NOT NULL, created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS publish_events (
    author_id TEXT NOT NULL REFERENCES authors, created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS publish_events_author ON publish_events(author_id, created_at);
DROP VIEW IF EXISTS published;
CREATE VIEW published AS
    SELECT releases.* FROM releases JOIN works ON works.id=releases.work_id
    WHERE works.version=releases.version AND works.status='published'
    AND NOT EXISTS (SELECT 1 FROM work_takedowns WHERE work_id=works.id);
"""


def review_token(row):
    snapshot = json.dumps([row["id"], row["version"], row["entries"], row["content"]])
    return hashlib.sha256(snapshot.encode()).hexdigest()


def contact_refs(contact):
    """Internal channel identities across releases and copies. Never send to readers."""
    refs = {}
    for field, value in contact.items():
        if not value:
            continue
        if field != "qrBase64":
            value = unicodedata.normalize("NFKC", value).casefold()
            if field == "phone":
                value = re.sub(r"\D", "", value)
                if len(value) == 15 and value.startswith("00861"):
                    value = value[4:]
                elif len(value) == 13 and value.startswith("861"):
                    value = value[2:]
            else:
                value = re.sub(r"[\s\u200b\ufeff]", "", value)
        if value:
            refs[field] = hashlib.sha256(f"{field}:{value}".encode()).hexdigest()
    return refs


def contact_review(entries, content):
    return [dict(entryId=key, index=i, refs=contact_refs(contact))
            for key, merchant in zip(entries, content["merchants"])
            for i, contact in enumerate(merchant.get("contacts", []))]


def contact_usages(db, data):
    field, ref = data["field"], data["ref"]
    check(field in ("wechatId", "phone", "joinInstructions", "qrBase64") and isinstance(ref, str) and bool(ref))
    rows = db.execute(
        "SELECT work_id, version, entry_id, contact_index FROM release_contacts "
        "WHERE field=? AND ref=? ORDER BY work_id, version, entry_id, contact_index",
        (field, ref),
    )
    return {"usages": [
        dict(workId=row["work_id"], contentVersion=row["version"], entryId=row["entry_id"], index=row["contact_index"])
        for row in rows
    ]}


def disabled_refs(db):
    if db is None:
        return set()
    try:
        return {(row["field"], row["ref"]) for row in db.execute("SELECT field, ref FROM disabled_contacts")}
    except sqlite3.OperationalError:
        return set()


def filter_disabled_contacts(merchant, disabled):
    """Remove only the disabled contact fields; keep other contacts and other fields."""
    if not disabled or not isinstance(merchant, dict) or "contacts" not in merchant:
        return merchant
    kept = []
    for contact in merchant.get("contacts", []):
        refs = contact_refs(contact)
        clean = dict(contact)
        for field, ref in refs.items():
            if (field, ref) in disabled:
                clean.pop(field, None)
        if any(isinstance(value, str) and value.strip() for value in clean.values()):
            kept.append(clean)
    result = dict(merchant)
    result["contacts"] = kept
    return result


def filter_disabled_content(content, disabled):
    if not disabled:
        return content
    result = dict(content)
    result["merchants"] = [filter_disabled_contacts(merchant, disabled) for merchant in content["merchants"]]
    return result


def import_count(db, work_id):
    row = db.execute(
        "SELECT COUNT(*) AS total FROM catalog_import_counts WHERE work_id=?",
        (work_id,),
    ).fetchone()
    return row["total"] if row else 0


# Older clients included private group names. Only accept them on input.
MERCHANT_FIELDS = (
    "name supplyMode venueKind aliases canteen floor stall location ruleNote bookingWindowRules groupTemplates pickupPoints "
    "messageAccess publicIntro entryKind placeId placeKind parentCanteenId recommendedDish campusDeliveryRules section"
).split()


def shareable_merchant(merchant, keys=MERCHANT_FIELDS):
    result = {k: merchant[k] for k in keys if k in merchant}
    # Also project old rows. Matches RulePack.kt and preserves already published identities.
    for key in ("placeId", "parentCanteenId"):
        value = result.get(key)
        if isinstance(value, str) and value.strip() and not re.fullmatch(r"jp1_[0-9a-f]{64}", value):
            result[key] = "jp1_" + hashlib.sha256(("jinchi-place:" + value).encode()).hexdigest()
    return delivery_rules.project_merchant_delivery(result)


def shareable_content(content):
    keys = (*MERCHANT_FIELDS, "contacts")
    return dict(content, merchants=[shareable_merchant(m, keys) for m in content["merchants"]])


def work(row, admin=False, db=None, *, raw=False):
    result = dict(id=row["id"], reviewToken=review_token(row), status=row["status"], reason=row["reason"], updated=row["updated"],
                contentVersion=row["version"], content=shareable_content(json.loads(row["content"])),
                entryIds=json.loads(row["entries"]))
    if db is not None:
        result["importCount"] = import_count(db, row["id"])
        if not admin and not raw:
            result["content"] = filter_disabled_content(result["content"], disabled_refs(db))
        removal = takedown_info(db, row["id"])
        if removal:
            result.update(removed_by=removal["removed_by"], removalReason=removal["reason"],
                          nextStep="可随时重新发布" if removal["removed_by"] == "author_takedown"
                          else "管理员已下架，如需恢复请联系管理员")
        if admin:
            result.update(authorId=row["author_id"], authorBanned=row["ban_reason"] is not None,
                          authorBanReason=row["ban_reason"] or "")
    if admin and (review := contact_review(result["entryIds"], result["content"])):
        result["contactReview"] = review
    return result


def mine(db, owner):
    return [work(row, db=db) for row in db.execute(
        "SELECT * FROM works WHERE author_id=? ORDER BY updated DESC", (owner,))]


class ApiError(Exception):
    def __init__(self, status, reason, field="", detail=""):
        self.status, self.reason, self.field, self.detail = status, reason, field, detail


# 无害的群提醒与系统入群/退群提示标记，不属于联系方式或外链，放行前先剔除。
_BENIGN_TOKENS = ("@所有人", "@全体成员", "加入了群聊", "退出了群聊", "微信红包")

# 公开文本中仍需拦截的站外联系方式、外链或隐私泄露特征。
_FORBIDDEN_PATTERN = re.compile(
    r"[\d零〇幺一二三四五六七八九]{6}|微信|微讯|加微|加v|v信|v号|wx|vx|weixin|wechat|"
    r"加群|进群|入群|群号|群聊|二维码|扫码|电话|手机|联系我|qq|https?|@", re.I)


def check(valid, field="", detail=""):
    if not valid:
        raise ApiError(400, "invalid_content", field, detail)


def text(value, field=""):
    check(isinstance(value, str) and len(value) <= 2000, field, "invalid_text")
    compact = unicodedata.normalize("NFKC", value)
    for token in _BENIGN_TOKENS:
        compact = compact.replace(token, "")
    compact = re.sub(r"[^\w@]|_", "", compact)
    check(not _FORBIDDEN_PATTERN.search(compact), field, "contact_or_link")


def fields(obj, allowed, required="", prefix=""):
    check(isinstance(obj, dict) and obj.keys() <= set(allowed.split()))
    for field in required.split():
        text(obj[field], f"{prefix}.{field}" if prefix else field)
        check(obj[field].strip())


def items(obj, key):
    values = obj.get(key, [])
    check(isinstance(values, list))
    return values


ADVICE_OPTIONS = {"NO_MUTE_ALL", "MUTE_ALLOW_ALL", "MUTE_ALLOW_ME", "GROUP_ANNOUNCEMENT", "FOLLOW_MEMBERS"}


LIST_COVER_KINDS = {"COLLAGE", "ILLUSTRATION", "PHOTO"}
ENTRY_KINDS = {"MERCHANT", "PLACE"}
PLACE_SUPPLY_MODE = "PLACE"
VENUE_KINDS = ("GENERIC", "CANTEEN", "RESTAURANT", "DRINK_SHOP")
PLACE_KINDS = {"CANTEEN", "STALL", "RESTAURANT", "DRINK_SHOP", "GENERIC"}
DISH_PERIODS = {"BREAKFAST", "LUNCH", "DINNER"}
MAX_LIST_THEMES = 5
MAX_PUBLIC_IMAGE_BYTES = 256 * 1024


def _check_public_image(value, field):
    if not value:
        return
    image = base64.b64decode(value, validate=True)
    check(len(image) <= MAX_PUBLIC_IMAGE_BYTES, field, "image_too_large")
    check(base64.b64encode(image).decode() == value, field, "image_bad_encoding")
    check(image.startswith((b"\xff\xd8\xff", b"\x89PNG\r\n\x1a\n")), field, "image_format")


def validate_cover(cover, prefix):
    fields(cover, "kind illustration image", "", prefix)
    check(cover.get("kind", "COLLAGE") in LIST_COVER_KINDS, prefix + ".kind", "unknown_cover_kind")
    illustration = cover.get("illustration", "")
    check(isinstance(illustration, str) and len(illustration) <= 64, prefix + ".illustration", "invalid_text")
    image = cover.get("image", "")
    check(isinstance(image, str), prefix + ".image", "invalid_text")
    _check_public_image(image, prefix + ".image")


def validate_dish(dish, prefix):
    fields(dish, "name price location mealPeriods reason image", "name", prefix)
    text(dish["name"], prefix + ".name")
    for key, limit in (("price", 32), ("location", 120), ("reason", 500)):
        text(dish.get(key, ""), f"{prefix}.{key}")
        check(len(dish.get(key, "")) <= limit, f"{prefix}.{key}", "invalid_text")
    periods = dish.get("mealPeriods", [])
    check(isinstance(periods, list) and len(set(periods)) == len(periods))
    check(all(period in DISH_PERIODS for period in periods), prefix + ".mealPeriods", "unknown_period")
    image = dish.get("image", "")
    check(isinstance(image, str), prefix + ".image", "invalid_text")
    _check_public_image(image, prefix + ".image")


RECOMMENDATION_SUPPLY_MODES = {"", "CAMPUS_GROUP_MEAL", "ONLINE_BAKERY", "ONLINE_GROUP_BUY",
                               "DELIVERY", "RETAIL_BRAND", "ON_SITE"}


def validate_recommendation(item, prefix):
    fields(item, "id kind name merchantName placeName priceText reason coverIllustration section "
                  "supplyMode groupBuyInfo", "", prefix)
    for key in ("id", "name"):
        value = item.get(key)
        check(isinstance(value, str) and 0 < len(value.strip()) <= 128, f"{prefix}.{key}", "invalid_text")
    check(item.get("kind", "ITEM") in ("ITEM", "PLACE"), prefix + ".kind", "unknown_recommendation_kind")
    for key, limit in (("merchantName", 120), ("placeName", 120), ("priceText", 32),
                       ("reason", 500), ("coverIllustration", 64), ("groupBuyInfo", 240)):
        value = item.get(key) or ""
        check(isinstance(value, str) and len(value) <= limit, f"{prefix}.{key}", "invalid_text")
    check(isinstance(item.get("supplyMode") or "", str), prefix + ".supplyMode", "invalid_supply_mode")
    check((item.get("supplyMode") or "") in RECOMMENDATION_SUPPLY_MODES, prefix + ".supplyMode", "invalid_supply_mode")
    text(item.get("reason", ""), f"{prefix}.reason")
    text(item.get("groupBuyInfo", ""), f"{prefix}.groupBuyInfo")


def validate_sections(content, merchants, recommendations):
    sections = items(content, "sections")
    for i, title in enumerate(sections):
        text(title, f"sections[{i}]")
        check(title.strip() and title == title.strip(), f"sections[{i}]", "invalid_text")
    check(len(set(sections)) == len(sections), "sections", "invalid_text")
    for collection, values in (("merchants", merchants), ("recommendations", recommendations)):
        for i, entry in enumerate(values):
            if "section" in entry:
                check(entry["section"] in sections, f"{collection}[{i}].section", "invalid_text")
    order = items(content, "entryOrder")
    valid = {f"m:{i}" for i in range(len(merchants))} | {"r:" + rec["id"] for rec in recommendations}
    check(all(isinstance(key, str) and key in valid for key in order)
          and len(order) == len(set(order)), "entryOrder", "invalid_text")


def remap_order(order, old_ids, new_ids, recommendations):
    """Public merchant tokens are positions, never local or stable merchant IDs."""
    positions = {key: i for i, key in enumerate(new_ids)}
    remap = {f"m:{i}": f"m:{positions[key]}" for i, key in enumerate(old_ids) if key in positions}
    remap.update({"r:" + rec["id"]: "r:" + rec["id"] for rec in recommendations})
    return [remap[token] for token in order if token in remap]


def validate(content):
    fields(content, "school campus name author note schemaVersion senderAppVersion merchants derivedFrom entrySources themes cover recommendations "
           "scopeKind scopeTargets region minScopeVersion sections entryOrder",
           "name author")
    locations.validate_scope(content, check)
    for key in ("school", "campus"):
        text(content.setdefault(key, ""), key)
    text(content["note"], "note")
    check(content["schemaVersion"] == 2 and type(content["schemaVersion"]) is int)
    recommendations = items(content, "recommendations")
    check(isinstance(recommendations, list) and len(recommendations) <= 50)
    for recommendation_index, recommendation in enumerate(recommendations):
        validate_recommendation(recommendation, f"recommendations[{recommendation_index}]")
    app = content["senderAppVersion"]
    fields(app, "name code", "name", "senderAppVersion")
    check(type(app["code"]) is int and 0 < app["code"] < 2**31)
    themes = items(content, "themes")
    check(isinstance(themes, list) and len(themes) <= MAX_LIST_THEMES)
    for theme_index, theme in enumerate(themes):
        text(theme, f"themes[{theme_index}]")
        check(theme.strip(), f"themes[{theme_index}]", "invalid_text")
    if "cover" in content:
        validate_cover(content["cover"], "cover")
    merchants = items(content, "merchants")
    check(merchants or recommendations, "merchants", "invalid_text")
    check(all(isinstance(m, dict) for m in merchants))
    validate_sections(content, merchants, recommendations)
    if "derivedFrom" in content:
        origin = content["derivedFrom"]
        check(isinstance(origin, dict))
        check(origin.keys() == set("workId version author name".split()))
        check(isinstance(origin["workId"], str) and 0 < len(origin["workId"]) <= 128)
        check(type(origin["version"]) is int and 0 < origin["version"] < 2**31)
        for key in ("author", "name"):
            value = origin[key]
            check(isinstance(value, str) and 0 < len(value.strip()) <= 2000 and not any(ord(c) < 32 for c in value))
    if "entrySources" in content:
        sources = content["entrySources"]
        check(isinstance(sources, list) and len(sources) == len(merchants))
        check(all(isinstance(value, str) and len(value) <= 128 for value in sources))
    for merchant_index, merchant in enumerate(merchants):
        prefix = f"merchants[{merchant_index}]"
        fields(
            merchant,
            " ".join(MERCHANT_FIELDS + ["contacts", "groups"]),
            "name",
            prefix,
        )
        check(merchant.get("venueKind", "GENERIC") in VENUE_KINDS,
              prefix + ".venueKind", "unknown_venue_kind")
        entry_kind = merchant.get("entryKind", "MERCHANT")
        check(entry_kind in ENTRY_KINDS, prefix + ".entryKind", "unknown_entry_kind")
        if entry_kind == "PLACE":
            place_id = merchant.get("placeId", "")
            check(isinstance(place_id, str) and place_id.strip(), prefix + ".placeId", "invalid_reference")
            place_kind = merchant.get("placeKind", "")
            check(place_kind in PLACE_KINDS, prefix + ".placeKind", "unknown_place_kind")
            if place_kind == "STALL":
                parent = merchant.get("parentCanteenId", "")
                check(isinstance(parent, str) and parent.strip(), prefix + ".parentCanteenId", "invalid_reference")
        else:
            check(merchant["supplyMode"] in ("CAMPUS_GROUP_MEAL", "ONLINE_BAKERY", "DELIVERY", "RETAIL_BRAND", "ON_SITE"))
        if "recommendedDish" in merchant:
            validate_dish(merchant["recommendedDish"], f"{prefix}.recommendedDish")
        if "messageAccess" in merchant:
            advice = merchant["messageAccess"]
            check(isinstance(advice, dict) and advice.keys() <= {"options", "note"})
            options = advice.get("options", [])
            check(isinstance(options, list) and len(set(options)) == len(options))
            check(all(isinstance(code, str) and code in ADVICE_OPTIONS for code in options))
            note = advice.get("note", "")
            check(isinstance(note, str) and len(note) <= 500 and
                  not any(ord(c) < 32 and c not in "\n\t" for c in note))
        for contact in items(merchant, "contacts"):
            fields(contact, "wechatId phone joinInstructions qrBase64")
            qr = contact.get("qrBase64", "")
            check(qr == "", f"{prefix}.contacts", "text_contacts_only")
            for key, limit in (("wechatId", 128), ("phone", 64), ("joinInstructions", 4096)):
                value = contact.get(key, "")
                check(isinstance(value, str) and len(value) <= limit)
                check(not re.search(r"data\s*:\s*image/|(?:iVBORw0KGgo|/9j/)[A-Za-z0-9+/]{12}", value, re.I),
                      f"{prefix}.contacts", "text_contacts_only")
            check(any(value.strip() for value in contact.values()) and bool(contact_refs(contact)))
            if contact.get("phone"):
                check(re.search(r"\d", contact["phone"]))
        text(merchant.get("ruleNote", ""), f"{prefix}.ruleNote")
        for key in ("canteen", "floor", "stall"):
            text(merchant.get(key, ""), f"{prefix}.{key}")
        delivery_rules.validate_place_location(merchant, prefix, check, text)
        delivery_rules.validate_campus_delivery_rules(merchant, prefix, check, text, fields, items)
        text(merchant.get("publicIntro", ""), f"{prefix}.publicIntro")
        check(len(merchant.get("publicIntro", "")) <= 1000)
        for key in ("aliases", "groups", "pickupPoints"):
            for value_index, value in enumerate(items(merchant, key)):
                text(value, f"{prefix}.{key}[{value_index}]")
        for template_index, template in enumerate(items(merchant, "groupTemplates")):
            tpl_prefix = f"{prefix}.groupTemplates[{template_index}]"
            fields(template, "referenceName triggerAtAll triggerAttachments triggerKeywords open stop block",
                   "referenceName", tpl_prefix)
            check(type(template.get("triggerAtAll", False)) is bool)
            for kind in items(template, "triggerAttachments"):
                check(kind in ("IMAGE", "LINK", "MINI_PROGRAM"))
            for key in ("triggerKeywords", "open", "stop", "block"):
                for value_index, value in enumerate(items(template, key)):
                    text(value, f"{tpl_prefix}.{key}[{value_index}]")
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


def takedown_info(db, key):
    return db.execute("SELECT * FROM work_takedowns WHERE work_id=?", (key,)).fetchone()


def owned_work(db, owner, key):
    check(isinstance(key, str))
    row = db.execute("SELECT * FROM works WHERE id=? AND author_id=?", (key, owner)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    return row


def takedown(db, owner, data, now):
    row = owned_work(db, owner, data["id"])
    if (not row["version"] or row["status"] == "removed" or takedown_info(db, row["id"])
            or data.get("baseVersion", row["version"]) != row["version"]):
        raise ApiError(409, "stale")
    reason = "作者自行下架"
    db.execute("INSERT INTO work_takedowns VALUES (?,'author_takedown',?)", (row["id"], reason))
    db.execute("UPDATE works SET status='removed',reason=?,updated=? WHERE id=?", (reason, now, row["id"]))
    return work(owned_work(db, owner, row["id"]), db=db)


def version(db, owner, data, *, raw=False):
    check(type(data["version"]) is int and 0 < data["version"] < 2**31)
    row = db.execute("""SELECT releases.* FROM releases JOIN works ON works.id=releases.work_id
                        WHERE work_id=? AND releases.version=? AND author_id=?""",
                     (data["id"], data["version"], owner)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    content = shareable_content(json.loads(row["content"]))
    return dict(id=row["work_id"], status="published", reason="", updated=row["published"],
                contentVersion=row["version"], content=content if raw else filter_disabled_content(content, disabled_refs(db)),
                entryIds=json.loads(row["entries"]))


def versions(db, owner, data):
    row = owned_work(db, owner, data["id"])
    if "version" not in data:
        summaries = []
        for release in db.execute("SELECT * FROM releases WHERE work_id=? ORDER BY version DESC", (row["id"],)):
            content = json.loads(release["content"])
            summaries.append(dict(version=release["version"], published=release["published"],
                                  summary=f'{content["name"]} · {len(content["merchants"])} 家商家 · '
                                          f'{len(content.get("recommendations", []))} 条推荐'))
        return dict(versions=summaries)

    current = work(row, db=db, raw=True)
    target = version(db, owner, data, raw=True)
    disabled = disabled_refs(db)
    restricted = set()

    def fields_of(snapshot):
        content = snapshot["content"]
        for key, merchant in zip(snapshot["entryIds"], content["merchants"]):
            for index, contact in enumerate(merchant.get("contacts", [])):
                for field, ref in contact_refs(contact).items():
                    if (field, ref) in disabled:
                        restricted.add(f"merchants.{key}.contacts.{index}.{field}")
        clean = snapshot["content"] = filter_disabled_content(content, disabled)
        fields = {k: v for k, v in clean.items() if k not in ("merchants", "senderAppVersion")}
        fields["merchantOrder"] = snapshot["entryIds"]
        for key, merchant in zip(snapshot["entryIds"], clean["merchants"]):
            fields.update({f"merchants.{key}.{k}": v for k, v in merchant.items()})
        return fields

    before, after = fields_of(current), fields_of(target)
    if current.get("removed_by") == "admin_takedown":
        restricted.add("admin_takedown")
    for field in PRESERVED_RELEASE_FIELDS:
        if before.get(field) != after.get(field):
            restricted.add(field)
            after.pop(field, None)
            before.pop(field, None)
    diff = dict(added=sorted(after.keys() - before.keys()), removed=sorted(before.keys() - after.keys()),
                modified=sorted(k for k in before.keys() & after.keys() if before[k] != after[k]),
                restricted=sorted(restricted))
    return dict(current=current, snapshot=target, diff=diff)


PRESERVED_RELEASE_FIELDS = ("chapters", "campusRules")


def check_quota(db, owner, now):
    hour, day = db.execute("""
        SELECT COUNT(CASE WHEN created_at > ? THEN 1 END), COUNT(*)
        FROM publish_events WHERE author_id=? AND created_at > ?
    """, (now - 3600, owner, now - 86400)).fetchone()
    if hour >= 5:
        raise ApiError(429, "rate_limited", detail="每小时最多发布或修订 5 次，请稍后再试")
    if day >= 20:
        raise ApiError(429, "rate_limited", detail="每天最多发布或修订 20 次，请明天再试")


def publish(db, owner, key, version_number, content, entries, now):
    encoded = json.dumps(content), json.dumps(entries)
    db.execute("""
        INSERT INTO works VALUES (?,?,'published','',?,?,?,?)
        ON CONFLICT(id) DO UPDATE SET status='published', reason='', updated=excluded.updated,
            version=excluded.version, content=excluded.content, entries=excluded.entries
    """, (key, owner, now, version_number, *encoded))
    db.execute("INSERT INTO releases VALUES (?,?,?,?,?)", (key, version_number, now, *encoded))
    db.executemany(
        "INSERT INTO release_contacts VALUES (?,?,?,?,?,?)",
        [(key, version_number, item["entryId"], item["index"], field, ref)
         for item in contact_review(entries, content) for field, ref in item["refs"].items()],
    )
    db.execute("DELETE FROM work_takedowns WHERE work_id=? AND removed_by='author_takedown'", (key,))


def migrate_pending(db, now):
    pending = db.execute("SELECT id FROM works WHERE status='pending'").fetchall()
    for (key,) in pending:
        row = db.execute("SELECT * FROM works WHERE id=?", (key,)).fetchone()
        content = shareable_content(json.loads(row["content"]))
        # Only inherit extensions from the last release, never from an unreviewed draft.
        if any(field in content for field in PRESERVED_RELEASE_FIELDS):
            prior = db.execute("SELECT content FROM releases WHERE work_id=? AND version=?",
                               (row["id"], row["version"])).fetchone()
            saved = json.loads(prior["content"]) if prior else {}
            for field in PRESERVED_RELEASE_FIELDS:
                content.pop(field, None)
                if field in saved:
                    content[field] = saved[field]
        publish(db, row["author_id"], key, row["version"] + 1, content, json.loads(row["entries"]), now)


def revise(db, owner, row, data, now):
    content, entries = data["content"], data["entryIds"]
    check(isinstance(entries, list) and len(entries) == len(content["merchants"]))
    current = json.loads(row["entries"])
    saved_content = shareable_content(json.loads(row["content"]))
    # Older clients omitted presentation fields while syncing merchant rules.
    # Only explicit deletion of editable fields should remove the last value.
    cleared = items(data, "clearedFields")
    check(all(field in ("themes", "cover", "recommendations") and field not in content
              for field in cleared))
    for field in ("themes", "cover", "recommendations", "derivedFrom"):
        if field in saved_content and field not in cleared:
            content.setdefault(field, saved_content[field])
    # Legacy clients editing unrelated fields do not know about sections.
    if "sections" not in content and saved_content.get("sections"):
        content["sections"] = saved_content["sections"]
        previous = dict(zip(current, saved_content["merchants"]))
        for key, merchant in zip(entries, content["merchants"]):
            if isinstance(key, str) and "section" in previous.get(key, {}):
                merchant["section"] = previous[key]["section"]
        previous_recs = {r["id"]: r for r in saved_content.get("recommendations", [])}
        for rec in content.get("recommendations", []):
            if "section" in previous_recs.get(rec["id"], {}):
                rec["section"] = previous_recs[rec["id"]]["section"]
    if "entryOrder" not in content and saved_content.get("entryOrder"):
        check(all(key is None or isinstance(key, str) for key in entries))
        content["entryOrder"] = remap_order(saved_content["entryOrder"], current, entries,
                                             content.get("recommendations", []))
    if "entrySources" in saved_content and "entrySources" not in content:
        sources = dict(zip(current, saved_content["entrySources"]))
        content["entrySources"] = [sources.get(key, "") for key in entries]
    validate(content)
    locations.check_region_known(db, content, check)
    previous = version(db, owner, dict(id=row["id"], version=row["version"]), raw=True)
    # A returned draft cannot override extensions from the last release.
    for field in PRESERVED_RELEASE_FIELDS:
        if field in previous["content"]:
            content[field] = previous["content"][field]
    saved_content["senderAppVersion"] = content["senderAppVersion"]
    if row["status"] == "published" and content == saved_content and all(
        # Null on the current base replaces an entry. A stale retry keeps its assigned ID.
        key == saved or (key is None and data.get("baseVersion") != row["version"])
        for key, saved in zip(entries, current)
    ):
        return work(row, db=db)
    check_quota(db, owner, now)
    removal = takedown_info(db, row["id"])
    if (row["status"] not in ("published", "returned") and not (removal and row["status"] == "removed")
            or data.get("baseVersion") != row["version"]):
        raise ApiError(409, "stale")
    known = set(previous["entryIds"]) | set(current)
    if data.get("requireReview") is True and any(key is not None and key not in known for key in entries):
        # A snapshot may contain entries deleted since that release.
        for snapshot in db.execute("SELECT entries FROM releases WHERE work_id=?", (row["id"],)):
            known.update(json.loads(snapshot["entries"]))
    check(all(key is None or key in known for key in entries))
    entries = [key if key is not None else secrets.token_hex(16) for key in entries]
    check(len(set(entries)) == len(entries))
    return publish_submission(db, owner, row["id"], row["version"] + 1, content, entries, now)


def publish_submission(db, owner, key, number, content, entries, now):
    publish(db, owner, key, number, content, entries, now)
    db.execute("DELETE FROM publish_events WHERE author_id=? AND created_at<=?", (owner, now - 86400))
    db.execute("INSERT INTO publish_events VALUES (?,?)", (owner, now))
    return work(owned_work(db, owner, key), db=db)


def submit(db, owner, data, now):
    ban = db.execute("SELECT reason FROM author_bans WHERE author_id=?", (owner,)).fetchone()
    if ban:
        raise ApiError(403, "author_banned", detail=ban["reason"])
    row = owned_work(db, owner, data["id"]) if "id" in data else None
    if row:
        removal = takedown_info(db, row["id"])
        if removal and removal["removed_by"] == "admin_takedown":
            raise ApiError(409, "stale")
    if not row or not row["version"]:
        check_quota(db, owner, now)
    content = data["content"]
    validate(content)
    locations.check_region_known(db, content, check)
    content = shareable_content(content)
    # Legacy submissions retain masked originals for successful contact appeals.
    # A restore can never carry blocked values into the new revision.
    if data.get("requireReview") is True:
        content = filter_disabled_content(content, disabled_refs(db))
    if row and row["version"]:
        return revise(db, owner, row, dict(data, content=content), now)
    entries = [secrets.token_hex(16) for _ in content["merchants"]]
    if row:
        key = row["id"]
        if row["status"] != "returned":
            raise ApiError(409, "stale")
    else:
        key = secrets.token_hex(16)
    return publish_submission(db, owner, key, 1, content, entries, now)


def admin_remove(db, key, reason, now):
    check(isinstance(reason, str) and 0 < len(reason.strip()) <= 500)
    reason = reason.strip()
    db.execute("INSERT OR REPLACE INTO work_takedowns VALUES (?,'admin_takedown',?)", (key, reason))
    db.execute("UPDATE works SET status='removed',reason=?,updated=? WHERE id=?", (reason, now, key))


def review(db, data, now):
    action = data["action"]
    if action not in ("remove", "restore"):
        raise ApiError(400, "invalid_request")
    key = data["id"]
    row = db.execute("SELECT * FROM works WHERE id=?", (key,)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    if row["version"] <= 0 or data["entryIds"] != json.loads(row["entries"]):
        raise ApiError(409, "stale")
    if action == "remove":
        if row["status"] == "removed":
            raise ApiError(409, "stale")
        admin_remove(db, key, data["reason"], now)
    else:
        removal = takedown_info(db, key)
        if row["status"] != "removed" or not removal or removal["removed_by"] != "admin_takedown":
            raise ApiError(409, "stale")
        db.execute("DELETE FROM work_takedowns WHERE work_id=?", (key,))
        db.execute("UPDATE works SET status='published',reason='',updated=? WHERE id=?", (now, key))
    return work(owned_work(db, row["author_id"], key), db=db)


def set_ban(db, data, now, banned):
    owner = data["authorId"]
    check(isinstance(owner, str) and owner.strip())
    if not db.execute("SELECT 1 FROM authors WHERE id=?", (owner,)).fetchone():
        raise ApiError(404, "not_found")
    if not banned:
        db.execute("DELETE FROM author_bans WHERE author_id=?", (owner,))
        return dict(authorId=owner, banned=False)
    reason, remove = data["reason"], data["takedownPublished"]
    check(isinstance(reason, str) and reason.strip() and len(reason) <= 500 and isinstance(remove, bool))
    reason = reason.strip()
    db.execute("INSERT OR REPLACE INTO author_bans VALUES (?,?,?)", (owner, reason, now))
    count = 0
    if remove:
        rows = db.execute("SELECT id FROM works WHERE author_id=? AND status='published'", (owner,)).fetchall()
        for row in rows:
            admin_remove(db, row["id"], reason, now)
        count = len(rows)
    return dict(authorId=owner, banned=True, reason=reason, takedownCount=count)


def bans(db):
    rows = db.execute("""
        SELECT b.author_id AS authorId, a.nickname, b.reason, b.created_at AS createdAt,
               COUNT(CASE WHEN w.status='published' THEN 1 END) AS publishedCount,
               COUNT(CASE WHEN w.status='removed' THEN 1 END) AS removedCount
        FROM author_bans b JOIN authors a ON a.id=b.author_id LEFT JOIN works w ON w.author_id=b.author_id
        GROUP BY b.author_id ORDER BY b.created_at DESC, b.rowid DESC
    """)
    return {"bans": [dict(row) for row in rows]}
