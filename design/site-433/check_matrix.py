"""Run the local #445 browser acceptance matrix with Playwright Chromium."""
import json
import os
from hashlib import sha256
from datetime import datetime, timezone
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parent
OUT = Path(os.environ.get("SHOTS", ROOT.parents[2] / "site-432-review" / "445"))
SIZES = [(320, 568), (360, 640), (375, 667), (390, 844), (430, 932),
         (768, 1024), (1024, 768), (1280, 720), (1440, 900), (1920, 1080),
         (640, 300), (844, 390)]
APK = b"local preview only"
RELEASE = {"versionName": "1.0.0", "versionCode": 1, "publishedAt": "2026-12-01",
           "notes": "本地验收样本", "minSdk": 29, "abis": ["arm64-v8a"],
           "apkUrl": "apk/jinchi-v1.0.0.apk", "apkSizeBytes": len(APK),
           "sha256": sha256(APK).hexdigest()}


class Preview(SimpleHTTPRequestHandler):
    def do_GET(self):
        path = urlsplit(self.path).path
        if path == "/latest.json":
            body = json.dumps({"schemaVersion": 1, "latest": RELEASE,
                               "history": [RELEASE]}).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if path == "/apk/jinchi-v1.0.0.apk":
            self.send_response(200)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Length", str(len(APK)))
            self.end_headers()
            self.wfile.write(APK)
            return
        super().do_GET()

    def log_message(self, *_args):
        pass


def fits(page):
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), page.url


def reachable(control):
    expect(control).to_be_in_viewport(ratio=0.99)
    assert control.evaluate("""el => {
        const r = el.getBoundingClientRect();
        return el.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2))
            && el.scrollWidth <= el.clientWidth + 1;
    }"""), control.inner_text()


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    report = {"started_utc": datetime.now(timezone.utc).isoformat(), "browser": None,
              "matrix": [], "zoom": [], "journeys": [], "issues": []}
    with ThreadingHTTPServer(("127.0.0.1", 0), partial(Preview, directory=str(ROOT))) as server:
        Thread(target=server.serve_forever, daemon=True).start()
        url = f"http://127.0.0.1:{server.server_port}/"
        with sync_playwright() as pw:
            chromium_path = Path(pw.chromium.executable_path)
            installed_browser = chromium_path.parents[2] / "chromium-1217" / "chrome-win64" / "chrome.exe"
            browser = pw.chromium.launch(executable_path=str(installed_browser))
            report["browser"] = browser.version
            for motion in ("no-preference", "reduce"):
                for width, height in SIZES:
                    page = browser.new_page(viewport={"width": width, "height": height},
                                            device_scale_factor=1, has_touch=True,
                                            reduced_motion=motion)
                    errors = []
                    page.on("pageerror", lambda error: errors.append(str(error)))
                    page.set_default_timeout(5000)
                    page.goto(url, wait_until="networkidle")
                    page.evaluate("""Promise.all([...document.images].map(image => {
                        image.loading = 'eager';
                        return image.decode().then(() => ({src: image.currentSrc, ok: true}))
                            .catch(() => ({src: image.currentSrc, ok: false}));
                    }))""")
                    fits(page)
                    phone = page.get_by_role("img", name="今吃实机 · 今日翻牌")
                    expect(phone).to_be_visible()
                    menu = page.get_by_role("button", name="菜单")
                    nav = page.get_by_role("navigation")
                    if width >= 1024:
                        expect(nav).to_be_visible()
                    else:
                        reachable(menu)
                        menu.tap()
                        expect(nav).to_be_visible()
                        menu.tap()
                    page.get_by_role("link", name="先翻一张试试 ↓").tap()
                    page.get_by_role("button", name="想吃米饭").tap()
                    page.get_by_role("button", name="翻开第一张").tap()
                    card = page.locator("#trial").get_by_role("heading", level=3)
                    expect(card).to_contain_text("饭")
                    first = card.inner_text()
                    page.get_by_role("button", name="留备选").tap()
                    page.get_by_role("button", name="换一张").tap()
                    page.get_by_role("button", name="上一张").tap()
                    expect(card).to_have_text(first)
                    expect(page.get_by_role("list", name="比较备选")).to_contain_text(first)
                    for _ in range(4):
                        page.get_by_role("button", name="换一张").tap()
                    expect(page.get_by_text("五张翻完", exact=False)).to_be_visible()
                    page.get_by_role("button", name="重新洗牌").tap()
                    page.get_by_role("button", name="面包脑袋").tap()
                    page.get_by_role("button", name="翻开第一张").tap()
                    expect(card).not_to_contain_text("饭")
                    page.get_by_role("link", name="跳过讲解").tap()
                    for action, result in (("商家入口 · 模拟下单", "商家渠道"),
                                           ("标记已跟团", "待取餐"),
                                           ("已取餐", "已取餐"), ("记一餐", "用餐记录")):
                        page.get_by_role("button", name=action).tap()
                        expect(page.locator("#group").get_by_role("status")).to_contain_text(result)
                    for name in ("查看囤货实机图", "查看用餐记录大图", "查看商家收藏大图"):
                        page.get_by_role("button", name=name).tap()
                        dialog = page.get_by_role("dialog")
                        image = dialog.locator("img")
                        image.evaluate("img => img.decode()")
                        dialog.evaluate("el => el.scrollTop = el.scrollHeight")
                        reachable(dialog.get_by_role("button", name="关闭"))
                        dialog.get_by_role("button", name="关闭").tap()
                        expect(dialog).to_be_hidden()
                    bread = page.get_by_role("button", name="黄油可颂")
                    for remaining in (2, 1):
                        bread.tap()
                        expect(page.get_by_role("dialog")).to_contain_text(f"余量 {remaining} 份")
                        page.get_by_role("button", name="吃掉一份").tap()
                    expect(bread).to_have_count(0)
                    page.get_by_role("button", name="重置示例").tap()
                    expect(bread).to_contain_text("×2")
                    page.get_by_role("link", name="查看完整隐私政策").tap()
                    expect(page.get_by_role("heading", level=1)).to_have_text("隐私政策")
                    fits(page)
                    page.get_by_role("link", name="返回首页").first.tap()
                    if width < 1024:
                        menu.tap()
                    nav.get_by_role("link", name="使用指南").tap()
                    expect(page.get_by_role("heading", name="使用指南")).to_be_visible()
                    search = page.get_by_role("searchbox")
                    search.fill("增量合并")
                    search.press("Enter")
                    expect(page.get_by_role("article")).to_contain_text("清空恢复")
                    page.reload(wait_until="networkidle")
                    expect(page.get_by_role("article")).to_contain_text("清空恢复")
                    page.get_by_role("link", name="返回首页").tap()
                    for trigger in (page.get_by_role("link", name="下载 Android 版"),
                                    page.get_by_role("link", name="下载今吃"),
                                    page.get_by_role("button", name="下载 APK")):
                        with page.expect_download() as download_info:
                            trigger.tap()
                        assert download_info.value.suggested_filename == "jinchi-v1.0.0.apk"
                        assert download_info.value.path().read_bytes() == APK
                    page.locator("#download").get_by_role("link", name="更新日志").tap()
                    expect(page.get_by_role("heading", name="v1.0.0")).to_be_visible()
                    fits(page)
                    label = f"{width}x{height}-{motion}"
                    page.goto(url, wait_until="networkidle")
                    page.evaluate("""Promise.all([...document.images].map(image => {
                        image.loading = 'eager';
                        return image.decode().then(() => ({src: image.currentSrc, ok: true}))
                            .catch(() => ({src: image.currentSrc, ok: false}));
                    }))""")
                    page.screenshot(path=OUT / f"{label}.png", full_page=True)
                    assert not errors, errors
                    report["matrix"].append({"viewport": [width, height], "motion": motion,
                                             "horizontal_overflow": False, "journeys": "passed",
                                             "page_errors": errors})
                    page.close()

            for color_scheme, forced_colors in (("dark", "none"), ("light", "active")):
                page = browser.new_page(viewport={"width": 740, "height": 320}, has_touch=True,
                                        color_scheme=color_scheme, forced_colors=forced_colors)
                page.goto(url, wait_until="networkidle")
                fits(page)
                page.screenshot(path=OUT / f"{color_scheme}-forced-colors.png", full_page=True)
                report["issues"].append({"color_scheme": color_scheme,
                                         "forced_colors": forced_colors,
                                         "overflow": False, "visual_review": "manual pending"})
                page.close()

            for zoom in (1, 1.25, 1.5, 2):
                page = browser.new_page(viewport={"width": 1280, "height": 900},
                                        device_scale_factor=zoom)
                page.goto(url, wait_until="networkidle")
                fits(page)
                page.screenshot(path=OUT / f"zoom-{zoom:g}x.png", full_page=True)
                report["zoom"].append({"device_scale_factor": zoom, "horizontal_overflow": False,
                                       "visual_review": "manual pending"})
                page.close()
            browser.close()
        report["finished_utc"] = datetime.now(timezone.utc).isoformat()
        server.shutdown()
    (OUT / "matrix.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
