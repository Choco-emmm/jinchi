import base64

from test_auth import ServiceFixture
from test_publication import sample

TINY_PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
TINY_JPEG = "/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQERMUFRUVDA8XGBYUGBIUFRT/wAALCAABAAEBAREA/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAD8AKp//2Q=="


class ReportTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = self.admin = "admin-secret"
        self.alice = self.login("alice@example.org")["token"]

    def publish_with_contacts(self, token=None, name="北区午餐", merchants=None):
        content = sample()
        content["name"] = name
        content["merchants"] = merchants or [
            dict(
                name="老张轻食",
                supplyMode="CAMPUS_GROUP_MEAL",
                pickupPoints=["北门"],
                contacts=[
                    dict(wechatId="laozhang_wx", joinInstructions="备注北区"),
                    dict(phone="13800001111"),
                ],
            ),
        ]
        submitted = self.post("works/submit", token or self.alice, content=content)
        admin_work = next(w for w in self.post("admin/works", self.admin)["works"] if w["id"] == submitted["id"])
        return self.post(
            "admin/review",
            self.admin,
            id=submitted["id"],
            entryIds=submitted["entryIds"],
            action="approve",
            reviewedContacts=admin_work.get("contactReview", []),
            reviewToken=admin_work["reviewToken"],
        )

    def submit_report(self, work, entry_index=0, source="web", **overrides):
        payload = dict(
            workId=work["id"],
            entryId=work["entryIds"][entry_index],
            kind="stop_sharing",
            source=source,
            targetField="wechatId",
            reporterName="张老板",
            reporterContact="13900009999",
            claim="本人为该商家经营者，要求停止公开分享我的个人微信号",
            evidence="门头及微信名片归属说明",
            evidenceImages=[TINY_PNG],
        )
        payload.update(overrides)
        return self.post("reports/submit", **payload)

    def test_guest_submit_from_web_and_app_without_leaking_contacts_or_takedown(self):
        work = self.publish_with_contacts()
        web_report = self.submit_report(work, source="web")
        app_report = self.submit_report(work, source="app", targetField="phone", evidenceImages=[TINY_JPEG])

        for item, expected_source in ((web_report, "web"), (app_report, "app")):
            self.assertEqual("submitted", item["status"])
            self.assertEqual(expected_source, item["source"])
            self.assertEqual(work["id"], item["workId"])
            self.assertEqual(work["entryIds"][0], item["entryId"])
            self.assertEqual("老张轻食", item["merchantName"])
            self.assertTrue(item["receiptToken"])

        # Public responses and report receipts must never leak stored contacts.
        catalog = self.post("catalog")
        selected = self.post("catalog/select", id=work["id"], contentVersion=1, entryIds=work["entryIds"])
        for secret in ("laozhang_wx", "备注北区", "13800001111"):
            self.assertNotIn(secret, str([web_report, app_report, catalog, selected]))

        # Submitting a report never automatically unpublishes the work or strips catalog coverage.
        self.assertEqual(1, len(catalog["works"]))
        self.assertEqual("published", self.post("works/mine", self.alice)["works"][0]["status"])
        self.assertTrue(catalog["works"][0]["merchants"][0]["hasContacts"])

    def test_ordinary_data_correction_is_rejected_from_report_flow(self):
        work = self.publish_with_contacts()
        for kind in ("correction", "data_correction", "feedback"):
            body = self.post(
                "reports/submit",
                status=400,
                workId=work["id"],
                entryId=work["entryIds"][0],
                kind=kind,
                source="web",
                reporterName="热心同学",
                reporterContact="student@example.org",
                claim="截单时间改成11点了",
                evidence="群公告截图说明",
            )
            self.assertEqual("correction_uses_author_feedback", body["error"])
        self.assertEqual([], self.post("admin/reports", self.admin)["reports"])

    def test_supplement_reject_and_verify_ready_lifecycle(self):
        work = self.publish_with_contacts()
        first = self.submit_report(work, source="web")
        second = self.submit_report(work, source="app", targetField="phone")

        admin_list = {r["id"]: r for r in self.post("admin/reports", self.admin)["reports"]}
        r1 = admin_list[first["id"]]
        self.assertEqual("张老板", r1["reporterName"])
        self.assertEqual("13900009999", r1["reporterContact"])
        self.assertEqual([TINY_PNG], r1["evidenceImages"])
        self.assertEqual(2, len(r1["merchantContacts"]))
        self.assertEqual("laozhang_wx", r1["merchantContacts"][0]["wechatId"])

        # Missing reason or nextStep is rejected.
        self.post(
            "admin/reports/review",
            self.admin,
            status=400,
            id=first["id"],
            reviewToken=r1["reviewToken"],
            action="request_supplement",
            reason="请补充证明",
            nextStep="",
        )

        # Admin requests supplement.
        asked = self.post(
            "admin/reports/review",
            self.admin,
            id=first["id"],
            reviewToken=r1["reviewToken"],
            action="request_supplement",
            reason="请补充营业执照或微信名片截图",
            nextStep="使用回执码上传补充材料后将继续核实",
        )
        self.assertEqual("needs_supplement", asked["status"])

        # Reporter checks status and sees reason + nextStep, with zero work contacts leaked.
        status_view = self.post("reports/status", first["receiptToken"], id=first["id"])
        self.assertEqual("needs_supplement", status_view["status"])
        self.assertEqual("请补充营业执照或微信名片截图", status_view["reason"])
        self.assertEqual("使用回执码上传补充材料后将继续核实", status_view["nextStep"])
        for secret in ("laozhang_wx", "备注北区", "13800001111"):
            self.assertNotIn(secret, str(status_view))

        # Reporter submits supplement -> back to submitted; stale admin reviewToken fails with 409.
        self.now += 30
        supplemented = self.post(
            "reports/supplement",
            first["receiptToken"],
            id=first["id"],
            note="已补充门店营业执照和本人微信名片截图",
            evidenceImages=[TINY_JPEG],
        )
        self.assertEqual("submitted", supplemented["status"])
        self.assertEqual(1, supplemented["supplementCount"])
        self.assertEqual("", supplemented["reason"])
        self.post(
            "admin/reports/review",
            self.admin,
            status=409,
            id=first["id"],
            reviewToken=asked["reviewToken"],
            action="verify_disable",
            reason="核实通过",
            nextStep="进入停用队列",
            verifiedContacts=[dict(
                index=0,
                field="wechatId",
                ref=r1["merchantContacts"][0]["refs"]["wechatId"],
            )],
        )

        # Re-read updated report, verify for disablement (ready for next step).
        refreshed = next(r for r in self.post("admin/reports", self.admin)["reports"] if r["id"] == first["id"])
        self.assertEqual(1, len(refreshed["supplements"]))
        self.assertEqual("已补充门店营业执照和本人微信名片截图", refreshed["supplements"][0]["note"])
        target_ref = refreshed["merchantContacts"][0]["refs"]["wechatId"]
        verified = self.post(
            "admin/reports/review",
            self.admin,
            id=first["id"],
            reviewToken=refreshed["reviewToken"],
            action="verify_disable",
            reason="已核实请求人为商家经营者",
            nextStep="已加入待停用处理队列，等待执行单项停用",
            verifiedContacts=[dict(index=0, field="wechatId", ref=target_ref)],
        )
        self.assertEqual("verified_ready", verified["status"])
        self.assertEqual(
            [dict(entryId=work["entryIds"][0], index=0, field="wechatId", ref=target_ref)],
            verified["verifiedContacts"],
        )

        # Queryable as pending next-step queue for disablement.
        queue = self.post("admin/reports", self.admin, reportStatus="verified_ready")["reports"]
        self.assertEqual([first["id"]], [item["id"] for item in queue])

        # Reporter sees verified_ready result & brief reason, cannot supplement after decision.
        reporter_done = self.post("reports/status", first["receiptToken"], id=first["id"])
        self.assertEqual("verified_ready", reporter_done["status"])
        self.assertEqual("已核实请求人为商家经营者", reporter_done["reason"])
        self.assertEqual("已加入待停用处理队列，等待执行单项停用", reporter_done["nextStep"])
        self.assertNotIn(target_ref, str(reporter_done))
        self.assertNotIn("laozhang_wx", str(reporter_done))
        self.post("reports/supplement", first["receiptToken"], status=409, id=first["id"], note="再补一条")

        # Reject the second report with reason and nextStep.
        r2 = admin_list[second["id"]]
        rejected = self.post(
            "admin/reports/review",
            self.admin,
            id=second["id"],
            reviewToken=r2["reviewToken"],
            action="reject",
            reason="提交的证明与涉事电话无法对应",
            nextStep="请准备清晰权属证明后重新提交，若是营业时间纠错请向作者反馈",
        )
        self.assertEqual("rejected", rejected["status"])
        reporter_rejected = self.post("reports/status", second["receiptToken"], id=second["id"])
        self.assertEqual("rejected", reporter_rejected["status"])
        self.assertEqual("提交的证明与涉事电话无法对应", reporter_rejected["reason"])
        self.assertEqual("请准备清晰权属证明后重新提交，若是营业时间纠错请向作者反馈", reporter_rejected["nextStep"])
        self.post("reports/supplement", second["receiptToken"], status=409, id=second["id"], note="申诉")

        # Neither rejection nor verified_ready automatically unpublishes the work.
        self.assertEqual(1, len(self.post("catalog")["works"]))
        self.assertEqual("published", self.post("works/mine", self.alice)["works"][0]["status"])

    def test_same_name_merchants_are_isolated_across_entries_and_works(self):
        bob = self.login("bob@example.org")["token"]
        work_a = self.publish_with_contacts(
            token=self.alice,
            name="东区清单",
            merchants=[
                dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", contacts=[dict(wechatId="wx_east")]),
                dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", contacts=[dict(wechatId="wx_west")]),
            ],
        )
        work_b = self.publish_with_contacts(
            token=bob,
            name="南区清单",
            merchants=[
                dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", contacts=[dict(wechatId="wx_south")]),
            ],
        )
        admin_works = {w["id"]: w for w in self.post("admin/works", self.admin)["works"]}
        east_ref = admin_works[work_a["id"]]["contactReview"][0]["refs"]["wechatId"]
        west_ref = admin_works[work_a["id"]]["contactReview"][1]["refs"]["wechatId"]
        south_ref = admin_works[work_b["id"]]["contactReview"][0]["refs"]["wechatId"]

        report = self.submit_report(work_a, entry_index=0, source="web")
        admin_report = self.post("admin/reports", self.admin, workId=work_a["id"])["reports"][0]
        self.assertEqual(work_a["entryIds"][0], admin_report["entryId"])
        self.assertEqual(["wx_east"], [c["wechatId"] for c in admin_report["merchantContacts"]])
        self.assertNotIn("wx_west", str(admin_report))
        self.assertNotIn("wx_south", str(admin_report))

        # Admin cannot attach contacts from another same-name merchant (same work or another work).
        for foreign_ref in (west_ref, south_ref):
            self.post(
                "admin/reports/review",
                self.admin,
                status=400,
                id=report["id"],
                reviewToken=admin_report["reviewToken"],
                action="verify_disable",
                reason="核实通过",
                nextStep="待停用",
                verifiedContacts=[dict(index=0, field="wechatId", ref=foreign_ref)],
            )

        verified = self.post(
            "admin/reports/review",
            self.admin,
            id=report["id"],
            reviewToken=admin_report["reviewToken"],
            action="verify_disable",
            reason="核实东区条目联系方式归属",
            nextStep="待执行东区条目单项停用",
            verifiedContacts=[dict(index=0, field="wechatId", ref=east_ref)],
        )
        self.assertEqual(work_a["entryIds"][0], verified["verifiedContacts"][0]["entryId"])
        self.assertEqual([], self.post("admin/reports", self.admin, workId=work_b["id"])["reports"])

    def test_cross_role_permissions_and_author_cannot_see_reporter_materials(self):
        bob = self.login("bob@example.org")["token"]
        work = self.publish_with_contacts(token=self.alice)
        pending_work = self.post("works/submit", bob, content=sample())

        # Pending work or unknown entry cannot be reported.
        self.post(
            "reports/submit",
            status=404,
            workId=pending_work["id"],
            entryId=pending_work["entryIds"][0],
            kind="stop_sharing",
            source="app",
            reporterName="李老板",
            reporterContact="13900008888",
            claim="停用请求",
            evidence="说明",
        )
        self.post(
            "reports/submit",
            status=404,
            workId=work["id"],
            entryId="nonexistent-entry",
            kind="stop_sharing",
            source="web",
            reporterName="李老板",
            reporterContact="13900008888",
            claim="停用请求",
            evidence="说明",
        )

        # Invalid evidence images rejected.
        oversized = base64.b64encode(b"\x89PNG\r\n\x1a\n" + b"\x00" * (256 * 1024)).decode()
        for bad_images in (["not-base64"], ["c2VjcmV0"], [oversized], [TINY_PNG, TINY_PNG, TINY_PNG]):
            self.post(
                "reports/submit",
                status=400,
                workId=work["id"],
                entryId=work["entryIds"][0],
                kind="stop_sharing",
                source="web",
                reporterName="张老板",
                reporterContact="13900009999",
                claim="要求停用",
                evidence="说明",
                evidenceImages=bad_images,
            )

        first = self.submit_report(
            work,
            source="web",
            reporterName="张大厨本人",
            reporterContact="boss_private_13999990000",
            claim="请停止公开我的私人微信",
            evidence="私人营业执照号91310000SECRET",
        )
        second = self.submit_report(work, source="app", reporterName="另一举报人", reporterContact="other@example.org")

        # Author views contain zero reporter identity, contact info, or evidence.
        author_mine = self.post("works/mine", self.alice)
        author_v1 = self.post("works/version", self.alice, id=work["id"], version=1)
        author_me = self.post("auth/me", self.alice)
        for private in ("张大厨本人", "boss_private_13999990000", "私人营业执照号91310000SECRET", TINY_PNG, first["id"]):
            self.assertNotIn(private, str([author_mine, author_v1, author_me]))

        # Anonymous cannot query or supplement.
        self.post("reports/status", status=401, id=first["id"])
        self.post("reports/supplement", status=401, id=first["id"], note="匿名补件")

        # Other reporter, authors, and admin token cannot query or supplement reporter's report.
        for wrong_token in (second["receiptToken"], self.alice, bob, self.admin):
            self.post("reports/status", wrong_token, status=403, id=first["id"])
            self.post("reports/supplement", wrong_token, status=403, id=first["id"], note="越权补件")

        # Reporter token cannot access author or admin endpoints.
        self.post("works/mine", first["receiptToken"], status=401)
        self.post("auth/me", first["receiptToken"], status=401)
        self.post("admin/reports", first["receiptToken"], status=403)
        self.post("admin/reports/review", first["receiptToken"], status=403, id=first["id"])
        self.post("admin/works", first["receiptToken"], status=403)

        # Authors and anonymous cannot access admin report endpoints.
        for non_admin in (None, self.alice, bob):
            self.post("admin/reports", non_admin, status=403)
            self.post("admin/reports/review", non_admin, status=403, id=first["id"])

        # Disabled admin token blocks admin report access too.
        self.server.admin_token = ""
        self.post("admin/reports", self.admin, status=403)


