from contextlib import closing
import json
import sqlite3
import test_auth
import publication
from publication import ApiError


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

    def test_benign_group_mentions_and_join_marker_are_accepted(self):
        token = self.login("benign@example.org")["token"]
        content = sample()
        content["note"] = "通知以@所有人、@全体成员的餐段送达和取餐提示为主"
        merchant = content["merchants"][0]
        merchant["ruleNote"] = "近期通知以@所有人的餐段送达和取餐提示为主，未出现新的开团词。"
        merchant["groupTemplates"] = [dict(
            referenceName="参考规则 1",
            open=["开团"], stop=["停接"], block=["加入了群聊", "退出了群聊"],
        )]
        submitted = self.post("works/submit", token, content=content)
        self.assertEqual("pending", submitted["status"])
        self.assertEqual(content, submitted["content"])

    def test_real_contact_links_and_private_details_still_rejected(self):
        token = self.login("bad@example.org")["token"]
        cases = [
            dict(name="微信 138-0000-0000"),
            dict(ruleNote="加v owner_1"),
            dict(pickupPoints=["电话 138-0000-0000"]),
            dict(groupTemplates=[dict(referenceName="参考规则 1", block=["群聊二维码"])]),
        ]
        for extra in cases:
            content = sample()
            content["merchants"][0].update(extra)
            self.post("works/submit", token, 400, content=content)
        content = sample()
        content["note"] = "订餐 https://example.com"
        self.post("works/submit", token, 400, content=content)
        self.assertEqual([], self.post("works/mine", token)["works"])

    def test_benign_wechat_red_packet_block_keyword_allowed(self):
        token = self.login("redpacket@example.org")["token"]
        content = sample()
        content["merchants"][0]["groupTemplates"] = [
            dict(referenceName="参考规则 1", block=["微信红包", "[微信红包]"])
        ]
        submitted = self.post("works/submit", token, content=content)
        self.assertEqual("pending", submitted["status"])
        bad = sample()
        bad["merchants"][0]["groupTemplates"] = [
            dict(referenceName="参考规则 1", block=["加微信123"])
        ]
        self.post("works/submit", token, 400, content=bad)
        bad["merchants"][0]["groupTemplates"] = [
            dict(referenceName="参考规则 1", block=["群聊二维码"])
        ]
        self.post("works/submit", token, 400, content=bad)

    def test_rejection_response_carries_field_and_detail(self):
        token = self.login("field@example.org")["token"]
        content = sample()
        content["merchants"][0]["ruleNote"] = "电话 138-0000-0000"
        body = self.post("works/submit", token, 400, content=content)
        self.assertEqual("merchants[0].ruleNote", body["field"])
        self.assertEqual("contact_or_link", body["detail"])

    def published(self, count=1):
        self.alice = self.login("a@example.org")["token"]
        self.server.admin_token = self.admin = "admin-only"
        self.content = sample()
        self.content["merchants"] = [dict(self.content["merchants"][0], name=f"店{i}",
            bookingWindowRules=[dict(id="r0", slot="LUNCH", cutoffMinuteOfDay=660)]) for i in range(count)]
        first = self.post("works/submit", self.alice, content=self.content)
        self.key = first["id"]
        self.entries = first["entryIds"]
        self.post("admin/review", self.admin, id=self.key, entryIds=self.entries, action="approve")
        return dict(id=self.key, baseVersion=1, entryIds=self.entries, content=self.content)

    def test_revision_history(self):
        request = self.published()
        bob = self.login("b@example.org")["token"]
        self.content["merchants"][0]["bookingWindowRules"][0]["cutoffMinuteOfDay"] = 630
        self.post("works/submit", bob, 404, **request)
        for _ in range(2):
            live = self.post("works/submit", self.alice, **request)
            self.assertEqual(("published", 2, self.entries), (live["status"], live["contentVersion"], live["entryIds"]))
        self.post("works/version", bob, 404, id=self.key, version=1)
        self.now += 61
        other = self.login("a@example.org")["token"]
        self.assertEqual([live], self.post("works/mine", other)["works"])
        previous = self.post("works/version", other, id=self.key, version=1)
        self.assertEqual(660, previous["content"]["merchants"][0]["bookingWindowRules"][0]["cutoffMinuteOfDay"])
        self.assertEqual(self.entries, previous["entryIds"])
        self.content["merchants"][0]["ruleNote"] = "上午"
        self.post("works/submit", self.alice, 409, **request)

    def test_pending_revision_isolated_until_approval(self):
        request = self.published(10)
        for merchant in self.content["merchants"]:
            merchant["ruleNote"] = "周二开团"
        merchant["contacts"] = ["微信"]
        self.post("works/submit", self.alice, 400, **request)
        del merchant["contacts"]
        pending = self.post("works/submit", self.alice, **request)
        self.assertEqual(("pending", 1), (pending["status"], pending["contentVersion"]))
        query = dict(id=self.key, contentVersion=1, entryIds=self.entries)
        self.assertNotIn("ruleNote", self.post("catalog/select", **query)["content"]["merchants"][0])
        review = dict(id=self.key, entryIds=self.entries, reviewToken=pending["reviewToken"])
        self.post("admin/review", self.admin, action="return", reason="核实", **review)
        self.now += 61
        other = self.login("a@example.org")["token"]
        self.assertEqual(1, self.post("catalog")["works"][0]["contentVersion"])
        returned = self.post("works/mine", other)["works"][0]
        self.assertEqual(("returned", "核实"), (returned["status"], returned["reason"]))
        merchant["ruleNote"] = "周四开团"
        fixed = self.post("works/submit", other, **request)
        self.post("admin/review", self.admin, 409, action="approve", **review)
        self.post("works/version", other, 404, id=self.key, version=2)
        old = self.post("works/version", other, id=self.key, version=1)
        self.assertNotIn("ruleNote", old["content"]["merchants"][0])
        review["reviewToken"] = fixed["reviewToken"]
        live = self.post("admin/review", self.admin, action="approve", **review)
        self.assertEqual(2, self.post("catalog")["works"][0]["contentVersion"])
        self.assertEqual((2, self.content), (live["contentVersion"], live["content"]))

    def test_replace_entry_preserves_unchanged_identity(self):
        request = self.published(2)
        request["entryIds"] = [self.entries[0], self.entries[0]]
        self.post("works/submit", self.alice, 400, **request)
        request["entryIds"][1] = None
        self.content["merchants"][1]["name"] = "新店"
        next_work = self.post("works/submit", self.alice, **request)
        self.assertEqual(self.entries[0], next_work["entryIds"][0])
        self.assertNotIn(next_work["entryIds"][1], self.entries)
        self.assertEqual(next_work, self.post("works/submit", self.alice, **request))

    def test_sender_version_alone_does_not_make_a_release(self):
        request = self.published()
        self.content["senderAppVersion"] = dict(name="2.0", code=40)
        unchanged = self.post("works/submit", self.alice, **request)
        self.assertEqual(1, unchanged["contentVersion"])
        self.assertEqual(20, unchanged["content"]["senderAppVersion"]["code"])

    def test_mixed_revision_needs_each_contact_review_and_stays_private(self):
        request = self.published(2)
        shop = self.content["merchants"][0]
        shop["ruleNote"] = "周三"
        shop["contacts"] = [dict(wechatId="owner_1", joinInstructions="请报学校"), dict(phone="13800000000")]
        pending = self.post("works/submit", self.alice, **request)
        self.assertEqual("pending", pending["status"])
        self.assertNotIn("contactReview", pending)
        self.assertEqual(1, self.post("catalog")["works"][0]["contentVersion"])
        review = self.post("admin/works", self.admin)["works"][0]["contactReview"]
        self.assertEqual([0, 1], [item["index"] for item in review])
        args = dict(id=self.key, entryIds=self.entries, reviewToken=pending["reviewToken"])
        self.post("admin/review", self.admin, 400, action="approve", reviewedContacts=review[:1], **args)
        self.post("admin/review", self.admin, action="return", reason="核对电话", **args)
        self.assertEqual("核对电话", self.post("works/mine", self.alice)["works"][0]["reason"])
        shop["contacts"][1]["phone"] = "138-0000-0000"
        fixed = self.post("works/submit", self.alice, **request)
        self.assertEqual(review, self.post("admin/works", self.admin)["works"][0]["contactReview"])
        args["reviewToken"] = fixed["reviewToken"]
        self.post("admin/review", self.admin, action="approve", reviewedContacts=review, **args)
        overview = self.post("catalog")["works"][0]
        self.assertEqual(1, overview["contactMerchantCount"])
        self.assertTrue(overview["merchants"][0]["hasContacts"])
        self.assertFalse(overview["merchants"][1].get("hasContacts"))
        selected = self.post("catalog/select", id=self.key, contentVersion=2, entryIds=self.entries)
        for private in ("owner_1", "请报学校", "138-0000", "contacts", "refs"):
            self.assertNotIn(private, str([overview, selected]))
        request["baseVersion"] = 2
        shop["ruleNote"] = "周五"
        self.assertEqual("published", self.post("works/submit", self.alice, **request)["status"])
        request["baseVersion"] = 3
        shop["contacts"][0]["joinInstructions"] = "请报校区"
        self.assertEqual("pending", self.post("works/submit", self.alice, **request)["status"])
        old = self.post("works/version", self.alice, id=self.key, version=2)
        self.assertEqual("请报学校", old["content"]["merchants"][0]["contacts"][0]["joinInstructions"])

    def test_qr_and_copied_contact_references(self):
        token = self.login("a@example.org")["token"]
        bob = self.login("b@example.org")["token"]
        self.server.admin_token = "admin"
        qr = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        jpeg_qr = "/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQERMUFRUVDA8XGBYUGBIUFRT/wAALCAABAAEBAREA/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAD8AKp//2Q=="
        import base64
        oversized = base64.b64encode(b"\x89PNG\r\n\x1a\n" + b"\x00" * (256 * 1024)).decode()
        content = sample()
        merchant = content["merchants"][0]
        for invalid in ("secret", "c2VjcmV0", None, oversized, qr, jpeg_qr):
            merchant["contacts"] = [dict(qrBase64=invalid)]
            self.post("works/submit", token, 400, content=content)
        merchant["contacts"] = [dict(wechatId="\u200b")]
        self.post("works/submit", token, 400, content=content)
        merchant["contacts"] = [dict(wechatId="owner_copied"), dict(wechatId="   ", phone="+86 138-0000-0000")]
        self.post("works/submit", token, content=dict(content, name="原清单"))
        merchant["contacts"] = [dict(wechatId="owner_copied"), dict(phone="0086 13800000000")]
        self.post("works/submit", bob, content=dict(content, name="副本"))
        by_name = {item["content"]["name"]: item for item in self.post("admin/works", "admin")["works"]}
        first, second = by_name["原清单"], by_name["副本"]
        self.assertEqual(first["contactReview"][0]["refs"], second["contactReview"][0]["refs"])
        self.assertEqual(first["contactReview"][1]["refs"], second["contactReview"][1]["refs"])
        self.assertEqual(["phone"], list(first["contactReview"][1]["refs"]))
        for item in (first, second):
            self.post("admin/review", "admin", id=item["id"], entryIds=item["entryIds"],
                      action="approve", reviewedContacts=item["contactReview"], reviewToken=item["reviewToken"])
        # Ordinary rule revision on first work preserves contact linkage in release v2.
        v2 = dict(first["content"])
        v2["merchants"] = [dict(first["content"]["merchants"][0], ruleNote="周五开团")]
        live_v2 = self.post("works/submit", token, id=first["id"], baseVersion=1,
                            entryIds=first["entryIds"], content=v2)
        self.assertEqual(("published", 2), (live_v2["status"], live_v2["contentVersion"]))
        contact_ref = first["contactReview"][0]["refs"]["wechatId"]
        self.post("admin/contact-usages", token, 403, field="wechatId", ref=contact_ref)
        usages = self.post("admin/contact-usages", "admin", field="wechatId", ref=contact_ref)["usages"]
        self.assertEqual(
            sorted([
                dict(workId=first["id"], contentVersion=1, entryId=first["entryIds"][0], index=0),
                dict(workId=first["id"], contentVersion=2, entryId=first["entryIds"][0], index=0),
                dict(workId=second["id"], contentVersion=1, entryId=second["entryIds"][0], index=0),
            ], key=lambda item: (item["workId"], item["contentVersion"])),
            usages,
        )
        # A revision cannot reintroduce a contact QR through the text fields either.
        v3 = dict(v2)
        v3["merchants"] = [dict(v2["merchants"][0], contacts=[dict(joinInstructions="data:image/jpeg;base64," + jpeg_qr)])]
        self.post("works/submit", token, 400, id=first["id"], baseVersion=2,
                  entryIds=first["entryIds"], content=v3)
        self.assertNotIn("owner_copied", str(self.post("catalog")))
        self.assertNotIn("owner_copied", str(self.post("catalog/select", id=first["id"], contentVersion=2,
                                                       entryIds=first["entryIds"])))


    def test_disguised_text_rejected_with_valid_contacts_and_contact_removal_requires_review(self):
        request = self.published(2)
        shop = self.content["merchants"][0]
        shop["contacts"] = [dict(wechatId="owner_valid", joinInstructions="请报学校")]
        for field, value in (("ruleNote", "加v owner_valid"), ("pickupPoints", ["电话 138-0000-0000"])):
            bad = dict(shop, **{field: value})
            bad_content = dict(self.content, merchants=[bad, self.content["merchants"][1]])
            self.post("works/submit", self.alice, 400, **dict(request, content=bad_content))
        pending = self.post("works/submit", self.alice, **request)
        self.assertEqual("pending", pending["status"])
        review = self.post("admin/works", self.admin)["works"][0]["contactReview"]
        self.post("admin/review", self.admin, id=self.key, entryIds=self.entries,
                  action="approve", reviewedContacts=review, reviewToken=pending["reviewToken"])
        # Removing the contact from a published merchant still requires review.
        request["baseVersion"] = 2
        shop["contacts"] = []
        removed = self.post("works/submit", self.alice, **request)
        self.assertEqual("pending", removed["status"])

    def test_selective_multi_work_rule_sync_preserves_unselected_work_and_keywords(self):
        alice = self.login("sync-author@example.org")["token"]
        self.server.admin_token = "admin"
        works = []
        for idx, title in enumerate(("东区清单", "午餐合集", "全校清单")):
            content = dict(
                sample(),
                name=title,
                merchants=[
                    dict(
                        name="老张轻食",
                        supplyMode="CAMPUS_GROUP_MEAL",
                        pickupPoints=["北门"],
                        bookingWindowRules=[dict(id="r0", slot="LUNCH", openMinuteOfDay=540, cutoffMinuteOfDay=660)],
                        groupTemplates=[dict(referenceName="参考规则 1", open=["开团"], block=[])],
                    ),
                ],
            )
            first = self.post("works/submit", alice, content=content)
            live = self.post("admin/review", "admin", id=first["id"], entryIds=first["entryIds"], action="approve")
            works.append(live)

        # Sync ONLY cutoff time (660 -> 630) to work 0 and work 1; leave block keywords empty and work 2 untouched.
        for target in works[:2]:
            updated = dict(target["content"])
            shop = dict(target["content"]["merchants"][0])
            shop["bookingWindowRules"] = [dict(id="r0", slot="LUNCH", openMinuteOfDay=540, cutoffMinuteOfDay=630)]
            updated["merchants"] = [shop]
            live = self.post(
                "works/submit",
                alice,
                id=target["id"],
                baseVersion=1,
                entryIds=target["entryIds"],
                content=updated,
            )
            self.assertEqual(("published", 2), (live["status"], live["contentVersion"]))
            self.assertEqual(630, live["content"]["merchants"][0]["bookingWindowRules"][0]["cutoffMinuteOfDay"])
            self.assertEqual([], live["content"]["merchants"][0]["groupTemplates"][0]["block"])

        # Third work remains untouched at v1 with original 660 cutoff.
        by_id = {item["id"]: item for item in self.post("works/mine", alice)["works"]}
        third = by_id[works[2]["id"]]
        self.assertEqual(("published", 1), (third["status"], third["contentVersion"]))
        self.assertEqual(660, third["content"]["merchants"][0]["bookingWindowRules"][0]["cutoffMinuteOfDay"])
        self.assertEqual([], third["content"]["merchants"][0]["groupTemplates"][0]["block"])

    def test_on_site_supply_mode_accepted_and_unknown_rejected(self):
        content = sample()
        content["merchants"] = [dict(name="三饭", supplyMode="ON_SITE")]
        publication.validate(content)

        rejected = sample()
        rejected["merchants"] = [dict(name="三饭", supplyMode="NO_SUCH_MODE")]
        with self.assertRaises(ApiError):
            publication.validate(rejected)

    def test_legacy_and_future_schema_version_rejected(self):
        legacy = sample()
        legacy["schemaVersion"] = 1
        with self.assertRaises(ApiError):
            publication.validate(legacy)
        future = sample()
        future["schemaVersion"] = 3
        with self.assertRaises(ApiError):
            publication.validate(future)

    def test_public_intro_allowed_but_private_review_still_rejected(self):
        content = sample()
        content["merchants"][0]["publicIntro"] = "手工现做，适合下午茶"
        publication.validate(content)

        rejected = sample()
        rejected["merchants"][0]["personalReview"] = "只记在本机的评价"
        with self.assertRaises(ApiError):
            publication.validate(rejected)

    def test_canteenFloorStallAccepted_andMissingFieldsStillValid(self):
        content = sample()
        content["merchants"] = [dict(
            name="三饭", supplyMode="ON_SITE",
            canteen="三饭", floor="二楼", stall="泰岛蛋",
        )]
        publication.validate(content)

        # 旧清单缺少位置字段：按缺省读取，仍可通过校验。
        legacy = sample()
        legacy["merchants"] = [dict(name="三饭", supplyMode="ON_SITE")]
        publication.validate(legacy)

        # 位置字段不允许夹带联系人 / 外链等私有内容。
        bad = sample()
        bad["merchants"] = [dict(name="三饭", supplyMode="ON_SITE", stall="电话 138-0000-0000")]
        with self.assertRaises(ApiError):
            publication.validate(bad)


class MixedListContentTest(test_auth.ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = "admin"
        self.author = self.login("alice@example.org")["token"]

    def publish(self, **changes):
        content = dict(sample(), **changes)
        work = self.post("works/submit", self.author, content=content)
        return self.post("admin/review", "admin", id=work["id"], entryIds=work["entryIds"],
                         action="approve")

    def test_revision_integrity(self):
        first = dict(id="item1", kind="ITEM", name="豆花", reason="少糖")
        second = dict(id="place1", kind="PLACE", name="二食堂")
        original = self.publish(
            themes=["午餐"], cover=dict(kind="ILLUSTRATION", illustration="rice"),
            recommendations=[first, second], entrySources=["s1", "s2"],
            derivedFrom=dict(workId="other", version=1, author="小文", name="来源"),
            merchants=[dict(name=name, supplyMode="CAMPUS_GROUP_MEAL",
                            bookingWindowRules=[dict(id="r0", slot="LUNCH", cutoffMinuteOfDay=660)])
                       for name in ("甲", "乙")])
        key, ids = original["id"], original["entryIds"]
        expected = original["content"]
        # Fixture for data held by a newer publisher. Older clients may not edit extensions.
        expected.update(chapters=[dict(title="工作日", entryIds=ids)],
                        campusRules=[dict(campus="北区", entryId=ids[0], pickupPoints=["北门"])])
        with closing(sqlite3.connect(self.server.database)) as db, db:
            db.execute("UPDATE works SET content=? WHERE id=?", (json.dumps(expected), key))
            db.execute("UPDATE releases SET content=? WHERE work_id=?", (json.dumps(expected), key))
        self.post("works/submit", self.author, 400, id=key, entryIds=ids, baseVersion=1, content=expected)
        expected["merchants"][0]["bookingWindowRules"][0]["cutoffMinuteOfDay"] = 630
        batch = dict(sample(), merchants=expected["merchants"])
        self.post("works/submit", self.author, id=key, entryIds=ids, baseVersion=1, content=batch)
        self.assertEqual(expected, self.post("works/version", self.author, id=key, version=2)["content"])
        ordinary = dict(expected, recommendations=[second])
        client = {k: v for k, v in ordinary.items() if k not in ("chapters", "campusRules")}
        self.post("works/submit", self.author, id=key, entryIds=ids, baseVersion=2, content=client)
        self.post("works/submit", self.author, 409, id=key, entryIds=ids, baseVersion=2, content=dict(batch, recommendations=[first]))
        self.assertEqual(ordinary, self.post("works/version", self.author, id=key, version=3)["content"])

    def test_ordinary_and_batch_cutoff_edits_publish_identical_contents(self):
        initial = dict(themes=["午餐"], cover=dict(kind="ILLUSTRATION", illustration="rice"),
                       recommendations=[dict(id="item1", kind="ITEM", name="豆花", reason="少糖")],
                       merchants=[dict(name=name, supplyMode="CAMPUS_GROUP_MEAL",
                                       bookingWindowRules=[dict(id="r0", slot="LUNCH", cutoffMinuteOfDay=660)])
                                  for name in ("甲", "乙")])
        for batch in (False, True):
            original = self.publish(**initial)
            expected = original["content"]
            expected["merchants"][0]["bookingWindowRules"][0]["cutoffMinuteOfDay"] = 630
            outgoing = dict(sample(), merchants=expected["merchants"]) if batch else expected
            self.post("works/submit", self.author, id=original["id"], entryIds=original["entryIds"],
                      baseVersion=1, content=outgoing)
            restored = self.post("works/version", self.author, id=original["id"], version=2)
            self.assertEqual(original["entryIds"], restored["entryIds"])
            self.assertEqual(expected, restored["content"])

    def test_item_only_revision_and_explicit_clear(self):
        item = dict(id="item", kind="ITEM", name="布丁")
        place = dict(id="place", kind="PLACE", name="二楼")
        work = self.publish(merchants=[], themes=["甜点"], recommendations=[item, place])
        update = dict(sample(), merchants=[], recommendations=[place])
        self.post("works/submit", self.author, id=work["id"], baseVersion=1, entryIds=[],
                  content=update, clearedFields=["themes"])
        read = self.post("works/version", self.author, id=work["id"], version=2)
        self.assertEqual(update, read["content"])
        self.assertEqual([], read["entryIds"])

    def test_themes_cover_and_dish_pass_validation_and_project_to_snapshot(self):
        dish = dict(name="泰式打抛饭", price="12 元", location="二楼 · 泰岛蛋",
                    mealPeriods=["LUNCH", "DINNER"], reason="现做锅气足")
        content = dict(
            themes=["午餐", "清淡"],
            cover=dict(kind="ILLUSTRATION", illustration="rice"),
            merchants=[dict(name="饭团", supplyMode="CAMPUS_GROUP_MEAL", recommendedDish=dish)],
        )
        work = self.publish(**content)
        selected = self.post("catalog/select", id=work["id"], contentVersion=1,
                             entryIds=work["entryIds"])
        self.assertEqual(["午餐", "清淡"], selected["content"]["themes"])
        self.assertEqual(dict(kind="ILLUSTRATION", illustration="rice"), selected["content"]["cover"])
        self.assertEqual(dish, selected["content"]["merchants"][0]["recommendedDish"])

    def test_place_entries_reference_stable_ids_and_project_to_snapshot(self):
        canteen = dict(name="三饭", entryKind="PLACE", supplyMode="PLACE",
                       placeId="place-canteen-1", placeKind="CANTEEN")
        stall = dict(name="泰岛蛋", entryKind="PLACE", supplyMode="PLACE",
                     placeId="place-stall-1", placeKind="STALL", parentCanteenId="place-canteen-1")
        work = self.publish(merchants=[canteen, stall])
        selected = self.post("catalog/select", id=work["id"], contentVersion=1,
                             entryIds=work["entryIds"])
        public = selected["content"]["merchants"]
        self.assertNotIn("place-canteen-1", str(selected))
        self.assertNotIn("place-stall-1", str(selected))
        self.assertEqual("CANTEEN", public[0]["placeKind"])
        self.assertNotEqual(public[0]["placeId"], public[1]["placeId"])
        self.assertEqual(public[0]["placeId"], public[1]["parentCanteenId"])
        self.assertEqual(work["content"]["merchants"], public)
        # 场所身份不回退到名称文本匹配；私有位置字段不进入公开快照。
        self.assertNotIn("canteen", public[0])

    def test_venue_kind_accepts_only_android_merchant_enum(self):
        for kind in ("GENERIC", "CANTEEN", "RESTAURANT", "DRINK_SHOP"):
            merchant = dict(name="午餐", supplyMode="ON_SITE", venueKind=kind)
            publication.validate(dict(sample(), merchants=[merchant]))
        for invalid in ("STALL", "私人分组", "", None, ["GENERIC"]):
            merchant = dict(name="午餐", supplyMode="ON_SITE", venueKind=invalid)
            self.post("works/submit", self.author, 400, content=dict(sample(), merchants=[merchant]))

    def test_old_content_without_new_fields_still_validates(self):
        self.publish()

    def test_reject_too_many_themes(self):
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), themes=["a", "b", "c", "d", "e", "f"]))

    def test_reject_invalid_cover(self):
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), cover=dict(kind="SCREENSHOT")))
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), cover=dict(kind="COLLAGE", extra="x")))

    def test_reject_invalid_dish(self):
        bad = dict(name="打抛饭", mealPeriods=["MIDNIGHT"])
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), merchants=[dict(name="饭团", supplyMode="DELIVERY", recommendedDish=bad)]))
        unknown = dict(name="打抛饭", secret="x")
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), merchants=[dict(name="饭团", supplyMode="DELIVERY", recommendedDish=unknown)]))
        contact = dict(name="打抛饭", reason="加微信进群")
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), merchants=[dict(name="饭团", supplyMode="DELIVERY", recommendedDish=contact)]))

    def test_reject_invalid_place_entry(self):
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), merchants=[dict(name="三饭", entryKind="PLACE",
                                                        supplyMode="PLACE", placeId="", placeKind="CANTEEN")]))
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), merchants=[dict(name="三饭", entryKind="PLACE",
                                                        supplyMode="PLACE", placeId="p1", placeKind="NO_SUCH")]))
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), merchants=[dict(name="档口", entryKind="PLACE",
                                                        supplyMode="PLACE", placeId="p2", placeKind="STALL")]))
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), merchants=[dict(name="三饭", entryKind="BOT",
                                                        supplyMode="CAMPUS_GROUP_MEAL")]))

    def test_reject_unknown_top_level_field(self):
        self.post("works/submit", self.author, 400,
                  content=dict(sample(), privateProfile="x"))


    def test_item_only_recommendation_validates_without_whole_store_claim(self):
        content = sample()
        content["recommendations"] = [dict(
            id="r-1", kind="ITEM", name="泰式打抛饭", merchantName="泰岛蛋",
            placeName="三饭二楼", priceText="¥12", reason="锅气足", coverIllustration="rice-bowl",
        )]
        publication.validate(content)
        broken = dict(content, recommendations=[dict(
            id="r-1", kind="UNKNOWN", name="泰式打抛饭",
        )])
        with self.assertRaises(ApiError):
            publication.validate(broken)
        blank_name = dict(content, recommendations=[dict(
            id="r-1", kind="ITEM", name="   ",
        )])
        with self.assertRaises(ApiError):
            publication.validate(blank_name)
