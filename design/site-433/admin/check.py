"""Run with python -B design/site-433/admin/check.py and Playwright."""
import json
import os
import struct
import sys
import unittest
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root.parents[1] / "campus_service"))
from test_catalog import CatalogTest
from test_publication import sample


class AdminUi(CatalogTest):
    def publish_contacts(self, token=None, **changes):
        content = dict(sample(), **changes)
        work = self.post("works/submit", token or self.author, content=content)
        self.assertEqual("published", work["status"])
        return work

    def open_admin(self, page, origin):
        assets = (
            "index.html",
            "main.js",
            "style.css",
            "manifest.webmanifest",
            "sw.js",
            "icon-192.png",
            "icon-512.png",
        )
        for path in assets:
            page.route(
                origin + "admin/" + path,
                lambda route: route.fulfill(path=root / "admin" / route.request.url.split("/")[-1]),
            )
        page.goto(origin + "admin/index.html")

    def test_share_reports_require_reason_and_hide_reporter(self):
        issued = self.post("shares/private", installation="a"*32, senderAppVersion=sample()["senderAppVersion"],
                           schemaVersion=2, merchant=dict(name="面包房", supplyMode="ONLINE_BAKERY",
                                                         contacts=[dict(phone="13800000000")]))
        self.post("shares/report", code=issued["code"], message="举报人私密留言")
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = browser.new_page(viewport={"width": 360, "height": 720})
            page.set_default_timeout(5000)
            self.open_admin(page, "http://127.0.0.1:%d/" % self.server.server_port)
            page.locator("#admin-token").fill("admin")
            page.locator("#gate-submit").click()
            page.locator("#tab-reports").click()
            page.get_by_text("查看分享码举报与复核").click()
            card = page.locator("#reports-list article").filter(has_text="举报人私密留言")
            card.locator("select").select_option(index=2)
            card.get_by_text("确认处理").click()
            expect(card).to_contain_text("请填写理由")
            card.locator("textarea").fill("核实后停用电话")
            page.once("dialog", lambda dialog: dialog.accept())
            card.get_by_text("确认处理").click()
            expect(page.locator("#reports-list")).to_contain_text("暂无待处理的分享举报")
            view = self.post("shares/decisions", code=issued["code"], management=issued["management"])
            self.assertNotIn("举报人私密留言", json.dumps(view, ensure_ascii=False))
            self.assertEqual("phone", view["decisions"][0]["field"])
            browser.close()

    def test_token_gate_local_storage_and_protected_review_flow(self):
        self.publish_contacts(
            name="联系方式食单",
            merchants=[dict(
                name="老张轻食",
                supplyMode="CAMPUS_GROUP_MEAL",
                contacts=[dict(wechatId="wx_admin_secret", joinInstructions="备注东区")],
            )],
        )
        published = self.publish_contacts(
            name="已公开举报对象",
            merchants=[dict(
                name="举报商家",
                supplyMode="CAMPUS_GROUP_MEAL",
                contacts=[dict(wechatId="wx_report_target", phone="13800001111")],
            )],
        )
        report = self.post(
            "reports/submit", source="web", kind="stop_sharing", targetField="wechatId",
            workId=published["id"], entryId=published["entryIds"][0],
            reporterName="张老板", reporterContact="13900001234",
            claim="本人是商家老板，请停止分享微信号", evidence="营业执照与微信归属说明",
        )

        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = browser.new_page(viewport={"width": 320, "height": 720})
            page.set_default_timeout(4000)
            origin = "http://127.0.0.1:%d/" % self.server.server_port
            admin_requests = []
            page.on("request", lambda req: admin_requests.append(req) if "/v1/admin/" in req.url else None)
            self.open_admin(page, origin)

            # Gate is shown and no data is loaded without a token.
            expect(page.locator("#gate")).to_be_visible()
            expect(page.locator("#console")).to_be_hidden()
            expect(page.locator("body")).not_to_contain_text("联系方式食单")
            assert page.evaluate("localStorage.getItem('jinchi.admin.token') === null")
            assert page.evaluate("sessionStorage.getItem('jinchi.admin.token') === null")

            # Wrong token gets a clear 403 message and is not stored.
            page.locator("#admin-token").fill("wrong-admin-token")
            page.locator("#gate-submit").click()
            expect(page.locator("#gate-error")).to_contain_text("令牌无效")
            expect(page.locator("#console")).to_be_hidden()
            assert page.evaluate("localStorage.getItem('jinchi.admin.token') === null")
            assert page.evaluate("sessionStorage.getItem('jinchi.admin.token') === null")

            admin_requests.clear()
            # Valid token with remember stores only locally and clears token input/DOM text.
            page.locator("#admin-token").fill("admin")
            page.locator("#remember-token").check()
            page.locator("#gate-submit").click()
            expect(page.locator("#console")).to_be_visible()
            expect(page.locator("#works-list")).to_contain_text("联系方式食单")
            expect(page.locator("#gate")).to_be_hidden()
            assert page.locator("#admin-token").input_value() == ""
            assert "admin" not in page.evaluate("location.search + location.hash")
            assert page.evaluate("localStorage.getItem('jinchi.admin.token') === 'admin'")
            assert "Bearer admin" not in page.locator("body").inner_text()
            assert page.evaluate("document.body.scrollWidth <= innerWidth")

            # PWA metadata is linked and the install button only appears when the browser offers installation.
            assert page.evaluate("document.querySelector('link[rel=manifest]').href.endsWith('/admin/manifest.webmanifest')")
            expect(page.locator("#install-btn")).to_be_hidden()
            page.evaluate("""() => {
              const event = new Event('beforeinstallprompt');
              event.prompt = () => { window.__installPrompted = true; };
              event.userChoice = Promise.resolve({ outcome: 'accepted' });
              window.dispatchEvent(event);
            }""")
            expect(page.locator("#install-btn")).to_be_visible()
            page.locator("#install-btn").click()
            expect(page.locator("#install-btn")).to_be_hidden()
            assert page.evaluate("window.__installPrompted === true")

            # On a narrow phone screen, work cards are collapsed by default with a compact summary.
            card = page.locator("article", has_text="联系方式食单")
            toggle = card.get_by_role("button", name="展开核对")
            expect(toggle).to_be_visible()
            expect(card.locator(".card-body")).to_be_hidden()
            expect(card.locator(".card-summary")).to_contain_text("1 家商家")
            expect(card.locator(".card-summary")).to_contain_text("1 条联系方式")
            toggle.click()
            expect(card.locator(".card-body")).to_be_visible()
            expect(card.locator(".card-toggle")).to_have_text("收起")
            expect(card).to_contain_text("wx_admin_secret")

            expect(page).to_have_title("管理台 · 今吃")
            expect(page.locator("#console h1")).to_have_text("管理台")
            expect(page.locator("#tab-works")).to_contain_text("食单管理")
            expect(page.locator("#works-list h2")).to_have_text(["已公开举报对象", "联系方式食单"])
            expect(card).to_contain_text("已发布")
            for label in ("通过并发布", "退回修改"):
                expect(page.get_by_role("button", name=label, include_hidden=True)).to_have_count(0)
            expect(page.locator("[data-role=work-contact-confirm], [data-role=work-next]")).to_have_count(0)

            # Report review: require reason/nextStep; request supplement then verify with selected ref.
            page.locator("#tab-reports").click()
            rcard = page.locator("article[data-report-id]", has_text="举报商家")
            expect(rcard.locator(".card-body")).to_be_hidden()
            rcard.get_by_role("button", name="展开核对").click()
            expect(rcard).to_contain_text("张老板")
            expect(rcard).to_contain_text("13900001234")
            rcard.get_by_role("button", name="要求举报人补件").click()
            expect(rcard.locator(".error")).to_contain_text("请填写处理理由")
            rcard.locator("textarea[data-role=report-reason]").fill("请证明微信归属")
            rcard.locator("textarea[data-role=report-next]").fill("请补充门店招牌与微信归属说明")
            rcard.get_by_role("button", name="要求举报人补件").click()
            expect(page.locator("#global-message")).to_contain_text("要求举报人补充材料")
            expect(page.locator("#reports-list")).to_contain_text("待补充材料")

            rcard = page.locator("article[data-report-id]", has_text="举报商家")
            rcard.get_by_role("button", name="展开核对").click()
            # targetField=wechatId matches one ref; explicit selection is still validated.
            check = rcard.locator("input[data-role=report-contact-item][data-field=wechatId]")
            check.uncheck()
            rcard.locator("textarea[data-role=report-reason]").fill("已核实微信归属")
            rcard.locator("textarea[data-role=report-next]").fill("请作者更正为商家号或申请复核")
            rcard.get_by_role("button", name="核实并立即停用").click()
            expect(rcard.locator(".error")).to_contain_text("至少勾选一项")
            check.check()
            rcard.get_by_role("button", name="核实并立即停用").click()
            expect(page.locator("#global-message")).to_contain_text("已立即停用")
            saved_report = self.post("admin/reports", "admin", workId=published["id"])["reports"][0]
            self.assertEqual("disabled", saved_report["status"])
            self.assertEqual(1, len(saved_report["verifiedContacts"]))
            self.assertEqual("wechatId", saved_report["verifiedContacts"][0]["field"])
            ref = saved_report["verifiedContacts"][0]["ref"]

            # Author submits an appeal; admin sees masked active restriction and resolves it in the new tab.
            appeal = self.post(
                "works/contact-appeals", self.author,
                workId=published["id"], entryId=published["entryIds"][0],
                field="wechatId", ref=ref, message="已获商家授权，请恢复在线分发",
            )
            page.locator("#refresh-btn").click()
            page.locator("#tab-restrictions").click()
            expect(page.locator("#restrictions-list")).to_contain_text("微信号 · wx***et")
            expect(page.locator("#restrictions-list")).to_contain_text("已停用")
            acard = page.locator("article[data-appeal-id]", has_text="举报商家")
            expect(acard.locator(".card-body")).to_be_hidden()
            acard.get_by_role("button", name="展开核对").click()
            expect(acard).to_contain_text("已获商家授权")
            expect(acard).to_contain_text("wx***et")
            expect(acard).not_to_contain_text("商家老板")
            acard.get_by_role("button", name="批准恢复在线分发").click()
            expect(acard.locator(".error")).to_contain_text("请填写复核处理说明")
            acard.locator("textarea[data-role=appeal-resolution]").fill("已核实商家授权")
            acard.get_by_role("button", name="批准恢复在线分发").click()
            expect(page.locator("#global-message")).to_contain_text("已批准复核")
            expect(page.locator("#restrictions-list")).to_contain_text("当前没有停用中的联系方式")
            self.assertEqual([], self.post("admin/contact-restrictions", "admin")["restrictions"])
            restored_report = self.post("admin/reports", "admin", workId=published["id"])["reports"][0]
            self.assertEqual("restored", restored_report["status"])
            self.assertEqual(appeal["id"], self.post("admin/contact-restrictions", "admin")["appeals"][0]["id"])
            page.locator("#tab-reports").click()
            expect(page.locator("#reports-list")).to_contain_text("复核后已恢复")

            # Every admin request carried Bearer token; token never appears in URL or response page DOM.
            self.assertTrue(admin_requests)
            for request in admin_requests:
                self.assertNotIn("Bearer", request.url)
                self.assertNotIn("?token", request.url)
                self.assertEqual("Bearer admin", request.headers.get("authorization"))
            page.locator("#tab-works").click()
            assert "Bearer admin" not in page.locator("body").inner_text()
            assert "Bearer admin" not in page.content()

            # Reload restores remembered local token and directly shows console.
            page.reload()
            expect(page.locator("#console")).to_be_visible()
            expect(page.locator("#works-list")).to_contain_text("已公开举报对象")
            expect(page.locator("#gate")).to_be_hidden()

            # Forget token clears both storages and returns to gate.
            page.locator("#forget-btn").click()
            expect(page.locator("#gate")).to_be_visible()
            expect(page.locator("#console")).to_be_hidden()
            assert page.evaluate("localStorage.getItem('jinchi.admin.token') === null")
            assert page.evaluate("sessionStorage.getItem('jinchi.admin.token') === null")
            expect(page.locator("body")).not_to_contain_text("已公开举报对象")
            assert page.evaluate("document.body.scrollWidth <= innerWidth")
            browser.close()

    def test_work_remove_and_session_only_token(self):
        work = self.publish_contacts(name="待下架作品")
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = browser.new_page(viewport={"width": 1280, "height": 900})
            page.set_default_timeout(4000)
            origin = "http://127.0.0.1:%d/" % self.server.server_port
            self.open_admin(page, origin)
            page.locator("#admin-token").fill("admin")
            page.locator("#gate-submit").click()
            expect(page.locator("#console")).to_be_visible()
            # Session-only token is in sessionStorage, not localStorage.
            assert page.evaluate("sessionStorage.getItem('jinchi.admin.token') === 'admin'")
            assert page.evaluate("localStorage.getItem('jinchi.admin.token') === null")
            card = page.locator("article", has_text="待下架作品")
            # Desktop keeps cards expanded and hides the phone-only collapse control.
            expect(card.locator(".card-body")).to_be_visible()
            expect(card.locator(".card-toggle")).to_be_hidden()
            card.get_by_role("button", name="下架", exact=True).click()
            expect(card.locator(".error")).to_contain_text("必须填写处理原因")
            card.locator("textarea[data-role=work-reason]").fill("商家申请下架")
            card.get_by_role("button", name="下架", exact=True).click()
            expect(page.locator("#global-message")).to_contain_text("已下架《待下架作品》")
            row = next(w for w in self.post("admin/works", "admin")["works"] if w["id"] == work["id"])
            self.assertEqual(("removed", "商家申请下架"), (row["status"], row["reason"]))
            card.get_by_role("button", name="恢复上架").click()
            expect(card.locator(".status")).to_have_text("已发布")
            row = next(w for w in self.post("admin/works", "admin")["works"] if w["id"] == work["id"])
            self.assertEqual(("published", ""), (row["status"], row["reason"]))
            # Page source/scripts never contain the admin token.
            for name in ("index.html", "main.js", "style.css", "manifest.webmanifest", "sw.js"):
                self.assertNotIn("CAMPUS_ADMIN_TOKEN=", (root / "admin" / name).read_text(encoding="utf-8"))
            browser.close()

    def login_admin(self, browser):
        page = browser.new_page()
        self.open_admin(page, "http://127.0.0.1:%d/" % self.server.server_port)
        page.locator("#admin-token").fill("admin")
        page.locator("#gate-submit").click()
        expect(page.locator("#console")).to_be_visible()
        return page

    def test_author_ban_with_and_without_takedown(self):
        self.publish_contacts(name="早餐推荐")
        self.publish_contacts(name="午餐推荐")
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = self.login_admin(browser)
            card = page.locator("#works-list article", has_text="早餐推荐")
            bans = page.locator("#bans-list")
            page.locator("summary", has_text="已封禁作者").click()
            card.get_by_role("button", name="封禁作者").click()
            expect(card.locator(".error")).to_contain_text("必须填写处理原因")
            for remove in (False, True):
                card.locator("[data-role=ban-reason]").fill("反复发布广告")
                card.get_by_label("同时下架该作者所有已发布食单").set_checked(remove)
                card.get_by_role("button", name="封禁作者").click()
                expect(bans).to_contain_text("反复发布广告")
                expect(bans).to_contain_text("已发布 0 · 已下架 2" if remove else "已发布 2 · 已下架 0")
                ban, = self.post("admin/authors/bans", "admin")["bans"]
                for field in ("nickname", "authorId"):
                    expect(bans).to_contain_text(ban[field])
                expect(card).to_contain_text(ban["authorId"])
                expect(card).to_contain_text("作者已封禁")
                expect(card).to_contain_text("反复发布广告")
                (bans if remove else card).get_by_role("button", name="解除封禁").click()
                expect(bans).to_contain_text("暂无已封禁作者")
                works = self.post("admin/works", "admin")["works"]
                self.assertEqual(["removed" if remove else "published"] * 2, [w["status"] for w in works])
                self.assertFalse(any(w["authorBanned"] for w in works))
            browser.close()

    def test_anonymous_work_reports_dismiss_and_takedown(self):
        work = self.publish_contacts(name="被举报食单")
        for code in ("spam", "irrelevant", "inappropriate_media", "other"):
            result = self.post("work-reports/submit", workId=work["id"], reasonCode=code,
                               installation=code, note="广告说明" if code == "spam" else "")
            self.assertEqual("pending", result["status"])
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = self.login_admin(browser)
            page.locator("summary", has_text="违规举报").click()
            queue = page.locator("#violations-list")
            for text in ("被举报食单", "已发布", "垃圾广告", "内容无关", "违规图文", "其他", "广告说明"):
                expect(queue).to_contain_text(text)
            queue.locator("article", has_text="内容无关").get_by_role("button", name="忽略举报").click()
            expect(queue.locator("article")).to_have_count(3)
            expect(queue).not_to_contain_text("内容无关")
            self.assertEqual("published", self.post("admin/works", "admin")["works"][0]["status"])
            queue.locator("article", has_text="垃圾广告").get_by_role("button", name="下架该食单").click()
            expect(queue).to_contain_text("暂无待处理的违规举报")
            row = self.post("admin/works", "admin")["works"][0]
            self.assertEqual(("removed", "垃圾广告"), (row["status"], row["reason"]))
            import http.client
            conn = http.client.HTTPConnection(*self.server.server_address, timeout=5)
            try:
                conn.request("POST", "/v1/admin/work-reports", json.dumps({"status": "all"}),
                             {"Content-Type": "application/json", "Authorization": "Bearer admin"})
                reports = json.load(conn.getresponse())["reports"]
            finally:
                conn.close()
            self.assertCountEqual(["dismiss"] + ["takedown"] * 3, [r["handleAction"] for r in reports])
            browser.close()

    def test_download_stats_tab_renders_per_version_website_and_app_counts(self):
        summary = Path(self.directory_name) / "downloads.json"
        summary.write_text(json.dumps({
            "updatedAt": 1766470000,
            "versions": [
                {"version": "1.0.2", "web": 1, "app": 2, "total": 3,
                 "dates": [{"date": "2026-12-21", "web": 1, "app": 2, "total": 3}]},
                {"version": "1.0.11", "web": 4, "app": 3, "total": 7,
                 "dates": [
                     {"date": "2026-12-22", "web": 1, "app": 1, "total": 2},
                     {"date": "2026-12-23", "web": 3, "app": 2, "total": 5},
                 ]},
            ],
        }), encoding="utf-8")
        self.server.download_stats_path = summary
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = browser.new_page(viewport={"width": 320, "height": 720})
            page.set_default_timeout(4000)
            origin = "http://127.0.0.1:%d/" % self.server.server_port
            self.open_admin(page, origin)
            page.locator("#admin-token").fill("admin")
            page.locator("#gate-submit").click()
            expect(page.locator("#console")).to_be_visible()
            page.locator("#tab-downloads").click()
            expect(page.locator("#downloads-panel")).to_be_visible()
            expect(page.locator("#works-panel")).to_be_hidden()
            expect(page.locator("#downloads-dates .date-chip")).to_have_count(4)
            expect(page.locator("#downloads-dates button[data-date='all']")).to_have_attribute("aria-pressed", "true")
            expect(page.locator("#downloads-summary")).to_contain_text("总下载10")
            expect(page.locator("#downloads-summary")).to_contain_text("网站下载5")
            expect(page.locator("#downloads-summary")).to_contain_text("App 下载5")
            rows = page.locator("#downloads-chart .download-row")
            expect(rows).to_have_count(2)
            first = page.locator(".download-row[data-version='1.0.11']")
            expect(first).to_contain_text("v1.0.11")
            expect(first).to_contain_text("网站 4 · App 3 · 合计 7")
            second = page.locator(".download-row[data-version='1.0.2']")
            expect(second).to_contain_text("网站 1 · App 2 · 合计 3")
            assert first.locator(".bar-web").get_attribute("style").startswith("width: 57.14")
            assert first.locator(".bar-app").get_attribute("style").startswith("width: 42.85")
            page.locator("#downloads-dates button[data-date='2026-12-23']").click()
            expect(page.locator("#downloads-dates button[data-date='2026-12-23']")).to_have_attribute("aria-pressed", "true")
            expect(page.locator("#downloads-summary")).to_contain_text("总下载5")
            expect(page.locator("#downloads-summary")).to_contain_text("网站下载3")
            expect(page.locator("#downloads-summary")).to_contain_text("App 下载2")
            expect(page.locator("#downloads-chart")).to_contain_text("v1.0.11")
            expect(page.locator("#downloads-chart .download-row")).to_have_count(1)
            expect(page.locator("#downloads-chart .download-row")).to_contain_text("网站 3 · App 2 · 合计 5")
            expect(page.locator("#downloads-chart")).to_contain_text("2026-12-23")
            page.locator("#downloads-dates button[data-date='2026-12-21']").click()
            expect(page.locator("#downloads-summary")).to_contain_text("总下载3")
            expect(page.locator("#downloads-chart .download-row")).to_have_count(1)
            expect(page.locator("#downloads-chart .download-row")).to_contain_text("v1.0.2")
            page.locator("#downloads-dates button[data-date='all']").click()
            expect(page.locator("#downloads-summary")).to_contain_text("总下载10")
            expect(page.locator("#downloads-chart .download-row")).to_have_count(2)
            expect(page.locator("#downloads-updated")).to_contain_text("采集更新于")
            assert page.evaluate("document.body.scrollWidth <= innerWidth")
            page.locator("#tab-works").click()
            expect(page.locator("#works-panel")).to_be_visible()
            expect(page.locator("#downloads-panel")).to_be_hidden()
            browser.close()

    def test_pwa_manifest_icons_and_service_worker_boundary(self):
        admin = root / "admin"
        manifest = json.loads((admin / "manifest.webmanifest").read_text(encoding="utf-8"))
        self.assertEqual("今吃管理台", manifest["name"])
        self.assertEqual("standalone", manifest["display"])
        self.assertEqual("./index.html", manifest["start_url"])
        self.assertEqual("./", manifest["scope"])
        self.assertEqual("#af3515", manifest["theme_color"])
        for icon in manifest["icons"]:
            expected = int(icon["sizes"].split("x")[0])
            data = (admin / icon["src"].lstrip("./")).read_bytes()
            self.assertEqual(b"\x89PNG\r\n\x1a\n", data[:8])
            self.assertEqual((expected, expected), struct.unpack(">II", data[16:24]))

        sw = (admin / "sw.js").read_text(encoding="utf-8")
        shell = sw.split("const SHELL_ASSETS = [", 1)[1].split("];", 1)[0]
        self.assertIn("./index.html", shell)
        self.assertIn("./main.js", shell)
        self.assertNotIn("/v1/", shell)
        self.assertIn("url.pathname.startsWith('/v1/')", sw)
        self.assertIn("request.headers.has('authorization')", sw)
        self.assertIn("request.method !== 'GET'", sw)
        main_js = (admin / "main.js").read_text(encoding="utf-8")
        self.assertIn("navigator.serviceWorker.register('./sw.js', { scope: './' })", main_js)
        index = (admin / "index.html").read_text(encoding="utf-8")
        self.assertIn('rel="manifest" href="manifest.webmanifest"', index)
        self.assertIn('rel="apple-touch-icon" href="icon-192.png"', index)


if __name__ == "__main__":
    unittest.main()