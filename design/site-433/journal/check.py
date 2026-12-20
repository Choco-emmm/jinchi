"""Offline acceptance. Pass a directory argument to save review screenshots."""
import os
import sys
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

url = Path(__file__).resolve().with_name("index.html").as_uri()
output = Path(sys.argv[1]) if len(sys.argv) > 1 else None


def check(page, cover=False):
    page.goto(url)
    if cover:
        page.add_style_tag(path=Path(__file__).resolve().parents[1] / "cover.css")
    personal = page.get_by_role("region", name="下一餐")
    expect(personal).to_be_visible(timeout=900)
    for phrase in ("本餐条件", "本地翻牌", "AI 帮我选", "长期饮食偏好", "单独输入",
                   "无需密钥", "模型", "服务商", "逐个授权"):
        expect(personal).to_contain_text(phrase)
    for name in ("用餐记录", "商家收藏"):
        opener = page.get_by_role("button", name=f"查看{name}大图")
        expect(opener).to_be_visible()
        image = opener.get_by_role("img")
        opener.evaluate("button => button.scrollIntoView({block:'center'})")
        image.evaluate("img => img.decode()")
        if name == "商家收藏":
            # The selected filter and whole first merchant occupy y=230..377
            # in the Android capture scaled to 320px wide.
            assert image.evaluate("""img => {
                const box = img.getBoundingClientRect();
                return [230, 377].every(y => {
                    const point = document.elementFromPoint(box.x + box.width / 2,
                        box.top + box.height / 2 + img.offsetWidth * y / 320 - img.offsetHeight / 2);
                    return point === img;
                });
            }"""), page.viewport_size
        opener.press("Enter")
        dialog = page.get_by_role("dialog")
        expect(dialog).to_be_visible(timeout=800)
        full = dialog.get_by_role("img")
        full.evaluate("img => img.decode()")
        assert full.evaluate("i => i.currentSrc") == image.evaluate("i => i.currentSrc")
        expect(full).to_be_in_viewport(ratio=0.99)
        close = dialog.get_by_role("button", name="关闭")
        expect(close).to_be_in_viewport(ratio=1)
        if output and not cover and page.viewport_size["width"] == 390:
            output.mkdir(parents=True, exist_ok=True)
            page.screenshot(path=output / f"390-{name}.png")
        page.keyboard.press("Escape")
        expect(opener).to_be_focused()
        opener.click()
        close.click()
        expect(dialog).not_to_be_visible()


with sync_playwright() as pw:
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
    page = browser.new_page(offline=True)
    check(page, cover=True)
    page.set_viewport_size({"width": 390, "height": 844})
    check(page, cover=True)
    for motion in ("no-preference", "reduce"):
        page.emulate_media(reduced_motion=motion)
        for width in (320, 360, 375, 390, 430, 768, 1024, 1280, 1440, 1920, 844):
            page.set_viewport_size({"width": width, "height": 360 if width == 844 else 844})
            check(page)
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
            if output and width in (320, 390, 1440) and motion == "no-preference":
                output.mkdir(parents=True, exist_ok=True)
                page.reload()
                page.evaluate("window.scrollTo(0, 0)")
                page.locator("img[loading]").evaluate_all("imgs => Promise.all(imgs.map(i => i.decode()))")
                page.screenshot(path=output / f"{width}.png", full_page=True)
    phone = browser.new_page(offline=True, has_touch=True, is_mobile=True,
                             viewport={"width": 390, "height": 740}, color_scheme="dark")
    for colors in ("none", "active"):
        phone.emulate_media(forced_colors=colors)
        phone.goto(url)
        for name in ("用餐记录", "商家收藏"):
            phone.get_by_role("button", name=f"查看{name}大图").tap()
            dialog = phone.get_by_role("dialog")
            expect(dialog.get_by_role("img")).to_be_in_viewport(ratio=0.99)
            dialog.get_by_role("button", name="关闭").tap()
            expect(dialog).not_to_be_visible()
    print("Offline gallery, layout, cover CSS and touch checks passed")
    browser.close()
