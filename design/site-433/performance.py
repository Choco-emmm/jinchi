"""Cold-cache homepage lab probe for desktop and mobile Chromium."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import sys
from threading import Thread

from playwright.sync_api import sync_playwright


class Site(SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass


mobile = sys.argv[1] == "mobile"
width, height = (390, 844) if mobile else (1440, 900)
root = Path(__file__).resolve().parent
with ThreadingHTTPServer(("127.0.0.1", 0), partial(Site, directory=str(root))) as server:
    Thread(target=server.serve_forever, daemon=True).start()
    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel=os.getenv("BROWSER_CHANNEL", "chrome"))
        page = browser.new_page(viewport={"width": width, "height": height},
                                is_mobile=mobile, device_scale_factor=3 if mobile else 1,
                                has_touch=mobile)
        page.add_init_script("""
          window.metrics = {lcp: 0, cls: 0, shifts: 0, interactions: []};
          new PerformanceObserver(list => {
            for (const entry of list.getEntries()) {
              metrics.lcp = entry.startTime;
              metrics.lcpElement = entry.url || entry.element?.tagName;
            }
          }).observe({type: 'largest-contentful-paint', buffered: true});
          new PerformanceObserver(list => {
            for (const entry of list.getEntries()) {
              if (!entry.hadRecentInput) metrics.cls += entry.value;
              metrics.shifts += entry.value;
            }
          }).observe({type: 'layout-shift', buffered: true});
          new PerformanceObserver(list => {
            for (const entry of list.getEntries()) {
              if (entry.interactionId) {
                metrics.interactions.push({name: entry.name, duration: entry.duration});
              }
            }
          }).observe({type: 'event', buffered: true, durationThreshold: 16});
        """)
        cdp = page.context.new_cdp_session(page)
        cdp.send("Network.enable")
        cdp.send("Network.setCacheDisabled", {"cacheDisabled": True})
        cdp.send("Network.emulateNetworkConditions", {
            "offline": False, "latency": 100,
            "downloadThroughput": 200_000, "uploadThroughput": 100_000,
        })
        pending_requests = {}
        transferred = []
        cdp.on("Network.requestWillBeSent", lambda event: pending_requests.update({
            event["requestId"]: event["request"]["url"]}))
        cdp.on("Network.loadingFinished", lambda event: transferred.append((
            pending_requests.get(event["requestId"], ""),
            event.get("encodedDataLength", 0))))
        page.goto(f"http://127.0.0.1:{server.server_port}/", wait_until="networkidle")
        page.wait_for_timeout(500)
        initial_metrics = page.evaluate("metrics")
        initial_request_end = len(transferred)
        initial_urls = {url for url, _ in transferred}
        initial_bytes = sum(size for url, size in transferred
                            if "/trial/assets/" not in url and "/download/" not in url
                            and "/group/rice.webp" not in url)
        image_requests = page.evaluate("""() => performance.getEntriesByType('resource')
          .filter(entry => /\\.(png|webp|jpe?g)$/i.test(new URL(entry.name).pathname))
          .map(entry => new URL(entry.name).pathname)""")
        if os.getenv("SHOTS"):
            shots = Path(os.environ["SHOTS"])
            shots.mkdir(parents=True, exist_ok=True)
            page.screenshot(path=shots / f"{width}.png", scale="css")

        for label, action in (
            ("navigation", lambda: page.get_by_text("先翻一张试试").click()),
            ("flip", lambda: page.get_by_role("button", name="翻开第一张").click()),
        ):
            action()
            page.wait_for_timeout(120)
        for y in range(0, page.evaluate("document.body.scrollHeight"), height // 2):
            page.evaluate("y => scrollTo(0, y)", y)
            page.wait_for_timeout(120)
            page.evaluate("""() => Promise.all([...document.images]
              .filter(image => image.src && image.offsetWidth &&
                image.getBoundingClientRect().top < innerHeight &&
                image.getBoundingClientRect().bottom > 0)
              .map(image => image.decode()))""")
        deferred_bytes = sum(size for url, size in transferred
                             if url not in initial_urls and "/trial/assets/" not in url
                             and "/download/" not in url)
        scroll_shifts = page.evaluate("metrics.shifts") - initial_metrics["shifts"]
        if os.getenv("SHOTS"):
            page.screenshot(path=shots / f"{width}-full.png", full_page=True, scale="css")
        page.get_by_role("button", name="黄油可颂").click()
        page.get_by_role("button", name="吃掉一份").click()
        page.wait_for_timeout(120)
        metrics = page.evaluate("metrics")
        print(json.dumps({
            "browser": browser.version,
            "device_profile": "mobile emulation" if mobile else "desktop viewport",
            "viewport_css_px": [width, height],
            "network": "100ms RTT, 200 KB/s downstream, cold cache",
            "initial_transfer_bytes": initial_bytes,
            "images_requested_before_scrolling": image_requests,
            "deferred_transfer_bytes_after_scroll": deferred_bytes,
            "lcp_ms": round(initial_metrics["lcp"]), "lcp_element": initial_metrics["lcpElement"],
            "cls": round(initial_metrics["cls"], 4),
            "scroll_cls": round(scroll_shifts, 4),
            "interaction_event_entries": metrics["interactions"],
            "inp": "Unavailable in synthetic lab without field data",
        }, ensure_ascii=False))
        browser.close()
    server.shutdown()
