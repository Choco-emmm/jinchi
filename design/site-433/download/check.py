"""Run with Python, Playwright and Chromium. Only loopback traffic is needed."""
from hashlib import sha256
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
from threading import Thread
from urllib.parse import parse_qs, urlsplit
import re

from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent
OUT = Path(os.environ.get("SHOTS", ROOT.parents[3] / "site-432-review" / "438"))
APK = b"preview fixture " * 1048576
LATEST = dict(versionCode=100, versionName="1.0.0", minSdk=29,
              apkUrl="apk/jinchi-v1.0.0.apk", apkSizeBytes=len(APK),
              sha256=sha256(APK).hexdigest(), abis=["arm64-v8a", "x86_64"])


class Preview(SimpleHTTPRequestHandler):
    latest = LATEST

    def __init__(self, *args):
        super().__init__(*args, directory=str(ROOT.parent))

    def log_message(self, *args):
        pass

    def do_GET(self):
        if not self.path.startswith("/preview/"):
            return self.send_error(404)
        self.path = urlsplit(self.path.removeprefix("/preview")).path
        if self.path == "/latest.json":
            data = json.dumps(dict(schemaVersion=1, latest=self.latest)).encode()
        elif self.path == "/" + LATEST["apkUrl"]:
            data = APK
        else:
            return super().do_GET()
        self.send_response(200)
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def check_download_url(value):
    parsed = urlsplit(value)
    assert parsed.scheme and parsed.netloc and parsed.path == "/preview/" + LATEST["apkUrl"], value
    query = parse_qs(parsed.query)
    assert query.get("src") == ["web"], value
    assert re.fullmatch(r"[A-Za-z0-9-]{8,64}", query.get("did", [""])[0]), value
    return query["did"][0]


with ThreadingHTTPServer(("127.0.0.1", 0), Preview) as server, sync_playwright() as pw:
    Thread(target=server.serve_forever, daemon=True).start()
    base = f"http://127.0.0.1:{server.server_port}/preview/"
    url = base + "download/index.html"
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL", "chrome"))
    home = browser.new_page()
    home.goto(base)
    expect(home.get_by_role("button", name="下载 APK")).to_be_enabled(timeout=1500)
    download_ids = []
    for name in ["下载今吃", "下载 Android 版"]:
        with home.expect_download(timeout=2000) as event:
            home.get_by_role("link", name=name).click()
        download_ids.append(check_download_url(event.value.url))
        assert sha256(event.value.path().read_bytes()).hexdigest() == LATEST["sha256"]
    assert len(set(download_ids)) == 2
    home.close()
    page = browser.new_page()
    entry = page.get_by_role("link", name="下载 Android 版")
    OUT.mkdir(parents=True, exist_ok=True)
    pending = []
    page.route("**/latest.json", lambda route: pending.append(route))
    page.goto(url)
    expect(page.get_by_role("status")).to_contain_text("正在读取")
    expect(page.get_by_role("button", name="下载 APK")).to_be_disabled()
    expect(entry).to_have_attribute("href", "#download", timeout=1000)
    entry.click()
    expect(page).to_have_url(url + "#download")
    pending.pop().abort()
    expect(page.get_by_role("status")).to_contain_text("读取失败")
    page.unroute("**/latest.json")
    page.reload()
    ticket = page.locator("#download")
    expect(ticket).to_contain_text("1.0.0", timeout=1500)
    for value in ["16 MiB", "Android 10", "arm64-v8a", "x86_64", "免费"]:
        expect(ticket).to_contain_text(value)
    page.get_by_text("SHA-256", exact=False).first.click()
    expect(page.get_by_text(LATEST["sha256"])).to_be_visible()
    action = page.get_by_role("button", name="下载 APK")
    with page.expect_download() as event:
        action.click()
    download = event.value
    assert download.suggested_filename == "jinchi-v1.0.0.apk"
    assert download.path().read_bytes() == APK
    with page.expect_download(timeout=2000) as event:
        entry.click()
    check_download_url(event.value.url)

    ticket.get_by_role("link", name="更新日志").click()
    expect(page.get_by_role("heading", name="更新日志")).to_be_visible()
    page.get_by_role("link", name="返回下载").click()
    expect(page.locator(":target")).to_be_in_viewport()
    page.get_by_role("link", name="下载 Android 版").click()
    expect(action).to_be_enabled()
    retry = page.get_by_role("button", name="重试")
    status = ticket.get_by_role("status")
    for sample in [None, dict(LATEST, versionName="0.9.9"), dict(LATEST, versionName="1.2.0-rc1")]:
        Preview.latest = sample
        page.reload()
        expect(status).to_contain_text("尚未发布", timeout=1200)
        expect(action).to_be_disabled()
    for invalid in [dict(apkUrl="https://example.org/a.apk"), dict(sha256="bad"),
                    dict(apkSizeBytes=0), dict(minSdk=None), dict(versionName="bad"),
                    dict(versionCode=0)]:
        Preview.latest = dict(LATEST, **invalid)
        page.reload()
        expect(status).to_contain_text("读取失败")
        expect(action).to_be_disabled()
    Preview.latest = LATEST.copy()
    del Preview.latest["abis"]
    retry.click()
    expect(ticket).to_contain_text("清单未注明")
    expect(action).to_be_enabled()
    Preview.latest = LATEST
    page.route("**/latest.json", lambda route: route.abort())
    page.reload()
    expect(status).to_contain_text("读取失败")
    page.unroute("**/latest.json")
    retry.click()
    expect(action).to_be_enabled()
    page.goto((ROOT / "index.html").as_uri())
    expect(status).to_contain_text("离线")
    expect(action).to_be_disabled()


    for ua in ["Android MicroMessenger/8", "Android QQ/9.0"]:
        mobile = browser.new_page(user_agent=ua, viewport={"width": 320, "height": 420})
        mobile.context.grant_permissions(["clipboard-read", "clipboard-write"])
        mobile.goto(url)
        dialog = mobile.get_by_role("dialog")
        expect(dialog).not_to_be_visible()
        trigger = mobile.get_by_role("button", name="下载 APK")
        trigger.press("Enter")
        expect(dialog).to_be_visible(timeout=1000)
        assert dialog.evaluate("el => el.scrollHeight <= el.clientHeight")
        mobile.screenshot(path=OUT / "guide.png")
        dialog.get_by_role("button", name="复制链接").click()
        expect(dialog.get_by_role("button", name="已复制")).to_be_visible()
        assert mobile.evaluate("navigator.clipboard.readText()") == base + LATEST["apkUrl"] + "?src=web"
        mobile.keyboard.press("Escape")
        expect(trigger).to_be_focused()
        trigger.click()
        dialog.get_by_text("关闭").click()
        expect(dialog).not_to_be_visible()
        mobile.get_by_role("link", name="返回首页").click()
        mobile.get_by_role("link", name="先翻一张试试").click()
        mobile.get_by_role("button", name="翻开第一张").click()
        expect(mobile.get_by_text("1 / 5", exact=True)).to_be_visible()
        mobile.close()
    page.goto(url)
    expect(action).to_be_enabled()
    scan = page.get_by_alt_text("今吃官网下载区二维码")
    for motion in ["no-preference", "reduce"]:
        page.emulate_media(reduced_motion=motion)
        for width in [320, 360, 375, 390, 430, 768, 1024, 1181, 1280, 1440, 1920]:
            page.set_viewport_size({"width": width, "height": 844})
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
            assert scan.is_visible() == (width >= 768), width
            title = page.get_by_role("heading", name="下一顿， 交给今吃。")
            assert title.evaluate("el => el.offsetHeight <= 2.1 * parseFloat(getComputedStyle(el).lineHeight)"), width
            if motion == "no-preference" and width in [320, 390, 768, 1181, 1440]:
                page.screenshot(path=OUT / f"{width}.png", full_page=True)
    page.set_viewport_size({"width": 740, "height": 320})
    page.emulate_media(color_scheme="dark", forced_colors="active")
    page.get_by_text("核对 SHA-256").click()
    expect(page.get_by_text(LATEST["sha256"])).to_be_visible()
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    browser.close()
    server.shutdown()
