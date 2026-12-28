from test_auth import ServiceFixture


def _merchant(name, rule_note=None, dish=None, entry_kind="MERCHANT", place_id=None,
              stall=None, supply_mode="CAMPUS_GROUP_MEAL"):
    merchant = dict(name=name, supplyMode=supply_mode, placeId=place_id or "shared-site")
    if rule_note:
        merchant["ruleNote"] = rule_note
    if dish:
        merchant["recommendedDish"] = dish
    if entry_kind == "PLACE":
        merchant.update(entryKind="PLACE", placeId=place_id, placeKind="CANTEEN",
                        supplyMode="PLACE")
    if stall:
        merchant["stall"] = stall
    return merchant


class AggregationTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = "admin"
        self.alice = self.login("alice@example.org")["token"]
        self.bob = self.login("bob@example.org")["token"]

    def publish(self, token, **changes):
        content = dict(
            school="示例大学", campus="北区", name="合集", author="作者", note="",
            senderAppVersion=dict(code=20, name="1.2"), schemaVersion=2,
            merchants=[dict(name="饭团", supplyMode="CAMPUS_GROUP_MEAL")],
        )
        content.update(changes)
        work = self.post("works/submit", token, content=content)
        return self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"],
                         action="approve")

    def aggregations(self, **filters):
        return self.post("catalog/aggregations", **filters)

    def test_shared_opinions_follow_current_public_sources_without_crossing_campus(self):
        merchants = [_merchant("泰岛蛋", dish=dict(name="打抛饭", reason="好吃"))]
        a = self.publish(self.alice, author="甲", merchants=merchants)
        params = dict(id=a["id"], entryId=a["entryIds"][0], contentVersion=1, dish=True)
        group = self.post("shares/opinions", **params, focus=False)
        focus = self.post("shares/opinions", **params, focus=True)
        self.assertEqual(group, self.post("shares/opinions", **params, focus=False))
        self.now += 10
        b = self.publish(self.bob, author="乙", merchants=merchants)
        self.publish(self.bob, author="丙", campus="南区", merchants=merchants)
        preview = self.post("shares/resolve", **focus)
        self.assertEqual([a["id"], b["id"]], [r["id"] for r in preview["sources"]])
        self.assertEqual([True, False], [r["original"] for r in preview["sources"]])
        self.assertEqual(2, self.aggregations(campus="北区")["dishes"][0]["authorCount"])
        self.post("admin/review", "admin", id=a["id"], entryIds=a["entryIds"], action="remove", reason="下架")
        self.post("shares/resolve", **focus, status=404)
        self.post("shares/resolve", **group, status=404)

    def test_twoAuthorsSameMerchantKeepBothReasonsProvenanceAndTimes(self):
        self.publish(self.alice, author="甲", merchants=[
            _merchant("泰岛蛋", rule_note="锅气足",
                      dish=dict(name="打抛饭", reason="香辣下饭", price="12 元")),
        ])
        self.now += 10
        self.publish(self.bob, author="乙", merchants=[
            _merchant("泰岛蛋", rule_note="份量足",
                      dish=dict(name="打抛饭", reason="价格划算")),
        ])
        agg = self.aggregations()
        self.assertEqual(1, len(agg["merchants"]))
        place = agg["merchants"][0]
        self.assertEqual(2, place["authorCount"])
        self.assertEqual({"甲", "乙"}, {r["author"] for r in place["recommenders"]})
        self.assertEqual({"锅气足", "份量足"}, {r["storeReason"] for r in place["recommenders"]})
        self.assertEqual(1, len(place["dishes"]))
        dish = place["dishes"][0]
        self.assertEqual(2, dish["authorCount"])
        self.assertEqual({"香辣下饭", "价格划算"}, {r["dishReason"] for r in dish["recommenders"]})
        self.assertEqual({1000010, 1000000}, {r["updated"] for r in dish["recommenders"]})

    def test_sameAuthorMultipleWorksCountOnceKeepingLatest(self):
        self.publish(self.alice, author="甲",
                     merchants=[_merchant("泰岛蛋", rule_note="早期评价")])
        self.now += 10
        self.publish(self.alice, author="甲",
                     merchants=[_merchant("泰岛蛋", rule_note="最新评价")])
        place = self.aggregations()["merchants"][0]
        self.assertEqual(1, place["authorCount"])
        self.assertEqual(1, len(place["recommenders"]))
        self.assertEqual("最新评价", place["recommenders"][0]["storeReason"])
        self.assertEqual(1000010, place["recommenders"][0]["updated"])

    def test_bareDerivedCopyDoesNotAddRecommenderButOwnRecoDerivedDoes(self):
        origin = self.publish(self.alice, author="甲",
                              merchants=[_merchant("老张轻食", rule_note="团餐稳定")])
        self.now += 10
        self.publish(self.bob, author="乙", derivedFrom=dict(
            workId=origin["id"], version=1, author="甲", name="合集"),
            merchants=[_merchant("老张轻食")])
        self.now += 10
        self.publish(self.login("carol@example.org")["token"], author="丙",
                     derivedFrom=dict(workId=origin["id"], version=1, author="甲", name="合集"),
                     merchants=[_merchant("老张轻食", rule_note="亲测不错")])
        place = self.aggregations()["merchants"][0]
        self.assertEqual(2, place["authorCount"])
        self.assertEqual({"甲", "丙"}, {r["author"] for r in place["recommenders"]})
        self.assertTrue(all(r["storeReason"] for r in place["recommenders"]))

    def test_dishOnlyEntryDoesNotImplyWholeStoreRecommendation(self):
        self.publish(self.alice, author="甲", merchants=[
            _merchant("老张轻食", dish=dict(name="贝果", reason="贝果好吃")),
        ])
        self.now += 10
        self.publish(self.bob, author="乙",
                     merchants=[_merchant("老张轻食", rule_note="整店值得一试")])
        place = self.aggregations()["merchants"][0]
        self.assertEqual(1, place["authorCount"])
        self.assertEqual("乙", place["recommenders"][0]["author"])
        self.assertEqual(1, place["dishes"][0]["authorCount"])
        self.assertEqual("甲", place["dishes"][0]["recommenders"][0]["author"])

    def test_sameNameDifferentCampusStaySeparate(self):
        self.publish(self.alice, campus="北区", merchants=[_merchant("同名品牌")])
        self.publish(self.bob, campus="南区", merchants=[_merchant("同名品牌")])
        merchants = self.aggregations()["merchants"]
        self.assertEqual(2, len(merchants))
        self.assertEqual({"北区", "南区"}, {m["campus"] for m in merchants})

    def test_campusFilterReturnsEmptyAndGroupsMatchSelection(self):
        self.publish(self.alice, campus="北区", merchants=[_merchant("泰岛蛋")])
        self.assertEqual(1, len(self.aggregations(campus="北区")["merchants"]))
        self.assertEqual(0, len(self.aggregations(campus="南区")["merchants"]))
        self.assertEqual(0, len(self.aggregations(school="无")["merchants"]))

    def test_payloadNeverCarriesContactsOrPrivateFields(self):
        self.publish(self.alice, merchants=[
            _merchant("泰岛蛋", rule_note="团餐稳定出餐"),
        ])
        agg = self.aggregations()
        serialized = str(agg)
        for secret in ("contacts", "wechatId", "phone", "joinInstructions", "qrBase64",
                       "channels", "messageAccess"):
            self.assertNotIn(secret, serialized)

    def test_placeEntriesGroupByStablePlaceId(self):
        self.publish(self.alice, author="甲", merchants=[
            _merchant("三饭", entry_kind="PLACE", place_id="place-1", rule_note="窗口干净"),
        ])
        self.publish(self.bob, author="乙", merchants=[
            _merchant("三饭", entry_kind="PLACE", place_id="place-1", rule_note="出餐快"),
        ])
        self.publish(self.login("dave@example.org")["token"], author="丙", merchants=[
            _merchant("三饭", entry_kind="PLACE", place_id="place-2", rule_note="另一家"),
        ])
        merchants = self.aggregations()["merchants"]
        self.assertEqual(2, len(merchants))
        self.assertNotIn("place-1", str(merchants))
        self.assertNotIn("place-2", str(merchants))
        self.assertEqual([1, 2], sorted(m["authorCount"] for m in merchants))

    def test_uncertain_same_name_and_different_sites_are_not_merged(self):
        bare = dict(name="茶铺", supplyMode="DELIVERY")
        for author in (self.alice, self.bob):
            self.publish(author, merchants=[bare])
        self.publish(self.alice, merchants=[_merchant("茶铺", place_id="east")])
        self.publish(self.bob, merchants=[_merchant("茶铺", place_id="west")])
        self.assertEqual(4, len(self.aggregations()["merchants"]))

    def test_copied_reasons_do_not_add_an_author_and_distinct_accounts_can_share_a_name(self):
        merchant = _merchant("茶铺", rule_note="抹茶好喝")
        original = self.publish(self.alice, author="小明", merchants=[merchant])
        self.publish(self.bob, author="小明", merchants=[merchant], derivedFrom=dict(
            workId=original["id"], version=1, author="小明", name="合集"))
        self.assertEqual(1, self.aggregations()["merchants"][0]["authorCount"])
        self.publish(self.bob, author="小明", merchants=[_merchant("茶铺", rule_note="豆浆好喝")])
        self.assertEqual(2, self.aggregations()["merchants"][0]["authorCount"])
