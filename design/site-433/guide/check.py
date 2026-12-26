"""python check.py [screenshot directory] with Playwright Chromium installed."""
import os
import sys
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

url = Path(__file__).resolve().with_name("index.html").as_uri()
expect.set_options(timeout=1200)

with sync_playwright() as pw:
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL"))
    page = browser.new_page(offline=True, viewport={"width": 390, "height": 844})
    page.set_default_timeout(1800)
    page.goto(url)
    expect(page.get_by_role("heading", level=1)).to_have_text("使用指南")
    page.get_by_role("link", name="返回首页").click()
    assert page.url == Path(__file__).resolve().parents[1].joinpath("index.html").as_uri()
    page.go_back()
    topics = {
        "start": ("快速开始", "无需注册"),
        "shops": ("商家", "渠道入口"),
        "cards": ("翻牌与备选", "就吃这个"),
        "notifications": ("团餐通知", "通知使用权"),
        "pickup": ("跟团与取餐", "已跟团"),
        "pantry": ("截图入库与温区", "冷冻"),
        "transit": ("在途", "确认收货"),
        "backup": ("备份恢复", "清空恢复"),
        "rules": ("分享与导入食单", "预览"),
        "faq": ("常见问题", "后台"),
    }
    for slug, (title, phrase) in topics.items():
        link = page.get_by_role("link", name=title).first
        link.focus()
        page.keyboard.press("Enter")
        expect(page).to_have_url(url + "#" + slug)
        expect(page.get_by_role("heading", level=1)).to_contain_text(title)
        expect(page.get_by_role("article")).to_contain_text(phrase)
        page.go_back()
    page.goto(url + "#rules")
    page.reload()
    expect(page.get_by_role("article")).to_contain_text("群名")
    expect(page.get_by_role("article")).to_contain_text("备注")
    expect(page.get_by_role("article")).to_contain_text("确认导入")
    expect(page.get_by_role("article")).to_contain_text("停用提醒")
    expect(page.get_by_role("article")).to_contain_text("向食单作者反馈")
    page.get_by_role("link", name="全部章节").click()
    search = page.get_by_role("searchbox")
    search.fill("  增量合并 ")
    results = page.get_by_role("navigation").get_by_role("link")
    expect(results).to_have_count(1)
    search.press("Enter")
    expect(page).to_have_url(url + "#backup")
    page.go_back()
    expect(search).to_have_value("  增量合并 ")
    search.fill("火星配送")
    expect(page.get_by_role("status")).to_contain_text("没有找到")
    expect(results).to_have_count(0)
    page.get_by_role("button", name="清空搜索").click()
    expect(results).to_have_count(11)
    expect(search).to_be_focused()
    page.goto(url + "#faq")
    expect(page.locator("article footer a")).to_have_count(2)
    page.get_by_role("link", name="回到目录").click()
    expect(page.get_by_role("heading", level=1)).to_have_text("使用指南")
    page.goto(url + "#ai")
    expect(page.get_by_role("heading", level=1)).to_contain_text("AI")
    expect(page.get_by_role("article")).not_to_contain_text("真机记录")
    for slug in ("start", "shops", "cards", "notifications", "pickup", "pantry", "transit", "backup", "rules", "ai"):
        page.goto(url + "#" + slug)
        imgs = page.locator("article .step-shot img")
        assert imgs.count() >= 1, f"missing step screenshots on #{slug}"
        for i in range(imgs.count()):
            assert imgs.nth(i).evaluate("img => img.decode().then(() => img.naturalWidth > 0)"), (slug, i)
    page.goto(url + "#cards")
    shot = page.get_by_role("img", name="今日翻牌")
    expect(shot).to_be_visible()
    assert shot.evaluate("img => img.decode().then(() => img.naturalWidth > 0)")
    shot.click()
    expect(page.get_by_role("dialog")).to_be_visible()
    page.keyboard.press("Escape")
    expect(page.get_by_role("dialog")).to_have_count(0)
    page.goto(url)
    search.fill("deepseek")
    expect(results).to_have_count(1)
    search.press("Enter")
    expect(page).to_have_url(url + "#ai")
    page.reload()
    tutorial = page.get_by_role("article")
    expect(tutorial.get_by_role("link", name="DeepSeek 开放平台")).to_have_attribute(
        "href", "https://platform.deepseek.com/api_keys")
    expect(tutorial).to_contain_text("连接成功")
    expect(tutorial).to_contain_text("保存配置")
    example = tutorial.get_by_role("figure")
    expect(example).to_contain_text("https://api.deepseek.com")
    expect(example).to_contain_text("deepseek-flash")
    expect(tutorial).to_contain_text("不用 AI")
    expect(tutorial.locator("input, textarea")).to_have_count(0)
    page.get_by_role("link", name="全部章节").click()
    search.fill("密钥")
    results.get_by_text("AI 配置教程").click()
    expect(page).to_have_url(url + "#ai")

    output = Path(sys.argv[1]) if len(sys.argv) > 1 else None
    if output:
        output.mkdir(parents=True, exist_ok=True)
    page.go_back()
    expect(search).to_have_value("密钥")
    if output:
        page.screenshot(path=output / "390-search.png", full_page=True)
    page.get_by_role("link", name="AI 配置教程").click()
    page.get_by_role("link", name="全部章节").click()
    expect(results).to_have_count(11)
    page.mouse.move(0, 0)
    widths = (320, 360, 375, 390, 430, 768, 1024, 1280, 1440, 1920)
    for motion in ("reduce", "no-preference"):
        for width in widths:
            page.emulate_media(reduced_motion=motion, color_scheme="dark" if motion == "reduce" else "light",
                               forced_colors="active" if motion == "reduce" and width == 360 else "none")
            page.set_viewport_size({"width": width, "height": 350 if width == 768 else 844})
            for slug in ("contents", *topics, "ai"):
                page.goto(url + "#" + slug)
                heading = page.get_by_role("heading", level=1)
                title = topics.get(slug, ("使用指南" if slug == "contents" else "AI",))[0]
                expect(heading).to_contain_text(title)
                assert heading.evaluate("""el => {
                    const r = el.getBoundingClientRect();
                    return r.top >= 0 && r.bottom <= innerHeight &&
                        document.elementFromPoint(r.left + 8, r.top + 8) === el &&
                        document.documentElement.scrollWidth <= innerWidth;
                }"""), (motion, width, slug)
                if output and motion == "no-preference" and width in (320, 390, 1440) and slug in ("contents", "cards", "faq", "ai"):
                    page.screenshot(path=output / f"{width}-{slug}.png", full_page=True)
    browser.close()
    print("Guide OK: navigation, search, image viewer, 240 layout checks")
