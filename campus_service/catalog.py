"""Anonymous reads only use the current, moderated snapshot."""
import hmac
import json
import re
import secrets
import unicodedata

import locations
import publication
import import_counts
from import_counts import counts_by_work
from publication import ApiError, check

SCHEMA = """
CREATE TABLE IF NOT EXISTS public_author_profiles (
    owner TEXT PRIMARY KEY REFERENCES authors, bio TEXT NOT NULL, school TEXT NOT NULL, campus TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS public_forwards (
    code TEXT PRIMARY KEY, original TEXT NOT NULL, owner TEXT NOT NULL, management TEXT NOT NULL,
    created INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS public_forward_owner ON public_forwards(owner);
CREATE TABLE IF NOT EXISTS forward_confirmations (
    token TEXT PRIMARY KEY, code TEXT NOT NULL, expires INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS public_opinions (
    code TEXT PRIMARY KEY, target TEXT NOT NULL UNIQUE
);
CREATE TABLE IF NOT EXISTS public_shop_codes (
    code TEXT PRIMARY KEY,
    work_id TEXT NOT NULL,
    entry_id TEXT NOT NULL,
    UNIQUE(work_id, entry_id)
);
CREATE TABLE IF NOT EXISTS public_selection_codes (
    code TEXT PRIMARY KEY, work_id TEXT NOT NULL, selection TEXT NOT NULL, created INTEGER NOT NULL,
    UNIQUE(work_id, selection)
);
CREATE INDEX IF NOT EXISTS public_selection_created ON public_selection_codes(created);
CREATE TABLE IF NOT EXISTS catalog_revision_key (
    id INTEGER PRIMARY KEY CHECK (id=1), secret BLOB NOT NULL
);
INSERT OR IGNORE INTO catalog_revision_key VALUES (1, randomblob(32));
CREATE TABLE IF NOT EXISTS catalog_confirmations (
    token TEXT PRIMARY KEY,
    work_id TEXT NOT NULL,
    version INTEGER NOT NULL,
    entry_ids TEXT NOT NULL,
    created INTEGER NOT NULL,
    expires INTEGER NOT NULL
);
"""

CONFIRM_TTL = 1800
MAX_NOTICE_ITEMS = 100


def snapshot(row):
    content = json.loads(row["content"])
    # Project before validation so later author-only fields never reach readers.
    public = {key: content[key] for key in
              ("name", "author", "note", "schemaVersion", "senderAppVersion")}
    public["school"], public["campus"] = content.get("school", ""), content.get("campus", "")
    for key in ("scopeKind", "scopeTargets", "region", "minScopeVersion", "sections", "entryOrder"):
        if key in content:
            public[key] = content[key]
    if "derivedFrom" in content:
        origin = content["derivedFrom"]
        public["derivedFrom"] = {key: origin[key] for key in ("workId", "version", "author", "name")}
    if "themes" in content:
        public["themes"] = content["themes"]
    if "cover" in content:
        public["cover"] = content["cover"]
    if "recommendations" in content:
        public["recommendations"] = content["recommendations"]
    public["merchants"] = [publication.shareable_merchant(m) for m in content["merchants"]]
    publication.validate(public)
    public.update(locations.scope_fields(public))
    return public


def _text_contacts(merchant, disabled):
    # Old approved snapshots may still contain contact artwork. Do not advertise or deliver it.
    filtered = publication.filter_disabled_contacts(merchant, disabled)
    contacts = []
    for contact in filtered.get("contacts", []):
        fields = {key: contact[key] for key in ("wechatId", "phone", "joinInstructions") if key in contact}
        if any(value.strip() for value in fields.values()):
            contacts.append(fields)
    return contacts


def _contact_states(db, row, ids, disabled):
    # Bind the opaque revision to this source. Plain hashes allow guessing short phone numbers.
    secret = db.execute("SELECT secret FROM catalog_revision_key WHERE id=1").fetchone()[0]
    raw = dict(zip(json.loads(row["entries"]), json.loads(row["content"])["merchants"]))
    states = {}
    for entry in ids:
        allowed = _text_contacts(raw[entry], disabled)
        blocked = allowed != _text_contacts(raw[entry], set())
        status = "disabled" if blocked else ("available" if allowed else "removed")
        scope = json.dumps([row["work_id"], entry, status, allowed], sort_keys=True).encode()
        states[entry] = dict(status=status, revision=hmac.digest(secret, scope, "sha256").hex())
    return states


def _scope_recommendations(content, ids, available):
    if ids and len(ids) < len(available) and content.get("recommendations"):
        names = [item["name"] for item in available.values()]
        chosen = {available[key]["name"] for key in ids if names.count(available[key]["name"]) == 1}
        content["recommendations"] = [
            rec for rec in content["recommendations"] if rec.get("merchantName") in chosen
        ]
    if "entryOrder" in content:
        content["entryOrder"] = publication.remap_order(content["entryOrder"], available, ids,
                                                          content.get("recommendations", []))


def _public_works(db):
    """Published public works with id+name entries and a contacts-free public item projection."""
    import_totals = counts_by_work(db)
    disabled = publication.disabled_refs(db)
    works = []
    key = db.execute("SELECT secret FROM catalog_revision_key WHERE id=1").fetchone()[0]
    for row in db.execute("SELECT p.*, w.author_id FROM published p JOIN works w ON w.id=p.work_id"):
        try:
            content = snapshot(row)
        except ApiError:
            continue
        merchants = content.pop("merchants")
        # 公开目录概览不携带群消息建议；所选商家交付时仍按既有快照单独给出。
        for merchant in merchants:
            merchant.pop("messageAccess", None)
        entries = [dict(id=key, name=m["name"]) for key, m in zip(json.loads(row["entries"]), merchants)]
        for entry, item in zip(entries, merchants):
            item["id"] = entry["id"]
        for entry, merchant in zip(entries, json.loads(row["content"])["merchants"]):
            if _text_contacts(merchant, disabled):
                entry["hasContacts"] = True
        if count := sum("hasContacts" in entry for entry in entries):
            content["contactMerchantCount"] = count
        # Group public works without disclosing the login account ID.
        author_key = hmac.digest(key, ("author:" + row["author_id"]).encode(), "sha256").hex()
        works.append(dict(content, id=row["work_id"], contentVersion=row["version"], authorKey=author_key,
                          updated=row["published"], importCount=import_totals.get(row["work_id"], 0),
                          merchants=entries, items=merchants))
    return works


def _scoped_works(db, data):
    """按范围过滤；旧客户端读不懂的新范围作品不静默漏掉，而是计入 upgradeRequired。"""
    extra = locations.load_extra(db)
    works, upgrade = [], False
    for work in _public_works(db):
        if not locations.matches(work, data, extra):
            continue
        if locations.requires_upgrade(work, data):
            upgrade = True
            continue
        works.append(work)
    return works, upgrade


_MAX_WORK_ID_LENGTH = 128

_REMOVED_WORK_SQL = """
    SELECT w.status
    FROM works AS w
    JOIN releases AS r
      ON r.work_id = w.id
     AND r.version = w.version
    WHERE w.id = ?
      AND w.status IN ('removed', 'pending', 'returned')
      AND w.version > 0
    LIMIT 1
"""


def removed_work_id(db, work_id):
    """Return only a confirmed previously published and removed ID, otherwise None."""
    if not isinstance(work_id, str):
        return None
    if not work_id.strip() or len(work_id) > _MAX_WORK_ID_LENGTH:
        return None

    row = db.execute(_REMOVED_WORK_SQL, (work_id,)).fetchone()
    if row is None:
        return None
    if row[0] == "removed":
        return work_id
    if db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='work_takedowns'").fetchone():
        return work_id if publication.takedown_info(db, work_id) else None
    return None

def catalog(db, data):
    ranked = []
    scoped, upgrade = _scoped_works(db, data)
    for work in scoped:
        if not data.get("scopeVersion"):
            work.pop("authorKey", None)
        merchants = work["items"]
        coverage = (sum(bool(m.get("pickupPoints") or m.get("groupTemplates")
                            or m.get("bookingWindowRules") or m.get("campusDeliveryRules"))
                       for m in merchants) / len(merchants)) if merchants else 0.0
        rank = (work["updated"], bool(work["note"].strip()), coverage, work["id"])
        ranked.append((rank, work))
    result = {"works": [work for _, work in sorted(ranked, reverse=True)]}
    removed = removed_work_id(db, data.get("checkWorkId"))
    if removed is not None:
        result["removedWorkId"] = removed
    if upgrade:
        result["upgradeRequired"] = True
        result["minScopeVersion"] = locations.SCOPE_VERSION
    return result


def author_profile(db, owner, data):
    if data:
        limits = {"bio": 100, "school": 40, "campus": 40}
        if data.keys() != limits.keys():
            raise ApiError(400, "invalid_profile")
        fields = []
        for name, limit in limits.items():
            raw = data[name]
            if not isinstance(raw, str):
                raise ApiError(400, "invalid_profile")
            text = unicodedata.normalize("NFKC", raw).strip()
            if (len(text) > limit or not re.fullmatch(r"[\w ·，。！？、,!?()《》‘’“”-]*", text)
                    or re.search(r"\d{6}", text.replace(" ", ""))):
                raise ApiError(400, "invalid_profile")
            fields.append(text)
        db.execute("INSERT OR REPLACE INTO public_author_profiles VALUES (?,?,?,?)", (owner, *fields))
    row = db.execute("SELECT bio,school,campus FROM public_author_profiles WHERE owner=?", (owner,)).fetchone()
    return {k: v for k, v in dict(row).items() if v} if row else {}


def public_author(db, data):
    check(set(data) <= {"workId", "scopeVersion"} and isinstance(data.get("workId"), str))
    row = db.execute("""SELECT a.id, a.nickname FROM authors a JOIN works w ON w.author_id=a.id
                        JOIN published p ON p.work_id=w.id WHERE p.work_id=?""", (data["workId"],)).fetchone()
    if not row:
        raise ApiError(404, "author_unavailable")
    works, _ = _scoped_works(db, data)
    source = next((w for w in works if w["id"] == data["workId"]), None)
    if source is None:
        raise ApiError(404, "author_unavailable")
    items = [w for w in works if w["authorKey"] == source["authorKey"]]
    items.sort(key=lambda w: (-w["updated"], w["id"]))
    return dict(profile=dict(author_profile(db, row["id"], {}), nickname=row["nickname"]), works=items)


def _norm(value):
    return unicodedata.normalize("NFKC", value or "").casefold().strip()


def _object_key(work, item):
    scope = locations.scope_key(work) or f"{_norm(work['school'])}|{_norm(work['campus'])}"
    place_id = (item.get("placeId") or "").strip()
    if not place_id:
        return f"unique:{work['id']}:{item['id']}"
    if item.get("entryKind") == "PLACE":
        return f"p:{scope}|{place_id}"
    # A venue may host multiple merchants. A name alone never identifies a branch.
    return "m:" + json.dumps([scope, place_id, _norm(item.get("name")), item.get("parentCanteenId"),
                              _norm(item.get("canteen")), _norm(item.get("floor")), _norm(item.get("stall")),
                              _norm(item.get("supplyMode"))])


def _store_reason(item):
    return bool((item.get("ruleNote") or "").strip() or (item.get("publicIntro") or "").strip())


def _recommends_store(item):
    return _store_reason(item) or not item.get("recommendedDish")


def _has_own_dish_reco(item):
    dish = item.get("recommendedDish")
    return bool(dish and (dish.get("reason") or "").strip())


def _is_bare_copy(work, item):
    if not work.get("derivedFrom"):
        return False
    return not _store_reason(item) and not _has_own_dish_reco(item)


def _dedup(recos):
    best = {}
    for reco in recos:
        author = reco["authorKey"]
        if author not in best or reco["updated"] > best[author]["updated"]:
            best[author] = reco
    return sorted(best.values(), key=lambda r: -r["updated"])


def _recommendation(work, entry_id, item, store_reason="", dish_reason=""):
    return dict(
        author=work["author"], authorKey=work["authorKey"], school=work["school"], campus=work["campus"],
        workId=work["id"], workName=work["name"], entryId=entry_id,
        storeReason=store_reason, dish=item.get("recommendedDish"), dishReason=dish_reason,
        updated=work["updated"], contentVersion=work["contentVersion"],
        derived=bool(work.get("derivedFrom")),
    )


def _build_place(key, records):
    first_work, _, first_item = records[0]
    originals = {w["id"]: m for w, _, m in records}
    def copied(work, item, dish):
        original = originals.get(work.get("derivedFrom", {}).get("workId"))
        if not original:
            return False
        if dish:
            return original.get("recommendedDish") == item.get("recommendedDish")
        return all(_norm(original.get(k)) == _norm(item.get(k)) for k in ("ruleNote", "publicIntro"))
    eligible = [row for row in records if not _is_bare_copy(row[0], row[2])]
    store_recos = [
        _recommendation(w, eid, item,
                        store_reason=(item.get("ruleNote") or item.get("publicIntro") or "").strip())
        for w, eid, item in eligible if _recommends_store(item) and not copied(w, item, False)
    ]
    dedup_store = _dedup(store_recos)
    by_dish = {}
    for w, eid, item in eligible:
        dish = item.get("recommendedDish")
        if not dish or copied(w, item, True):
            continue
        by_dish.setdefault(_norm(dish.get("name", "")), []).append((w, eid, item, dish))
    dish_groups = []
    for dish_key, entries in by_dish.items():
        recos = _dedup([
            _recommendation(w, eid, item, dish_reason=(dish.get("reason") or "").strip())
            for w, eid, item, dish in entries
        ])
        dish_groups.append(dict(
            key=dish_key, name=entries[0][3].get("name", "").strip(),
            parentName=first_item.get("name", ""), parentKey=key,
            school=first_work["school"], campus=first_work["campus"],
            recommenders=recos, authorCount=len(recos),
            latestUpdated=max(r["updated"] for r in recos),
        ))
    dish_groups.sort(key=lambda d: -d["latestUpdated"])
    return dict(
        key=key, entryKind=first_item.get("entryKind", "MERCHANT"), name=first_item.get("name", ""),
        school=first_work["school"], campus=first_work["campus"], placeId=first_item.get("placeId"),
        recommenders=dedup_store, authorCount=len(dedup_store),
        dishes=dish_groups, latestUpdated=max(w["updated"] for w, _, _ in records),
    )


def aggregate(db, data):
    works, upgrade = _scoped_works(db, data)
    groups = {}
    order = []
    for work in works:
        for entry, item in zip(work["merchants"], work["items"]):
            key = _object_key(work, item)
            if key not in groups:
                groups[key] = []
                order.append(key)
            groups[key].append((work, entry["id"], item))
    places = [_build_place(key, groups[key]) for key in order]
    places = [p for p in places if p["recommenders"] or p["dishes"]]
    places.sort(key=lambda p: -p["latestUpdated"])
    dishes = [dish for place in places for dish in place["dishes"]]
    dishes.sort(key=lambda d: -d["latestUpdated"])
    result = {"merchants": places, "dishes": dishes}
    removed = removed_work_id(db, data.get("checkWorkId"))
    if removed is not None:
        result["removedWorkId"] = removed
    if upgrade:
        result["upgradeRequired"] = True
        result["minScopeVersion"] = locations.SCOPE_VERSION
    return result


def _published_entry(db, work_id, entry_id):
    row = db.execute("SELECT * FROM published WHERE work_id=?", (work_id,)).fetchone()
    if not row or entry_id not in json.loads(row["entries"]):
        raise ApiError(404, "share_unavailable")
    snapshot(row)
    return row["version"]


def public_shop_code(db, data):
    """One alias per approved shop. No copy of its content or contacts."""
    check(set(data) == {"id", "contentVersion", "entryId"})
    work_id, entry_id, version = data["id"], data["entryId"], data["contentVersion"]
    check(all(isinstance(value, str) and 0 < len(value) <= 128 for value in (work_id, entry_id)))
    check(type(version) is int and version > 0)
    if _published_entry(db, work_id, entry_id) != version:
        raise ApiError(409, "share_version_changed")
    db.execute("INSERT INTO public_shop_codes VALUES (?,?,?) ON CONFLICT(work_id,entry_id) DO NOTHING",
               ("P" + secrets.token_urlsafe(16), work_id, entry_id))
    row = db.execute("SELECT code FROM public_shop_codes WHERE work_id=? AND entry_id=?",
                     (work_id, entry_id)).fetchone()
    return dict(code=row["code"])


def _current_selection(db, work_id, selected):
    row = db.execute("SELECT * FROM published WHERE work_id=?", (work_id,)).fetchone()
    if not row:
        raise ApiError(404, "share_unavailable")
    snapshot(row)
    entries = json.loads(row["entries"])
    if not entries or not set(selected).issubset(entries):
        raise ApiError(404, "share_unavailable")
    return row["version"], [key for key in entries if not selected or key in selected]


def public_selection_code(db, data, now):
    check(set(data) == {"id", "contentVersion", "entryIds", "whole"})
    work_id, version, ids, whole = data["id"], data["contentVersion"], data["entryIds"], data["whole"]
    check(isinstance(work_id, str) and 0 < len(work_id) <= 128 and type(version) is int and version > 0)
    check(type(whole) is bool and isinstance(ids, list) and whole == (not ids))
    check(all(isinstance(key, str) for key in ids) and len(set(ids)) == len(ids))
    if _current_selection(db, work_id, ids)[0] != version:
        raise ApiError(409, "share_version_changed")
    selection = json.dumps(sorted(ids))
    row = db.execute("SELECT code FROM public_selection_codes WHERE work_id=? AND selection=?",
                     (work_id, selection)).fetchone()
    if row:
        return dict(code=row["code"])
    if db.execute("SELECT COUNT(*) FROM public_selection_codes WHERE created>?", (now - 60,)).fetchone()[0] >= 120:
        raise ApiError(429, "share_limit")
    code = "M" + secrets.token_urlsafe(16)
    db.execute("INSERT INTO public_selection_codes VALUES (?,?,?,?)", (code, work_id, selection, now))
    return dict(code=code)


def _opinion_groups(db, dish):
    for place in aggregate(db, {})["merchants"]:
        for group in (place["dishes"] if dish else [place]):
            yield (place["school"], place["campus"], place["key"], group["key"]), group


def opinion_code(db, data):
    check(set(data) == {"id", "entryId", "contentVersion", "dish", "focus"})
    check(type(data["focus"]) is bool and type(data["dish"]) is bool)
    check(type(data["contentVersion"]) is int)
    for key, group in _opinion_groups(db, data["dish"]):
        recs = group["recommenders"]
        original = next((r for r in recs if (r["workId"], r["entryId"]) == (data["id"], data["entryId"])), None)
        if not original:
            continue
        if original["contentVersion"] != data["contentVersion"]:
            raise ApiError(409, "share_version_changed")
        refs = sorted((r["workId"], r["entryId"]) for r in recs)
        focus = [data["id"], data["entryId"]] if data["focus"] else None
        target = json.dumps([data["dish"], key, refs, focus])
        db.execute("INSERT INTO public_opinions VALUES (?,?) ON CONFLICT(target) DO NOTHING",
                   ("R" + secrets.token_urlsafe(16), target))
        return dict(code=db.execute("SELECT code FROM public_opinions WHERE target=?", (target,)).fetchone()[0])
    raise ApiError(404, "share_unavailable")


def _resolve_opinions(db, code):
    row = db.execute("SELECT target FROM public_opinions WHERE code=?", (code,)).fetchone()
    if row:
        dish, target, prior, focus = json.loads(row[0])
        for key, group in _opinion_groups(db, dish):
            if list(key) != target:
                continue
            current = [[r["workId"], r["entryId"]] for r in group["recommenders"]]
            if not any(ref in prior for ref in current) or (focus and focus not in current):
                break
            recs = sorted(group["recommenders"], key=lambda r: [r["workId"], r["entryId"]] != focus)
            return dict(dish=dish, focused=bool(focus), name=group["name"], school=key[0], campus=key[1],
                        sources=[dict(id=r["workId"], entryId=r["entryId"], contentVersion=r["contentVersion"],
                                      original=[r["workId"], r["entryId"]] in prior) for r in recs])
    raise ApiError(404, "share_unavailable")


def check_share_access(db, code):
    if db.execute("SELECT 1 FROM share_reports WHERE code=? AND field='' "
                  "AND state IN ('blocked','appealed','upheld')", (code,)).fetchone():
        raise ApiError(410, "share_unavailable")


def resolve_shop_code(db, data):
    check(set(data) == {"code"} and isinstance(data["code"], str))
    check_share_access(db, data["code"])
    forward = db.execute("SELECT original FROM public_forwards WHERE code=?", (data["code"],)).fetchone()
    if forward:
        data = dict(code=forward["original"])
    if re.fullmatch(r"R[A-Za-z0-9_-]{22}", data["code"]):
        return _resolve_opinions(db, data["code"])
    if re.fullmatch(r"M[A-Za-z0-9_-]{22}", data["code"]):
        row = db.execute("SELECT work_id,selection FROM public_selection_codes WHERE code=?", (data["code"],)).fetchone()
        if not row:
            raise ApiError(404, "share_unavailable")
        selected = json.loads(row["selection"])
        version, ids = _current_selection(db, row["work_id"], selected)
        return dict(id=row["work_id"], contentVersion=version, whole=not selected, entryIds=ids)
    check(re.fullmatch(r"P[A-Za-z0-9_-]{22}", data["code"]) is not None)
    row = db.execute("SELECT work_id,entry_id FROM public_shop_codes WHERE code=?", (data["code"],)).fetchone()
    if not row:
        raise ApiError(404, "share_unavailable")
    version = _published_entry(db, row["work_id"], row["entry_id"])
    return dict(id=row["work_id"], entryId=row["entry_id"], contentVersion=version)


def check_forward(db, code, work_id, version, ids):
    target = resolve_shop_code(db, dict(code=code))
    if "sources" in target:
        allowed = {ref["entryId"] for ref in target["sources"]
                   if ref["id"] == work_id and ref["contentVersion"] == version}
    else:
        allowed = set(target.get("entryIds", [target.get("entryId")]))
        if target["id"] != work_id or target["contentVersion"] != version:
            raise ApiError(409, "share_version_changed")
    if not ids or not set(ids) <= allowed:
        raise ApiError(403, "confirmation_mismatch")


def select(db, data, now):
    version = data["contentVersion"]
    check(type(version) is int and 0 < version < 2**63)
    row = db.execute("SELECT * FROM published WHERE work_id=? AND version=?", (data["id"], version)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    content = snapshot(row)
    available = dict(zip(json.loads(row["entries"]), content["merchants"]))
    ids = data["entryIds"]
    check(isinstance(ids, list) and all(isinstance(i, str) and i in available for i in ids))
    check(len(set(ids)) == len(ids))
    if not ids:
        check(bool(content.get("recommendations")), "entryIds", "invalid_text")
    _scope_recommendations(content, ids, available)
    content["merchants"] = [available[i] for i in ids]
    token = secrets.token_urlsafe(24)
    db.execute("DELETE FROM catalog_confirmations WHERE expires<=?", (now,))
    db.execute("DELETE FROM forward_confirmations WHERE expires<=?", (now,))
    if "shareCode" in data:
        check_forward(db, data["shareCode"], row["work_id"], version, ids)
        db.execute("INSERT INTO forward_confirmations VALUES (?,?,?)", (token, data["shareCode"], now + CONFIRM_TTL))
    db.execute(
        "INSERT INTO catalog_confirmations VALUES (?,?,?,?,?,?)",
        (token, row["work_id"], version, json.dumps(ids), now, now + CONFIRM_TTL),
    )
    return dict(id=row["work_id"], contentVersion=version, updated=row["published"],
                importCount=publication.import_count(db, row["work_id"]), entryIds=ids,
                confirmToken=token, content=content,
                contactStates=_contact_states(db, row, ids, publication.disabled_refs(db)))


def _scope(data):
    work_id = data.get("id")
    version = data.get("contentVersion")
    ids = data.get("entryIds")
    check(isinstance(work_id, str) and 0 < len(work_id) <= 128)
    check(type(version) is int and 0 < version < 2**63)
    check(isinstance(ids, list) and all(isinstance(i, str) and 0 < len(i) <= 128 for i in ids))
    check(len(set(ids)) == len(ids))
    return work_id, version, ids


def deliver(db, data, now):
    """Return contacts only for a preview-scoped confirmation, rechecking per-field disablement."""
    check(set(data.keys()) == {"id", "contentVersion", "entryIds", "confirmToken"})
    work_id, version, ids = _scope(data)
    token = data["confirmToken"]
    check(isinstance(token, str) and 0 < len(token) <= 128)
    confirmation = db.execute("SELECT * FROM catalog_confirmations WHERE token=?", (token,)).fetchone()
    if not confirmation:
        raise ApiError(403, "confirmation_required")
    if confirmation["expires"] <= now:
        db.execute("DELETE FROM catalog_confirmations WHERE token=?", (token,))
        raise ApiError(403, "confirmation_expired")
    if (
        confirmation["work_id"] != work_id
        or confirmation["version"] != version
        or json.loads(confirmation["entry_ids"]) != ids
    ):
        raise ApiError(403, "confirmation_mismatch")
    origin = db.execute("SELECT code FROM forward_confirmations WHERE token=?", (token,)).fetchone()
    if origin:
        check_forward(db, origin["code"], work_id, version, ids)
    row = db.execute("SELECT * FROM published WHERE work_id=? AND version=?", (work_id, version)).fetchone()
    if not row:
        raise ApiError(404, "not_found")
    content = snapshot(row)
    if not ids:
        check(bool(content.get("recommendations")), "entryIds", "invalid_text")
    entries = json.loads(row["entries"])
    public_by_id = dict(zip(entries, content["merchants"]))
    raw_by_id = dict(zip(entries, json.loads(row["content"])["merchants"]))
    check(all(i in public_by_id and i in raw_by_id for i in ids))
    disabled = publication.disabled_refs(db)
    delivered = []
    for entry_id in ids:
        merchant = dict(public_by_id[entry_id])
        contacts = _text_contacts(raw_by_id[entry_id], disabled)
        if contacts:
            merchant["contacts"] = contacts
        delivered.append(merchant)
    _scope_recommendations(content, ids, public_by_id)
    content["merchants"] = delivered
    publication.validate(content)
    result = dict(id=work_id, contentVersion=version, updated=row["published"],
                  importCount=publication.import_count(db, work_id), entryIds=ids, content=content,
                  contactStates=_contact_states(db, row, ids, disabled))
    if origin and ids:
        result["importReceipt"] = import_counts.delivery(db, origin["code"], now, work_id)
    return result


def notices(db, data):
    """Tell already-imported clients which imported fields are disabled, without values or reasons."""
    check(set(data.keys()) == {"items"})
    items = data["items"]
    check(isinstance(items, list) and len(items) <= MAX_NOTICE_ITEMS)
    results = []
    seen = set()
    for item in items:
        check(isinstance(item, dict) and item.keys() == {"workId", "entryId"})
        work_id, entry_id = item["workId"], item["entryId"]
        check(isinstance(work_id, str) and 0 < len(work_id) <= 128)
        check(isinstance(entry_id, str) and 0 < len(entry_id) <= 128)
        if (work_id, entry_id) in seen:
            continue
        seen.add((work_id, entry_id))
        rows = db.execute(
            "SELECT DISTINCT rc.field, MIN(d.updated) AS updated FROM release_contacts rc "
            "JOIN disabled_contacts d ON d.field=rc.field AND d.ref=rc.ref "
            "WHERE rc.work_id=? AND rc.entry_id=? GROUP BY rc.field ORDER BY rc.field",
            (work_id, entry_id),
        ).fetchall()
        for row in rows:
            results.append(dict(workId=work_id, entryId=entry_id, field=row["field"], updated=row["updated"]))
    return dict(notices=results)
