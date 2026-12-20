from playwright.sync_api import sync_playwright
from tempfile import TemporaryDirectory
from pathlib import Path
import json,math
with sync_playwright() as p, TemporaryDirectory(dir='.') as tmp:
 d=Path(tmp).resolve()/'Default'
 d.mkdir()
 (d/'Preferences').write_text(json.dumps({'partition':{'default_zoom_level':{'x':math.log(2,1.2)}}}))
 c=p.chromium.launch_persistent_context(str(d.parent),channel='chrome',no_viewport=True,args=['--window-size=1280,900'])
 page=c.pages[0]
 page.goto(Path('index.html').resolve().as_uri())
 print(page.evaluate('[innerWidth,devicePixelRatio]'),page.evaluate('navigator.userAgent'))
 c.close()
