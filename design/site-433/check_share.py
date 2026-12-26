"""Offline Chromium check for the share landing page with synthetic, anonymous API responses."""
from pathlib import Path
import json
import os
import time
from urllib.parse import urlparse

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).parent
CODE = "S" + "a" * 22
PUBLIC = "P" + "b" * 22


def handle(route):
    request = route.request
    path = urlparse(request.url).path
    if path == "/v1/shares/report":
        assert json.loads(request.post_data) == dict(code=CODE, message="联系方式有误")
        return route.fulfill(json=dict(submitted=True))
    if path == "/v1/shares/overview":
        assert request.method == "POST"
        body = json.loads(request.post_data)
        assert set(body) == {"code"}
        code = body["code"]
        if code == CODE:
            return route.fulfill(json=dict(private=True, expires=int(time.time()) + 3600,
                                           entries=[dict(name="面包房", location="北门")]))
        if code == PUBLIC:
            return route.fulfill(json=dict(private=False, entries=[dict(name="泰岛蛋", campus="广工 · 大学城",
                location="三饭 · 二楼", author="小林", work="午饭", version=3, dish="泰式打抛饭", price="12 元",
                reason="罗勒很香", times=["午餐通常 10:30 截单"])]))
        return route.fulfill(status=410, json=dict(error="share_unavailable"))
    assert path in {"/s/", "/s/main.js", "/s/style.css", "/assets/bowl.svg", "/assets/favicon.svg"}
    return route.fulfill(path=ROOT / ("s/index.html" if path == "/s/" else path[1:]))


with sync_playwright() as pw:
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL", "chrome"))
    for color in ("light", "dark"):
        page = browser.new_page(viewport=dict(width=360, height=800), color_scheme=color)
        page.route("**/*", handle)
        page.goto("https://jinchi.choconote.cn/s/#" + CODE)
        expect(page.locator("h1")).to_have_text("面包房")
        expect(page.locator("meta[name=robots]")).to_have_attribute("content", "noindex,nofollow,noarchive,nosnippet")
        expect(page.locator("#open")).to_have_attribute("href", "jinchi://share/" + CODE)
        expect(page.locator("footer a").last).to_have_attribute("target", "_blank")
        page.locator("#report summary").click()
        page.locator("#complaint").fill("联系方式有误")
        page.locator("#report-form button").click()
        expect(page.locator("#report-result")).to_contain_text("已提交")
        page.evaluate("code => location.hash = code", PUBLIC)
        expect(page.locator("h1")).to_have_text("泰岛蛋")
        expect(page.locator("#cards")).to_contain_text("小林")
        expect(page.locator("#cards")).to_contain_text("12 元")
        assert page.evaluate("document.body.scrollWidth <= innerWidth")
        page.evaluate("code => location.hash = code", "P" + "x" * 22)
        expect(page.locator("h1")).to_have_text("这份分享已失效")
        expect(page.locator("body")).not_to_contain_text("泰岛蛋")
        expect(page.locator("#actions")).to_be_hidden()
        assert page.locator("#open").get_attribute("href") is None
        page.close()
    browser.close()
print("OK: 360px light/dark, private, public, unavailable, links and stale content")
