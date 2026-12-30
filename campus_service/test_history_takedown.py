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

    def review(self, work, action):
        return self.post("admin/review", self.admin, id=self.key, entryIds=work["entryIds"],
                         action=action, reason="请修改")

    def test_version_list_and_diff_toward_snapshot(self):
        content = dict(self.work["content"], name="新版")
        del content["merchants"][0]["pickupPoints"]
        content["merchants"][1]["ruleNote"] = "周末"
        self.revise(content)
        rows = self.post("works/versions", self.alice, id=self.key)["versions"]
        self.assertEqual([2, 1], [r["version"] for r in rows])
        self.assertTrue(all(r["published"] and r["summary"] for r in rows))
        result = self.post("works/versions", self.alice, id=self.key, version=1)
        self.assertIn("name", result["diff"]["modified"])
        self.assertIn(f"merchants.{self.entries[0]}.pickupPoints", result["diff"]["added"])
        self.assertIn(f"merchants.{self.entries[1]}.ruleNote", result["diff"]["removed"])
        self.assertEqual(2, result["current"]["contentVersion"])
        restored = self.revise(result["snapshot"]["content"], base=2)
        self.assertEqual(("published", 3), (restored["status"], restored["contentVersion"]))
        self.assertEqual(result["snapshot"]["content"], restored["content"])

    def test_restore_deleted_entry_from_history(self):
        original = self.post("works/version", self.alice, id=self.key, version=1)
        reduced = dict(original["content"], merchants=original["content"]["merchants"][:1])
        self.post("works/submit", self.alice, id=self.key, baseVersion=1,
                  entryIds=self.entries[:1], content=reduced)
        restored = self.revise(original["content"], base=2)
        self.assertEqual(self.entries, restored["entryIds"])
        self.assertEqual(("published", 3), (restored["status"], restored["contentVersion"]))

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
            published = self.revise(content, base=base)
            self.assertEqual("published", published["status"])
            self.assertNotIn("LAOZHANG_WX", str(published))

    def test_author_takedown_can_republish_directly(self):
        removed = self.post("works/takedown", self.alice, id=self.key)
        self.assertEqual("author_takedown", removed["removed_by"])
        self.assertEqual(self.work["content"], removed["content"])
        self.assertEqual("可随时重新发布", removed["nextStep"])
        self.assertEqual([], self.post("catalog")["works"])
        self.assertEqual(self.key, self.post("catalog", checkWorkId=self.key)["removedWorkId"])
        self.post("admin/review", self.admin, 409, id=self.key, entryIds=self.entries, action="restore")
        republished = self.post("works/submit", self.alice, id=self.key, baseVersion=1,
                             entryIds=self.entries, content=removed["content"])
        self.assertNotIn("removed_by", republished)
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

        self.assertEqual("管理员已下架，如需恢复请联系管理员", removed["nextStep"])
        self.now += 1
        restored = self.review(removed, "restore")
        self.assertEqual(("published", "", self.now, 1),
                         (restored["status"], restored["reason"], restored["updated"], restored["contentVersion"]))
        self.assertNotIn("removed_by", restored)
        self.assertEqual(self.key, self.post("catalog")["works"][0]["id"])

    def test_takedown_requires_current_version(self):
        revised = self.revise(dict(self.work["content"], note="修订内容"))
        self.post("works/takedown", self.alice, 409, id=self.key, baseVersion=1)
        removed = self.post("works/takedown", self.alice, id=self.key, baseVersion=2)
        self.assertEqual(revised["content"], removed["content"])
        self.assertEqual([], self.post("catalog")["works"])

    def test_non_owner_cannot_read_or_remove(self):
        self.post("works/versions", self.bob, 404, id=self.key)
        self.post("works/versions", self.bob, 404, id=self.key, version=1)
        self.post("works/takedown", self.bob, 404, id=self.key)
        self.assertEqual(self.key, self.post("catalog")["works"][0]["id"])
