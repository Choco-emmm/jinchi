"""Run with python -B design/site-433/catalog/check.py and Playwright."""
import os
import sys
import unittest
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root.parents[1] / "campus_service"))
from test_catalog import CatalogTest


class Mobile(CatalogTest):
    def test_visit(self):
        self.publish(name="南区早餐", campus="南区")
        self.publish(name="别校午餐", school="别校")
        self.publish(name="北区午餐", note="<b>周一</b>")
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
            expect(page.locator("main")).to_contain_text("小乔")
            assert page.evaluate("document.body.scrollWidth <= innerWidth")
            page.get_by_label("校区").select_option(label="南区")
            expect(page.locator("article")).to_have_count(1)
            expect(page.locator("article")).to_contain_text("南区早餐")
            expect(page.get_by_text("下载今吃")).to_have_attribute("href", "../index.html#download")
            browser.close()


if __name__ == "__main__":
    unittest.main(defaultTest="Mobile.test_visit")
