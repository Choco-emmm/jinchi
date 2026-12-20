"""Run python privacy/check.py from site-433. Pass --preview to serve locally or a directory to save screenshots."""
import os
import sys
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread

from playwright.sync_api import sync_playwright, expect

here = Path(__file__).resolve().parent
root = here.parent


class Preview(SimpleHTTPRequestHandler):
    # Simulate #443 without changing the cover or publishing a second footer.
    def do_GET(self):
        if self.path != "/":
            return super().do_GET()
        home = (root / "index.html").read_text("utf8")
        section = (here / "section.html").read_text("utf8")
        html = home.replace("</head>", '<link rel="stylesheet" href="privacy/style.css"></head>')
        html = html.replace("</main>", section + '</main><footer><a href="privacy/">隐私政策</a></footer>')
        self.send_response(200)
        self.send_header("Content-Type", "text/html;charset=utf-8")
        self.end_headers()
        self.wfile.write(html.encode())

    def log_message(self, *args):
        pass


with ThreadingHTTPServer(("127.0.0.1", 0), partial(Preview, directory=str(root))) as server, sync_playwright() as pw:
    if "--preview" in sys.argv:
        print(f"http://127.0.0.1:{server.server_port}/#privacy", flush=True)
        server.serve_forever()
    thread = Thread(target=server.serve_forever, daemon=True)
    thread.start()
    base = f"http://127.0.0.1:{server.server_port}/"
    browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL", "msedge" if sys.platform == "win32" else None))
    page = browser.new_page()
    requests = []
    page.on("request", lambda request: requests.append(request.url))
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.goto(base + "#privacy")
    summary = page.locator("#privacy")
    for phrase in ("本机", "检查更新", "AI", "模型服务商"):
        expect(summary).to_contain_text(phrase, timeout=800)
    expect(summary.get_by_role("link", name="查看完整隐私政策")).to_be_visible()
    summary.get_by_role("link").click()
    expect(page.get_by_role("heading", level=1)).to_have_text("隐私政策", timeout=800)
    for phrase in ("通知使用权", "日历", "位置", "安装未知应用", "24 小时", "AI 托管", "群名", "API Key"):
        expect(page.locator("main")).to_contain_text(phrase)
    expect(page.get_by_role("link", name="GitHub Issues")).to_have_attribute(
        "href", "https://github.com/Choco-emmm/jinchi/issues")
    page.get_by_role("link", name="返回首页").first.click()
    expect(page).to_have_url(base + "#privacy")

    def check_layout():
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), page.viewport_size
        assert not page.evaluate("localStorage.length + sessionStorage.length")
        assert not page.evaluate("indexedDB.databases().then(d => d.length)")
        assert not page.context.cookies()

    def capture(name):
        if len(sys.argv) > 1 and width in (320, 390, 1440) and motion == "no-preference":
            folder = Path(sys.argv[1])
            folder.mkdir(parents=True, exist_ok=True)
            path = folder / f"{name}-{width}.png"
            if name == "summary":
                summary.screenshot(path=path)
            else:
                page.screenshot(path=path, full_page=True)
                page.screenshot(path=folder / f"cover-{width}.png")

    for width, height in [(w, 844) for w in (320, 360, 375, 390, 430, 768, 1024, 1280, 1440, 1920)] + [(740, 320), (640, 400)]:
        for motion in ("no-preference", "reduce"):
            page.set_viewport_size(dict(width=width, height=height))
            page.emulate_media(reduced_motion=motion, color_scheme="dark",
                               forced_colors="active" if width == 640 else "none")
            check_layout()
            capture("summary")
            entry = summary if motion == "no-preference" else page.get_by_role("contentinfo")
            entry.get_by_role("link").click()
            expect(page).to_have_url(base + "privacy/")
            check_layout()
            capture("policy")
            page.get_by_role("link", name="可选 AI").click()
            expect(page.get_by_role("heading", name="哪些内容会发给 AI？")).to_be_in_viewport()
            page.get_by_role("link", name="返回首页").last.click()
            expect(page).to_have_url(base + "#privacy")
            expect(summary).to_be_in_viewport()
    session = page.context.new_cdp_session(page)
    session.send("Emulation.setPageScaleFactor", {"pageScaleFactor": 2})
    assert page.evaluate("visualViewport.scale") == 2
    check_layout()
    page.goto(base + "privacy/")
    session.send("Emulation.setPageScaleFactor", {"pageScaleFactor": 2})
    check_layout()
    assert not errors, errors
    assert all(url.startswith(base) for url in requests), set(requests)
    print("Passed 24 layouts, both entry points, navigation, same-origin requests and empty storage")
    browser.close()
    server.shutdown()
