from test_auth import ServiceFixture
from test_publication import sample


class DerivedPublicationTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = self.admin = "admin-only"
        self.alice = self.login("alice@example.org")["token"]

    def publish(self, content):
        submitted = self.post("works/submit", self.alice, content=content)
        admin = next(w for w in self.post("admin/works", self.admin)["works"] if w["id"] == submitted["id"])
        return self.post(
            "admin/review", self.admin, id=submitted["id"], entryIds=submitted["entryIds"],
            action="approve", reviewedContacts=admin.get("contactReview", []),
            reviewToken=admin["reviewToken"],
        )

    def test_derived_work_keeps_public_origin_without_exposing_entry_sources_or_contacts(self):
        original_content = sample()
        original_content["merchants"] = [
            dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"],
                 contacts=[dict(wechatId="laozhang_secret", joinInstructions="备注东区")]),
            dict(name="阿明便当", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["南门"]),
        ]
        original = self.publish(original_content)

        derived_content = dict(
            original_content,
            name="我的东区清单",
            author="小周",
            derivedFrom=dict(workId=original["id"], version=1, author="小林", name="午餐"),
            merchants=[
                dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"]),
                dict(name="新店", supplyMode="DELIVERY", pickupPoints=["东门"]),
            ],
            entrySources=[original["entryIds"][0], ""],
        )
        derived = self.publish(derived_content)
        self.assertEqual("published", derived["status"])
        self.assertEqual("小周", derived["content"]["author"])
        self.assertNotEqual(original["entryIds"], derived["entryIds"])

        catalog = self.post("catalog")["works"]
        by_id = {work["id"]: work for work in catalog}
        self.assertEqual(
            dict(workId=original["id"], version=1, author="小林", name="午餐"),
            by_id[derived["id"]]["derivedFrom"],
        )
        self.assertNotIn("derivedFrom", by_id[original["id"]])
        self.assertNotEqual(original["entryIds"][0], derived["entryIds"][0])
        self.assertEqual(
            [original["entryIds"][0], ""],
            [e for e in self.post("admin/works", self.admin)["works"]
             if e["id"] == derived["id"]][0]["content"]["entrySources"],
        )
        selected = self.post(
            "catalog/select", id=derived["id"], contentVersion=1, entryIds=derived["entryIds"],
        )
        self.assertEqual(
            dict(workId=original["id"], version=1, author="小林", name="午餐"),
            selected["content"]["derivedFrom"],
        )
        self.assertNotIn("entrySources", selected["content"])
        self.assertNotIn("laozhang_secret", str(catalog))
        self.assertNotIn("laozhang_secret", str(selected))
        # Original stays unchanged with its two original merchants.
        self.assertEqual(["老张轻食", "阿明便当"],
                         [m["name"] for m in by_id[original["id"]]["merchants"]])

    def test_invalid_derived_metadata_is_rejected(self):
        content = sample()
        content["derivedFrom"] = dict(workId="x", version=1, author="作者", name="原清单")
        for sources in ([], ["a", "b"]):
            self.post("works/submit", self.alice, 400, content=dict(content, entrySources=sources))
        for origin in (
            dict(workId="x", version=0, author="作者", name="原清单"),
            dict(workId="x", version=1, author="作者"),
            dict(workId="x", version=1, author="作者", name="原清单", extra="no"),
            dict(workId="", version=1, author="作者", name="原清单"),
        ):
            self.post("works/submit", self.alice, 400, content=dict(sample(), derivedFrom=origin))
        self.assertEqual([], self.post("works/mine", self.alice)["works"])