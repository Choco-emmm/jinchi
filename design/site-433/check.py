"""Run python check.py with Playwright installed. Set BROWSER_CHANNEL to use system Chrome."""
import os
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

url = Path(__file__).with_name("index.html").resolve().as_uri()
shots = Path(os.environ["SHOTS"]) if os.getenv("SHOTS") else None
if shots:
    shots.mkdir(parents=True, exist_ok=True)

with sync_playwright() as pw:
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
    page = browser.new_page(offline=True, viewport={"width": 390, "height": 844})
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.set_default_timeout(3000)
    page.goto(url)
    assert page.evaluate("""() => [...document.querySelectorAll('a[href^="#"]')]
        .every(link => document.getElementById(link.hash.slice(1)))""")
    assert page.locator("main > section").evaluate_all("nodes => nodes.map(n => n.id)") == [
        "intro", "trial", "group", "pantry", "journal", "personal", "privacy", "download"]
    expect(page.locator("iframe")).to_have_count(0)
    assert page.evaluate("new Set([...document.querySelectorAll('[id]')].map(n => n.id)).size === document.querySelectorAll('[id]').length")
    expect(page.get_by_role("heading", level=1)).to_have_text("今天吃什么？交给今吃。")
    expect(page.get_by_text("选餐、跟团、囤货、记一餐，一个 App 就够了。")).to_be_in_viewport()
    expect(page.get_by_role("heading", level=1).locator("svg")).to_have_count(0, timeout=500)
    assert page.locator("#intro p").evaluate("""p => {
        const style = getComputedStyle(p);
        return parseFloat(style.marginTop) >= parseFloat(style.fontSize)
          && parseFloat(style.marginBottom) >= parseFloat(style.fontSize);
    }""")
    assert page.locator("#privacy img").get_attribute("src") not in page.locator(
        "#intro img").evaluate_all("images => images.map(img => img.getAttribute('src'))")
    primary = page.get_by_role("link", name="下载 Android 版")
    expect(primary).to_have_attribute("href", "#download")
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
    page.get_by_role("button", name="想吃米饭").click()
    page.get_by_role("button", name="翻开第一张").click()
    card = page.locator("#trial").get_by_role("heading", level=3)
    expect(card).to_contain_text("饭")
    original = card.inner_text()
    page.get_by_role("button", name="留备选").click()
    page.get_by_role("button", name="换一张").click()
    page.get_by_role("button", name="上一张").click()
    expect(card).to_have_text(original)
    expect(page.get_by_role("list", name="比较备选")).to_contain_text(original)
    for name in ["换一张"] * 4:
        page.get_by_role("button", name=name).click()
    expect(page.get_by_text("五张翻完", exact=False)).to_be_visible()
    page.get_by_role("link", name="今吃 Jinchi").click()
    expect(primary).to_be_in_viewport()
    page.get_by_role("button", name="重新洗牌").click()
    expect(page.get_by_role("button", name="翻开第一张")).to_be_visible()
    page.get_by_role("link", name="跳过讲解").click()
    for label in ("去商家下单", "标记已跟团", "已取餐", "记一餐"):
        page.get_by_role("button", name=label, exact=True).click()
    expect(page.locator("#group").get_by_role("status")).to_contain_text("用餐记录")
    bread = page.get_by_role("button", name="黄油可颂")
    assert bread.locator("img").evaluate("i => i.src") == page.locator("#intro .bread").evaluate("i => i.src")
    for _ in range(2):
        bread.click()
        page.get_by_role("button", name="吃掉一份").click()
    expect(bread).to_have_count(0)
    page.get_by_role("button", name="重置示例").click()
    expect(bread).to_contain_text("×2")
    for label in ("查看囤货实机图", "查看用餐记录大图", "查看商家收藏大图"):
        page.get_by_role("button", name=label).click()
        dialog = page.get_by_role("dialog")
        dialog.locator("img").evaluate("img => img.decode()")
        dialog.get_by_role("button", name="关闭").click()
        expect(dialog).to_be_hidden()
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
            expect(page).to_have_url(url + "#download")
            expect(page.locator("#download").get_by_role("status")).to_contain_text("离线")
            expect(page.get_by_role("heading", name="今吃下载小票")).to_be_in_viewport()
            page.get_by_role("link", name="今吃 Jinchi").click()
            expect(primary).to_be_in_viewport()
        for label in ["使用指南", "常见问题", "翻牌试玩"]:
            if menu.is_visible():
                menu.click()
            nav.get_by_role("link", name=label).click()
            expect(page.get_by_role("heading", name=label, exact=True)).to_be_visible()
            if label == "翻牌试玩":
                expect(page).to_have_url(url + "#trial")
                page.get_by_role("link", name="今吃 Jinchi").click()
            else:
                page.get_by_role("link", name="返回首页").click()
            expect(primary).to_be_in_viewport()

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
            page.locator("#intro img:visible").evaluate_all("images => Promise.all(images.map(i => i.decode()))")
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
            assert page.evaluate("""() => {
                const bar = document.querySelector("header").offsetHeight;
                return [...document.querySelectorAll("main > section")].reverse().every(section => {
                    section.scrollIntoView();
                    const top = section.getBoundingClientRect().top;
                    return top >= bar - 1 && top < innerHeight && section.scrollWidth <= innerWidth;
                });
            }"""), (motion, width)
            preview.scroll_into_view_if_needed()
            expect(preview).to_be_in_viewport(ratio=1)
            assert preview.bounding_box()["y"] >= page.locator("header").bounding_box()["height"]
    for motion in ("reduce", "no-preference"):
        page.emulate_media(reduced_motion=motion)
        page.mouse.move(960, 540)
        page.goto(url)
        phone = page.get_by_role("img", name="今吃实机 · 今日翻牌")
        page.wait_for_function("document.querySelector('#intro').getAnimations({subtree:true}).every(a => a.playState === 'finished')")
        start = phone.bounding_box()["x"]
        page.mouse.move(1700, 640)
        if motion == "reduce":
            page.wait_for_timeout(250)
            assert phone.bounding_box()["x"] == start
        else:
            page.wait_for_function("(x) => Math.abs(document.querySelector('img[alt*=实机]').getBoundingClientRect().x - x) > 1", arg=start, timeout=1500)
    for width, height in ((320, 568), (390, 844), (1440, 900)):
        page.set_viewport_size({"width": width, "height": height})
        page.goto(url + "#download")
        page.evaluate("""Promise.all([...document.images].filter(i => i.hasAttribute('src'))
            .map(i => {i.loading = 'eager'; return i.decode()}))""")
        expect(page.locator("#dl-title")).to_be_in_viewport(ratio=1)
        if shots:
            page.evaluate("window.scrollTo(0,0)")
            page.wait_for_function("document.querySelector('#intro').getAnimations({subtree:true}).every(a => a.playState === 'finished')")
            page.screenshot(path=shots / f"{width}-full.png", full_page=True)
            trial.click()
            page.screenshot(path=shots / f"{width}-trial.png")
    # Test the actual cover palette independently of forced colors.
    for theme in ("light", "dark"):
        for width, height in ((320, 720), (1440, 900)):
            cover = browser.new_page(offline=True, viewport={"width": width, "height": height},
                                     color_scheme=theme, reduced_motion="reduce")
            cover.goto(url)
            cover.evaluate("document.fonts.ready")
            ratios = cover.evaluate("""() => {
                const luminance = color => color.match(/[0-9]+/g).slice(0, 3)
                    .map(c => Number(c) / 255)
                    .map(c => c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)
                    .reduce((sum, c, i) => sum + c * [0.2126, 0.7152, 0.0722][i], 0);
                const paper = luminance(getComputedStyle(document.documentElement).backgroundColor);
                const result = {paper};
                for (const selector of ["h1", "#intro em", ".copy p", "#intro small", ".bar .cta", ".copy .cta"]) {
                    const style = getComputedStyle(document.querySelector(selector));
                    const bg = selector.endsWith(".cta") ? luminance(style.backgroundColor) : paper;
                    const fg = luminance(style.color);
                    result[selector] = (Math.max(bg, fg) + .05) / (Math.min(bg, fg) + .05);
                }
                return result;
            }""")
            assert (ratios.pop("paper") < .15) == (theme == "dark"), (theme, width)
            for selector, ratio in ratios.items():
                assert ratio >= (3 if selector in ("h1", "#intro em") else 4.5), (theme, width, selector, ratio)
            if shots:
                cover.screenshot(path=shots / f"cover-{theme}-{width}.png")
            cover.close()

    compact = browser.new_page(viewport={"width": 740, "height": 320})
    compact.add_init_script("Object.defineProperty(navigator, 'hardwareConcurrency', {value: 2})")
    compact.goto(url)
    assert not compact.evaluate("document.getAnimations().length")
    compact.emulate_media(color_scheme="dark", forced_colors="active")
    compact.get_by_role("link", name="跳过讲解").click()
    expect(compact.get_by_role("button", name="去商家下单")).to_be_in_viewport(ratio=1)
    compact.get_by_role("button", name="查看囤货实机图").click()
    dialog = compact.get_by_role("dialog")
    dialog.evaluate("d => d.scrollTop = d.scrollHeight")
    expect(dialog.get_by_role("button", name="关闭")).to_be_in_viewport(ratio=1)
    if shots:
        compact.screenshot(path=shots / "forced-colors.png")
    assert not errors, errors
    browser.close()
