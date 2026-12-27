"""Deterministic partial revision diff, submission builder, and draft rebase helpers (F15)."""

import copy
import publication
from publication import ApiError, check

ENTRY_TYPE_MERCHANT = "merchant"
ENTRY_TYPE_RECOMMENDATION = "recommendation"

METADATA_FIELDS = ("name", "note", "themes", "cover", "scope")


def _merchant_add_key(local_key):
    return f"merchant:add:{local_key}"


def _merchant_mod_key(entry_id):
    return f"merchant:mod:{entry_id}"


def _merchant_rem_key(entry_id):
    return f"merchant:rem:{entry_id}"


def _rec_add_key(rec_id):
    return f"rec:add:{rec_id}"


def _rec_mod_key(rec_id):
    return f"rec:mod:{rec_id}"


def _rec_rem_key(rec_id):
    return f"rec:rem:{rec_id}"


def _canonical_merchant(merchant):
    projected = publication.shareable_merchant(
        copy.deepcopy(merchant),
        (*publication.MERCHANT_FIELDS, "contacts"),
    )
    if "contacts" in projected:
        cleaned = []
        for contact in projected["contacts"]:
            item = dict(contact)
            item.pop("qrBase64", None)
            if any(isinstance(v, str) and v.strip() for v in item.values()):
                cleaned.append(item)
        if cleaned:
            projected["contacts"] = cleaned
        else:
            projected.pop("contacts", None)
    return projected


def _canonical_scope(content):
    kind = content.get("scopeKind") or "SINGLE_CAMPUS"
    school = content.get("school", "")
    campus = content.get("campus", "")
    targets = content.get("scopeTargets") or []
    region = content.get("region") or ""
    return {
        "scopeKind": kind,
        "school": school,
        "campus": campus,
        "scopeTargets": copy.deepcopy(targets),
        "region": region,
    }


def _apply_scope(target, source):
    for key in ("school", "campus", "scopeKind", "scopeTargets", "region", "minScopeVersion"):
        if key in source and source[key] is not None:
            target[key] = copy.deepcopy(source[key])
        else:
            target.pop(key, None)


def _draft_local_keys(draft):
    merchants = draft["content"].get("merchants", [])
    entry_ids = draft["entryIds"]
    check(len(entry_ids) == len(merchants), "entryIds", "length_mismatch")
    if "localKeys" in draft and draft["localKeys"] is not None:
        local_keys = list(draft["localKeys"])
        check(len(local_keys) == len(merchants), "localKeys", "length_mismatch")
        return local_keys
    return [entry_id if entry_id is not None else f"new:{index}" for index, entry_id in enumerate(entry_ids)]


def compute_partial_diff(base_work, draft):
    """Compute a deterministic diff between a published base_work and a local revision draft."""
    check(draft.get("workId") == base_work["id"], "workId", "work_mismatch")
    base_content = publication.shareable_content(copy.deepcopy(base_work["content"]))
    draft_content = publication.shareable_content(copy.deepcopy(draft["content"]))
    cleared = set(draft.get("clearedFields", ()))
    has_details = bool(draft.get("hasRevisionDetails", True))

    base_entry_ids = list(base_work["entryIds"])
    base_merchants = {
        entry_id: _canonical_merchant(merchant)
        for entry_id, merchant in zip(base_entry_ids, base_content.get("merchants", []))
    }

    draft_entry_ids = list(draft["entryIds"])
    draft_local_keys = _draft_local_keys(draft)
    draft_merchants = [_canonical_merchant(m) for m in draft_content.get("merchants", [])]

    added = []
    modified = []
    removed = []

    seen_base_entries = set()
    for local_key, entry_id, merchant in zip(draft_local_keys, draft_entry_ids, draft_merchants):
        if entry_id is None or entry_id not in base_merchants:
            added.append({
                "changeKey": _merchant_add_key(local_key),
                "entryType": ENTRY_TYPE_MERCHANT,
                "localKey": local_key,
                "entryId": None,
                "name": merchant.get("name", ""),
                "after": merchant,
            })
        else:
            seen_base_entries.add(entry_id)
            before = base_merchants[entry_id]
            if before != merchant:
                modified.append({
                    "changeKey": _merchant_mod_key(entry_id),
                    "entryType": ENTRY_TYPE_MERCHANT,
                    "localKey": local_key,
                    "entryId": entry_id,
                    "name": merchant.get("name", before.get("name", "")),
                    "before": before,
                    "after": merchant,
                })

    for entry_id in base_entry_ids:
        if entry_id not in seen_base_entries:
            before = base_merchants[entry_id]
            removed.append({
                "changeKey": _merchant_rem_key(entry_id),
                "entryType": ENTRY_TYPE_MERCHANT,
                "entryId": entry_id,
                "name": before.get("name", ""),
                "before": before,
            })

    # Standalone recommendations
    base_recs_list = copy.deepcopy(base_content.get("recommendations", []))
    base_recs = {rec["id"]: rec for rec in base_recs_list}
    if has_details or "recommendations" in draft_content or "recommendations" in cleared:
        draft_recs_list = [] if "recommendations" in cleared else copy.deepcopy(draft_content.get("recommendations", []))
        draft_recs = {rec["id"]: rec for rec in draft_recs_list}
        for rec in draft_recs_list:
            rec_id = rec["id"]
            if rec_id not in base_recs:
                added.append({
                    "changeKey": _rec_add_key(rec_id),
                    "entryType": ENTRY_TYPE_RECOMMENDATION,
                    "recommendationId": rec_id,
                    "name": rec.get("name", ""),
                    "after": rec,
                })
            elif base_recs[rec_id] != rec:
                modified.append({
                    "changeKey": _rec_mod_key(rec_id),
                    "entryType": ENTRY_TYPE_RECOMMENDATION,
                    "recommendationId": rec_id,
                    "name": rec.get("name", base_recs[rec_id].get("name", "")),
                    "before": base_recs[rec_id],
                    "after": rec,
                })
        for rec in base_recs_list:
            rec_id = rec["id"]
            if rec_id not in draft_recs:
                removed.append({
                    "changeKey": _rec_rem_key(rec_id),
                    "entryType": ENTRY_TYPE_RECOMMENDATION,
                    "recommendationId": rec_id,
                    "name": rec.get("name", ""),
                    "before": rec,
                })

    # Optional metadata changes: name, note, themes, cover, scope
    metadata = []
    if draft_content.get("name") != base_content.get("name"):
        metadata.append({"field": "name", "before": base_content.get("name"), "after": draft_content.get("name")})
    if draft_content.get("note") != base_content.get("note"):
        metadata.append({"field": "note", "before": base_content.get("note"), "after": draft_content.get("note")})
    if has_details or "themes" in draft_content or "themes" in cleared:
        before_themes = base_content.get("themes", [])
        after_themes = [] if "themes" in cleared else draft_content.get("themes", [])
        if before_themes != after_themes:
            metadata.append({"field": "themes", "before": before_themes, "after": after_themes})
    if has_details or "cover" in draft_content or "cover" in cleared:
        before_cover = base_content.get("cover")
        after_cover = None if "cover" in cleared else draft_content.get("cover")
        if before_cover != after_cover:
            metadata.append({"field": "cover", "before": before_cover, "after": after_cover})
    before_scope = _canonical_scope(base_content)
    after_scope = _canonical_scope(draft_content)
    if before_scope != after_scope:
        metadata.append({"field": "scope", "before": before_scope, "after": after_scope})

    return {
        "workId": base_work["id"],
        "baseVersion": base_work["contentVersion"],
        "added": added,
        "modified": modified,
        "removed": removed,
        "metadata": metadata,
        "counts": {
            "added": len(added),
            "modified": len(modified),
            "removed": len(removed),
            "metadata": len(metadata),
            "total": len(added) + len(modified) + len(removed) + len(metadata),
        },
    }


def build_partial_submission(base_work, draft, selection):
    """Merge ONLY checked changes onto base_work; unchecked changes never enter the submission."""
    check(draft.get("workId") == base_work["id"], "workId", "work_mismatch")
    if draft.get("baseVersion") != base_work["contentVersion"]:
        raise ApiError(409, "stale", "baseVersion", "version_mismatch")

    diff = compute_partial_diff(base_work, draft)
    sel_added = set(selection.get("added", ()))
    sel_modified = set(selection.get("modified", ()))
    sel_removed = set(selection.get("removed", ()))
    sel_metadata = set(selection.get("metadata", ()))

    valid_added = {item["changeKey"] for item in diff["added"]} & sel_added
    valid_modified = {item["changeKey"] for item in diff["modified"]} & sel_modified
    valid_removed = {item["changeKey"] for item in diff["removed"]} & sel_removed
    valid_metadata = {item["field"] for item in diff["metadata"]} & sel_metadata

    if not (valid_added or valid_modified or valid_removed or valid_metadata):
        raise ApiError(400, "empty_selection", "selection", "no_changes_selected")

    base_content = publication.shareable_content(copy.deepcopy(base_work["content"]))
    draft_content = publication.shareable_content(copy.deepcopy(draft["content"]))
    cleared_in_draft = set(draft.get("clearedFields", ()))

    base_entry_ids = list(base_work["entryIds"])
    base_merchants = list(base_content.get("merchants", []))
    base_sources = list(base_content.get("entrySources", []))

    draft_entry_ids = list(draft["entryIds"])
    draft_local_keys = _draft_local_keys(draft)
    draft_merchants = [_canonical_merchant(m) for m in draft_content.get("merchants", [])]
    draft_sources = list(draft_content.get("entrySources", []))

    draft_by_entry = {
        entry_id: (merchant, draft_sources[idx] if idx < len(draft_sources) else "")
        for idx, (entry_id, merchant) in enumerate(zip(draft_entry_ids, draft_merchants))
        if entry_id is not None
    }
    draft_added_by_local = {
        local_key: (merchant, draft_sources[idx] if idx < len(draft_sources) else "")
        for idx, (local_key, entry_id, merchant) in enumerate(zip(draft_local_keys, draft_entry_ids, draft_merchants))
        if entry_id is None
    }

    next_merchants = []
    next_entry_ids = []
    next_sources = []
    has_sources = "entrySources" in base_content or "entrySources" in draft_content

    for idx, (entry_id, base_merchant) in enumerate(zip(base_entry_ids, base_merchants)):
        if _merchant_rem_key(entry_id) in valid_removed:
            continue
        if _merchant_mod_key(entry_id) in valid_modified:
            merchant, src = draft_by_entry[entry_id]
            next_merchants.append(copy.deepcopy(merchant))
            next_entry_ids.append(entry_id)
            if has_sources:
                next_sources.append(src)
        else:
            next_merchants.append(_canonical_merchant(base_merchant))
            next_entry_ids.append(entry_id)
            if has_sources:
                next_sources.append(base_sources[idx] if idx < len(base_sources) else "")

    added_local_keys = []
    for item in diff["added"]:
        if item["entryType"] != ENTRY_TYPE_MERCHANT:
            continue
        if item["changeKey"] not in valid_added:
            continue
        local_key = item["localKey"]
        merchant, src = draft_added_by_local[local_key]
        next_merchants.append(copy.deepcopy(merchant))
        next_entry_ids.append(None)
        added_local_keys.append(local_key)
        if has_sources:
            next_sources.append(src)

    # Recommendations
    base_recs_list = copy.deepcopy(base_content.get("recommendations", []))
    draft_recs_list = [] if "recommendations" in cleared_in_draft else copy.deepcopy(draft_content.get("recommendations", []))
    draft_recs_by_id = {rec["id"]: rec for rec in draft_recs_list}

    next_recs = []
    for rec in base_recs_list:
        rec_id = rec["id"]
        if _rec_rem_key(rec_id) in valid_removed:
            continue
        if _rec_mod_key(rec_id) in valid_modified:
            next_recs.append(copy.deepcopy(draft_recs_by_id[rec_id]))
        else:
            next_recs.append(copy.deepcopy(rec))
    for item in diff["added"]:
        if item["entryType"] != ENTRY_TYPE_RECOMMENDATION:
            continue
        if item["changeKey"] not in valid_added:
            continue
        next_recs.append(copy.deepcopy(draft_recs_by_id[item["recommendationId"]]))

    submission_content = copy.deepcopy(base_content)
    submission_content["merchants"] = next_merchants
    if has_sources:
        submission_content["entrySources"] = next_sources
    if "senderAppVersion" in draft_content:
        submission_content["senderAppVersion"] = copy.deepcopy(draft_content["senderAppVersion"])

    cleared_fields = []
    if next_recs:
        submission_content["recommendations"] = next_recs
    else:
        submission_content.pop("recommendations", None)
        if "recommendations" in base_content:
            cleared_fields.append("recommendations")

    if "name" in valid_metadata:
        submission_content["name"] = draft_content["name"]
    if "note" in valid_metadata:
        submission_content["note"] = draft_content["note"]
    if "themes" in valid_metadata:
        next_themes = [] if "themes" in cleared_in_draft else copy.deepcopy(draft_content.get("themes", []))
        if next_themes:
            submission_content["themes"] = next_themes
        else:
            submission_content.pop("themes", None)
            if "themes" in base_content:
                cleared_fields.append("themes")
    if "cover" in valid_metadata:
        next_cover = None if "cover" in cleared_in_draft else copy.deepcopy(draft_content.get("cover"))
        if next_cover is not None:
            submission_content["cover"] = next_cover
        else:
            submission_content.pop("cover", None)
            if "cover" in base_content:
                cleared_fields.append("cover")
    if "scope" in valid_metadata:
        _apply_scope(submission_content, draft_content)

    check(bool(next_merchants or next_recs), "merchants", "empty_submission")

    request = {
        "id": base_work["id"],
        "baseVersion": base_work["contentVersion"],
        "entryIds": next_entry_ids,
        "content": submission_content,
    }
    if cleared_fields:
        request["clearedFields"] = cleared_fields

    return {
        "request": request,
        "addedLocalKeys": added_local_keys,
    }


def rebase_remaining_draft(base_work, draft, selection, updated_work, added_local_keys=()):
    """After a published partial submit, clear ONLY submitted changes and rebase unselected edits."""
    check(draft.get("workId") == base_work["id"], "workId", "work_mismatch")
    if updated_work.get("status") != "published" or updated_work.get("contentVersion", 0) <= base_work["contentVersion"]:
        return {
            "rebasedDraft": copy.deepcopy(draft),
            "remainingDiff": compute_partial_diff(base_work, draft),
            "draftCleared": False,
            "rebased": False,
        }

    diff = compute_partial_diff(base_work, draft)
    sel_added = set(selection.get("added", ()))
    sel_modified = set(selection.get("modified", ()))
    sel_removed = set(selection.get("removed", ()))
    sel_metadata = set(selection.get("metadata", ()))

    valid_added = {item["changeKey"] for item in diff["added"]} & sel_added
    valid_modified = {item["changeKey"] for item in diff["modified"]} & sel_modified
    valid_removed = {item["changeKey"] for item in diff["removed"]} & sel_removed
    valid_metadata = {item["field"] for item in diff["metadata"]} & sel_metadata

    base_entry_set = set(base_work["entryIds"])
    updated_entry_ids = list(updated_work["entryIds"])
    updated_content = publication.shareable_content(copy.deepcopy(updated_work["content"]))
    updated_merchants = [_canonical_merchant(m) for m in updated_content.get("merchants", [])]

    new_server_entry_ids = [eid for eid in updated_entry_ids if eid not in base_entry_set]
    check(len(new_server_entry_ids) == len(added_local_keys), "entryIds", "added_entry_count_mismatch")
    added_entry_to_local = dict(zip(new_server_entry_ids, added_local_keys))

    draft_content = publication.shareable_content(copy.deepcopy(draft["content"]))
    draft_entry_ids = list(draft["entryIds"])
    draft_local_keys = _draft_local_keys(draft)
    draft_merchants = [_canonical_merchant(m) for m in draft_content.get("merchants", [])]
    cleared_in_draft = set(draft.get("clearedFields", ()))

    draft_by_entry = {
        entry_id: (local_key, merchant)
        for local_key, entry_id, merchant in zip(draft_local_keys, draft_entry_ids, draft_merchants)
        if entry_id is not None
    }
    unchecked_removed_entries = {
        item["entryId"]
        for item in diff["removed"]
        if item["entryType"] == ENTRY_TYPE_MERCHANT and item["changeKey"] not in valid_removed
    }

    rebased_merchants = []
    rebased_entry_ids = []
    rebased_local_keys = []

    for entry_id, published_merchant in zip(updated_entry_ids, updated_merchants):
        if entry_id in unchecked_removed_entries:
            # Keep unchecked removal removed in the rebased draft.
            continue
        if entry_id in added_entry_to_local:
            rebased_merchants.append(copy.deepcopy(published_merchant))
            rebased_entry_ids.append(entry_id)
            rebased_local_keys.append(added_entry_to_local[entry_id])
        elif entry_id in draft_by_entry:
            local_key, draft_merchant = draft_by_entry[entry_id]
            if _merchant_mod_key(entry_id) in valid_modified:
                rebased_merchants.append(copy.deepcopy(published_merchant))
            else:
                rebased_merchants.append(copy.deepcopy(draft_merchant))
            rebased_entry_ids.append(entry_id)
            rebased_local_keys.append(local_key)
        else:
            rebased_merchants.append(copy.deepcopy(published_merchant))
            rebased_entry_ids.append(entry_id)
            rebased_local_keys.append(entry_id)

    # Keep unchecked additions at the tail with entryId=None
    for local_key, entry_id, draft_merchant in zip(draft_local_keys, draft_entry_ids, draft_merchants):
        if entry_id is None and _merchant_add_key(local_key) not in valid_added:
            rebased_merchants.append(copy.deepcopy(draft_merchant))
            rebased_entry_ids.append(None)
            rebased_local_keys.append(local_key)

    # Recommendations
    updated_recs = copy.deepcopy(updated_content.get("recommendations", []))
    draft_recs = [] if "recommendations" in cleared_in_draft else copy.deepcopy(draft_content.get("recommendations", []))
    draft_recs_by_id = {rec["id"]: rec for rec in draft_recs}
    unchecked_removed_recs = {
        item["recommendationId"]
        for item in diff["removed"]
        if item["entryType"] == ENTRY_TYPE_RECOMMENDATION and item["changeKey"] not in valid_removed
    }
    rebased_recs = []
    seen_rec_ids = set()
    for rec in updated_recs:
        rec_id = rec["id"]
        if rec_id in unchecked_removed_recs:
            continue
        seen_rec_ids.add(rec_id)
        if _rec_mod_key(rec_id) in valid_modified or rec_id not in draft_recs_by_id:
            rebased_recs.append(copy.deepcopy(rec))
        else:
            rebased_recs.append(copy.deepcopy(draft_recs_by_id[rec_id]))
    for rec in draft_recs:
        rec_id = rec["id"]
        if rec_id not in seen_rec_ids and _rec_add_key(rec_id) not in valid_added:
            rebased_recs.append(copy.deepcopy(rec))

    rebased_content = copy.deepcopy(updated_content)
    rebased_content["merchants"] = rebased_merchants
    rebased_cleared = []
    if rebased_recs:
        rebased_content["recommendations"] = rebased_recs
    else:
        rebased_content.pop("recommendations", None)
        if "recommendations" in updated_content:
            rebased_cleared.append("recommendations")

    # Metadata: adopt published values for checked fields; preserve draft values for unchecked fields
    if "name" not in valid_metadata:
        rebased_content["name"] = draft_content["name"]
    if "note" not in valid_metadata:
        rebased_content["note"] = draft_content["note"]
    if "themes" not in valid_metadata:
        if "themes" in cleared_in_draft:
            rebased_content.pop("themes", None)
            if "themes" in updated_content:
                rebased_cleared.append("themes")
        elif "themes" in draft_content:
            rebased_content["themes"] = copy.deepcopy(draft_content["themes"])
    if "cover" not in valid_metadata:
        if "cover" in cleared_in_draft:
            rebased_content.pop("cover", None)
            if "cover" in updated_content:
                rebased_cleared.append("cover")
        elif "cover" in draft_content:
            rebased_content["cover"] = copy.deepcopy(draft_content["cover"])
    if "scope" not in valid_metadata:
        _apply_scope(rebased_content, draft_content)

    rebased_draft = {
        "id": draft.get("id"),
        "workId": updated_work["id"],
        "owner": draft.get("owner"),
        "baseVersion": updated_work["contentVersion"],
        "entryIds": rebased_entry_ids,
        "localKeys": rebased_local_keys,
        "content": rebased_content,
        "hasRevisionDetails": True,
        "clearedFields": rebased_cleared,
    }
    remaining_diff = compute_partial_diff(updated_work, rebased_draft)
    if remaining_diff["counts"]["total"] == 0:
        return {
            "rebasedDraft": None,
            "remainingDiff": remaining_diff,
            "draftCleared": True,
            "rebased": True,
        }
    return {
        "rebasedDraft": rebased_draft,
        "remainingDiff": remaining_diff,
        "draftCleared": False,
        "rebased": True,
    }
