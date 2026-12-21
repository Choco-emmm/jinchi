from test_auth import ServiceFixture
from test_publication import sample


class FeedbackTest(ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = self.admin = "admin-secret"
        self.mails = []
        self.server.send_mail = lambda to, subject, body: self.mails.append((to, subject, body))
        self.alice = self.login("alice@example.org")["token"]
        self.bob = self.login("bob@example.org")["token"]
        self.submitter = self.login("carol@example.org")["token"]

    def publish(self, token, name="北区午餐", merchants=None):
        content = sample()
        content["name"] = name
        if merchants is not None:
            content["merchants"] = merchants
        submitted = self.post("works/submit", token, content=content)
        admin_work = next(w for w in self.post("admin/works", self.admin)["works"] if w["id"] == submitted["id"])
        return self.post(
            "admin/review", self.admin, id=submitted["id"], entryIds=submitted["entryIds"],
            action="approve", reviewedContacts=admin_work.get("contactReview", []),
            reviewToken=admin_work["reviewToken"],
        )

    def submit(self, work, message="截单时间应为 20:30，不是 19:30", **extra):
        payload = dict(workId=work["id"], entryId=work["entryIds"][0], kind="correction", message=message)
        payload.update(extra)
        return self.post("feedback/submit", self.submitter, **payload)

    def test_route_privacy_and_author_isolation(self):
        alice_work = self.publish(self.alice, merchants=[
            dict(name="老张轻食", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["北门"]),
        ])
        bob_work = self.publish(self.bob, name="东区午餐", merchants=[
            dict(name="老张轻食（东区店）", supplyMode="CAMPUS_GROUP_MEAL", pickupPoints=["东门"]),
        ])
        self.mails.clear()
        receipt = self.submit(alice_work)
        self.assertEqual("open", receipt["status"])
        self.assertEqual("老张轻食", receipt["merchantName"])
        self.assertEqual(alice_work["id"], receipt["workId"])
        self.assertNotIn("alice@example.org", str(receipt))
        self.assertNotIn("carol@example.org", str(receipt))
        self.assertEqual(1, len(self.mails))
        to, subject, body = self.mails[0]
        self.assertEqual("alice@example.org", to)
        self.assertIn("北区午餐", subject)
        self.assertIn("截单时间应为 20:30", body)
        self.assertNotIn("bob@example.org", body)

        self.mails.clear()
        self.submit(bob_work, message="东区店只支持晚餐", kind="supplement")
        self.assertEqual(["bob@example.org"], [mail[0] for mail in self.mails])

        alice_items = self.post("works/feedback", self.alice)["feedback"]
        bob_items = self.post("works/feedback", self.bob)["feedback"]
        self.assertEqual([receipt["id"]], [item["id"] for item in alice_items])
        self.assertEqual(1, len(bob_items))
        self.assertNotEqual(alice_items[0]["id"], bob_items[0]["id"])
        for item in alice_items + bob_items:
            self.assertNotIn("alice@example.org", str(item))
            self.assertNotIn("bob@example.org", str(item))
            self.assertNotIn("carol@example.org", str(item))

        # Another author cannot read or handle Alice's feedback.
        self.assertEqual(1, len(self.post("works/feedback", self.bob)["feedback"]))
        self.post("works/feedback/handle", self.bob, 404, id=receipt["id"], action="ignore")
        self.post("works/feedback/handle", self.bob, 404, id=receipt["id"], action="adopt")
        self.assertEqual("open", self.post("works/feedback", self.alice)["feedback"][0]["status"])
        self.post("works/feedback", status=401)
        self.post("works/feedback/handle", status=401, id=receipt["id"], action="ignore")

        # Unknown, unpublished, and entry-mismatched targets are rejected.
        self.post("feedback/submit", status=404, workId="missing", entryId="x", message="你好")
        self.post("feedback/submit", status=404, workId=alice_work["id"], entryId="missing", message="你好")
        pending = self.post("works/submit", self.alice, **dict(content=sample()))
        self.post("feedback/submit", status=404, workId=pending["id"], entryId=pending["entryIds"][0], message="你好")
        self.post("feedback/submit", status=400, workId=alice_work["id"], entryId=alice_work["entryIds"][0], message="  ")
        self.post("feedback/submit", status=400, workId=alice_work["id"], entryId=alice_work["entryIds"][0], message="x", kind="report")
        self.post("feedback/submit", status=400, workId=alice_work["id"], entryId=alice_work["entryIds"][0], message="x" * 501)
        self.post("feedback/submit", status=400, workId=alice_work["id"], entryId=alice_work["entryIds"][0], message="x", authorEmail="bob@example.org")

    def test_adopt_ignore_notification_switch_and_relogin(self):
        work = self.publish(self.alice)
        first = self.submit(work, message="第一条反馈")
        second = self.submit(work, message="第二条反馈")
        third = self.submit(work, message="第三条反馈")
        self.assertEqual(3, len(self.post("works/feedback", self.alice)["feedback"]))

        # Disabled email preference keeps in-app feedback and does not queue mail.
        self.assertEqual(True, self.post("works/notifications", self.alice)["enabled"])
        self.assertEqual(False, self.post("works/notifications", self.alice, enabled=False)["enabled"])
        self.mails.clear()
        fourth = self.submit(work, message="关闭邮件后的反馈")
        self.assertEqual([], self.mails)
        self.assertIn(fourth["id"], [item["id"] for item in self.post("works/feedback", self.alice)["feedback"]])

        # Re-enabling email queues a notification, and SMTP failure never drops the feedback.
        self.assertEqual(True, self.post("works/notifications", self.alice, enabled=True)["enabled"])
        self.mails.clear()
        fifth = self.submit(work, message="重开邮件后的反馈")
        self.assertEqual(1, len(self.mails))

        def fail_mail(to, subject, body):
            raise OSError("smtp down")
        self.server.send_mail = fail_mail
        sixth = self.submit(work, message="邮件投递失败的反馈")
        self.server.send_mail = lambda to, subject, body: self.mails.append((to, subject, body))
        listed = {item["id"]: item for item in self.post("works/feedback", self.alice)["feedback"]}
        self.assertEqual("open", listed[sixth["id"]]["status"])

        # Handle actions are limited to open items, and other authors get 404.
        self.post("works/feedback/handle", self.bob, 404, id=first["id"], action="adopt")
        self.assertEqual("adopted", self.post("works/feedback/handle", self.alice, id=first["id"], action="adopt")["status"])
        self.post("works/feedback/handle", self.alice, 409, id=first["id"], action="ignore")
        self.assertEqual("ignored", self.post("works/feedback/handle", self.alice, id=second["id"], action="ignore")["status"])
        self.post("works/feedback/handle", self.alice, 400, id=third["id"], action="delete")
        self.post("works/feedback/handle", self.alice, 400, id=third["id"], action="adopt", extra=True)

        # Logging in again on another device restores statuses; Bob still sees none of it.
        self.now += 61
        relogin = self.login("alice@example.org")["token"]
        restored = {item["id"]: item for item in self.post("works/feedback", relogin)["feedback"]}
        self.assertEqual("adopted", restored[first["id"]]["status"])
        self.assertEqual("ignored", restored[second["id"]]["status"])
        self.assertEqual("open", restored[third["id"]]["status"])
        self.assertEqual("open", restored[fourth["id"]]["status"])
        self.assertEqual("open", restored[fifth["id"]]["status"])
        self.assertEqual("open", restored[sixth["id"]]["status"])
        self.assertEqual([], self.post("works/feedback", self.bob)["feedback"])

        # A removed work refuses new feedback; ordinary reports still route to author feedback.
        self.post("admin/review", self.admin, id=work["id"], entryIds=work["entryIds"], action="remove", reason="下架")
        self.post("feedback/submit", status=404, workId=work["id"], entryId=work["entryIds"][0], message="还能看到吗")
        response = self.post(
            "reports/submit", status=400,
            workId="x", entryId="y", kind="correction", source="app",
            targetField="name", claim="名称写错了",
        )
        self.assertEqual("correction_uses_author_feedback", response["error"])