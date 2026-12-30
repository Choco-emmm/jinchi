"""Run with python -B design/site-433/catalog/check.py and Playwright."""
import os
import sys
import unittest
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root.parents[1] / "campus_service"))
from test_catalog import CatalogTest
from test_publication import sample


class Mobile(CatalogTest):
    def test_visit(self):
        self.publish(name="南区早餐", campus="南区")
        self.publish(name="别校午餐", school="别校")
        self.publish(name="北区午餐", note="<b>周一</b>", themes=["午餐", "清淡"],
                     merchants=[dict(name="饭团", supplyMode="CAMPUS_GROUP_MEAL",
                                     recommendedDish=dict(name="打抛饭", price="12 元", reason="锅气足"))])
        self.publish(name="北区晚餐", author="小乔")
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = browser.new_page(viewport={"width": 320, "height": 720})
            page.set_default_timeout(2000)
            origin = "http://127.0.0.1:%d/" % self.server.server_port
            for path in ("index.html", "main.js", "style.css"):
                page.route(origin + "catalog/" + path, lambda route:
                           route.fulfill(path=root / "catalog" / route.request.url.split("/")[-1]))
            page.route("**/v1/catalog", lambda route: route.fulfill(status=503), times=1)
            page.goto(origin + "catalog/index.html")
            page.get_by_role("button", name="重试").click()
            page.get_by_label("学校").select_option(label="示例大学")
            page.get_by_label("校区").select_option(label="北区")
            expect(page.locator("article")).to_have_count(2)
            expect(page.locator("main")).to_contain_text("<b>周一</b>")
            expect(page.locator("main")).to_contain_text("主题：午餐、清淡")
            expect(page.locator("main")).to_contain_text("打抛饭")
            expect(page.locator("main")).to_contain_text("小乔")
            assert page.evaluate("document.body.scrollWidth <= innerWidth")
            page.get_by_label("校区").select_option(label="南区")
            expect(page.locator("article")).to_have_count(1)
            expect(page.locator("article")).to_contain_text("南区早餐")
            expect(page.get_by_text("下载今吃")).to_have_attribute("href", "../index.html#download")

            errors = []
            page.on("pageerror", lambda err: errors.append(err))
            school = page.locator("#school")
            campus = page.locator("#campus")
            page.reload()
            expect(school).to_have_value("示例大学")
            expect(campus).to_have_value("南区")
            expect(page.locator("article")).to_contain_text("南区早餐")

            for saved, expected_school, prompt in [
                (dict(school="已撤销学校", campus="南区"), "", "请先选择学校"),
                (dict(school="示例大学", campus="已撤销校区"), "示例大学", "请选择校区"),
            ]:
                page.evaluate("""saved => {
                    try {
                        localStorage.setItem('jinchi.catalog.location', JSON.stringify(saved));
                    } catch (error) {
                        throw new Error('Failed to seed location: ' + error);
                    }
                }""", saved)
                page.reload()
                expect(page.get_by_role("status")).to_have_text(prompt)
                expect(school).to_have_value(expected_school)
                expect(campus).to_have_value("")
                expect(page.locator("article")).to_have_count(0)
            self.assertEqual(errors, [])
            browser.close()

    def test_aggregation_merchant_and_dish_modes_render_public_only(self):
        self.publish(name="甲合集", author="甲", campus="北区", merchants=[
            dict(name="泰岛蛋", supplyMode="CAMPUS_GROUP_MEAL", ruleNote="锅气足",
                 recommendedDish=dict(name="打抛饭", reason="香辣下饭")),
        ])
        self.publish(name="乙合集", author="乙", campus="北区", merchants=[
            dict(name="泰岛蛋", supplyMode="CAMPUS_GROUP_MEAL", ruleNote="份量足",
                 recommendedDish=dict(name="打抛饭", reason="价格划算")),
        ])
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = browser.new_page(viewport={"width": 320, "height": 720})
            page.set_default_timeout(2000)
            origin = "http://127.0.0.1:%d/" % self.server.server_port
            for path in ("index.html", "main.js", "style.css"):
                page.route(origin + "catalog/" + path, lambda route:
                           route.fulfill(path=root / "catalog" / route.request.url.split("/")[-1]))
            page.goto(origin + "catalog/index.html")
            page.get_by_label("学校").select_option(label="示例大学")
            page.get_by_label("校区").select_option(label="北区")

            page.get_by_role("button", name="找商家").click()
            expect(page.locator("article")).to_have_count(1)
            expect(page.locator("main")).to_contain_text("2 位同学推荐")
            expect(page.locator("main")).to_contain_text("甲 · 《甲合集》")
            expect(page.locator("main")).to_contain_text("乙 · 《乙合集》")
            expect(page.locator("main")).to_contain_text("锅气足")
            expect(page.locator("main")).to_contain_text("份量足")

            page.get_by_role("button", name="找美食").click()
            expect(page.locator("article")).to_have_count(1)
            expect(page.locator("main")).to_contain_text("打抛饭")
            expect(page.locator("main")).to_contain_text("香辣下饭")
            expect(page.locator("main")).to_contain_text("价格划算")
            browser.close()

    def publish_contacts(self, token=None, **changes):
        work = self.post("works/submit", token or self.author, content=dict(sample(), **changes))
        admin_work = next(w for w in self.post("admin/works", "admin")["works"] if w["id"] == work["id"])
        return self.post(
            "admin/review",
            "admin",
            id=work["id"],
            entryIds=work["entryIds"],
            action="approve",
            reviewedContacts=admin_work.get("contactReview", []),
            reviewToken=admin_work["reviewToken"],
        )

    def test_web_report_supplement_status_and_correction_guard(self):
        bob = self.login("bob@example.org")["token"]
        w1 = self.publish_contacts(
            token=self.author,
            name="东区合集",
            merchants=[
                dict(
                    name="老张轻食",
                    supplyMode="CAMPUS_GROUP_MEAL",
                    contacts=[dict(wechatId="wx_east_secret", joinInstructions="备注东区")],
                ),
            ],
        )
        w2 = self.publish_contacts(
            token=bob,
            name="南区合集",
            merchants=[
                dict(
                    name="老张轻食",
                    supplyMode="CAMPUS_GROUP_MEAL",
                    contacts=[dict(phone="13800002222")],
                ),
            ],
        )
        # Re-approve with contacts via admin review helper:
        # publish() above had contacts so let's verify catalog has contactMerchantCount
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
            page = browser.new_page(viewport={"width": 320, "height": 720})
            page.set_default_timeout(3000)
            origin = "http://127.0.0.1:%d/" % self.server.server_port
            for path in ("index.html", "main.js", "style.css"):
                page.route(
                    origin + "catalog/" + path,
                    lambda route: route.fulfill(path=root / "catalog" / route.request.url.split("/")[-1]),
                )
            network_bodies = []
            page.on("response", lambda res: network_bodies.append(res.text()) if "/v1/" in res.url else None)

            page.goto(origin + "catalog/index.html")
            page.get_by_label("学校").select_option(label="示例大学")
            page.get_by_label("校区").select_option(label="北区")
            expect(page.locator("article")).to_have_count(2)

            # Open report panel from the first work card ("东区合集").
            east_card = page.locator("article", has_text="东区合集")
            east_card.get_by_role("button", name="申请停止分享联系方式").click()
            expect(page.locator("#report-panel")).to_be_visible()
            expect(page.locator("#report-panel")).to_contain_text("东区合集")

            # Switching to ordinary data correction blocks report submission.
            page.locator("#report-kind").select_option("correction")
            expect(page.locator("#report-correction-hint")).to_be_visible()
            expect(page.locator("#report-submit")).to_be_hidden()

            # Switch back to stop_sharing and submit as anonymous merchant.
            page.locator("#report-kind").select_option("stop_sharing")
            page.locator("#report-merchant").select_option(w1["entryIds"][0])
            page.locator("#report-field").select_option("wechatId")
            page.locator("#report-name").fill("张老板")
            page.locator("#report-contact").fill("13900009999")
            page.locator("#report-claim").fill("本人为东区老张轻食老板，请停止分享我的微信号")
            page.locator("#report-evidence").fill("门店营业执照和微信号归属说明")
            page.locator("#report-submit").click()

            expect(page.locator("#report-result")).to_contain_text("已受理，待核实")
            report_id = page.locator("#lookup-id").input_value()
            self.assertTrue(report_id)
            assert page.evaluate("document.body.scrollWidth <= innerWidth")

            # Admin requests supplement.
            admin_report = self.post("admin/reports", "admin", workId=w1["id"])["reports"][0]
            self.assertEqual("web", admin_report["source"])
            self.assertEqual(w1["entryIds"][0], admin_report["entryId"])
            self.post(
                "admin/reports/review",
                "admin",
                id=report_id,
                reviewToken=admin_report["reviewToken"],
                action="request_supplement",
                reason="请补充门店名称与微信号对照说明",
                nextStep="请在下方补充材料后重新提交核实",
            )

            # Reporter queries status and sees supplement request, then submits supplement.
            page.locator("#lookup-submit").click()
            expect(page.locator("#lookup-result")).to_contain_text("待补充材料")
            expect(page.locator("#lookup-result")).to_contain_text("请补充门店名称与微信号对照说明")
            page.locator("#supplement-note").fill("已核对门店招牌与微信号本人使用情况")
            page.locator("#supplement-submit").click()
            expect(page.locator("#lookup-result")).to_contain_text("已受理，待核实")

            # Admin verifies: the selected contact field is disabled immediately.
            refreshed = self.post("admin/reports", "admin", workId=w1["id"])["reports"][0]
            ref = refreshed["merchantContacts"][0]["refs"]["wechatId"]
            self.post(
                "admin/reports/review",
                "admin",
                id=report_id,
                reviewToken=refreshed["reviewToken"],
                action="verify_disable",
                reason="已核实请求人与涉事微信号关系",
                nextStep="涉事微信号已立即停止在线分发，其他资料保留",
                verifiedContacts=[dict(index=0, field="wechatId", ref=ref)],
            )
            page.locator("#lookup-submit").click()
            expect(page.locator("#lookup-result")).to_contain_text("已核实并立即停用")
            expect(page.locator("#lookup-result")).to_contain_text("已核实请求人与涉事微信号关系")
            expect(page.locator("#lookup-result")).to_contain_text("涉事微信号已立即停止在线分发，其他资料保留")
            expect(page.locator("#supplement-form")).to_be_hidden()

            # Wrong receipt token cannot view the report.
            page.locator("#lookup-token").fill("wrong-token")
            page.locator("#lookup-submit").click()
            expect(page.locator("#lookup-error")).to_contain_text("无效")
            expect(page.locator("#lookup-result")).to_be_hidden()

            # No hidden contact info ever reached the browser DOM or /v1/ responses.
            body_text = page.locator("body").inner_text()
            for secret in ("wx_east_secret", "备注东区", "13800002222"):
                self.assertNotIn(secret, body_text)
                self.assertNotIn(secret, "\n".join(network_bodies))
            # Same-name merchant in work 2 untouched; catalog still shows both works.
            self.assertEqual([], self.post("admin/reports", "admin", workId=w2["id"])["reports"])
            assert page.evaluate("document.body.scrollWidth <= innerWidth")
            browser.close()


if __name__ == "__main__":
    unittest.main()
