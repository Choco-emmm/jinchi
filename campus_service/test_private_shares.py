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

    def test_creator_appeals_without_reporter_details_and_old_tokens_are_checked(self):
        self.server.admin_token = "admin"
        issued = self.create()
        code = issued["code"]
        key = dict(code=code, management=issued["management"])
        def preview():
            return self.post("shares/preview", code=code)["confirmToken"]
        def report():
            self.post("shares/report", code=code, message="private reporter note")
            return self.post("admin/share-reports", "admin")["reports"][0]
        def review(row, action, **extra):
            self.post("admin/share-reports/review", "admin", id=row["id"], state=row["state"],
                      reason="merchant request", action=action, **extra)
        receipt = self.post("shares/deliver", code=code, confirmToken=preview())["checks"]["0"]
        self.assertEqual([], self.post("shares/notices", receipts=receipt)["notices"])
        token = preview()
        row = report()
        self.post("admin/share-reports", status=403)
        phone = next(item for item in row["contacts"] if item["field"] == "phone")
        review(row, "disable", field="phone", ref=phone["ref"])
        delivered = self.post("shares/deliver", code=code, confirmToken=token)
        self.assertEqual(["phone"], [r["field"] for r in self.post("shares/notices", receipts=receipt)["notices"]])
        self.assertEqual([dict(wechatId="shop_only")], delivered["merchant"]["contacts"])
        self.post("shares/decisions", code=code, management=code, status=403)
        decision = self.post("shares/decisions", **key)["decisions"][0]
        self.assertNotIn("reporter", json.dumps(decision))
        self.assertEqual("merchant request", decision["reason"])
        self.post("shares/appeal", **key, id=row["id"], message="please check")
        self.assertNotIn("phone", self.post("shares/deliver", code=code, confirmToken=preview())["merchant"]["contacts"][0])
        review(self.post("admin/share-reports", "admin")["reports"][0], "restored")
        self.assertIn("phone", self.post("shares/deliver", code=code, confirmToken=preview())["merchant"]["contacts"][0])
        token = preview()
        row = report()
        review(row, "block")
        self.post("shares/appeal", **key, id=row["id"], message="please check")
        self.post("shares/overview", code=code, status=410)
        self.post("shares/deliver", code=code, confirmToken=token, status=410)
        self.post("shares/preview", code=code, status=410)
        review(self.post("admin/share-reports", "admin")["reports"][0], "upheld")
        self.post("shares/preview", code=code, status=410)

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

    def test_item_only_has_no_merchant_payload_and_expires(self):
        params = {k: v for k, v in self.data.items() if k != "merchant"}
        dish = dict(kind="DISH", name="泰式打抛饭", school="广工", campus="大学城",
                    canteen="三饭", floor="二楼", stall="泰岛蛋", priceCents=1200)
        stall = dict(kind="STALL", name="泰岛蛋", canteen="三饭", floor="二楼", stall="泰岛蛋")
        bagel = dict(kind="BAKERY", name="黑芝麻贝果", merchant="烘焙店", art="food_b03_bagel_plain")
        for extra in [dict(review="私人评价"), dict(contacts=[]), dict(image="private"), dict(order="x"),
                      dict(priceCents=True), dict(priceCents=-1), dict(reason="data:image/png;base64,abc")]:
            self.post("shares/private", **params, items=[dict(dish, **extra)], status=400)
        self.post("shares/private", **params, items=[dish, dish], status=400)
        self.post("shares/private", **params, items=[dish], merchant=self.shop, status=400)
        for items in [[dish], [stall], [bagel, dict(bagel, name="牛角包")]]:
            issued = self.post("shares/private", **params, items=items, days=1)
            preview = self.post("shares/preview", code=issued["code"])
            self.assertEqual(items, preview["items"])
            self.assertNotIn("merchant", preview)
            self.assertNotIn("management", preview)
            self.assertEqual(preview, self.post("shares/deliver", code=issued["code"]))
            self.now += 86400
            self.post("shares/deliver", code=issued["code"], status=410)

    def test_food_share_keeps_group_buy_info(self):
        params = {k: v for k, v in self.data.items() if k != "merchant"}
        dish = dict(kind="DISH", name="海盐卷", merchant="Jingle Bells",
                    groupBuyInfo="线上团购 · 正在接单 · 截单 12月31日 20:00")
        issued = self.post("shares/private", **params, items=[dish], days=1)
        preview = self.post("shares/preview", code=issued["code"])
        self.assertIn("截单 12月31日 20:00", preview["items"][0]["groupBuyInfo"])
        self.post("shares/private", **params, status=400,
                  items=[dict(dish, groupBuyInfo="加微信 13800000000")], days=1)

    def test_closed_activity_remains_available_without_chat_or_order_data(self):
        args = {k: v for k, v in self.data.items() if k != "merchant"}
        activity = dict(merchant="早餐铺", mode="CAMPUS_GROUP_MEAL", mealDay=20001, slot="BREAKFAST",
                        cutoff=(self.now + 300) * 1000, closed=False, points=["三饭"], summary="有豆浆")
        for patch in [dict(rawMessage="群原文"), dict(sender="骑手"), dict(groupName="私群"),
                      dict(actualPickupPointId="x"), dict(orderId="x"), dict(slot="UNKNOWN"),
                      dict(summary="@所有人"), dict(closed="false")]:
            self.post("shares/private", **args, activity=dict(activity, **patch), status=400)
        issued = self.post("shares/private", **args, activity=activity, days=1)
        self.now += 1200
        preview = self.post("shares/preview", code=issued["code"])
        self.assertEqual(activity, preview["activity"])
        self.assertLess(preview["created"], self.now)
        self.assertEqual(preview, self.post("shares/deliver", code=issued["code"]))
        self.now += 86400
        self.post("shares/preview", code=issued["code"], status=410)

    def test_web_overview_is_read_only_and_cannot_disclose_private_details(self):
        issued = self.create(merchant=dict(self.shop, pickupPoints=["秘密点"],
                             groupTemplates=[dict(referenceName="参考规则 1", open=["特殊暗号"])]))
        code = issued["code"]
        view = self.post("shares/overview", code=code)
        self.assertEqual(dict(private=True, expires=issued["expires"],
                              entries=[dict(name=self.shop["name"], location="")]), view)
        with closing(sqlite3.connect(self.server.database)) as db:
            self.assertEqual(0, db.execute("SELECT COUNT(*) FROM private_confirmations").fetchone()[0])
        self.post("shares/revoke", code=code, management=issued["management"])
        self.post("shares/overview", code=code, status=410)
        issued = self.create(days=1)
        self.now += 86401
        self.post("shares/overview", code=issued["code"], status=410)

    def test_legacy_private_shop_only_delivers_shareable_fields(self):
        code = self.create()["code"]
        with closing(sqlite3.connect(self.server.database)) as db, db:
            old = dict(merchant=dict(self.shop, groups=["私人甲", "私人乙"], groupId="local"),
                       senderAppVersion=sample()["senderAppVersion"], schemaVersion=2)
            db.execute("UPDATE private_shares SET content=? WHERE code=?", (json.dumps(old), code))
        preview = self.post("shares/preview", code=code)
        self.assertNotIn("groups", preview["merchant"])
        delivered = self.post("shares/deliver", code=code, confirmToken=preview["confirmToken"])
        self.assertEqual(self.shop, delivered["merchant"])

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
