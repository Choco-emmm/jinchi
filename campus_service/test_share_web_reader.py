import json
import sqlite3
import unittest

import catalog
import private_shares
import publication
import restrictions
import share_overview
import share_reports
from test_publication import sample


class ShareWebReaderTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.row_factory = sqlite3.Row
        self.db.executescript(publication.SCHEMA + catalog.SCHEMA + restrictions.SCHEMA
                              + private_shares.SCHEMA + share_reports.SCHEMA)
        self.now = 1800000000
        self.args = dict(installation="a" * 32, schemaVersion=2, senderAppVersion=sample()["senderAppVersion"])

    def publish(self, version, shops, **extra):
        content = dict(sample(), merchants=[dict(name=name, supplyMode="ON_SITE") for name in shops.values()], **extra)
        raw, ids = json.dumps(content), json.dumps(list(shops))
        self.db.execute("INSERT OR REPLACE INTO works VALUES ('work','author','published','',?,?,?,?)",
                        (self.now, version, raw, ids))
        self.db.execute("INSERT INTO releases VALUES ('work',?,?,?,?)", (version, self.now, raw, ids))

    def selection(self, *ids):
        data = dict(id="work", contentVersion=1, whole=not ids, entryIds=list(ids), installation="b" * 32)
        return private_shares.forward(self.db, "shares/selection", data, self.now)

    def issue(self, **data):
        return private_shares.issue(self.db, dict(self.args, **data), self.now)

    def view(self, issued):
        return share_overview.handle(self.db, dict(code=issued["code"]), self.now)

    def error(self, issued, status, reason):
        with self.assertRaises(publication.ApiError) as caught:
            self.view(issued)
        self.assertEqual((status, reason), (caught.exception.status, caught.exception.reason))

    def test_whole_selected_and_private_editions(self):
        self.publish(1, dict(a="旧店", b="次店"))
        whole, selected = self.selection(), self.selection("a", "b")
        frozen = self.issue(entries=[dict(original=dict(workId="work", entryId=k)) for k in "ab"])
        self.publish(2, dict(a="新店", c="新增"))
        self.assertEqual(["新店", "新增"], [e["name"] for e in self.view(whole)["entries"]])
        for issued, expected in [(selected, "新店"), (frozen, "旧店")]:
            result = self.view(issued)
            self.assertEqual(1, result["removedCount"])
            self.assertEqual([expected], [e["name"] for e in result["entries"]])
        self.publish(3, dict(c="新增"))
        self.error(selected, 404, "removed")
        self.error(frozen, 404, "removed")

    def test_recommendation_only_sections_and_order(self):
        for kind in ("ITEM", "PLACE"):
            with self.subTest(kind=kind):
                self.publish(1 if kind == "ITEM" else 2, {}, sections=["南门", "北门"], entryOrder=["r:b", "r:a"],
                             recommendations=[dict(id="a", name="甲", kind=kind, section="北门"),
                                              dict(id="b", name="乙", kind=kind, section="南门")])
                if kind == "ITEM":
                    issued = self.selection()
                view = self.view(issued)
                self.assertEqual(["南门", "北门"], view["sections"])
                self.assertEqual(["乙", "甲"], [e["name"] for e in view["entries"]])
                self.assertEqual(kind.lower(), view["entries"][0]["kind"])

    def test_expiry_revocation_block_and_unknown(self):
        issued = self.issue(items=[dict(kind="DISH", name="炒饭")], days=1)
        self.assertEqual("item", self.view(issued)["entries"][0]["kind"])
        self.publish(1, dict(a="早餐"))
        for share, status in [(self.selection(), 404), (self.issue(items=[dict(kind="DISH", name="饭")]), 410)]:
            private_shares.handle(self.db, "shares/revoke",
                                  dict(code=share["code"], management=share["management"]), self.now)
            self.error(share, status, "revoked")
        blocked = self.selection()
        self.db.execute("INSERT INTO share_reports(id,code,complaint,created,state) VALUES ('1',?,'',0,'blocked')",
                        (blocked["code"],))
        self.error(blocked, 410, "removed")
        self.now += 86400
        self.error(issued, 410, "expired")
        private_shares.cleanup(self.db, self.now)
        self.error(issued, 410, "expired")
        self.error(dict(code="M" + "x" * 22), 404, "share_unavailable")

    def test_contact_disable_and_qr_boundary(self):
        contact = dict(wechatId="shop_only", phone="13800000000")
        shop = dict(name="面包房", supplyMode="ONLINE_BAKERY", contacts=[contact])
        issued = self.issue(merchant=shop)
        for field, ref in publication.contact_refs(contact).items():
            self.db.execute("INSERT INTO disabled_contacts VALUES (?,?,'','','',0,0)", (field, ref))
        self.assertEqual([dict(name="面包房", location="")], self.view(issued)["entries"])
        self.assertFalse(private_shares.handle(self.db, "shares/preview", dict(code=issued["code"]), self.now)["hasContacts"])
        with self.assertRaises(publication.ApiError):
            self.issue(merchant=dict(shop, contacts=[dict(qrBase64="forbidden")]))

    def test_mixed_private_retains_local_shop_after_public_removal(self):
        self.publish(1, dict(a="早餐铺"))
        issued = self.issue(entries=[dict(original=dict(workId="work", entryId="a")),
                                     dict(merchant=dict(name="手作店", supplyMode="ON_SITE"))])
        self.db.execute("UPDATE works SET status='removed'")
        view = self.view(issued)
        self.assertEqual(1, view["removedCount"])
        self.assertEqual(["手作店"], [item["name"] for item in view["entries"]])

    def test_activity_deadline_closed_and_past_day(self):
        cutoff = (self.now + 60) * 1000
        activity = dict(merchant="早餐铺", mode="CAMPUS_GROUP_MEAL", closed=False, cutoff=cutoff)
        issued = self.issue(activity=activity)
        entry = self.view(issued)["entries"][0]
        self.assertEqual((self.now, cutoff, True), (entry["sharedAt"], entry["deadline"], entry["bookable"]))
        for change in [dict(closed=True), dict(mealDay=1)]:
            self.assertFalse(self.view(self.issue(activity=dict(activity, **change)))["entries"][0]["bookable"])
        self.now += 60
        self.assertFalse(self.view(issued)["entries"][0]["bookable"])
