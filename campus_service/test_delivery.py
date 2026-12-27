from contextlib import closing
import json
import sqlite3

from test_auth import ServiceFixture
from test_publication import sample


class DeliveryTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = "admin"
        self.alice = self.login("alice@example.org")["token"]
        self.bob = self.login("bob@example.org")["token"]

    def publish(self, token, content):
        submitted = self.post("works/submit", token, content=content)
        admin_work = next(w for w in self.post("admin/works", "admin")["works"] if w["id"] == submitted["id"])
        return self.post(
            "admin/review", "admin", id=submitted["id"], entryIds=submitted["entryIds"],
            action="approve", reviewedContacts=admin_work.get("contactReview", []),
            reviewToken=admin_work["reviewToken"],
        )

    def content(self, name="北区合集", merchants=None, author="小林"):
        value = sample()
        value["name"] = name
        value["author"] = author
        if merchants is not None:
            value["merchants"] = merchants
        return value

    def preview(self, work, ids=None, version=None):
        return self.post(
            "catalog/select", id=work["id"], contentVersion=version or work["contentVersion"],
            entryIds=ids or work["entryIds"],
        )

    def deliver(self, work, preview, version=None):
        return self.post(
            "catalog/deliver", id=work["id"], contentVersion=version or work["contentVersion"],
            entryIds=preview["entryIds"], confirmToken=preview["confirmToken"],
        )

    def test_android_merchant_projection_round_trips_through_submission_and_revision(self):
        # RulePackCatalog + forReview: venueKind is present even for group meals.
        # Android omits empty/default fields (including channels and qrBase64).
        shop = dict(name="饭团", supplyMode="CAMPUS_GROUP_MEAL", venueKind="GENERIC",
                    aliases=["饭团铺"], canteen="三饭", floor="二楼", stall="一号档口",
                    ruleNote="十点截单", publicIntro="现做饭团", pickupPoints=["北门"],
                    bookingWindowRules=[dict(id="r0", slot="LUNCH", repeat="WEEKLY", weekDays=[1, 3],
                                             openMinuteOfDay=540, cutoffMinuteOfDay=600, pickupMinuteOfDay=720)],
                    groupTemplates=[dict(referenceName="参考规则 1", triggerAtAll=True,
                                         triggerAttachments=["IMAGE", "LINK", "MINI_PROGRAM"],
                                         triggerKeywords=["上新"], open=["开团"], stop=["截单"], block=["休息"])],
                    messageAccess=dict(options=["MUTE_ALLOW_ME"], note="留意公告"),
                    recommendedDish=dict(name="紫米饭团", price="8 元", location="二楼",
                                         mealPeriods=["LUNCH"], reason="现做"),
                    contacts=[dict(wechatId="shop001", phone="13800001111", joinInstructions="备注校区")])
        content = dict(self.content(merchants=[shop]), themes=["午餐"],
                       cover=dict(kind="ILLUSTRATION", illustration="rice"),
                       recommendations=[dict(id="item1", name="豆花", merchantName="饭团",
                                             placeName="三饭", priceText="3 元", reason="少糖",
                                             coverIllustration="rice")])
        work = self.publish(self.alice, content)
        self.assertEqual(content, work["content"])
        preview = self.preview(work)
        self.assertNotIn("contacts", preview["content"]["merchants"][0])
        self.assertEqual(shop, self.deliver(work, preview)["content"]["merchants"][0])
        shop["bookingWindowRules"][0]["cutoffMinuteOfDay"] = 630
        revised = self.post("works/submit", self.alice, id=work["id"], baseVersion=1,
                            entryIds=work["entryIds"], content=content)
        self.assertEqual(2, revised["contentVersion"])
        self.assertEqual(content, revised["content"])

    def test_legacy_groups_never_leave_a_work(self):
        content = self.content()
        content["merchants"][0].update(groups=["私人甲", "私人乙"], entryKind="PLACE",
                                       placeKind="STALL", placeId="私人档口", parentCanteenId="私人食堂")
        work = self.publish(self.alice, content)
        self.assertEqual("北区合集", work["content"]["name"])
        self.assertNotIn("groups", work["content"]["merchants"][0])

        # Simulate rows saved by an older server, including the author copy.
        with closing(sqlite3.connect(self.server.database)) as db, db:
            db.execute("UPDATE works SET content=? WHERE id=?", (json.dumps(content), work["id"]))
            db.execute("UPDATE releases SET content=? WHERE work_id=?", (json.dumps(content), work["id"]))
        preview = self.preview(work)
        for response in (self.post("works/mine", self.alice), self.post("admin/works", "admin"),
                         self.post("works/version", self.alice, id=work["id"], version=1),
                         self.post("catalog"), preview, self.deliver(work, preview)):
            self.assertNotIn("私人", str(response))
            self.assertNotIn("groups", str(response))
        content["merchants"][0]["ruleNote"] = "改为十点截单"
        revised = self.post("works/submit", self.alice, id=work["id"], baseVersion=1,
                            entryIds=work["entryIds"], content=content)
        self.assertEqual(2, revised["contentVersion"])
        self.assertNotIn("groups", revised["content"]["merchants"][0])

    def report_and_disable(self, work, entry_id, field, value):
        report = self.post(
            "reports/submit", workId=work["id"], entryId=entry_id, kind="stop_sharing",
            source="web", targetField=field, reporterName="商家老板", reporterContact="13900009999",
            claim="要求停止分享该联系方式", evidence="权属证明",
        )
        admin_report = next(
            r for r in self.post("admin/reports", "admin", workId=work["id"])["reports"] if r["id"] == report["id"]
        )
        match = next(c for c in admin_report["merchantContacts"] if c.get(field) == value)
        ref = match["refs"][field]
        verified = self.post(
            "admin/reports/review", "admin", id=report["id"],
            reviewToken=admin_report["reviewToken"], action="verify_disable",
            reason="已核实停止分享请求", nextStep="作者可修改或申请复核",
            verifiedContacts=[dict(index=match["index"], field=field, ref=ref)],
        )
        self.assertEqual("disabled", verified["status"])
        return report, ref

    def test_preview_contact_revision_is_scoped_and_tracks_disabled_fields(self):
        shop = dict(name="甲店", supplyMode="DELIVERY", contacts=[dict(phone="13800001111")])
        work = self.publish(self.alice, self.content(merchants=[
            shop, dict(shop, name="乙店"), dict(name="丙店", supplyMode="DELIVERY"),
        ]))
        a, b, c = work["entryIds"]
        preview = self.preview(work, [a, c])
        self.assertNotIn("13800001111", str(preview))
        states = preview["contactStates"]
        self.assertEqual({a, c}, set(states))
        self.assertEqual("available", states[a]["status"])
        self.assertEqual("removed", states[c]["status"])
        self.assertNotEqual(states[a], self.preview(work, [b])["contactStates"][b])
        self.assertEqual(states, self.deliver(work, preview)["contactStates"])
        self.report_and_disable(work, a, "phone", "13800001111")
        stopped = self.preview(work, [a])["contactStates"][a]
        self.assertEqual("disabled", stopped["status"])
        self.assertNotEqual(states[a]["revision"], stopped["revision"])
        self.assertEqual(stopped, self.deliver(work, preview)["contactStates"][a])

    def test_contact_revision_survives_rule_update_but_changes_for_new_number_and_removal(self):
        shop = dict(name="甲店", supplyMode="DELIVERY", contacts=[dict(phone="13800001111")])
        work = self.publish(self.alice, self.content(merchants=[shop]))
        entry = work["entryIds"][0]
        first = self.preview(work)["contactStates"][entry]

        def revise(base, merchant):
            self.post("works/submit", self.alice, id=work["id"], baseVersion=base,
                      entryIds=[entry], content=self.content(merchants=[merchant]))
            review = next(w for w in self.post("admin/works", "admin")["works"] if w["id"] == work["id"])
            if review["status"] == "pending":
                self.post("admin/review", "admin", id=work["id"], entryIds=[entry], action="approve",
                          reviewToken=review["reviewToken"], reviewedContacts=review.get("contactReview", []))
            return self.preview(work, version=base + 1)

        updated = revise(1, dict(shop, bookingWindowRules=[dict(id="r0", slot="LUNCH", cutoffMinuteOfDay=600)]))
        self.assertEqual(first, updated["contactStates"][entry])
        self.assertNotIn("13800001111", str(updated))
        confirmed = self.deliver(work, updated, version=2)["content"]["merchants"][0]
        self.assertEqual(shop["contacts"], confirmed["contacts"])
        self.assertEqual(600, confirmed["bookingWindowRules"][0]["cutoffMinuteOfDay"])
        changed = revise(2, dict(shop, contacts=[dict(phone="13800002222")]))
        self.assertNotIn("13800002222", str(changed))
        self.assertNotEqual(first, changed["contactStates"][entry])
        delivered = self.deliver(work, changed, version=3)
        self.assertEqual([dict(phone="13800002222")], delivered["content"]["merchants"][0]["contacts"])
        removed = revise(3, dict(shop, contacts=[]))
        self.assertEqual("removed", removed["contactStates"][entry]["status"])
        self.assertNotIn("contacts", self.deliver(work, removed, version=4)["content"]["merchants"][0])

    def test_mixed_private_batch_scopes_and_checks_public_edition(self):
        work = self.publish(self.alice, self.content())
        ref = dict(workId=work["id"], entryId=work["entryIds"][0])
        entry = dict(merchant=dict(name="面包房", supplyMode="ONLINE_BAKERY", contacts=[dict(wechatId="shop123")]))
        issued = self.post("shares/private", installation="d"*32, schemaVersion=2,
                           senderAppVersion=sample()["senderAppVersion"],
                           entries=[entry, dict(original=ref, includeContacts=True)])
        preview = self.post("shares/preview", code=issued["code"])
        self.assertNotIn("shop123", str(preview))
        self.assertEqual(work["content"]["author"], preview["entries"][1]["origin"]["author"])
        params = dict(code=issued["code"], confirmToken=preview["confirmToken"], versions=[0, 1])
        self.post("shares/deliver", status=400, indices=[0, 0], **params)
        self.post("shares/deliver", status=403, indices=[0], **dict(params, versions=[0, 2]))
        delivered = self.post("shares/deliver", indices=[0], **params)
        self.assertEqual([dict(entry, index=0)], delivered["entries"])
        updated = dict(work["content"], merchants=[
            dict(work["content"]["merchants"][0], ruleNote="新规则")
        ] + work["content"]["merchants"][1:])
        self.post("works/submit", self.alice, id=work["id"], baseVersion=1, entryIds=work["entryIds"], content=updated)
        self.post("shares/deliver", status=409, indices=[1], **params)
        self.post("shares/deliver", indices=[0], **params)
        self.post("shares/revoke", code=issued["code"], management=issued["management"])
        self.post("shares/deliver", status=410, indices=[0], **params)

    def test_selection_scope_does_not_expand_with_new_shops(self):
        merchants = [dict(name=name, supplyMode="ONLINE_BAKERY") for name in ["甲店", "乙店", "丙店"]]
        work = self.publish(self.alice, self.content(merchants=merchants))
        ids = work["entryIds"]
        catalog = self.post("catalog")["works"][0]
        self.assertEqual(ids, [item["id"] for item in catalog["items"]])
        base = dict(id=work["id"], contentVersion=1)
        whole = self.post("shares/selection", **base, whole=True, entryIds=[])
        selected = self.post("shares/selection", **base, whole=False, entryIds=ids[:2])
        self.assertEqual(selected, self.post("shares/selection", **base, whole=False, entryIds=ids[:2][::-1]))
        self.post("shares/selection", status=400, **base, whole=False, entryIds=[])
        self.post("shares/selection", status=400, **base, whole=True, entryIds=ids)
        self.assertEqual(ids[:2], self.post("shares/resolve", **selected)["entryIds"])
        self.assertEqual(ids, self.post("shares/resolve", **whole)["entryIds"])
        updated = self.post("works/submit", self.alice, id=work["id"], baseVersion=1,
                            entryIds=ids + [None], content=dict(work["content"], merchants=merchants + [
                                dict(name="新店", supplyMode="ONLINE_BAKERY")]))
        self.assertEqual(updated["entryIds"], self.post("shares/resolve", **whole)["entryIds"])
        self.assertEqual(ids[:2], self.post("shares/resolve", **selected)["entryIds"])
        self.post("shares/selection", status=409, **base, whole=True, entryIds=[])

    def test_public_browser_does_not_include_contacts_or_recognition_rules(self):
        work = self.publish(self.alice, self.content(merchants=[dict(name="早点", supplyMode="CAMPUS_GROUP_MEAL",
            publicIntro="南门取餐", ruleNote="识别暗号", contacts=[dict(wechatId="boss123")],
            recommendedDish=dict(name="豆浆", reason="现磨"))]))
        code = self.post("shares/public", id=work["id"], contentVersion=1, entryId=work["entryIds"][0])
        result = self.post("shares/overview", **code)
        self.assertEqual("现磨", result["entries"][0]["reason"])
        self.assertEqual("南门取餐", result["entries"][0]["intro"])
        for secret in ["boss123", "识别暗号", "contacts", "confirmToken", "ruleNote"]:
            self.assertNotIn(secret, str(result))
        self.assertEqual(0, self.post("catalog")["works"][0]["importCount"])
        self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"], action="remove", reason="下架")
        self.post("shares/overview", **code, status=404)

    def test_import_count_is_per_forward_per_installation_and_scoped_to_delivery(self):
        work = self.publish(self.alice, self.content())
        entry = work["entryIds"][0]
        request = dict(id=work["id"], contentVersion=1, entryId=entry)
        a, b = [self.post("shares/public", installation=k*32, **request) for k in "ab"]
        def count(row):
            result = self.post("shares/count", code=row["code"], management=row["management"])
            self.assertEqual({"importCount"}, set(result))
            return result["importCount"]
        def delivery(row):
            scope = dict(id=work["id"], contentVersion=1, entryIds=[entry])
            token = self.post("catalog/select", shareCode=row["code"], **scope)["confirmToken"]
            self.post("shares/import", receipt=token, deviceToken="device-1", status=403)
            return self.post("catalog/deliver", confirmToken=token, **scope)["importReceipt"]
        receipt = delivery(a)
        self.assertEqual(0, count(a))
        self.post("shares/count", code=a["code"], management=b["management"], status=403)
        for token in (receipt, receipt, delivery(a), delivery(b)):
            self.post("shares/import", receipt=token, deviceToken="device-1")
        self.post("shares/import", receipt=receipt, deviceToken="device-2", status=403)
        self.assertEqual(1, count(a))
        self.assertEqual(1, count(b))
        self.post("shares/import", receipt=delivery(a), deviceToken="device-2")
        self.assertEqual(2, count(a))
        self.assertEqual(2, self.post("catalog/import", workId=work["id"], deviceToken="device-1")["importCount"])
        private = self.post("shares/private", installation="c"*32, entries=[dict(
            original=dict(workId=work["id"], entryId=entry), includeContacts=False)],
            schemaVersion=2, senderAppVersion=sample()["senderAppVersion"])
        preview = self.post("shares/preview", code=private["code"])
        delivered = self.post("shares/deliver", code=private["code"], indices=[0], versions=[1],
                              confirmToken=preview["confirmToken"])
        self.post("shares/import", receipt=delivered["importReceipt"], deviceToken="device-3")
        self.assertEqual(1, count(private))
        self.assertEqual(2, self.post("catalog/import", workId=work["id"], deviceToken="device-1")["importCount"])

    def test_forward_revocation_is_scoped_and_blocks_pending_delivery(self):
        work = self.publish(self.alice, self.content())
        entry = work["entryIds"][0]
        request = dict(id=work["id"], contentVersion=1, entryId=entry)
        original = self.post("shares/public", **request)
        a = self.post("shares/public", installation="a"*32, **request)
        b = self.post("shares/public", installation="b"*32, **request)
        self.assertNotEqual(a["code"], b["code"])
        self.assertNotIn("management", self.post("shares/overview", code=a["code"]))
        select = dict(id=work["id"], contentVersion=1, entryIds=[entry])
        token = self.post("catalog/select", shareCode=a["code"], **select)["confirmToken"]
        self.post("shares/revoke", code=a["code"], management=b["management"], status=403)
        self.post("shares/revoke", code=a["code"], management=a["management"])
        self.post("catalog/deliver", confirmToken=token, **select, status=404)
        self.post("shares/overview", code=a["code"], status=404)
        self.post("shares/resolve", code=a["code"], status=404)
        self.assertEqual(request, self.post("shares/resolve", code=b["code"]))
        self.assertEqual(request, self.post("shares/resolve", **original))

    def test_public_shop_code_follows_only_the_original_entry(self):
        work = self.publish(self.alice, self.content())
        entry = work["entryIds"][0]
        request = dict(id=work["id"], contentVersion=1, entryId=entry)
        issued = self.post("shares/public", **request)
        self.assertEqual({"code"}, set(issued))
        self.assertEqual(issued, self.post("shares/public", **request))
        self.assertEqual({"id": work["id"], "entryId": entry, "contentVersion": 1},
                         self.post("shares/resolve", **issued))
        self.post("shares/public", status=400, **request, contacts=["not allowed"])
        self.post("shares/public", status=404, **dict(request, entryId="absent"))
        self.post("shares/resolve", status=404, code="P" + "a" * 22)
        self.post("shares/resolve", status=400, code="")
        self.post("shares/resolve", status=400, **issued, extra="private")
        self.post("catalog/deliver", status=403, id=work["id"], contentVersion=1,
                  entryIds=[entry], confirmToken=issued["code"])
        updated = dict(work["content"], merchants=[
            dict(work["content"]["merchants"][0], ruleNote="新规则")
        ] + work["content"]["merchants"][1:])
        self.post("works/submit", self.alice, id=work["id"], baseVersion=1,
                  entryIds=work["entryIds"], content=updated)
        self.assertEqual(2, self.post("shares/resolve", **issued)["contentVersion"])
        self.post("shares/public", status=409, **request)
        self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"],
                  action="remove", reason="下架")
        self.post("shares/resolve", status=404, **issued)

    def test_recreated_shop_with_same_name_cannot_inherit_code(self):
        work = self.publish(self.alice, self.content())
        issued = self.post("shares/public", id=work["id"], contentVersion=1,
                           entryId=work["entryIds"][0])
        revised = self.post("works/submit", self.alice, id=work["id"], baseVersion=1,
                            entryIds=[None] + work["entryIds"][1:], content=work["content"])
        self.assertNotEqual(revised["entryIds"][0], work["entryIds"][0])
        retry = self.post("works/submit", self.alice, id=work["id"], baseVersion=1,
                          entryIds=[None] + work["entryIds"][1:], content=work["content"])
        self.assertEqual(retry["entryIds"], revised["entryIds"])
        self.post("shares/resolve", status=404, **issued)

    def test_preview_and_unconfirmed_requests_never_return_contacts(self):
        merchants = [
            dict(
                name=f"午餐{i}", supplyMode="DELIVERY",
                contacts=[dict(wechatId=f"wx_secret_{i}", phone=f"1380000{i:04d}")],
            ) for i in range(20)
        ]
        work = self.publish(self.alice, self.content(merchants=merchants))
        chosen = [work["entryIds"][7], work["entryIds"][3], work["entryIds"][9]]

        overview = self.post("catalog")
        self.assertNotIn("wx_secret_", str(overview))
        self.assertNotIn("1380000", str(overview))
        self.assertEqual(20, overview["works"][0]["contactMerchantCount"])

        preview = self.preview(work, chosen)
        self.assertEqual(chosen, preview["entryIds"])
        self.assertTrue(preview["confirmToken"])
        for raw in ("wx_secret_", "1380000", '"contacts"'):
            self.assertNotIn(raw, str(preview))
        self.assertFalse(any(m.get("contacts") for m in preview["content"]["merchants"]))

        payload = dict(id=work["id"], contentVersion=1, entryIds=chosen, confirmToken=preview["confirmToken"])
        self.post("catalog/deliver", status=400, id=work["id"], contentVersion=1, entryIds=chosen)
        self.post("catalog/deliver", status=400, id=work["id"], contentVersion=1, entryIds=chosen, confirmToken="")
        self.post("catalog/deliver", status=403, **dict(payload, confirmToken="not-issued"))
        self.post("catalog/deliver", status=403, **dict(payload, entryIds=[chosen[0], chosen[1]]))
        self.post("catalog/deliver", status=400, **dict(payload, entryIds=[chosen[0], chosen[0]]))
        self.post("catalog/deliver", status=403, **dict(payload, contentVersion=2))
        self.post("catalog/deliver", status=400, **dict(payload, extra=True))
        self.assertEqual(0, self.post("catalog")["works"][0]["importCount"])

        first = self.deliver(work, preview)
        self.assertEqual(chosen, first["entryIds"])
        self.assertEqual(["午餐7", "午餐3", "午餐9"], [m["name"] for m in first["content"]["merchants"]])
        self.assertEqual("wx_secret_7", first["content"]["merchants"][0]["contacts"][0]["wechatId"])
        self.assertNotIn("wx_secret_0", str(first))
        self.assertNotIn("wx_secret_19", str(first))
        self.assertEqual(first, self.deliver(work, preview))
        self.assertEqual(0, self.post("catalog")["works"][0]["importCount"])

        fast = self.preview(work, [work["entryIds"][0]])
        self.now += 1801
        self.post("catalog/deliver", status=403, id=work["id"], contentVersion=1,
                  entryIds=[work["entryIds"][0]], confirmToken=fast["confirmToken"])
        self.post("catalog/select", status=404, id=work["id"], contentVersion=2, entryIds=work["entryIds"])

        fresh = self.preview(work, [work["entryIds"][0]])
        updated_content = dict(work["content"], merchants=[
            dict(work["content"]["merchants"][0], ruleNote="改规则")
        ] + work["content"]["merchants"][1:])
        revised = self.post(
            "works/submit", self.alice, id=work["id"], baseVersion=1,
            entryIds=work["entryIds"], content=updated_content,
        )
        self.assertEqual(2, revised["contentVersion"])
        self.assertEqual("published", revised["status"])
        self.post("catalog/deliver", status=404, id=work["id"], contentVersion=1,
                  entryIds=fresh["entryIds"], confirmToken=fresh["confirmToken"])
        v2_preview = self.preview(work, [work["entryIds"][0]], version=2)
        self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"],
                  action="remove", reason="下架")
        self.post("catalog/deliver", status=404, id=work["id"], contentVersion=2,
                  entryIds=v2_preview["entryIds"], confirmToken=v2_preview["confirmToken"])

    def test_delivery_rechecks_disabled_for_old_copied_and_rewritten_contacts(self):
        merchants = [
            dict(
                name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"],
                contacts=[
                    dict(wechatId="wx_disable_me", phone="13800001111", joinInstructions="备注北区"),
                    dict(phone="13900002222"),
                ],
            ),
            dict(
                name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["南门"],
                contacts=[dict(wechatId="other_wx")],
            ),
            dict(
                name="隔壁店", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["东门"],
                contacts=[dict(wechatId="neighbor_wx")],
            ),
        ]
        original = self.publish(self.alice, self.content(name="原清单", merchants=merchants))
        copied_merchants = [
            dict(
                name="北区老张", supplyMode="CAMPUS_GROUP_MEAL",
                contacts=[dict(wechatId="  WX_DISABLE_ME  ", phone="13800009999")],
            ),
            dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", contacts=[dict(wechatId="same_name_other")]),
        ]
        copied = self.publish(self.bob, self.content(name="复制清单", author="小陈", merchants=copied_merchants))

        original_preview = self.preview(original)
        copied_preview = self.preview(copied)
        _, ref = self.report_and_disable(original, original["entryIds"][0], "wechatId", "wx_disable_me")

        delivered = self.deliver(original, original_preview)
        first = delivered["content"]["merchants"][0]
        self.assertNotIn("wechatId", first["contacts"][0])
        self.assertEqual("13800001111", first["contacts"][0]["phone"])
        self.assertEqual("备注北区", first["contacts"][0]["joinInstructions"])
        self.assertEqual([dict(phone="13900002222")], first["contacts"][1:])
        self.assertEqual("other_wx", delivered["content"]["merchants"][1]["contacts"][0]["wechatId"])
        self.assertEqual("neighbor_wx", delivered["content"]["merchants"][2]["contacts"][0]["wechatId"])

        copied_delivered = self.deliver(copied, copied_preview)
        self.assertNotIn("wechatId", copied_delivered["content"]["merchants"][0]["contacts"][0])
        self.assertEqual("13800009999", copied_delivered["content"]["merchants"][0]["contacts"][0]["phone"])
        self.assertEqual("same_name_other", copied_delivered["content"]["merchants"][1]["contacts"][0]["wechatId"])
        self.assertNotIn("wx_disable_me", str(delivered).lower())
        self.assertNotIn("WX_DISABLE_ME", str(copied_delivered))
        for private in ("商家老板", "13900009999", "权属证明", "已核实停止分享请求"):
            self.assertNotIn(private, str(delivered))

        notice = self.post("catalog/notices", items=[
            dict(workId=original["id"], entryId=original["entryIds"][0]),
            dict(workId=copied["id"], entryId=copied["entryIds"][0]),
            dict(workId=original["id"], entryId=original["entryIds"][1]),
        ])
        self.assertEqual([
            dict(workId=original["id"], entryId=original["entryIds"][0], field="wechatId", updated=self.now),
            dict(workId=copied["id"], entryId=copied["entryIds"][0], field="wechatId", updated=self.now),
        ], notice["notices"])
        for secret in ("wx_disable_me", "13800001111", "商家老板", "13900009999", "权属证明"):
            self.assertNotIn(secret, str(notice))
        self.post("catalog/notices", status=400, items=[dict(workId=original["id"])])
        self.post("catalog/notices", status=400, items=[
            dict(workId=original["id"], entryId="entry")
        ] * 101)

        # Re-publishing a rewritten old contact (normalized whitespace/case) stays filtered.
        rewritten_merchants = [dict(merchants[0], contacts=[
            dict(wechatId=" WX_DISABLE_ME ", phone="13800001111", joinInstructions="备注北区"),
        ])]
        rewritten = self.post(
            "works/submit", self.alice, id=original["id"], baseVersion=1,
            entryIds=[original["entryIds"][0]],
            content=dict(original["content"], merchants=rewritten_merchants),
        )
        self.assertEqual("pending", rewritten["status"])
        admin_work = next(w for w in self.post("admin/works", "admin")["works"] if w["id"] == original["id"])
        self.post(
            "admin/review", "admin", id=original["id"], entryIds=[original["entryIds"][0]],
            action="approve", reviewToken=admin_work["reviewToken"],
            reviewedContacts=admin_work.get("contactReview", []),
        )
        v2_preview = self.preview(original, [original["entryIds"][0]], version=2)
        v2_delivered = self.deliver(original, v2_preview, version=2)
        self.assertNotIn("wechatId", v2_delivered["content"]["merchants"][0]["contacts"][0])
        self.assertEqual("13800001111", v2_delivered["content"]["merchants"][0]["contacts"][0]["phone"])
        self.post("catalog/deliver", status=404, id=original["id"], contentVersion=1,
                  entryIds=original_preview["entryIds"], confirmToken=original_preview["confirmToken"])

        appeal = self.post(
            "works/contact-appeals", self.alice, workId=original["id"], entryId=original["entryIds"][0],
            field="wechatId", ref=ref, message="商家确认授权继续分享",
        )
        self.post("admin/contact-appeals/review", "admin", id=appeal["id"],
                  action="approve", resolution="核实授权")
        restored_preview = self.preview(original, [original["entryIds"][0]], version=2)
        restored = self.deliver(original, restored_preview, version=2)
        self.assertEqual(
            "wx_disable_me",
            restored["content"]["merchants"][0]["contacts"][0]["wechatId"].strip().lower(),
        )
        self.assertEqual([], self.post("catalog/notices", items=[
            dict(workId=original["id"], entryId=original["entryIds"][0]),
            dict(workId=copied["id"], entryId=copied["entryIds"][0]),
        ])["notices"])