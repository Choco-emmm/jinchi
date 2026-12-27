import locations
from test_auth import ServiceFixture

TOWN = "GZ_UNIVERSITY_TOWN"


class ScopeTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = "admin"
        self.alice = self.login("alice@example.org")["token"]
        self.bob = self.login("bob@example.org")["token"]

    def content(self, **changes):
        content = dict(
            school="示例大学", campus="北区", name="合集", author="作者", note="",
            senderAppVersion=dict(code=20, name="1.2"), schemaVersion=2,
            merchants=[dict(name="饭团", supplyMode="CAMPUS_GROUP_MEAL")],
        )
        content.update(changes)
        if changes.get("scopeKind") in ("MULTI_CAMPUS", "REGION", "ANYWHERE"):
            for key in ("school", "campus"):
                if key not in changes:
                    del content[key]
        for key in [k for k, v in content.items() if v is None]:
            del content[key]
        return content

    def publish(self, token=None, **changes):
        work = self.post("works/submit", token or self.alice, content=self.content(**changes))
        return self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"], action="approve")

    def names(self, **query):
        return {w["name"] for w in self.post("catalog", scopeVersion=2, **query)["works"]}

    def test_town_mapping_distinguishes_campuses_of_same_school(self):
        self.assertEqual(10, len(locations.UNIVERSITY_TOWN_CAMPUSES))
        self.publish(name="town", scopeKind="REGION", region=TOWN, school=None, campus=None)
        self.assertEqual({"town"}, self.names(school="中山大学", campus="大学城校区"))
        self.assertEqual(set(), self.names(school="中山大学", campus="南校园"))
        self.assertEqual(set(), self.names(school="华南理工大学", campus="五山校区"))
        self.assertEqual({"town"}, self.names(region=TOWN))

    def test_region_work_declares_no_cross_campus_delivery(self):
        work = self.publish(name="town", scopeKind="REGION", region=TOWN)
        listed = self.post("catalog", scopeVersion=2)["works"][0]
        self.assertEqual("", listed["school"])
        self.assertIs(False, listed["crossCampusDelivery"])
        self.assertEqual(2, listed["minScopeVersion"])
        self.assertEqual(work["id"], listed["id"])

    def test_anywhere_is_explicit_and_legacy_empty_school_is_not(self):
        self.publish(name="any", scopeKind="ANYWHERE")
        self.publish(name="single", scopeKind="SINGLE_CAMPUS")
        self.publish(name="legacy", scopeKind=None)
        self.assertEqual({"any", "single", "legacy"}, self.names(school="示例大学", campus="北区"))
        self.assertEqual({"any"}, self.names(school="别的大学", campus="东区"))
        # 缺 scopeKind 且 school 为空不能提交，也不等同 ANYWHERE。
        self.post("works/submit", self.alice, status=400, content=self.content(school="", scopeKind=None))
        self.assertEqual("LEGACY_UNSCOPED", locations.effective_kind(dict(school="")))
        self.assertEqual("SINGLE_CAMPUS", locations.effective_kind(dict(school="甲")))

    def test_multi_campus_matches_only_selected_campuses(self):
        targets = [dict(school="中山大学", campus="南校园"), dict(school="华南理工大学", campus="五山校区")]
        self.publish(name="multi", scopeKind="MULTI_CAMPUS", scopeTargets=targets)
        self.assertEqual({"multi"}, self.names(school="中山大学", campus="南校园"))
        self.assertEqual(set(), self.names(school="中山大学", campus="东校园"))
        self.assertEqual(set(), self.names(school="中山大学", campus="大学城校区"))
        self.post("works/submit", self.alice, status=400, content=self.content(
            scopeKind="MULTI_CAMPUS", scopeTargets=targets[:1]))

    def test_invalid_scope_shapes_are_rejected(self):
        for bad in (dict(scopeKind="MARS"), dict(scopeKind="ANYWHERE", region=TOWN),
                    dict(scopeKind="REGION", region=None), dict(scopeKind="REGION", region="NOWHERE"),
                    dict(scopeKind="SINGLE_CAMPUS", minScopeVersion=2),
                    dict(scopeKind="ANYWHERE", school="x", campus="y")):
            self.post("works/submit", self.alice, status=400, content=self.content(**bad))

    def test_old_client_gets_upgrade_prompt_not_silent_filtering(self):
        self.publish(name="single")
        self.publish(name="any", scopeKind="ANYWHERE")
        old = self.post("catalog", school="示例大学", campus="北区")
        self.assertEqual({"single"}, {w["name"] for w in old["works"]})
        self.assertIs(True, old["upgradeRequired"])
        self.assertEqual(2, old["minScopeVersion"])
        new = self.post("catalog", school="示例大学", campus="北区", scopeVersion=2)
        self.assertNotIn("upgradeRequired", new)
        self.assertEqual({"single", "any"}, {w["name"] for w in new["works"]})
        self.assertIs(True, self.post("catalog/aggregations")["upgradeRequired"])

    def test_scope_revision_keeps_work_id_author_and_history(self):
        first = self.publish(name="w", scopeKind="SINGLE_CAMPUS")
        self.assertEqual(1, first["contentVersion"])
        for kind, extra in (("ANYWHERE", {}), ("REGION", dict(region=TOWN))):
            current = self.post("works/mine", self.alice)["works"][0]
            content = self.content(name="w", scopeKind=kind, school=None, campus=None, **extra)
            revised = self.post("works/submit", self.alice, id=first["id"], baseVersion=current["contentVersion"],
                                content=content, entryIds=current["entryIds"])
            self.assertEqual(first["id"], revised["id"])
            self.assertEqual("pending", revised["status"])  # 范围变化必须重新审核
            self.post("admin/review", "admin", id=revised["id"], entryIds=revised["entryIds"], action="approve",
                      reviewToken=revised["reviewToken"])
        mine = self.post("works/mine", self.alice)["works"]
        self.assertEqual([first["id"]], [w["id"] for w in mine])
        self.assertEqual(3, mine[0]["contentVersion"])
        self.assertEqual("REGION", mine[0]["content"]["scopeKind"])
        old = self.post("works/version", self.alice, id=first["id"], version=1)
        self.assertEqual("SINGLE_CAMPUS", old["content"]["scopeKind"])
        self.assertEqual("示例大学", old["content"]["school"])

    def test_other_author_cannot_revise_scope(self):
        first = self.publish(name="w", scopeKind="ANYWHERE")
        self.post("works/submit", self.bob, status=404, id=first["id"], baseVersion=1,
                  content=self.content(scopeKind="ANYWHERE"), entryIds=first["entryIds"])

    def test_unapproved_suggestions_do_not_expand_scope(self):
        self.post("works/submit", self.alice, status=400, content=self.content(
            scopeKind="REGION", region="HIGHER_EDU_MEGA", school=None, campus=None))
        s = self.post("locations/suggest", self.alice, kind="REGION", name="某某大学城", note="缺区域")
        self.assertEqual("pending", s["status"])
        self.post("works/submit", self.alice, status=400, content=self.content(
            scopeKind="REGION", region="HIGHER_EDU_MEGA", school=None, campus=None))
        self.post("locations/suggest", self.alice, status=400, kind="OTHER")
        self.post("locations/suggest", status=401, kind="REGION", name="x")
        self.assertEqual(1, len(self.post("locations/mine", self.alice)["suggestions"]))
        self.assertEqual([s["id"]], [x["id"] for x in self.post("admin/location-suggestions", "admin")["suggestions"]])
        self.post("admin/location-suggestions", self.alice, status=403)
        done = self.post("admin/location-suggestions/review", "admin", id=s["id"], action="approve",
                         region="HIGHER_EDU_MEGA")
        self.assertEqual("approved", done["status"])
        self.publish(name="mega", scopeKind="REGION", region="HIGHER_EDU_MEGA", school=None, campus=None)
        self.assertEqual({"mega"}, self.names(region="HIGHER_EDU_MEGA"))
        self.post("admin/location-suggestions/review", "admin", status=409, id=s["id"], action="reject")

    def test_approved_campus_suggestion_joins_region_only_after_approval(self):
        s = self.post("locations/suggest", self.alice, kind="CAMPUS", school="新大学", campus="新校区", region=TOWN)
        self.publish(name="town", scopeKind="REGION", region=TOWN)
        self.assertEqual(set(), self.names(school="新大学", campus="新校区"))
        self.post("admin/location-suggestions/review", "admin", id=s["id"], action="approve")
        self.assertEqual({"town"}, self.names(school="新大学", campus="新校区"))