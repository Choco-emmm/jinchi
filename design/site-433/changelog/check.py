"""python check.py [--preview] · optionally set SHOTS to a screenshot directory."""
import json
import os
import sys
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread

from playwright.sync_api import expect, sync_playwright

root = Path(__file__).resolve().parents[1]
history = [
    dict(versionName="1.10.0", publishedAt="2026-12-20",
         notes="- 应用内更新。\n- 取餐提醒可以提前设置时间。"),
    dict(versionName="1.2.0", publishedAt="2026-12-12", notes="- 首页横幅。"),
    dict(versionName="1.0.0", publishedAt="2026-12-08", notes="- 支持翻牌选餐。"),
    dict(versionName="0.3.0", publishedAt="2026-12-01", notes="- 内测记录"),
]
latest = dict(history[0], versionCode=7, minSdk=29, apkSizeBytes=112197632,
              sha256="a"*64, apkUrl="apk/jinchi-v1.10.0.apk")
sample = dict(schemaVersion=1, latest=latest, history=history)


class Preview(SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path != "/latest.json":
            return super().do_GET()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps(sample).encode())


server = ThreadingHTTPServer(("127.0.0.1", 8442 if "--preview" in sys.argv else 0),
                             partial(Preview, directory=root))
url = f"http://127.0.0.1:{server.server_port}/changelog/"
if "--preview" in sys.argv:
    print("仅供预演", url, flush=True)
    server.serve_forever()
Thread(target=server.serve_forever, daemon=True).start()

with sync_playwright() as pw:
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL", "chrome"))
    page = browser.new_page()
    page.set_default_timeout(2000)
    page.goto(url)
    body = page.locator("body")
    expect(body).to_contain_text("v1.10.0", timeout=1000)
    for value in ("107 MiB", "2026-12-20", "应用内更新。", "取餐提醒可以提前设置时间。"):
        expect(body).to_contain_text(value)
    back = page.get_by_role("link", name="返回下载")
    expect(back).to_have_attribute("href", "../index.html#download")
    expect(page.locator('a[href*=".apk"]')).to_have_count(0)
    expect(body).not_to_contain_text("内测")
    expect(page.locator("summary")).to_have_text(["v1.2.0 2026-12-12", "v1.0.0 2026-12-08"], timeout=700)
    page.get_by_text("v1.2.0", exact=False).click()
    expect(page.get_by_text("首页横幅。")).to_be_visible()
    page.get_by_text("v1.0.0", exact=False).click()
    expect(page.get_by_text("支持翻牌选餐。")).to_be_visible()
    expect(page.get_by_text("首页横幅。")).to_be_hidden()

    def shot(name):
        if os.getenv("SHOTS"):
            page.screenshot(path=Path(os.environ["SHOTS"]) / (name + ".png"), full_page=True)

    shot("history")
    pending = []
    page.route("**/latest.json", lambda route: pending.append(route))
    page.reload()
    expect(body).to_contain_text("正在读取")
    shot("loading")
    pending.pop().fulfill(json=sample)
    expect(body).to_contain_text("往期更新")
    page.unroute("**/latest.json")
    page.route("**/latest.json", lambda route: route.fulfill(**response))
    for response in ({"json": dict(schemaVersion=1, latest=None)}, {"json": dict(sample, latest=dict(latest, versionName="0.3.0"))},
                     {"json": dict(sample, latest=dict(latest, versionName="1.0.0-beta"))}):
        page.reload()
        expect(body).to_contain_text("正式版尚未发布", timeout=900)
        expect(body).not_to_contain_text("MiB")
    shot("pending")
    for response in ({"status": 404}, {"status": 503},
                     {"json": dict(sample, latest=dict(latest, apkUrl="apk/jinchi-v1.0.0.apk"))}, {"body": "{"}, {"json": {}},
                     {"json": dict(sample, latest=dict(latest, apkSizeBytes=0))}):
        page.reload()
        expect(body).to_contain_text("读取失败", timeout=900)
        expect(body).not_to_contain_text("MiB")
    shot("failure")
    response = {"json": dict(sample, history=[history[0]])}
    page.get_by_role("button", name="重试").click()
    expect(body).to_contain_text("v1.10.0")
    expect(body).not_to_contain_text("往期更新")
    response = {"json": sample}
    page.reload()
    expect(body).to_contain_text("往期更新")
    for motion in ("no-preference", "reduce"):
        page.emulate_media(reduced_motion=motion)
        for width in (320, 360, 375, 390, 430, 768, 1024, 1280, 1440, 1920):
            page.set_viewport_size(dict(width=width, height=844))
            expect(back).to_be_in_viewport()
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
            if width in (320, 390, 1440) and motion == "no-preference":
                shot(str(width))
    page.set_viewport_size(dict(width=667, height=320))
    page.emulate_media(color_scheme="dark", forced_colors="active")
    page.evaluate("document.body.style.zoom='150%'")
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    back.click()
    expect(page).to_have_url(url.removesuffix("changelog/") + "index.html#download")
    expect(page.locator(":target")).to_be_in_viewport()
    browser.close()
server.shutdown()
