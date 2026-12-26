from contextlib import closing
import json
import sqlite3
from test_auth import ServiceFixture
from test_publication import sample
from publication import contact_refs


class PrivateShareTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.shop = dict(name="手作面包", supplyMode="ONLINE_BAKERY",
                         contacts=[dict(wechatId="shop_only", phone="13800000000")])
        self.data = dict(installation="a" * 32, merchant=self.shop,
                         senderAppVersion=sample()["senderAppVersion"], schemaVersion=2)

    def create(self, **changes):
        return self.post("shares/private", **dict(self.data, **changes))

    def test_preview_delivery_disable_and_revoke(self):
        issued = self.create()
        self.assertEqual(self.now + 7 * 86400, issued["expires"])
        code = issued["code"]
        self.assertNotIn("shop_only", json.dumps(issued))
        self.assertNotIn(code, json.dumps(self.post("catalog")))
        self.shop["name"] = "修改后的名字"
        preview = self.post("shares/preview", code=code)
        self.assertEqual("手作面包", preview["merchant"]["name"])
        for secret in ["contacts", "shop_only", "13800000000", issued["management"], "installation"]:
            self.assertNotIn(secret, json.dumps(preview))
        self.post("shares/deliver", status=403, code=code, confirmToken=code)
        self.post("shares/revoke", status=403, code=code, management=code)
        other = self.create()
        self.post("shares/deliver", status=403, code=other["code"], confirmToken=preview["confirmToken"])
        delivered = self.post("shares/deliver", code=code, confirmToken=preview["confirmToken"])
        self.assertEqual(self.shop["contacts"], delivered["merchant"]["contacts"])
        pending = self.post("shares/preview", code=code)
        with closing(sqlite3.connect(self.server.database)) as db, db:
            ref = contact_refs(self.shop["contacts"][0])["phone"]
            db.execute("INSERT INTO disabled_contacts VALUES ('phone',?,'','stop','edit',0,0)", (ref,))
        filtered = self.post("shares/deliver", code=code, confirmToken=pending["confirmToken"])
        self.assertEqual([dict(wechatId="shop_only")], filtered["merchant"]["contacts"])
        self.post("shares/revoke", code=code, management=issued["management"])
        self.post("shares/preview", status=410, code=code)
        self.post("shares/deliver", status=410, code=code, confirmToken=pending["confirmToken"])

    def test_channels_are_bounded_and_exclude_group_bindings(self):
        channel = dict(platform="MEITUAN", label="美团", rawTarget="https://example.org/shops/23")
        shop = dict(self.shop, channels=[channel], venueKind="GENERIC")
        code = self.create(merchant=shop)["code"]
        self.assertEqual(self.post("shares/preview", code=code)["merchant"], {
            k: v for k, v in shop.items() if k != "contacts"
        })
        for patch in [dict(platform="WECHAT_GROUP"), dict(rawTarget="https://example.org/?token=1"),
                      dict(rawTarget="javascript:alert(1)"), dict(groupId="private"), dict(label="私人备注")]:
            bad = dict(shop, channels=[dict(channel, **patch)])
            self.post("shares/private", status=400, **dict(self.data, merchant=bad))

    def test_private_projection_rejects_unredacted_rules_and_oversize(self):
        rule = dict(referenceName="参考规则 1", open=["预订"])
        shop = dict(self.shop, groupTemplates=[rule], pickupPoints=["南门"])
        code = self.create(merchant=shop)["code"]
        preview = self.post("shares/preview", code=code)
        self.assertEqual([rule], preview["merchant"]["groupTemplates"])
        for bad in [dict(shop, groupTemplates=[dict(rule, referenceName="真实群名")]),
                    dict(shop, pickupPoints=["a" * 1800] * 20)]:
            self.post("shares/private", status=400, **dict(self.data, merchant=bad))

    def test_limits_and_expiry(self):
        for days in [0, True, 2, 31]:
            self.post("shares/private", status=400, **dict(self.data, days=days))
        for key in ["notes", "groupId", "rawMessage", "order", "apiKey", "groups"]:
            self.post("shares/private", status=400, **dict(self.data, merchant=dict(self.shop, **{key: "secret"})))
        self.post("shares/private", status=400, **dict(self.data, merchant=dict(self.shop, contacts=[dict(qrBase64="x")])))
        issued = self.create(days=1)
        for _ in range(4):
            self.create(days=30)
        self.post("shares/private", status=429, **self.data)
        self.now += 86400
        self.post("shares/preview", status=410, code=issued["code"])
        self.create()
        with closing(sqlite3.connect(self.server.database)) as db, db:
            self.assertIsNone(db.execute("SELECT content FROM private_shares WHERE code=?", (issued["code"],)).fetchone())
