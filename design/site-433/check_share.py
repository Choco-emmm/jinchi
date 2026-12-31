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
MIXED = "M" + "c" * 22
ACTIVITY = "A" + "g" * 22
OFFLINE = "S" + "h" * 22
ERRORS = {"S" + "d" * 22: ("expired", "这份分享已过期"),
          "S" + "e" * 22: ("revoked", "朋友已撤销分享"),
          "M" + "f" * 22: ("removed", "这份分享已下架")}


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
        if code == OFFLINE:
            return route.abort()
        if code == ACTIVITY:
            now = int(time.time())
            return route.fulfill(json=dict(private=True, expires=now + 3600, entries=[
                dict(name="早餐铺", kind="activity", sharedAt=now - 100, deadline=(now - 1) * 1000, bookable=True)]))
        if code in ERRORS:
            return route.fulfill(status=404 if code.startswith("M") else 410, json=dict(error=ERRORS[code][0]))
        if code == MIXED:
            return route.fulfill(json=dict(private=False, sections=["午餐", "点心"], removedCount=2, entries=[
                dict(name="米粉店", section="午餐", dish="炒粉", location="西门", reason="锅气足", art="../../private", groupInfo="午餐送到东门", phone="不应显示"),
                dict(name="蛋挞", section="点心", merchant="烘焙房", reason="a" * 160)]))
        if code == CODE:
            return route.fulfill(json=dict(private=True, expires=int(time.time()) + 3600,
                                           entries=[dict(name="面包房", location="北门")]))
        if code == PUBLIC:
            return route.fulfill(json=dict(private=False, entries=[dict(name="泰岛蛋", campus="广工 · 大学城",
                location="三饭 · 二楼", author="小林", work="午饭", version=3, dish="泰式打抛饭", price="12 元",
                reason="罗勒很香", times=["午餐通常 10:30 截单"])]))
        return route.fulfill(status=410, json=dict(error="share_unavailable"))
    if path.startswith("/assets/food_") or path.startswith("/trial/assets/food_"):
        assert path.endswith(".webp") and (ROOT / path[1:]).is_file()
        return route.fulfill(path=ROOT / path[1:])
    assert path in {"/s/", "/s/main.js", "/s/style.css", "/assets/bowl.svg", "/assets/favicon.svg"}
    return route.fulfill(path=ROOT / ("s/index.html" if path == "/s/" else path[1:]))


with sync_playwright() as pw:
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL", "chrome"))
    for color, width in (("light", 360), ("dark", 360), ("light", 320), ("dark", 320)):
        page = browser.new_page(viewport=dict(width=width, height=800), color_scheme=color)
        errors = []
        page.on("pageerror", lambda exc: errors.append(str(exc)))
        page.route("**/*", handle)
        page.goto("https://jinchi.choconote.cn/s/#" + CODE)
        expect(page.locator("h1")).to_have_text("面包房")
        expect(page.locator("meta[name=robots]")).to_have_attribute("content", "noindex,nofollow,noarchive,nosnippet")
        expect(page.locator("#open")).to_have_attribute("href", "jinchi://share/" + CODE)
        expect(page.locator("footer a").last).to_have_attribute("target", "_blank")
        expect(page.locator("#handoff")).to_be_hidden()
        expect(page.locator("#receive")).to_contain_text("收藏")
        page.locator("#receive").click()
        expect(page.locator("#handoff")).to_be_visible()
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
        page.evaluate("code => location.hash = code", MIXED)
        expect(page.locator("#removed")).to_contain_text("2 条推荐已失效")
        cards = page.locator("#cards article")
        expect(cards).to_have_count(2)
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        expect(page.locator("body")).not_to_contain_text("不应显示")
        expect(page.locator("#cards")).to_contain_text("午餐送到东门")
        page.locator("#jump").select_option(label="点心")
        expect(page.locator("#cards summary").last).to_be_focused()
        page.locator("#cards summary").first.click()
        page.locator("#draw").click()
        expect(page.locator("#pick")).to_contain_text("蛋挞")
        page.locator("#cards summary").last.click()
        expect(page.locator("#draw")).to_be_disabled()
        expect(page.locator("#pick")).to_be_empty()
        for word in ("米粉店", "炒粉", "西门", "锅气足", "东门"):
            page.locator("#search").fill(word)
            expect(cards).to_have_count(1)
            expect(cards).to_contain_text("米粉店")
        page.locator("#sections").get_by_text("点心", exact=True).click()
        expect(page.locator("#draw")).to_be_disabled()
        page.locator("#search").fill("")
        expect(cards).to_have_count(1)
        page.locator("#draw").click()
        expect(page.locator("#pick")).to_contain_text("蛋挞")
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        page.locator("#sections").get_by_text("全部", exact=True).click()
        expect(cards).to_have_count(2)
        expect(page.locator("#pick")).to_be_empty()
        page.evaluate("code => location.hash = code", ACTIVITY)
        expect(page.locator("#cards")).to_contain_text("分享于")
        expect(page.locator("#cards")).to_contain_text("已截单")
        expect(page.locator("#sections")).to_be_hidden()
        page.evaluate("code => location.hash = code", OFFLINE)
        expect(page.locator("#retry")).to_be_visible()
        expect(page.locator("#note")).to_contain_text("网络")
        with page.expect_request("**/v1/shares/overview"):
            page.locator("#retry").click()
        for code, (_, title) in ERRORS.items():
            page.evaluate("code => location.hash = code", code)
            expect(page.locator("h1")).to_have_text(title)
            expect(page.locator("#reader")).to_be_hidden()
            expect(page.locator("#cards")).to_be_empty()
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
            expect(page.locator("#cover-art")).to_be_hidden()
            assert page.locator("#open").get_attribute("href") is None
        assert not errors, errors
        page.close()
    browser.close()
print("OK: 320/360px light/dark, private, public, unavailable, links and stale content")
