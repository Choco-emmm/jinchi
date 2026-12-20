"""Run python check.py offline with Playwright Chromium or BROWSER_CHANNEL=chrome."""
import os
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

here = Path(__file__).resolve().parent
out = here.parents[3] / "site-432-review" / "436"
out.mkdir(parents=True, exist_ok=True)

with sync_playwright() as pw:
    expect.set_options(timeout=1200)
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
    page = browser.new_page(offline=True)
    page.set_default_timeout(1800)
    page.goto((here / "index.html").as_uri())
    wall = page.get_by_role("group", name="现货")
    foods = wall.get_by_role("button")
    expect(foods).to_have_count(12)

    preview = page.get_by_role("button", name="查看囤货实机图")
    preview.click()
    photo = page.get_by_role("dialog", name="囤货实机图")
    expect(photo.get_by_role("img")).to_be_visible()
    photo.get_by_role("button", name="关闭").click()
    expect(preview).to_be_focused()

    dialog = page.get_by_role("dialog", name="黄油可颂")
    foods.first.press("Enter")
    expect(dialog).to_contain_text("余量 2 份")
    expect(dialog).to_contain_text("保质期 3 天")
    expect(dialog).to_contain_text("临期 · 明天到期")
    page.keyboard.press("Escape")
    expect(foods.first).to_be_focused()

    eat = page.get_by_role("button", name="吃掉一份")
    foods.first.click()
    eat.press("Enter")
    expect(foods.first).to_contain_text("×1")
    foods.first.click()
    eat.click()
    expect(foods).to_have_count(11)
    expect(wall).not_to_contain_text("黄油可颂")
    for _ in range(15):
        foods.first.click()
        eat.click()
    expect(foods).to_have_count(0)
    expect(page.get_by_text("现货 0 种 · 0 份")).to_be_visible()
    expect(page.get_by_text("只剩面包屑啦！")).to_be_visible()
    page.screenshot(path=out / "empty.png", full_page=True)
    reset = page.get_by_role("button", name="重置示例")
    reset.click()
    expect(foods).to_have_count(12)
    expect(foods.first).to_contain_text("×2")

    order = page.get_by_role("region", name="线上团购示例")
    expect(order).to_contain_text("在途")
    expect(page.get_by_text("现货 12 种 · 17 份")).to_be_visible()
    expect(wall).not_to_contain_text("蓝莓贝果")
    expect(order).to_contain_text("截图识别后，请核对品名和数量")
    order.get_by_role("button", name="确认收货").click()
    expect(order).to_contain_text("尚未入库")
    expect(wall).not_to_contain_text("蓝莓贝果")
    order.get_by_role("button", name="核对并入库").click()
    expect(foods.last).to_contain_text("蓝莓贝果 ×2")
    expect(order).to_contain_text("已入库")
    expect(order.get_by_role("button")).to_be_disabled()
    expect(page.get_by_text("现货 13 种 · 19 份")).to_be_visible()
    for _ in range(2):
        foods.last.click()
        eat.click()
    expect(wall).not_to_contain_text("蓝莓贝果")
    expect(order).to_contain_text("已吃完")
    reset.click()
    expect(wall).not_to_contain_text("蓝莓贝果")
    expect(order).to_contain_text("在途")

    for motion in ("no-preference", "reduce"):
        page.emulate_media(reduced_motion=motion)
        for width in (390, 320, 360, 375, 430, 768, 1024, 1280, 1440, 1920, 812):
            height = 320 if width == 812 else 844
            page.set_viewport_size({"width": width, "height": height})
            page.reload()
            boxes = foods.evaluate_all("items => items.map(i => i.getBoundingClientRect().top)")
            if width <= 430:
                assert boxes.count(boxes[0]) in (2, 3), boxes
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
            if motion == "no-preference" and width in (320, 390, 1280):
                page.locator("img:visible").evaluate_all(
                    "images => Promise.all(images.map(img => img.decode()))"
                )
                page.screenshot(path=out / f"{width}.png", full_page=True)
                preview.click()
                photo.get_by_role("img").evaluate("img => img.decode()")
                expect(photo.get_by_role("button")).to_be_in_viewport(ratio=1)
                page.screenshot(path=out / f"photo-{width}.png")
                page.keyboard.press("Escape")
            foods.first.click()
            expect(eat).to_be_in_viewport(ratio=1)
            if motion == "no-preference" and width == 390:
                page.screenshot(path=out / "detail.png")
            eat.click()
            expect(foods.first).to_contain_text("×1")
            reset.click()
            expect(foods.first).to_contain_text("×2")
    # Check the chapter under the cover's global button rules ahead of #443.
    for width, forced in [(390, "none"), (1280, "active")]:
        page.set_viewport_size({"width": width, "height": 800})
        page.emulate_media(color_scheme="dark", forced_colors=forced)
        page.reload()
        page.add_style_tag(path=here.parent / "cover.css")
        expect(foods).to_have_count(12)
        foods.first.click()
        expect(eat).to_be_in_viewport(ratio=1)
        eat.click()
        expect(foods.first).to_contain_text("×1")
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    print("PASS", browser.version, out)
