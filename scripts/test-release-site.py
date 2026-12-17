"""Local-only smoke test for the generated site. Requires Playwright and a Chromium browser."""
import argparse
from contextlib import ExitStack
import hashlib
import json
import threading
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.request import urlopen

from playwright.sync_api import sync_playwright


def check_site(root, channel):
    manifest = json.loads((root / 'latest.json').read_bytes())
    latest = manifest['latest']
    apk = latest['apkUrl']
    state = 'ready'
    validations = []

    class Handler(SimpleHTTPRequestHandler):
        def __init__(self, *args):
            super().__init__(*args, directory=str(root))

        def log_message(self, *args):
            pass

        def end_headers(self):
            cache = 'public, max-age=31536000, immutable' if self.path.endswith('.apk') else 'no-cache, must-revalidate'
            self.send_header('Cache-Control', cache if state == 'ready' else 'no-store')
            super().end_headers()

        def send_head(self):
            if self.path == '/latest.json':
                validations.append(self.headers.get('If-Modified-Since'))
                if state == 'unpublished':
                    return self.send_error(404)
                if state == 'invalid':
                    self.send_response(200)
                    self.send_header('Content-Length', '1')
                    self.end_headers()
                    self.wfile.write(b'{')
                    return None
                if state == 'inconsistent':
                    payload = json.dumps(dict(manifest, history=[])).encode()
                    self.send_response(200)
                    self.send_header('Content-Length', str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                    return None
            if self.path == '/' + apk:
                if state == 'missing':
                    return self.send_error(404)
                if state == 'truncated':
                    self.path = '/release-notes.md'
            return super().send_head()

    with ThreadingHTTPServer(('127.0.0.1', 0), Handler) as server, ExitStack() as cleanup, sync_playwright() as playwright:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        base = f'http://127.0.0.1:{server.server_port}/'
        cleanup.callback(server.shutdown)
        browser = playwright.chromium.launch(channel=channel)
        page = browser.new_page(reduced_motion='reduce')
        errors = []
        page.on('pageerror', lambda e: errors.append(str(e)))
        page.on('request', lambda req: errors.append(req.url) if not req.url.startswith(base) else None)
        page.set_default_timeout(5000)
        page.goto(base)
        page.wait_for_selector('#download-link:not([aria-disabled])')
        assert page.locator('#apk-sha256').inner_text() == latest['sha256']
        assert page.locator('#latest-version').inner_text() == 'v' + latest['versionName']
        assert page.locator('#history details').count() == len(manifest['history'])
        assert page.locator('#history .notes').first.text_content() == latest['notes']
        assert page.locator('#apk-minsdk').inner_text().find(str(latest['minSdk'])) >= 0
        assert page.evaluate('Array.from(document.images).every(img => img.naturalWidth > 0)')
        for width in (320, 360, 390, 768, 1024, 1280):
            page.set_viewport_size({'width': width, 'height': 844})
            assert page.evaluate('''() => [...document.querySelectorAll('h1,h2,summary,.btn,.release-receipt,.footer-links,a')]
                .every(el => !el.offsetWidth || (el.getBoundingClientRect().left >= -1 && el.getBoundingClientRect().right <= innerWidth + 1))'''), width
        with urlopen(base + 'release-notes.md') as notes:
            assert notes.read().decode().strip() == latest['notes']
        with urlopen(base + apk) as response:
            assert 'immutable' in response.headers['Cache-Control']
            assert int(response.headers['Content-Length']) == latest['apkSizeBytes']
            assert hashlib.file_digest(response, 'sha256').hexdigest() == latest['sha256']
        for selector in ('#hero-download-btn', '#download-link'):
            with page.expect_download() as downloading:
                page.locator(selector).click()
            download = downloading.value
            assert download.url == base + apk
            assert download.suggested_filename == Path(apk).name
            with download.path().open('rb') as downloaded:
                assert hashlib.file_digest(downloaded, 'sha256').hexdigest() == latest['sha256']
            download.delete()
        page.reload()
        page.wait_for_selector('#download-link:not([aria-disabled])')
        assert any(validations), validations
        print('OK layout, assets, history, SHA-256, GET, browser downloads, conditional manifest reload')
        for state, message in [('unpublished', '暂未'), ('invalid', '版本信息暂不可用'),
                               ('missing', '安装包暂时无法下载'), ('truncated', '安装包暂时无法下载'),
                               ('inconsistent', '版本信息暂不可用')]:
            page.reload()
            page.wait_for_function('() => !document.querySelector("#status").textContent.includes("正在")')
            assert message in page.locator('#status').text_content(), (state, page.locator('#status').text_content())
            assert page.locator('#download-link').get_attribute('href') is None
            assert page.locator('#hero-download-btn').get_attribute('href') == '#download'
            assert page.locator('#hero-download-btn').is_enabled(), state
            print('OK', state)
        state = 'ready'
        page.reload()
        page.wait_for_selector('#download-link:not([aria-disabled])')
        assert page.locator('#download-link').evaluate('el => el.href') == base + apk
        assert not errors, errors
        browser.close()
        print('OK restored')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('site', type=Path)
    parser.add_argument('--channel', default=None)
    args = parser.parse_args()
    check_site(args.site.resolve(), args.channel)
