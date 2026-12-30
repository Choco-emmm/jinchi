from contextlib import closing
import json
import sqlite3

import server
import test_auth
from test_publication import sample


class ModerationTest(test_auth.ServiceFixture):
    def setUp(self):
        super().setUp()
        self.server.admin_token = self.admin = "admin"
        self.author = self.login("alice@example.org")
        self.token = self.author["token"]
        self.owner = self.author["id"]

    def publish(self, name="午餐"):
        return self.post("works/submit", self.token, content=dict(sample(), name=name))

    def test_startup_migrates_once_and_retains_return_reason(self):
        first = self.publish()
        self.post("works/takedown", self.token, id=first["id"])
        saved = dict(sample(), chapters=[{"title": "原分组"}])
        draft = dict(sample(), name="新版", chapters=[{"title": "篡改"}])
        draft["merchants"][0]["contacts"] = [dict(phone="13800000000")]
        with closing(sqlite3.connect(self.server.database)) as db, db:
            db.execute("UPDATE releases SET content=?", (json.dumps(saved),))
            db.execute("UPDATE works SET status='pending',content=?", (json.dumps(draft),))
            for key in ("pending", "returned"):
                db.execute("INSERT INTO works VALUES (?,?,?,'原原因',?,0,?,?)",
                           (key, self.owner, key, self.now, json.dumps(draft), json.dumps([key])))
        for _ in range(2):
            with server.make_server(self.server.database, self.receive, lambda: self.now, port=0):
                pass
        works = {w["id"]: w for w in self.post("works/mine", self.token)["works"]}
        self.assertEqual(("returned", "原原因"), (works["returned"]["status"], works["returned"]["reason"]))
        for key, number in ((first["id"], 2), ("pending", 1)):
            item = works[key]
            self.assertEqual(("published", "", number), (item["status"], item["reason"], item["contentVersion"]))
            self.assertNotIn("removed_by", item)
        self.assertEqual(saved["chapters"], works[first["id"]]["content"]["chapters"])
        self.assertNotIn("chapters", works["pending"]["content"])
        self.assertEqual(2, len(self.post("catalog")["works"]))
        with closing(sqlite3.connect(self.server.database)) as db:
            self.assertEqual(2, db.execute("SELECT COUNT(*) FROM release_contacts").fetchone()[0])
            self.assertEqual(1, db.execute("SELECT COUNT(*) FROM publish_events").fetchone()[0])
        fixed = self.post("works/submit", self.token, id="returned", content=dict(sample(), name="已改名"))
        self.assertEqual(("published", "", 1), (fixed["status"], fixed["reason"], fixed["contentVersion"]))

    def test_rolling_limits_count_revisions_but_not_retries(self):
        work = self.publish()
        for index in range(1, 20):
            if index % 5 == 0:
                error = self.post("works/submit", self.token, 429, content=sample())
                self.assertEqual(dict(error="rate_limited", detail="每小时最多发布或修订 5 次，请稍后再试"), error)
                self.now += 3600
            args = dict(id=work["id"], baseVersion=index, entryIds=work["entryIds"],
                        content=dict(sample(), name=f"修订{index}"), requireReview=True)
            work = self.post("works/submit", self.token, **args)
            self.assertEqual(index + 1, work["contentVersion"])
            self.assertEqual(work, self.post("works/submit", self.token, **args))
        self.now += 3600
        error = self.post("works/submit", self.token, 429, content=sample())
        self.assertEqual(dict(error="rate_limited", detail="每天最多发布或修订 20 次，请明天再试"), error)
        other = self.login("bob@example.org")
        self.post("works/submit", other["token"], content=sample())
        self.now += 86400 - 4 * 3600
        self.publish()

    def test_ban_replacement_takedown_and_unban(self):
        first = self.publish()
        self.now += 10
        second = self.publish("晚餐")
        args = dict(authorId=self.owner, reason="批量广告")
        for reason in ("", " ", "a" * 501):
            self.post("admin/authors/ban", self.admin, 400, authorId=self.owner, reason=reason, takedownPublished=True)
        ban = self.post("admin/authors/ban", self.admin, takedownPublished=False, **args)
        self.assertEqual(dict(args, banned=True, takedownCount=0), ban)
        rows = self.post("admin/works", self.admin)["works"]
        self.assertEqual([second["id"], first["id"]], [r["id"] for r in rows])
        for row in rows:
            self.assertIs(row["authorBanned"], True)
            self.assertEqual((self.owner, "批量广告", "published"),
                             (row["authorId"], row["authorBanReason"], row["status"]))
        self.assertEqual(2, self.post("admin/authors/bans", self.admin)["bans"][0]["publishedCount"])
        error = dict(error="author_banned", detail=args["reason"])
        self.assertEqual(error, self.post("works/submit", self.token, 403, content=sample()))
        self.assertEqual(error, self.post("works/submit", self.token, 403, id=first["id"], content={}))
        ban = self.post("admin/authors/ban", self.admin, takedownPublished=True, **args)
        self.assertEqual(2, ban["takedownCount"])
        self.assertEqual(error, self.post("works/submit", self.token, 403, id=first["id"]))
        self.assertEqual([dict(args, nickname=self.author["nickname"], createdAt=self.now,
                               publishedCount=0, removedCount=2)], self.post("admin/authors/bans", self.admin)["bans"])
        result = self.post("admin/authors/unban", self.admin, authorId=self.owner)
        self.assertEqual(dict(authorId=self.owner, banned=False), result)
        self.assertEqual([], self.post("admin/authors/bans", self.admin)["bans"])
        self.assertEqual([], self.post("catalog")["works"])
        self.assertEqual({"error": "stale"}, self.post("works/submit", self.token, 409, id=first["id"]))
        self.publish()

    def test_admin_routes_require_admin(self):
        for route in ("authors/ban", "authors/unban", "authors/bans", "work-reports", "work-reports/handle"):
            self.post("admin/" + route, self.token, 403)

    def test_guest_reports_dismiss_one_and_take_down_all_remaining(self):
        work = self.publish()
        route = "work-reports/submit"
        target = dict(workId=work["id"], reasonCode="spam")
        self.post(route, status=404, workId="missing", reasonCode="other")
        self.post(route, status=400, workId=work["id"], reasonCode="unknown")
        self.post(route, status=400, note="文" * 201, **target)
        reports = []
        for device in ("one", "two", "three"):
            self.now += 1
            reports.append(self.post(route, installation=device, note="说明", **target))
        self.assertEqual(1, len(self.post("catalog")["works"]))
        listing = "admin/work-reports"
        rows = self.post(listing, self.admin)["reports"]
        self.assertEqual([r["id"] for r in reversed(reports)], [r["id"] for r in rows])
        self.assertEqual(set("id workId workName school campus authorId authorNickname workStatus reasonCode "
                             "note status createdAt handledAt handleAction".split()), set(rows[0]))
        self.assertEqual(self.owner, rows[0]["authorId"])
        for index, action in enumerate(("dismiss", "takedown")):
            key = reports[index]["id"]
            result = self.post(listing + "/handle", self.admin, id=key, action=action)
            self.assertEqual(dict(id=key, status="handled", handleAction=action), result)
            self.post(listing + "/handle", self.admin, 409, id=key, action=action)
            if index == 0:
                self.assertEqual(2, len(self.post(listing, self.admin)["reports"]))
                self.assertEqual(1, len(self.post("catalog")["works"]))
        self.assertEqual([], self.post(listing, self.admin)["reports"])
        with closing(sqlite3.connect(self.server.database)) as db:
            db.row_factory = sqlite3.Row
            rows = server.Request(self.server, db, self.admin).dispatch(listing, {"status": "all"})["reports"]
        self.assertEqual(["takedown", "takedown", "dismiss"], [r["handleAction"] for r in rows])
        removed = self.post("works/mine", self.token)["works"][0]
        self.assertEqual(("admin_takedown", "垃圾广告"), (removed["removed_by"], removed["reason"]))
        self.post(route, status=404, **target)

    def test_ip_fallback_hourly_and_duplicate_windows(self):
        ids = [self.publish()["id"] for _ in range(5)]
        self.now += 3600
        ids.append(self.publish()["id"])
        route = "work-reports/submit"
        for key in ids[:5]:
            report = self.post(route, workId=key, reasonCode="other")
            self.assertEqual("pending", report["status"])
        error = self.post(route, status=429, workId=ids[-1], reasonCode="other")
        self.assertEqual("rate_limited", error["error"])
        self.assertTrue(error["detail"])
        self.post(route, installation="separate", workId=ids[-1], reasonCode="other")
        self.post("admin/work-reports/handle", self.admin, id=report["id"], action="dismiss")
        self.now += 3600
        self.post(route, workId=ids[-1], reasonCode="other")
        self.post(route, status=429, workId=ids[4], reasonCode="other")
        self.now += 86400 - 3600
        self.post(route, workId=ids[4], reasonCode="other")
        self.post(route, status=429, workId=ids[0], reasonCode="other")
