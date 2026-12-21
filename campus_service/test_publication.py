import test_auth


def sample():
    return dict(school="示例大学", campus="北区", name="午餐", author="小林", note="周一",
                senderAppVersion=dict(code=20, name="1.2"), schemaVersion=2,
                merchants=[dict(name="饭团", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"])])


class PublicationTest(test_auth.ServiceFixture):
    def test_private_submission_restores_on_other_device(self):
        alice = self.login("alice@example.org")["token"]
        bob = self.login("bob@example.org")["token"]
        self.post("works/submit", status=401, content=sample())
        first = self.post("works/submit", alice, content=sample())
        self.assertEqual("pending", first["status"])
        self.assertEqual(sample(), first["content"])
        self.assertEqual([], self.post("works/mine", bob)["works"])
        self.now += 61
        second = self.login("alice@example.org")["token"]
        self.assertEqual([first], self.post("works/mine", second)["works"])

    def test_moderation(self):
        alice = self.login("a@example.org")["token"]
        bob = self.login("b@example.org")["token"]
        first = self.post("works/submit", alice, content=sample())
        key = first["id"]
        entries = first["entryIds"]
        admin = "admin-only"
        self.post("admin/works", admin, 403)
        self.server.admin_token = admin
        self.post("admin/works", alice, 403)
        self.assertEqual([first], self.post("admin/works", admin)["works"])
        self.post("admin/review", bob, 403, id=key, entryIds=entries, action="approve")
        self.post("admin/review", admin, 400, id=key, entryIds=entries, action="return")
        self.post("admin/review", admin, id=key, entryIds=entries, action="return", reason="请改名")
        self.assertEqual("请改名", self.post("works/mine", alice)["works"][0]["reason"])
        self.post("works/submit", bob, 404, id=key, content=sample())
        fixed = dict(sample(), name="新午餐")
        second = self.post("works/submit", alice, id=key, content=fixed)
        self.post("admin/review", admin, 409, id=key, entryIds=entries, action="approve")
        entries = second["entryIds"]
        self.post("works/submit", alice, 409, id=key, content=fixed)
        live = self.post("admin/review", admin, id=key, entryIds=entries, action="approve")
        self.assertEqual(("published", 1, fixed), (live["status"], live["contentVersion"], live["content"]))
        self.assertEqual(1, len(live["entryIds"]))
        removed = self.post("admin/review", admin, id=key, entryIds=entries, action="remove", reason="不再供应")
        self.assertEqual("removed", removed["status"])
        self.post("admin/review", admin, 409, id=key, entryIds=entries, action="approve")

    def test_no_contacts_or_private_fields(self):
        token = self.login("a@example.org")["token"]
        for extra in [dict(channels=[]), dict(contacts=["微信"]), dict(privateNote="secret"),
                      dict(groupTemplates=[dict(referenceName="店", binding="secret")]),
                      dict(name="电话 138-0000-0000"), dict(pickupPoints=["wx: ai123"]) ]:
            content = sample()
            content["merchants"][0].update(extra)
            self.post("works/submit", token, 400, content=content)
        self.assertEqual([], self.post("works/mine", token)["works"])
