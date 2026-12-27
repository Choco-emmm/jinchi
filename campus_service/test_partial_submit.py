import copy
import test_auth
import partial_submit
from publication import ApiError


def base_content():
    return {
        "school": "示例大学",
        "campus": "北区",
        "name": "北区午餐清单",
        "author": "小林",
        "note": "工作日更新",
        "schemaVersion": 2,
        "senderAppVersion": {"code": 20, "name": "1.2"},
        "themes": ["快餐"],
        "merchants": [
            {
                "name": "饭团铺",
                "supplyMode": "CAMPUS_GROUP_MEAL",
                "pickupPoints": ["北门"],
                "ruleNote": "11点截单",
            },
            {
                "name": "轻食屋",
                "supplyMode": "CAMPUS_GROUP_MEAL",
                "pickupPoints": ["东门"],
                "ruleNote": "10点半截单",
            },
            {
                "name": "老面馆",
                "supplyMode": "ON_SITE",
                "pickupPoints": ["二食堂"],
                "ruleNote": "午市营业",
            },
        ],
        "recommendations": [
            {"id": "rec-1", "kind": "ITEM", "name": "招牌豆花", "reason": "微甜"},
        ],
    }


def draft_from_work(work, owner="author-1", draft_id="draft-1"):
    return {
        "id": draft_id,
        "workId": work["id"],
        "owner": owner,
        "baseVersion": work["contentVersion"],
        "entryIds": list(work["entryIds"]),
        "localKeys": list(work["entryIds"]),
        "content": copy.deepcopy(work["content"]),
        "hasRevisionDetails": True,
        "clearedFields": [],
    }


class PartialSubmitTest(test_auth.ServiceFixture):
    def publish_initial(self):
        self.alice = self.login("alice@example.org")["token"]
        self.server.admin_token = self.admin = "admin-only"
        first = self.post("works/submit", self.alice, content=base_content())
        live = self.post(
            "admin/review",
            self.admin,
            id=first["id"],
            entryIds=first["entryIds"],
            action="approve",
        )
        self.assertEqual(("published", 1), (live["status"], live["contentVersion"]))
        return live

    def test_edit_one_shop_while_keeping_other_shop_and_recommendation_in_draft(self):
        v1 = self.publish_initial()
        e0, e1, e2 = v1["entryIds"]

        draft = draft_from_work(v1)
        # Modify shop 0 and shop 1, and add a standalone recommendation
        draft["content"]["merchants"][0]["ruleNote"] = "改为11点半截单"
        draft["content"]["merchants"][1]["ruleNote"] = "改为11点截单（暂不提交）"
        draft["content"]["recommendations"].append(
            {"id": "rec-2", "kind": "ITEM", "name": "桂花年糕", "reason": "草稿中"}
        )

        diff = partial_submit.compute_partial_diff(v1, draft)
        self.assertEqual({"added": 1, "modified": 2, "removed": 0, "metadata": 0, "total": 3}, diff["counts"])

        # Submit ONLY shop 0
        selection = {"modified": [f"merchant:mod:{e0}"]}
        built = partial_submit.build_partial_submission(v1, draft, selection)
        v2 = self.post("works/submit", self.alice, **built["request"])
        self.assertEqual(("published", 2), (v2["status"], v2["contentVersion"]))
        # Public v2 has ONLY shop 0 changed; shop 1 and rec-2 did NOT leak!
        self.assertEqual("改为11点半截单", v2["content"]["merchants"][0]["ruleNote"])
        self.assertEqual("10点半截单", v2["content"]["merchants"][1]["ruleNote"])
        self.assertEqual(["rec-1"], [r["id"] for r in v2["content"]["recommendations"]])

        # Rebase remaining draft onto v2
        rebased = partial_submit.rebase_remaining_draft(v1, draft, selection, v2, built["addedLocalKeys"])
        self.assertTrue(rebased["rebased"])
        self.assertFalse(rebased["draftCleared"])
        self.assertEqual(2, rebased["rebasedDraft"]["baseVersion"])
        self.assertEqual({"added": 1, "modified": 1, "removed": 0, "metadata": 0, "total": 2}, rebased["remainingDiff"]["counts"])
        self.assertEqual([f"merchant:mod:{e1}"], [item["changeKey"] for item in rebased["remainingDiff"]["modified"]])
        self.assertEqual(["rec:add:rec-2"], [item["changeKey"] for item in rebased["remainingDiff"]["added"]])

    def test_remove_one_item_in_separate_partial_submission(self):
        v1 = self.publish_initial()
        e0, e1, e2 = v1["entryIds"]

        draft = draft_from_work(v1)
        # Remove shop 2 and also edit shop 0 (keep shop 0 in draft)
        draft["content"]["merchants"][0]["ruleNote"] = "留在草稿"
        draft["content"]["merchants"].pop(2)
        draft["entryIds"].pop(2)
        draft["localKeys"].pop(2)

        diff = partial_submit.compute_partial_diff(v1, draft)
        self.assertEqual({"added": 0, "modified": 1, "removed": 1, "metadata": 0, "total": 2}, diff["counts"])

        # Submit ONLY the removal of shop 2
        selection = {"removed": [f"merchant:rem:{e2}"]}
        built = partial_submit.build_partial_submission(v1, draft, selection)
        v2 = self.post("works/submit", self.alice, **built["request"])
        self.assertEqual(("published", 2), (v2["status"], v2["contentVersion"]))
        self.assertEqual([e0, e1], v2["entryIds"])
        self.assertEqual("11点截单", v2["content"]["merchants"][0]["ruleNote"])

        rebased = partial_submit.rebase_remaining_draft(v1, draft, selection, v2, built["addedLocalKeys"])
        self.assertFalse(rebased["draftCleared"])
        self.assertEqual({"added": 0, "modified": 1, "removed": 0, "metadata": 0, "total": 1}, rebased["remainingDiff"]["counts"])
        self.assertEqual([f"merchant:mod:{e0}"], [item["changeKey"] for item in rebased["remainingDiff"]["modified"]])

    def test_two_sequential_partial_submissions_and_reload(self):
        v1 = self.publish_initial()
        e0, e1, e2 = v1["entryIds"]

        draft = draft_from_work(v1)
        # Add 1 new shop, modify 1 shop, add 1 recommendation
        draft["content"]["merchants"][0]["ruleNote"] = "第一批修改"
        draft["content"]["merchants"].append({
            "name": "新开粉店",
            "supplyMode": "ON_SITE",
            "pickupPoints": ["南门"],
            "ruleNote": "现煮",
        })
        draft["entryIds"].append(None)
        draft["localKeys"].append("local-new-1")
        draft["content"]["recommendations"].append(
            {"id": "rec-new", "kind": "PLACE", "name": "三食堂", "reason": "干净"}
        )

        # Step 1: submit added shop + modified shop 0 (keep rec-new in draft)
        sel1 = {"added": ["merchant:add:local-new-1"], "modified": [f"merchant:mod:{e0}"]}
        built1 = partial_submit.build_partial_submission(v1, draft, sel1)
        v2 = self.post("works/submit", self.alice, **built1["request"])
        self.assertEqual(("published", 2), (v2["status"], v2["contentVersion"]))
        self.assertEqual(4, len(v2["entryIds"]))
        self.assertEqual(["rec-1"], [r["id"] for r in v2["content"]["recommendations"]])

        rebased1 = partial_submit.rebase_remaining_draft(v1, draft, sel1, v2, built1["addedLocalKeys"])
        saved_draft = rebased1["rebasedDraft"]
        self.assertEqual(2, saved_draft["baseVersion"])
        # Newly published shop now has server-assigned entryId and zero diff on reload
        self.assertEqual(v2["entryIds"][3], saved_draft["entryIds"][3])
        self.assertEqual("local-new-1", saved_draft["localKeys"][3])

        # Mid-way reload from server
        reloaded_v2 = self.post("works/mine", self.alice)["works"][0]
        diff_after_reload = partial_submit.compute_partial_diff(reloaded_v2, saved_draft)
        self.assertEqual({"added": 1, "modified": 0, "removed": 0, "metadata": 0, "total": 1}, diff_after_reload["counts"])
        self.assertEqual(["rec:add:rec-new"], [item["changeKey"] for item in diff_after_reload["added"]])

        # Step 2: submit remaining recommendation -> draft clears completely
        sel2 = {"added": ["rec:add:rec-new"]}
        built2 = partial_submit.build_partial_submission(reloaded_v2, saved_draft, sel2)
        v3 = self.post("works/submit", self.alice, **built2["request"])
        self.assertEqual(("published", 3), (v3["status"], v3["contentVersion"]))
        self.assertEqual(["rec-1", "rec-new"], [r["id"] for r in v3["content"]["recommendations"]])

        rebased2 = partial_submit.rebase_remaining_draft(reloaded_v2, saved_draft, sel2, v3, built2["addedLocalKeys"])
        self.assertTrue(rebased2["draftCleared"])
        self.assertIsNone(rebased2["rebasedDraft"])

    def test_safety_on_review_rejection_and_stale_base_version(self):
        v1 = self.publish_initial()
        e0 = v1["entryIds"][0]

        draft = draft_from_work(v1)
        # Metadata change (name) triggers manual review
        draft["content"]["name"] = "改名后的午餐清单"
        draft["content"]["merchants"][0]["ruleNote"] = "顺便改的规则"

        sel = {"metadata": ["name"]}
        built = partial_submit.build_partial_submission(v1, draft, sel)
        pending = self.post("works/submit", self.alice, **built["request"])
        self.assertEqual(("pending", 1), (pending["status"], pending["contentVersion"]))

        # While pending, rebase must NOT clear or advance draft
        not_rebased = partial_submit.rebase_remaining_draft(v1, draft, sel, pending, built["addedLocalKeys"])
        self.assertFalse(not_rebased["rebased"])
        self.assertFalse(not_rebased["draftCleared"])
        self.assertEqual(draft, not_rebased["rebasedDraft"])

        # Reviewer rejects -> live published v1 stays intact, local draft stays intact
        returned = self.post(
            "admin/review",
            self.admin,
            id=v1["id"],
            entryIds=pending["entryIds"],
            reviewToken=pending["reviewToken"],
            action="return",
            reason="标题不明确",
        )
        self.assertEqual(("returned", 1), (returned["status"], returned["contentVersion"]))
        live_v1 = self.post("works/version", self.alice, id=v1["id"], version=1)
        self.assertEqual("北区午餐清单", live_v1["content"]["name"])

        # Stale baseVersion conflict -> raises 409 and never silently overwrites
        stale_draft = draft_from_work(v1)
        stale_draft["content"]["merchants"][0]["ruleNote"] = "旧版本草稿"
        # Advance server to v2 using a fresh edit
        fresh_draft = draft_from_work(v1)
        fresh_draft["content"]["merchants"][1]["ruleNote"] = "线上新版本"
        fresh_built = partial_submit.build_partial_submission(v1, fresh_draft, {"modified": [f"merchant:mod:{v1['entryIds'][1]}"]})
        v2 = self.post("works/submit", self.alice, **fresh_built["request"])
        self.assertEqual(2, v2["contentVersion"])

        with self.assertRaises(ApiError) as ctx:
            partial_submit.build_partial_submission(v2, stale_draft, {"modified": [f"merchant:mod:{e0}"]})
        self.assertEqual(409, ctx.exception.status)

        # Direct submit with stale baseVersion also returns 409 from server
        stale_built = partial_submit.build_partial_submission(v1, stale_draft, {"modified": [f"merchant:mod:{e0}"]})
        self.post("works/submit", self.alice, status=409, **stale_built["request"])
        # Live v2 remains intact
        live_v2 = self.post("works/version", self.alice, id=v1["id"], version=2)
        self.assertEqual("线上新版本", live_v2["content"]["merchants"][1]["ruleNote"])
