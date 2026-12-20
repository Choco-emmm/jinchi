# 今吃首屏预览 · #433

保留整个目录，双击 `index.html`。首屏和第二屏都可进入五张牌试玩。导航提供使用指南和常见问题，首页隐私摘要及页脚可打开隐私政策。下载小票与更新日志通过 HTTP 读取站点根目录的 `latest.json`。本地文件模式仅预览下载说明。

桌面刷新可看入场，移动指针可看视差，向下滚动观察沙拉落位。手机上打开菜单，点击翻牌试玩，再通过返回首页回到首屏。系统开启减弱动态效果后重复操作，检查各入口仍可直接使用。

安装 Python Playwright 和 Chromium 后，在本目录执行 `python check.py`。使用已安装的 Chrome 时，先在 PowerShell 执行 `$env:BROWSER_CHANNEL = 'chrome'`。测试通过本地文件检查页面和链接目标，不访问外站或下载 APK。

## 素材

- `bowl.svg` 沿用现站导航三缕热气笑脸碗。五张食物 WebP 来自基线 485fc60 的 `app/src/main/res/drawable-nodpi`。
- `today.png` 来自实机图 `02_今日翻牌_翻牌前.png`，仅移除顶部 108 像素系统栏，保留 1080 × 2136 内容区。手机外框由 CSS 绘制。
- `title.ttf` 为 [Google Fonts 提供的 Noto Sans SC 900 子集](https://fonts.googleapis.com/css2?family=Noto+Sans+SC:wght@900&text=今天吃什么？交给。翻牌试玩)，包含标题与字标用字。版权与 SIL Open Font License 1.1 全文见 [assets/OFL.txt](assets/OFL.txt)。
