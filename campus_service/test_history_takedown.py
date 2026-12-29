import test_auth
import test_restrictions


class HistoryTakedownTest(test_auth.ServiceFixture):
    publish = test_restrictions.RestrictionTest.publish
    default_merchants = test_restrictions.RestrictionTest.default_merchants
    submit_report = test_restrictions.RestrictionTest.submit_report
    disable_first_contact = test_restrictions.RestrictionTest.disable_first_contact

    def setUp(self):
        super().setUp()
        self.server.send_mail = lambda *_: None
        self.server.admin_token = self.admin = "admin-only"
        self.alice = self.login("alice@example.org")["token"]
        self.bob = self.login("bob@example.org")["token"]
        self.work = self.publish(self.alice, self.default_merchants())
        self.key = self.work["id"]
        self.entries = self.work["entryIds"]

    def revise(self, content, status=200, base=1):
        return self.post("works/submit", self.alice, status, id=self.key, baseVersion=base,
                         entryIds=self.entries, content=content, requireReview=True)

    def review(self, work, action="approve"):
        admin = self.post("admin/works", self.admin)["works"][0]
        return self.post("admin/review", self.admin, id=self.key, entryIds=work["entryIds"],
                         action=action, reason="请修改", reviewToken=admin["reviewToken"],
                         reviewedContacts=admin.get("contactReview", []))

    def test_version_list_and_diff_toward_snapshot(self):
        content = dict(self.work["content"], name="新版")
        del content["merchants"][0]["pickupPoints"]
        content["merchants"][1]["ruleNote"] = "周末"
        self.review(self.revise(content))
        rows = self.post("works/versions", self.alice, id=self.key)["versions"]
        self.assertEqual([2, 1], [r["version"] for r in rows])
        self.assertTrue(all(r["published"] and r["summary"] for r in rows))
        result = self.post("works/versions", self.alice, id=self.key, version=1)
        self.assertIn("name", result["diff"]["modified"])
        self.assertIn(f"merchants.{self.entries[0]}.pickupPoints", result["diff"]["added"])
        self.assertIn(f"merchants.{self.entries[1]}.ruleNote", result["diff"]["removed"])
        self.assertEqual(2, result["current"]["contentVersion"])

    def test_disabled_contact_filtered_from_both_sides_and_full_or_partial_restore(self):
        self.disable_first_contact(self.work)
        result = self.post("works/versions", self.alice, id=self.key, version=1)
        self.assertNotIn("laozhang_wx", str(result))
        self.assertNotIn("laozhang_wx", str(self.post("works/version", self.alice, id=self.key, version=1)))
        self.assertIn(f"merchants.{self.entries[0]}.contacts.0.wechatId", result["diff"]["restricted"])
        self.assertIn("13800001111", str(result["snapshot"]))
        for base in (1, 2):
            content = self.work["content"]
            if base == 2:
                content["note"] = "只恢复商家"
            content["merchants"][0]["contacts"][0]["wechatId"] = " LAOZHANG_WX "
            pending = self.revise(content, base=base)
            self.assertEqual("pending", pending["status"])
            self.assertNotIn("LAOZHANG_WX", str(pending))
            self.assertNotIn("LAOZHANG_WX", str(self.review(pending)))

    def test_author_takedown_stays_hidden_until_approved(self):
        removed = self.post("works/takedown", self.alice, id=self.key)
        self.assertEqual("author_takedown", removed["removed_by"])
        self.assertEqual(self.work["content"], removed["content"])
        self.assertEqual("重新投稿审核", removed["nextStep"])
        self.assertEqual([], self.post("catalog")["works"])
        for action in ("return", "approve"):
            pending = self.post("works/submit", self.alice, id=self.key, baseVersion=1,
                                entryIds=self.entries, content=removed["content"])
            self.assertEqual("pending", pending["status"])
            self.assertEqual([], self.post("catalog")["works"])
            self.assertEqual(self.key, self.post("catalog", checkWorkId=self.key)["removedWorkId"])
            reviewed = self.review(pending, action)
            if action == "return":
                self.assertEqual([], self.post("catalog")["works"])
        self.assertNotIn("removed_by", reviewed)
        self.assertEqual(2, self.post("catalog")["works"][0]["contentVersion"])

    def test_admin_removal_cannot_be_overridden(self):
        removed = self.review(self.work, "remove")
        self.assertEqual("admin_takedown", removed["removed_by"])
        self.assertEqual([], self.post("catalog")["works"])
        self.post("works/takedown", self.alice, 409, id=self.key)
        result = self.post("works/versions", self.alice, id=self.key, version=1)
        self.assertIn("admin_takedown", result["diff"]["restricted"])
        self.revise(result["snapshot"]["content"], 409)
        self.revise(dict(result["current"]["content"], note="修改"), 409)

    def test_takedown_withdraws_pending_revision_and_rejects_stale_approval(self):
        pending = self.revise(dict(self.work["content"], note="待审内容"))
        self.post("works/takedown", self.alice, 409, id=self.key, baseVersion=2)
        removed = self.post("works/takedown", self.alice, id=self.key, baseVersion=1)
        self.assertEqual(pending["content"], removed["content"])
        self.post("admin/review", self.admin, 409, id=self.key, action="approve",
                  entryIds=self.entries, reviewToken=pending["reviewToken"])
        self.assertEqual([], self.post("catalog")["works"])

    def test_non_owner_cannot_read_or_remove(self):
        self.post("works/versions", self.bob, 404, id=self.key)
        self.post("works/versions", self.bob, 404, id=self.key, version=1)
        self.post("works/takedown", self.bob, 404, id=self.key)
        self.assertEqual(self.key, self.post("catalog")["works"][0]["id"])
