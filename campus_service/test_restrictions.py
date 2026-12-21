from test_auth import ServiceFixture
from test_publication import sample
import publication


class RestrictionTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = self.admin = "admin-secret"
        self.mails = []
        self.server.send_mail = lambda to, subject, body: self.mails.append((to, subject, body))
        self.alice = self.login("alice@example.org")["token"]
        self.bob = self.login("bob@example.org")["token"]
        self.carol = self.login("carol@example.org")["token"]

    def publish(self, token, merchants, name="北区午餐"):
        content = sample()
        content["name"] = name
        content["merchants"] = merchants
        submitted = self.post("works/submit", token, content=content)
        admin_work = next(w for w in self.post("admin/works", self.admin)["works"] if w["id"] == submitted["id"])
        return self.post(
            "admin/review", self.admin, id=submitted["id"], entryIds=submitted["entryIds"],
            action="approve", reviewedContacts=admin_work.get("contactReview", []),
            reviewToken=admin_work["reviewToken"],
        )

    def default_merchants(self):
        return [
            dict(
                name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"],
                contacts=[
                    dict(wechatId="laozhang_wx", phone="13800001111", joinInstructions="备注北区"),
                    dict(wechatId="laozhang_second"),
                ],
            ),
            dict(
                name="隔壁店", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["南门"],
                contacts=[dict(wechatId="neighbor_wx")],
            ),
        ]

    def submit_report(self, work):
        return self.post(
            "reports/submit", workId=work["id"], entryId=work["entryIds"][0],
            kind="stop_sharing", source="web", targetField="wechatId",
            reporterName="张老板", reporterContact="13900009999",
            claim="本人为经营者，要求停止分享个人微信号", evidence="门头及微信名片归属说明",
        )

    def disable_first_contact(self, work, reason="核实为经营者个人微信号", next_step="请联系作者更正为商家号或申请复核"):
        report = self.submit_report(work)
        admin_report = next(r for r in self.post("admin/reports", self.admin)["reports"] if r["id"] == report["id"])
        ref = admin_report["merchantContacts"][0]["refs"]["wechatId"]
        result = self.post(
            "admin/reports/review", self.admin, id=report["id"],
            reviewToken=admin_report["reviewToken"], action="verify_disable",
            reason=reason, nextStep=next_step,
            verifiedContacts=[dict(index=0, field="wechatId", ref=ref)],
        )
        self.assertEqual("disabled", result["status"])
        return report, ref

    def test_disable_single_field_scoped_authors_masked_no_reporter_leak(self):
        alice_work = self.publish(self.alice, self.default_merchants())
        bob_work = self.publish(self.bob, [
            dict(name="北区老张", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"], contacts=[
                dict(wechatId="laozhang_wx", phone="13800005555"),
                dict(wechatId="bob_only_wx"),
            ]),
            dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"], contacts=[
                dict(wechatId="same_name_other_contact"),
            ]),
        ])
        carol_work = self.publish(self.carol, [
            dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"], contacts=[
                dict(wechatId="carol_wx"),
            ]),
        ])
        report, ref = self.disable_first_contact(alice_work)

        # Author-facing view: only own affected works, masked value, no reporter identity/evidence.
        alice_view = self.post("works/contact-restrictions", self.alice)
        self.assertEqual(1, len(alice_view["restrictions"]))
        item = alice_view["restrictions"][0]
        self.assertEqual(alice_work["id"], item["workId"])
        self.assertEqual("老张轻食", item["merchantName"])
        self.assertEqual("wechatId", item["field"])
        self.assertEqual("la***wx", item["maskedValue"])
        self.assertEqual([1], item["versions"])
        self.assertEqual("核实为经营者个人微信号", item["reason"])
        self.assertIsNone(item["appeal"])
        dumped = str(alice_view)
        for secret in ("laozhang_wx", "张老板", "13900009999", "门头及微信名片归属说明"):
            self.assertNotIn(secret, dumped)
        self.assertTrue(alice_view["emailNotifications"])

        bob_view = self.post("works/contact-restrictions", self.bob)
        self.assertEqual(1, len(bob_view["restrictions"]))
        self.assertEqual(bob_work["id"], bob_view["restrictions"][0]["workId"])
        self.assertEqual("北区老张", bob_view["restrictions"][0]["merchantName"])
        self.assertEqual("la***wx", bob_view["restrictions"][0]["maskedValue"])
        self.assertNotIn("same_name_other_contact", str(bob_view))
        carol_view = self.post("works/contact-restrictions", self.carol)
        self.assertEqual([], carol_view["restrictions"])

        # Admin list exposes masked value and only the one disabled field; usages span original + copied author.
        admin_view = self.post("admin/contact-restrictions", self.admin)
        self.assertEqual(1, len(admin_view["restrictions"]))
        self.assertEqual(ref, admin_view["restrictions"][0]["ref"])
        self.assertEqual("la***wx", admin_view["restrictions"][0]["maskedValue"])
        self.assertEqual(report["id"], admin_view["restrictions"][0]["reportId"])
        usages = self.post("admin/contact-usages", self.admin, field="wechatId", ref=ref)["usages"]
        self.assertEqual({alice_work["id"], bob_work["id"]}, {usage["workId"] for usage in usages})
        self.assertNotIn(carol_work["id"], {usage["workId"] for usage in usages})

        # Reporter sees immediate disabled result with reason/next step, never the ref or contact value.
        status = self.post("reports/status", report["receiptToken"], id=report["id"])
        self.assertEqual("disabled", status["status"])
        self.assertEqual("核实为经营者个人微信号", status["reason"])
        self.assertNotIn(ref, str(status))
        self.assertNotIn("laozhang_wx", str(status))

        # Delivery filtering removes only that field; keeps same merchant's other fields/contacts and other merchants.
        disabled = {("wechatId", ref)}
        content = sample()
        content["merchants"] = self.default_merchants() + [
            dict(name="同号新格式", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"], contacts=[
                dict(wechatId="  LAOZHANG_WX  ", phone="+86 138-0000-1111"),
            ]),
        ]
        filtered = publication.filter_disabled_content(content, disabled)
        first_contact = filtered["merchants"][0]["contacts"][0]
        self.assertNotIn("wechatId", first_contact)
        self.assertEqual("13800001111", first_contact["phone"])
        self.assertEqual("备注北区", first_contact["joinInstructions"])
        self.assertEqual("laozhang_second", filtered["merchants"][0]["contacts"][1]["wechatId"])
        self.assertEqual("neighbor_wx", filtered["merchants"][1]["contacts"][0]["wechatId"])
        self.assertEqual([dict(phone="+86 138-0000-1111")], filtered["merchants"][2]["contacts"])

        # Normalized rewrite of the same phone remains disabled; an unrelated store stays intact.
        phone_ref = publication.contact_refs({"phone": "13800001111"})["phone"]
        self.assertEqual(phone_ref, publication.contact_refs({"phone": "+86 138-0000-1111"})["phone"])
        phone_filtered = publication.filter_disabled_content(content, {("phone", phone_ref)})
        self.assertNotIn("phone", phone_filtered["merchants"][0]["contacts"][0])
        self.assertEqual("laozhang_wx", phone_filtered["merchants"][0]["contacts"][0]["wechatId"])
        self.assertEqual("laozhang_second", phone_filtered["merchants"][0]["contacts"][1]["wechatId"])
        self.assertEqual([dict(wechatId="  LAOZHANG_WX  ")], phone_filtered["merchants"][2]["contacts"])

        # Emails notify original and copied author, respect preference and never include reporter data.
        recipients = sorted(mail[0] for mail in self.mails)
        self.assertEqual(["alice@example.org", "bob@example.org"], recipients)
        for _, subject, body in self.mails:
            self.assertIn("联系方式已停用", subject)
            self.assertIn("核实为经营者个人微信号", body)
            self.assertIn("请联系作者更正为商家号或申请复核", body)
            for secret in ("张老板", "13900009999", "门头及微信名片归属说明", "laozhang_wx"):
                self.assertNotIn(secret, body)

    def test_appeal_scope_pending_reject_approve_preferences_and_restore(self):
        alice_work = self.publish(self.alice, self.default_merchants())
        bob_work = self.publish(self.bob, [
            dict(name="北区老张", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"], contacts=[
                dict(wechatId="laozhang_wx"),
            ]),
        ])
        report, _ = self.disable_first_contact(alice_work)
        self.mails.clear()

        # Preference toggle persists and rejects malformed payloads.
        self.post("works/notifications", None, status=401, enabled=False)
        self.post("works/notifications", self.bob, status=400, enabled="false")
        self.assertEqual({"enabled": False}, self.post("works/notifications", self.bob, enabled=False))
        self.assertEqual({"enabled": False}, self.post("works/notifications", self.bob))

        # Bob cannot appeal against Alice's work, unknown refs, or unrelated entries.
        self.post("works/contact-appeals", self.bob, status=404, workId=alice_work["id"],
                  entryId=alice_work["entryIds"][0], field="wechatId",
                  ref=publication.contact_refs({"wechatId": "laozhang_wx"})["wechatId"], message="冒名申请")
        self.post("works/contact-appeals", self.bob, status=404, workId=bob_work["id"],
                  entryId=bob_work["entryIds"][0], field="wechatId", ref="bad", message="错误编号")
        self.post("works/contact-appeals", self.bob, status=400, workId=bob_work["id"],
                  entryId="unknown-entry", field="wechatId",
                  ref=publication.contact_refs({"wechatId": "laozhang_wx"})["wechatId"], message="错误条目")

        bob_appeal = self.post("works/contact-appeals", self.bob, workId=bob_work["id"],
                               entryId=bob_work["entryIds"][0], field="wechatId",
                               ref=publication.contact_refs({"wechatId": "laozhang_wx"})["wechatId"],
                               message="这是我合作商家的号，联系作者确认过")
        self.assertEqual("pending", bob_appeal["status"])
        self.assertNotIn("maskedValue", bob_appeal)
        self.post("works/contact-appeals", self.bob, status=409, workId=bob_work["id"],
                  entryId=bob_work["entryIds"][0], field="wechatId",
                  ref=publication.contact_refs({"wechatId": "laozhang_wx"})["wechatId"], message="重复申请")
        alice_appeal = self.post("works/contact-appeals", self.alice, workId=alice_work["id"],
                                 entryId=alice_work["entryIds"][0], field="wechatId",
                                 ref=publication.contact_refs({"wechatId": "laozhang_wx"})["wechatId"],
                                 message="已获商家授权，申请恢复")

        # While pending, the restriction stays active.
        self.assertEqual(1, len(self.post("admin/contact-restrictions", self.admin)["restrictions"]))
        self.assertEqual("disabled", self.post("reports/status", report["receiptToken"], id=report["id"])["status"])
        bob_restriction = self.post("works/contact-restrictions", self.bob)["restrictions"][0]
        self.assertEqual("pending", bob_restriction["appeal"]["status"])
        admin_appeals = {a["id"]: a for a in self.post("admin/contact-restrictions", self.admin)["appeals"]}
        self.assertEqual({"pending", "pending"}, {a["status"] for a in admin_appeals.values()})
        self.assertEqual("la***wx", admin_appeals[alice_appeal["id"]]["maskedValue"])
        self.assertTrue(admin_appeals[alice_appeal["id"]]["authorNickname"])
        self.post("admin/contact-appeals/review", self.admin, status=400,
                  id=alice_appeal["id"], action="reject", resolution="")
        rejected = self.post("admin/contact-appeals/review", self.admin,
                             id=alice_appeal["id"], action="reject", resolution="材料不足，维持停用")
        self.assertEqual("rejected", rejected["status"])
        self.assertEqual(["alice@example.org"], [mail[0] for mail in self.mails])
        self.assertIn("材料不足，维持停用", self.mails[0][2])
        self.assertEqual(1, len(self.post("admin/contact-restrictions", self.admin)["restrictions"]))

        # Approve restores online distribution, closes all pending appeals for that ref, updates linked report.
        approved = self.post("admin/contact-appeals/review", self.admin,
                             id=bob_appeal["id"], action="approve", resolution="已核实为商家授权账号")
        self.assertEqual("approved", approved["status"])
        self.assertEqual([], self.post("admin/contact-restrictions", self.admin)["restrictions"])
        self.assertEqual([], self.post("works/contact-restrictions", self.bob)["restrictions"])
        admin_after = {a["id"]: a for a in self.post("admin/contact-restrictions", self.admin)["appeals"]}
        self.assertEqual("approved", admin_after[bob_appeal["id"]]["status"])
        self.assertEqual("已核实为商家授权账号", admin_after[bob_appeal["id"]]["resolution"])
        self.assertEqual("rejected", admin_after[alice_appeal["id"]]["status"])
        report_admin = self.post("admin/reports", self.admin)["reports"][0]
        self.assertEqual("restored", report_admin["status"])
        self.assertEqual("已核实为商家授权账号", report_admin["reason"])
        # Bob disabled mail; Alice enabled and affected => gets approval mail only.
        self.assertEqual(["alice@example.org"], [mail[0] for mail in self.mails[1:]])
        self.assertIn("复核已通过", self.mails[1][1])
        self.post("admin/contact-appeals/review", self.admin, status=409,
                  id=bob_appeal["id"], action="approve", resolution="重复操作")

        # Author-facing view never contains reporter data.
        alice_view = self.post("works/contact-restrictions", self.alice)
        self.assertEqual([], alice_view["restrictions"])
        self.assertNotIn("张老板", str(alice_view))
        # Authors cannot call admin routes.
        self.post("admin/contact-restrictions", self.alice, status=403)

    def test_catalog_overview_hides_contact_flag_when_only_contact_field_disabled(self):
        work = self.publish(self.alice, [
            dict(name="单联系人商家", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"], contacts=[
                dict(wechatId="only_contact_wx"),
            ]),
            dict(name="双联系人商家", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["南门"], contacts=[
                dict(wechatId="second_wx"),
                dict(phone="13800002222"),
            ]),
        ])
        before = self.post("catalog")["works"][0]
        self.assertEqual(2, before["contactMerchantCount"])
        self.assertTrue(all(entry.get("hasContacts") for entry in before["merchants"]))
        self.disable_first_contact(work)
        after = self.post("catalog")["works"][0]
        self.assertEqual(1, after["contactMerchantCount"])
        self.assertNotIn("hasContacts", after["merchants"][0])
        self.assertTrue(after["merchants"][1]["hasContacts"])
        # Public select still does not include raw contacts while #472 delivery is pending.
        selected = self.post("catalog/select", id=work["id"], contentVersion=work["contentVersion"],
                             entryIds=[work["entryIds"][1]])["content"]
        self.assertNotIn("second_wx", str(selected))
        self.assertNotIn("13800002222", str(selected))

    def test_email_failure_never_rolls_back_disable_and_preferences_default_on(self):
        work = self.publish(self.alice, self.default_merchants())

        def broken_mail(to, subject, body):
            self.mails.append((to, subject, body))
            raise OSError("SMTP offline")

        self.server.send_mail = broken_mail
        report, ref = self.disable_first_contact(work)
        self.assertEqual("disabled", self.post("reports/status", report["receiptToken"], id=report["id"])["status"])
        self.assertEqual(1, len(self.post("admin/contact-restrictions", self.admin)["restrictions"]))
        self.assertEqual(1, len(self.mails))
        self.assertEqual("alice@example.org", self.mails[0][0])
        # Even while mail keeps failing, an author appeal can still be approved and restored.
        ref = self.post("works/contact-restrictions", self.alice)["restrictions"][0]["ref"]
        appeal = self.post("works/contact-appeals", self.alice, workId=work["id"],
                           entryId=work["entryIds"][0], field="wechatId", ref=ref,
                           message="商家已授权我分享此号")
        self.assertEqual("pending", appeal["status"])
        self.assertEqual({"enabled": True}, self.post("works/notifications", self.alice))
        restored = self.post("admin/contact-appeals/review", self.admin, id=appeal["id"],
                             action="approve", resolution="已核实授权")
        self.assertEqual("approved", restored["status"])
        self.assertEqual([], self.post("admin/contact-restrictions", self.admin)["restrictions"])
        self.assertEqual(2, len(self.mails))  # 第二封邮件尝试发送并失败，但结果仍已提交。