from test_auth import ServiceFixture
from test_publication import sample


class PublicAuthorTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = "admin"
        self.owner = self.login("alice@example.org")
        self.token = self.owner["token"]

    def publish(self, name, token=None):
        work = self.post("works/submit", token or self.token, content=dict(sample(), name=name, author="同名"))
        return self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"], action="approve")

    def test_only_public_works_and_explicit_profile_are_readable(self):
        a = self.publish("第一份")
        self.now += 60
        b = self.publish("第二份")
        self.publish("不是我的", self.login("other@example.org")["token"])
        draft = self.post("works/submit", self.token, content=dict(sample(), name="未审核"))
        self.post("catalog/author", workId=draft["id"], status=404)
        self.post("auth/rename", self.token, nickname="常吃早饭的同学")
        self.post("auth/profile", self.token, bio="热爱早餐", school="小城大学", campus="西区")
        for device in ("device-aaa", "device-aaa", "device-bbb"):
            self.post("catalog/import", workId=b["id"], deviceToken=device)
        page = self.post("catalog/author", workId=a["id"], scopeVersion=2)
        self.assertEqual(["第二份", "第一份"], [w["name"] for w in page["works"]])
        self.assertEqual(2, page["works"][0]["importCount"])
        self.assertEqual(dict(nickname="常吃早饭的同学", bio="热爱早餐", school="小城大学", campus="西区"), page["profile"])
        for secret in ("device-", "alice@", self.owner["id"], self.token, "未审核", "不是我的", "feedback"):
            self.assertNotIn(secret, str(page))
        self.post("admin/review", "admin", id=a["id"], entryIds=a["entryIds"], action="remove", reason="下架")
        self.post("catalog/author", workId=a["id"], status=404)
        self.assertEqual([b["id"]], [w["id"] for w in self.post("catalog/author", workId=b["id"])["works"]])

    def test_no_inferred_profile_and_no_private_fields(self):
        source = self.publish("常吃")
        self.assertEqual({"nickname"}, self.post("catalog/author", workId=source["id"])["profile"].keys())
        self.post("auth/profile", status=401)
        self.post("auth/profile", self.token, bio="13900000001", school="", campus="", status=400)
        self.post("auth/profile", self.token, bio="说明", school="", campus="", tokenId="秘密", status=400)
        self.assertEqual({}, self.post("auth/profile", self.token))
