"""Run with python check.py [screenshot-directory]."""
import os
import re
import sys
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

url = Path(__file__).with_name("index.html").resolve().as_uri()


def button(name):
    return page.get_by_role("button", name=name, exact=True)


with sync_playwright() as playwright:
    browser = playwright.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
    page = browser.new_page(offline=True)
    page.set_default_timeout(1500)
    page.goto(url)
    expect(page.get_by_text("官网示例", exact=False).first).to_be_visible()
    button("想吃米饭").press("Enter")
    button("翻开第一张").press("Space")
    expect(page.get_by_role("heading", level=3)).to_contain_text("饭")
    expect(page.get_by_text("示例价 ¥", exact=False)).to_be_visible()
    categories = [
        ("想吃米饭", "饭"), ("面包脑袋", "贝果|包|卷|吐司|法棍"),
        ("来点甜的", "蛋糕|挞|布丁|冰淇淋|奶茶|酸奶"),
    ]
    for choice, pattern in categories + [("随便吃吃", ".")]:
        button(choice).click()
        expect(button(choice)).to_have_attribute("aria-pressed", "true", timeout=500)
        button("翻开第一张").click()
        cards = []
        round_text = []
        for i in range(5):
            if i:
                button("换一张").press("Enter")
            expect(page.get_by_text(f"{i+1} / 5", exact=True)).to_be_visible()
            name = page.get_by_role("heading", level=3).inner_text()
            assert re.search(pattern, name), name
            cards.append(name)
            page.get_by_role("img", name=name).evaluate("img => img.decode()")
            expect(page.get_by_text(re.compile(r"^示例价 ¥\d+$"))).to_be_visible()
            round_text.append(page.get_by_role("region").inner_text())
        assert len(set(cards)) == 5
        if choice == "随便吃吃":
            for _, category in categories:
                assert any(re.search(category, card) for card in cards), cards
        else:
            assert any("已收藏" in visible for visible in round_text)
        expect(button("换一张")).to_be_disabled()
        expect(button("上一张")).to_be_focused(timeout=500)
        expect(page.get_by_text("五张翻完", exact=False)).to_be_visible()
        button("上一张").click()
        expect(page.get_by_role("heading", level=3)).to_have_text(cards[3])
        assert page.get_by_role("region").inner_text() == round_text[3]
        button("重新洗牌").click()
        button("翻开第一张").click()
        assert page.get_by_role("heading", level=3).inner_text() != cards[0]

    for _ in range(2):
        button("留备选").press("Enter")
        button("换一张").click()
    saved = page.get_by_role("list", name="比较备选")
    expect(saved.get_by_role("listitem")).to_have_count(2)
    rows = saved.get_by_role("listitem").all_inner_texts()
    button("重新洗牌").click()
    expect(saved.get_by_role("listitem")).to_have_text(rows, use_inner_text=True)
    saved.get_by_role("button").first.click()
    expect(saved.get_by_role("listitem")).to_have_count(1)

    def inspect_layout(stage):
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), (width, stage)
        assert page.locator("button:visible").evaluate_all(
            "buttons => buttons.every(b => b.offsetHeight >= 44 && b.scrollWidth <= b.clientWidth + 1)"
        ), (width, stage)
        if len(sys.argv) > 1 and width in (320, 390, 1440) and motion == "no-preference":
            out = Path(sys.argv[1])
            out.mkdir(parents=True, exist_ok=True)
            page.screenshot(path=out / f"{width}-{stage}.png",
                            full_page=True, animations="disabled")

    for motion in ("reduce", "no-preference"):
        for width in (320, 360, 375, 390, 430, 768, 1024, 1280, 1440, 1920):
            page.set_viewport_size({"width": width, "height": 375 if width == 768 else 844})
            page.emulate_media(reduced_motion=motion, color_scheme="dark" if width == 375 else "light",
                               forced_colors="active" if width == 430 else "none")
            page.goto(url)
            page.evaluate("document.fonts.ready")
            inspect_layout("start")
            button("翻开第一张").press("Enter")
            button("留备选").click()
            button("换一张").click()
            button("留备选").click()
            page.get_by_role("img").evaluate("img => img.decode()")
            inspect_layout("compare")
            for _ in range(3):
                button("换一张").click()
            page.get_by_role("img").evaluate("img => img.decode()")
            inspect_layout("finish")
    print("PASS", browser.version)
    browser.close()
