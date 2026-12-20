"""Run python check.py with Playwright installed. Set BROWSER_CHANNEL to use system Chrome."""
import os
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

url = Path(__file__).with_name("index.html").resolve().as_uri()
download = "download/index.html"

with sync_playwright() as pw:
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
    page = browser.new_page(offline=True, viewport={"width": 390, "height": 844})
    page.goto(url)
    expect(page.get_by_role("heading", level=1)).to_have_text("今天吃什么？交给今吃。")
    expect(page.get_by_text("选餐、跟团、囤货、记一餐，一个 App 就够了。")).to_be_in_viewport()
    expect(page.get_by_role("heading", level=1).locator("svg")).to_have_count(0, timeout=500)
    primary = page.get_by_role("link", name="下载 Android 版")
    expect(primary).to_have_attribute("href", download)
    expect(primary).to_be_in_viewport()

    menu = page.get_by_role("button", name="菜单")
    menu.click(timeout=1500)
    nav = page.get_by_role("navigation")
    for name in ["功能介绍", "翻牌试玩", "使用指南", "常见问题", "GitHub"]:
        expect(nav.get_by_role("link", name=name)).to_be_visible()
    page.keyboard.press("Escape")
    expect(nav).to_be_hidden()
    trial = page.get_by_role("link", name="先翻一张试试 ↓")
    trial.click()
    expect(page.get_by_role("button", name="翻开第一张")).to_be_visible()
    for name in ["翻开第一张"] + ["换一张"] * 4:
        page.get_by_role("button", name=name).click()
    expect(page.get_by_text("五张翻完", exact=False)).to_be_visible()
    page.get_by_role("link", name="返回首页").click()
    expect(primary).to_be_in_viewport()
    preview = page.get_by_role("heading", name="翻牌试玩")
    preview.scroll_into_view_if_needed()
    menu.click()
    nav.get_by_text("功能介绍").click()
    expect(nav).to_be_hidden()
    expect(primary).to_be_in_viewport()

    for width in (320, 390, 901, 1440):
        page.set_viewport_size({"width": width, "height": 844})
        for link in [primary, page.get_by_role("link", name="下载今吃")]:
            link.click()
            expect(page.get_by_role("heading", name="今吃下载小票")).to_be_visible()
            page.get_by_role("link", name="返回首页").click()
            expect(primary).to_be_in_viewport()
        for label in ["使用指南", "常见问题", "翻牌试玩"]:
            if menu.is_visible():
                menu.click()
            nav.get_by_role("link", name=label).click()
            expect(page.get_by_role("heading", name=label, exact=True)).to_be_visible()
            page.get_by_role("link", name="返回首页").click()
            expect(primary).to_be_in_viewport()
        page.get_by_role("link", name="开始翻牌").click()
        expect(page.get_by_role("button", name="翻开第一张")).to_be_visible()
        page.get_by_role("link", name="返回首页").click()

    for motion in ("reduce", "no-preference"):
        page.emulate_media(reduced_motion=motion)
        for width, height in [(320, 568), (360, 640), (375, 667), (390, 844),
                              (430, 932), (768, 1024), (844, 390), (1024, 768),
                              (1280, 720), (1440, 900), (1920, 1080)]:
            page.set_viewport_size({"width": width, "height": height})
            page.goto(url)
            print(width, motion)
            expect(page.get_by_role("img", name="今吃实机 · 今日翻牌")).to_be_visible()
            if width > 900:
                salad = page.locator('#intro img[src$="food_w05_salad.webp"]')
                expect(salad).to_be_visible(timeout=1500)
                expect(page.locator('#intro img[src$="rice_ball.webp"]')).to_have_count(0)
            assert page.evaluate("Array.from(document.images).every(i => i.naturalWidth > 0)")
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
            phone = page.get_by_role("img", name="今吃实机 · 今日翻牌")
            assert phone.evaluate("i => Math.abs(i.clientWidth * 2136/1080 - i.clientHeight) < 2")
            brand = page.get_by_role("link", name="今吃 Jinchi").bounding_box()
            top_download = page.get_by_role("link", name="下载今吃").bounding_box()
            assert top_download["x"] - brand["x"] - brand["width"] >= 12
            if height >= 568:
                for control in [primary, trial]:
                    expect(control).to_be_in_viewport(ratio=1)
            expect(nav if width >= 1024 else menu).to_be_visible()
            if motion == "reduce":
                assert not page.evaluate("document.getAnimations().length")
                # Both strokes must remain clear of the phone and floating food.
                marks = page.locator("#intro .emphasis")
                expect(marks).to_have_count(1, timeout=500)
                marks.evaluate("m => m.scrollIntoView({block: 'center'})")
                assert marks.evaluate("""m => {
                    for (let d = 0; d <= m.getTotalLength(); d++) {
                        const {x,y} = m.getPointAtLength(d).matrixTransform(m.getScreenCTM());
                        if (document.elementFromPoint(x,y) !== m) return false;
                        if (document.elementFromPoint(x,y+5)?.closest('.phone, .food')) return false;
                    }
                    return true;
                }""")
                page.evaluate("window.scrollTo(0, 0)")
            preview.scroll_into_view_if_needed()
            expect(preview).to_be_in_viewport(ratio=1)
            assert preview.bounding_box()["y"] >= page.locator("header").bounding_box()["height"]
    for motion in ("reduce", "no-preference"):
        page.emulate_media(reduced_motion=motion)
        page.mouse.move(960, 540)
        page.goto(url)
        phone = page.get_by_role("img", name="今吃实机 · 今日翻牌")
        page.evaluate("Promise.all(document.getAnimations().map(a => a.finished))")
        start = phone.bounding_box()["x"]
        page.mouse.move(1700, 640)
        if motion == "reduce":
            page.wait_for_timeout(250)
            assert phone.bounding_box()["x"] == start
        else:
            page.wait_for_function("(x) => Math.abs(document.querySelector('img[alt*=实机]').getBoundingClientRect().x - x) > 1", arg=start, timeout=1500)
    browser.close()
