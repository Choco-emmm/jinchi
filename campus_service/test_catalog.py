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
                              name="新版", author="小陈", merchants=[dict(id=work["entryIds"][0], name="饭团")]),
                         rows[0])
        self.assertEqual(5, len(self.post("catalog")["works"]))
        self.assertEqual([], self.post("catalog", school="无")["works"])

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

    def test_disguised_contacts(self):
        for text in ("加Ｖ abc", "微 信", "1/38/0000/1234", "扫​码进群", "一三八零零零零一二三四", "VX abc"):
            self.post("works/submit", self.author, 400, content=dict(sample(), note=text))
            content = sample()
            content["merchants"][0]["name"] = text
            self.post("works/submit", self.author, 400, content=content)
