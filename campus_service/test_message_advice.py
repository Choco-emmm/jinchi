from test_auth import ServiceFixture
from test_publication import sample


class MessageAdviceTest(ServiceFixture):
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

    def test_public_overview_hides_advice_but_selected_delivery_carries_only_selected_merchants(self):
        content = sample()
        advice = {
            "options": ["NO_MUTE_ALL", "MUTE_ALLOW_ALL", "FOLLOW_MEMBERS"],
            "note": "团长开团时会 @所有人，建议同时关注团长；其他时间免打扰即可。",
        }
        content["merchants"] = [
            dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"], messageAccess=advice),
            dict(name="阿明便当", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["南门"]),
        ]
        work = self.publish(content)
        overview = self.post("catalog")
        self.assertNotIn("messageAccess", str(overview))
        self.assertNotIn("@所有人", str(overview))
        delivery = self.post("catalog/select", id=work["id"], contentVersion=1, entryIds=[work["entryIds"][0]])
        self.assertEqual(advice, delivery["content"]["merchants"][0]["messageAccess"])
        self.assertEqual(1, len(delivery["content"]["merchants"]))
        self.assertNotIn("阿明便当", str(delivery))
        # Legacy content without the optional field remains valid and omitted from delivery.
        legacy = self.publish(dict(sample(), name="旧清单"))
        legacy_delivery = self.post("catalog/select", id=legacy["id"], contentVersion=1, entryIds=legacy["entryIds"])
        self.assertNotIn("messageAccess", legacy_delivery["content"]["merchants"][0])

    def test_invalid_advice_payloads_are_rejected(self):
        invalid = [
            dict(options=["UNKNOWN"], note=""),
            dict(options=["NO_MUTE_ALL", "NO_MUTE_ALL"], note=""),
            dict(options="NO_MUTE_ALL", note=""),
            dict(options=["NO_MUTE_ALL"], note="x" * 501),
            dict(options=["NO_MUTE_ALL"], note="bad\u0007control"),
            dict(options=["NO_MUTE_ALL"], note="", extra="no"),
            "not-an-object",
        ]
        for advice in invalid:
            content = sample()
            content["merchants"][0]["messageAccess"] = advice
            self.post("works/submit", self.alice, 400, content=content)