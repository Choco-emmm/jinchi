from test_auth import ServiceFixture
from test_publication import sample


class CatalogTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = "admin"
        self.author = self.login("alice@example.org")["token"]

    def publish(self, token=None, **changes):
        work = self.post("works/submit", token or self.author, content=dict(sample(), **changes))
        return self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"], action="approve")

    def test_catalog(self):
        self.post("works/submit", self.author, content=sample())
        self.publish(campus="南区")
        self.publish(school="其他大学")
        self.publish(name="旧版")
        self.now += 10
        self.publish(name="简版", note="")
        work = self.publish(self.login("bob@example.org")["token"], name="新版", author="小陈")
        rows = self.post("catalog", school="示例大学", campus="北区")["works"]
        self.assertEqual(["新版", "简版", "旧版"], [r["name"] for r in rows])
        self.assertEqual(dict(sample(), id=work["id"], contentVersion=1, updated=self.now,
                              importCount=0,
                              name="新版", author="小陈", merchants=[dict(id=work["entryIds"][0], name="饭团")],
                              items=[dict(id=work["entryIds"][0], name="饭团", supplyMode="CAMPUS_GROUP_MEAL",
                                          pickupPoints=["北门"])]),
                         rows[0])
        self.assertEqual(5, len(self.post("catalog")["works"]))
        self.assertEqual([], self.post("catalog", school="无")["works"])

    def test_sections_and_mixed_order_survive_publication_selection_and_revision(self):
        merchants = [dict(name=f"食堂{i}", supplyMode="DELIVERY", section="校内") for i in range(50)]
        recs = [dict(id="tea", kind="PLACE", name="茶饮街", merchantName="食堂49", section="周边")]
        order = ["r:tea"] + [f"m:{i}" for i in range(50)]
        work = self.publish(merchants=merchants, recommendations=recs, sections=["周边", "校内"], entryOrder=order)
        row = self.post("catalog")["works"][0]
        self.assertEqual(["周边", "校内"], row["sections"])
        self.assertEqual(order, row["entryOrder"])
        self.assertEqual("校内", row["items"][49]["section"])
        ids = work["entryIds"]
        query = dict(id=work["id"], contentVersion=1, entryIds=[ids[49], ids[3]])
        selected = self.post("catalog/select", **query)
        delivered = self.post("catalog/deliver", **query, confirmToken=selected["confirmToken"])
        for result in [selected, delivered]:
            self.assertEqual(["r:tea", "m:1", "m:0"], result["content"]["entryOrder"])
            self.assertEqual(recs, result["content"]["recommendations"])
        old_client = dict(sample(), merchants=[dict(name="食堂49", supplyMode="DELIVERY")])
        revised = self.post("works/submit", self.author, id=work["id"], baseVersion=1,
                            content=old_client, entryIds=[ids[49]])
        self.assertEqual("校内", revised["content"]["merchants"][0]["section"])
        self.assertEqual(["r:tea", "m:0"], revised["content"]["entryOrder"])

    def test_invalid_section_references_and_private_tokens_are_rejected(self):
        for changes in [dict(sections=["晚餐", "晚餐"]), dict(entryOrder=["m:local-private-id"]),
                        dict(entryOrder=["m:0", "m:0"]), dict(sections=["加微信12345678"]),
                        dict(merchants=[dict(name="一饭", supplyMode="DELIVERY", section="不存在")])]:
            self.post("works/submit", self.author, status=400, content=dict(sample(), **changes))

    def test_catalog_only_confirms_exact_removed_public_id_on_request(self):
        work = self.publish(merchants=[dict(name="餐厅", supplyMode="DELIVERY")])
        query = dict(checkWorkId=work["id"], scopeVersion=1)
        self.assertNotIn("removedWorkId", self.post("catalog", **query))
        self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"],
                  action="remove", reason="已过期")
        self.assertNotIn("removedWorkId", self.post("catalog"))
        self.assertNotIn("removedWorkId", self.post("catalog", checkWorkId="other"))
        result = self.post("catalog", **query)
        self.assertEqual(result["removedWorkId"], work["id"])
        self.assertEqual(result["works"], [])

    def test_selection_is_exact_and_revocable(self):
        merchants = [dict(name=f"食堂{i}", supplyMode="DELIVERY") for i in range(20)]
        work = self.publish(merchants=merchants)
        ids = work["entryIds"]
        query = dict(id=work["id"], contentVersion=1, entryIds=[ids[7], ids[3], ids[9]])
        selected = self.post("catalog/select", **query)
        self.assertEqual(query["entryIds"], selected["entryIds"])
        self.assertEqual([merchants[7], merchants[3], merchants[9]], selected["content"]["merchants"])
        for invalid in [[], [ids[0], "fake"], [ids[1]] * 2]:
            self.post("catalog/select", status=400, **dict(query, entryIds=invalid))
        self.post("catalog/select", status=404, **dict(query, contentVersion=2))
        self.post("admin/review", "admin", id=work["id"], entryIds=ids, action="remove", reason="已过期")
        self.post("catalog/select", status=404, **query)
        self.assertEqual([], self.post("catalog")["works"])

    def test_recommendation_only_work_selects_and_delivers_without_merchants(self):
        recommendations = [dict(id="r1", kind="ITEM", name="打抛饭", merchantName="泰岛蛋", reason="锅气足")]
        work = self.publish(merchants=[], recommendations=recommendations)
        self.assertEqual([], work["entryIds"])
        preview = self.post("catalog/select", id=work["id"], contentVersion=1, entryIds=[])
        self.assertEqual([], preview["content"]["merchants"])
        self.assertEqual(recommendations, preview["content"]["recommendations"])
        delivered = self.post(
            "catalog/deliver", id=work["id"], contentVersion=1, entryIds=[],
            confirmToken=preview["confirmToken"],
        )
        self.assertEqual([], delivered["content"]["merchants"])
        self.assertEqual(recommendations, delivered["content"]["recommendations"])

    def test_import_counts_are_per_install_version_independent_and_consistent(self):
        work = self.publish(name="计数清单")
        query = dict(id=work["id"], contentVersion=1, entryIds=work["entryIds"])
        # Preview/select and private files do not send a count; only catalog/import counts.
        self.post("catalog/select", **query)
        self.assertEqual(0, self.post("catalog")["works"][0]["importCount"])
        self.assertEqual(0, self.post("works/mine", self.author)["works"][0]["importCount"])

        first = self.post("catalog/import", workId=work["id"], deviceToken="device-alpha-0001")
        self.assertEqual(1, first["importCount"])
        # Retry / duplicate request on the same install never double counts.
        self.assertEqual(1, self.post("catalog/import", workId=work["id"], deviceToken="device-alpha-0001")["importCount"])
        # Second simulated device contributes one more.
        self.assertEqual(2, self.post("catalog/import", workId=work["id"], deviceToken="device-beta-0002")["importCount"])

        # New content version published: same installs remain counted once, not per version.
        updated = dict(work["content"], name="计数清单", note="第二版说明")
        pending = self.post("works/submit", self.author, id=work["id"], baseVersion=1,
                            entryIds=work["entryIds"], content=dict(updated, merchants=work["content"]["merchants"]))
        live = self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"],
                         action="approve", reviewToken=pending["reviewToken"],
                         reviewedContacts=self.post("admin/works", "admin")["works"][0].get("contactReview", []))
        self.assertEqual(2, live["contentVersion"])
        self.assertEqual(2, live["importCount"])
        self.assertEqual(2, self.post("catalog/import", workId=work["id"], deviceToken="device-alpha-0001")["importCount"])
        self.assertEqual(2, self.post("catalog/import", workId=work["id"], deviceToken="device-beta-0002")["importCount"])

        catalog_work = self.post("catalog")["works"][0]
        self.assertEqual(2, catalog_work["importCount"])
        self.assertEqual(2, self.post("catalog/select", id=work["id"], contentVersion=2,
                                      entryIds=work["entryIds"])["importCount"])
        self.assertEqual(2, self.post("works/mine", self.author)["works"][0]["importCount"])
        self.assertEqual(2, self.post("admin/works", "admin")["works"][0]["importCount"])

        # Unknown works and malformed tokens are rejected without changing counts.
        self.post("catalog/import", status=404, workId="missing-work", deviceToken="device-alpha-0001")
        self.post("catalog/import", status=400, workId=work["id"], deviceToken="")
        self.post("catalog/import", status=400, workId=work["id"], deviceToken="short")
        self.assertEqual(2, self.post("catalog")["works"][0]["importCount"])

    def test_disguised_contacts(self):
        for text in ("加Ｖ abc", "微 信", "1/38/0000/1234", "扫​码进群", "一三八零零零零一二三四", "VX abc"):
            self.post("works/submit", self.author, 400, content=dict(sample(), note=text))
            content = sample()
            content["merchants"][0]["name"] = text
            self.post("works/submit", self.author, 400, content=content)
