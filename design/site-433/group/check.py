from pathlib import Path
import os
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent
OUT = Path(r"D:\coding\site-432-review\web-432-polish\group")
OUT.mkdir(parents=True, exist_ok=True)

with sync_playwright() as pw:
    channel = os.getenv("BROWSER_CHANNEL")
    if not channel and os.name == "nt" and not Path(pw.chromium.executable_path).exists():
        channel = "msedge"
    browser = pw.chromium.launch(channel=channel)
    page = browser.new_page(offline=True, has_touch=True, locale="zh-CN")
    errors = []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.on("request", lambda r: errors.append(r.url) if not r.url.startswith("file:") else None)
    page.set_default_timeout(1500)
    page.goto((ROOT / "index.html").as_uri())
    group = page.locator("body > section#group")
    for term in ["授权", "绑定", "模拟群通知", "打抛饭", "16:30", "南门", "商家渠道"]:
        expect(group).to_contain_text(term)
    expect(group.get_by_role("img", name="校园团餐时间线示例，包含开团、截单、取餐状态和两个取餐点")).to_be_visible()
    pickup = group.get_by_role("button", name="切换取餐点")
    pickup.click()
    expect(pickup).to_have_text("三饭东门")
    expect(group.locator(".gr-pickup-copy")).to_contain_text("到三饭东门拿上饭")
    expect(group.get_by_role("status")).to_contain_text("三饭东门取餐")
    pickup.click()
    expect(pickup).to_have_text("南门")

    def press(name):
        button = group.get_by_role("button", name=name, exact=True)
        button.press("Enter")

    def run_story():
        press("商家入口 · 模拟下单")
        expect(page.locator(":focus")).to_have_text("标记已跟团")
        press("标记已跟团")
        expect(group.get_by_role("status")).to_have_text("首页 · 待取餐")
        expect(group.get_by_role("status")).to_be_in_viewport(ratio=1)
        expect(group).to_contain_text("17:30 到南门")
        press("已取餐")
        press("记一餐")
        expect(group).to_contain_text("已记下今晚的泰式打抛饭")
        press("再试一次")
        expect(group.get_by_role("button", name="商家入口 · 模拟下单")).to_be_visible()

    for motion in ("no-preference", "reduce"):
        page.emulate_media(reduced_motion=motion)
        for width in (320, 360, 375, 390, 430, 768, 1024, 1280, 1440, 1920, 844):
            height = 390 if width == 844 else 900
            page.set_viewport_size({"width": width, "height": height})
            page.evaluate("scrollTo(0,0)")
            assert group.locator("h2").evaluate(
                "h => h.offsetHeight <= 2 * parseFloat(getComputedStyle(h).lineHeight) + 1"
            ), width
            skip = group.get_by_role("link", name="跳过讲解")
            skip.focus()
            page.keyboard.press("Enter")
            expect(page.locator(":focus")).to_have_text("商家入口 · 模拟下单")
            run_story()
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
            if motion == "reduce":
                assert not group.evaluate("el => el.getAnimations({subtree:true}).length")
            page.evaluate("scrollTo(0,0)")
            if motion == "no-preference" and width in (320, 390, 1440):
                page.evaluate("document.activeElement.blur()")
                page.wait_for_timeout(350)
                page.screenshot(path=OUT / f"{width}.png", full_page=True)
    for width, forced in ((390, "none"), (1440, "active")):
        page.set_viewport_size({"width": width, "height": 844})
        page.emulate_media(color_scheme="dark", forced_colors=forced, reduced_motion="no-preference")
        page.goto((ROOT / "index.html").as_uri())
        group.get_by_role("link", name="跳过讲解").tap()
        for name in ("商家入口 · 模拟下单", "标记已跟团"):
            group.get_by_role("button", name=name, exact=True).tap()
        expect(group.get_by_role("status")).to_have_text("首页 · 待取餐")
        expect(group).to_contain_text("17:30 到南门")
        expect(group.get_by_role("button", name="已取餐")).to_be_in_viewport(ratio=1)
        page.wait_for_timeout(400)
        page.screenshot(path=OUT / f"{width}-pickup.png")
    assert not errors, errors
    print("PASS", browser.version)
