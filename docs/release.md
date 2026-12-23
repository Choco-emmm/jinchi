# 发版与静态分发

面向单开发者的发版流程：一次改 `CHANGELOG.md` + 一条命令，其余全部由 CI 完成（ADR-0005）。

## 首次安装与迁移验收

先读[内测版迁移与回退](first-install.md)。在同一份签名候选 APK 上运行 `aapt2 dump badging <apk>` 和 `aapt2 dump xmltree <apk> --file AndroidManifest.xml`，核对包名 `cn.choconote.jinchi`、最低 API 29、启动类 `com.campuseats.MainActivity`。用 `apksigner verify --print-certs <apk>` 比对预期签名证书。合并清单与调试包只可预检。

在隔离设备与旧包共存时逐项记录候选散列、系统版本、结果与未测项。使用合成输入，禁止记录私人内容。

- 从系统分享文本、单图和多图，验证相机写入和安装器读取分别使用新包的 `.camera` 与 `.updates`，系统应用详情、后台设置及安装授权指向新包。
- 仅旧包有通知使用权时，新包应显示未授权。撤销旧包授权后再对新包授权，确认监听服务、常驻通知和点击入口归属正确。
- 检查重启和同包升级后后台监听恢复、查价、开团、临期和采购建议的启用项仅触发一次。验证通知回到新包，开团直达动作指向预期渠道。
- 独立记录全新安装、旧包 ZIP 迁入与同包签名升级三条路径。主力机切换须在最终候选验收中单独复核。

## 单一数据源

| 内容 | 位置 | 谁读它 |
|---|---|---|
| 版本号 / 版本名 / minSdk | `app/version.properties` | Android 构建、清单生成器、发版脚本 |
| 中文更新日志 | `CHANGELOG.md`（最新版本在最上方） | 清单生成器、Release 说明、静态下载页、端内更新历史 |
| 更新源地址 | 构建参数 `campusEatsUpdateManifestUrl` / 环境变量 `CAMPUS_EATS_UPDATE_MANIFEST_URL` | 端内检查（默认 `https://jinchi.choconote.cn/latest.json`，置空即关闭） |

`CHANGELOG.md` 的版本段格式固定为：

```markdown
## [0.2.0] - 2026-12-20

- 第一条更新说明。
- 第二条更新说明。
```

## 本地发版

```powershell
# 1. 先把本次更新写到 CHANGELOG.md 顶部，提交并推送到 master
# 2. 一键发版（校验工作区干净、日志顶部版本匹配、自动递增 versionCode、提交、打标签并推送）
.\scripts\release.ps1 0.2.0

# 只校验不落盘（本地演练）
.\scripts\release.ps1 0.2.0 -DryRun
```

推送 `v0.2.0` 标签后，`.github/workflows/release.yml` 会依次：

1. 校验 4 项 Release 签名 Secrets 齐全（缺一直接失败，绝不回退 debug 签名）；
2. 跑 `testDebugUnitTest`、`:release-tools:test`、`lintDebug` 门禁；
3. 打包 `arm64-v8a` Release APK；
4. 生成 `latest.json`、`index.html`、页面引用的 `assets/`、`apk/jinchi-v<版本名>.apk` 与 `release-notes.md`；
5. 配置了部署凭证时通过 SSH/rsync 同步到个人子域名，并只保留最近 5 个 APK；
6. 上传 APK 与本次更新说明到 GitHub Release 归档。

## 本地复现清单产物

```powershell
.\scripts\gradle.ps1 :release-tools:generateDistribution `
  -PapkPath=app/build/outputs/apk/release/app-release.apk `
  -PoutDir=build\release-dist
```

产物结构与服务器目录一致：

```
latest.json            # schemaVersion / latest / history
index.html             # 相对路径读取清单与同目录资源的下载页
assets/                # 页面需要的本地插画与图标
apk/jinchi-v0.2.0.apk  # 带版本号的 APK
release-notes.md       # 本次更新说明（GitHub Release 正文）
```

### 隔离演练与恢复

使用单独的空目录生成每套分发内容。对同一路径重复生成时，工具会拒绝替换内容不同的同版本 APK。演练产物不要上传。安装了 Python 3.11+、Playwright 和 Edge 后，运行 `python scripts/test-release-site.py build/release-dist --channel msedge`。脚本只监听本机回环地址，模拟下方缓存策略，验证浏览器布局、条件请求、异常状态、完整下载和恢复。它无法验证实际服务器配置。发布前另在隔离站点检查响应头、APK 身份、版本和签名。

保留最近一次通过验证的完整分发目录，包含页面、资源、更新说明、清单和对应 APK。先同步版本包并复核散列，再同步资源、页面和说明，最后切换清单。若验收失败，按同样顺序重新同步上一整套产物，验证清单重新请求和下载散列。不要覆盖同名 APK 或删除仍被引用的版本。服务器保留清单指向的正式版 APK 和最近更新的其他四个正式版 APK，完整更新历史保留在清单内。网站恢复不会使已安装的客户端降级。

## GitHub Secrets 清单

| Secret | 用途 |
|---|---|
| `KEYSTORE_BASE64` | Release keystore 的 base64（`base64 -w0 release.jks`） |
| `STORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 签名密钥别名 |
| `KEY_PASSWORD` | 密钥密码 |
| `DEPLOY_HOST` | 服务器地址（如 `jinchi.choconote.cn`；留空则跳过同步） |
| `DEPLOY_USER` | SSH 用户名 |
| `DEPLOY_SSH_KEY` | 该用户可写入静态目录的私钥 |
| `DEPLOY_PATH` | 静态根目录，如 `/srv/jinchi/site` |

仓库中不存放任何 keystore、密码、服务器地址或私钥。

## 服务器一次性配置（腾讯云 · Docker + Nginx）

```nginx
server {
    listen 80;
    server_name jinchi.choconote.cn;

    root /usr/share/nginx/html;
    index index.html;

    # 清单与下载页必须每次回源，才能尽快看到新版本。
    location = /latest.json {
        add_header Cache-Control "no-cache, must-revalidate";
        default_type application/json;
        try_files $uri =404;
    }

    location = /index.html {
        add_header Cache-Control "no-cache";
        try_files $uri =404;
    }

    location /assets/ {
        add_header Cache-Control "no-cache";
        try_files $uri =404;
    }

    # 管理审核台静态页不含令牌，但需禁止缓存和搜索引擎收录。
    location = /admin {
        return 302 /admin/;
    }

    location /admin/ {
        add_header Cache-Control "no-store" always;
        add_header X-Robots-Tag "noindex, nofollow, noarchive" always;
        add_header Referrer-Policy "no-referrer" always;
        add_header X-Content-Type-Options "nosniff" always;
        try_files $uri $uri/ =404;
    }

    # 官网目录、举报和管理审核台都通过同源 /v1/ 访问清单服务。
    # 清单服务只监听回环地址，不直接暴露；Nginx 不记录请求体或 Authorization 头。
    location /v1/ {
        client_max_body_size 2m;
        proxy_pass http://127.0.0.1:8787;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 30s;
    }

    # 带版本号的 APK 内容永不变化，可长缓存。
    location /apk/ {
        add_header Cache-Control "public, max-age=31536000, immutable";
        types { application/vnd.android.package-archive apk; }
        default_type application/vnd.android.package-archive;
        try_files $uri =404;
    }
}
```

`docker-compose.yml` 片段：

```yaml
services:
  jinchi-site:
    image: nginx:1.27-alpine
    restart: unless-stopped
    volumes:
      - /srv/jinchi/site:/usr/share/nginx/html:ro
      - /srv/jinchi/nginx.conf:/etc/nginx/conf.d/default.conf:ro
```

HTTPS 证书（腾讯云免费证书或 certbot）签发后把 80 跳转到 443 即可；`UPDATE_MANIFEST_URL` 应指向 HTTPS 地址。

### 当前生产服务器部署备注

- 线上共用宿主机的 Nginx 容器 `moodcopilot-icp-shell`（`nginx:alpine`），站点目录为 `/root/MoodCopilot/nginx/conf.d/choconote-sites/site`，配置文件为 `/root/MoodCopilot/nginx/conf.d/z-choconote.conf`（容器内挂载为 `/etc/nginx/conf.d`）。容器经 Docker 网关 `172.18.0.1` 访问宿主机，因此 `jinchi-campus.service` 以 `python3 -B /opt/jinchi/campus_service/server.py --host 172.18.0.1 --port 8787 --database /var/lib/jinchi/campus.sqlite3` 运行；代码在 `/opt/jinchi/campus_service`，数据目录 `/var/lib/jinchi`，环境文件 `/etc/jinchi/campus-service.env`（`root:root 600`，含 `CAMPUS_ADMIN_TOKEN` 与 SMTP 变量，SMTP 使用隐式 TLS 465）。
- Nginx 在 http 级配置按 IP 限流：普通 `/v1/` 为 30r/s、burst 60；`/v1/auth/(code|login)` 为 60r/m、burst 15；写接口为 120r/m、burst 30；`/v1/admin/` 为 30r/m、burst 10；单 IP 并发连接上限 100，超限统一返回 429。日志沿用镜像默认格式，只记录来源、时间、请求行、状态码、来源页与 User-Agent，不记录请求体或 `Authorization` 头；后端 `Handler.log_message` 保持空实现。
- 审核台支持四类操作：清单投稿、商家举报、停用与复核，以及「下载统计」（支持全部日期与按日筛选、按版本展示网站与 App 下载次数）。下载统计由 `campus_service/downloads.py` 增量读取 Nginx 访问日志并写入 `/var/lib/jinchi/apk-downloads.json`，后端提供 `POST /v1/admin/download-stats` 聚合结果，不保存或展示访客 IP。线上用 root 权限的 systemd 定时器每分钟采集一次（`docker inspect` 获取容器日志路径，只解析 `/apk/jinchi-*.apk` 请求，状态保存在 `/var/lib/jinchi/apk-downloads-state.json`）：
  ```ini
  # /etc/systemd/system/jinchi-download-stats.service
  [Unit]
  Description=Collect Jinchi APK download counts
  After=docker.service
  [Service]
  Type=oneshot
  ExecStart=/usr/bin/python3 -B /opt/jinchi/campus_service/downloads.py --state /var/lib/jinchi/apk-downloads-state.json --output /var/lib/jinchi/apk-downloads.json --apk-dir /root/MoodCopilot/nginx/conf.d/choconote-sites/site/apk
  ```
  ```ini
  # /etc/systemd/system/jinchi-download-stats.timer
  [Unit]
  Description=Collect Jinchi APK download counts every minute
  [Timer]
  OnBootSec=30s
  OnUnitActiveSec=1min
  Persistent=true
  [Install]
  WantedBy=timers.target
  ```
  启用 `systemctl daemon-reload && systemctl enable --now jinchi-download-stats.timer`，并执行一次 `systemctl start jinchi-download-stats.service` 处理已有历史日志。
- 管理员本机令牌仅保存在 `%USERPROFILE%\.jinchi\campus_admin_token.txt`（目录与文件 ACL 仅当前用户和 SYSTEM），线上同一令牌只存在 `/etc/jinchi/campus-service.env`；不要把令牌写入仓库、静态目录或 Nginx 配置。
- 仓库未配置 `DEPLOY_HOST` Actions Secret，且 `.github/workflows/ci.yml` 与 `.github/workflows/release.yml` 均已改为仅手动 `workflow_dispatch`，不在 GitHub 自动跑 CI 或部署；正式版统一在本机签名构建（携带 `-PcampusListServiceUrl=https://jinchi.choconote.cn/v1`）后直接执行 `.\scripts\sync-site.ps1 -ApkPath .\app\build\outputs\apk\release\app-release.apk` 同步 APK、静态页与 `latest.json`。

### 管理员审核台与令牌

管理员审核台位于 `design/site-433/admin/`，同步后同源访问 `https://jinchi.choconote.cn/admin/`；`scripts/sync-site.ps1 -SiteOnly` 会同步该目录并跳过本地测试脚本 `check.py`。审核台静态文件本身不含任何令牌，所有读写都通过同源 `/v1/admin/*` 并携带 `Authorization: Bearer <令牌>`，由清单服务校验 `CAMPUS_ADMIN_TOKEN`。

令牌只允许存在于两个地方：

1. **云服务器进程环境变量 `CAMPUS_ADMIN_TOKEN`**：用 `python -c "import secrets; print(secrets.token_urlsafe(32))"` 在本地生成高熵随机值。不要把令牌写进仓库、Docker 镜像、`/srv/jinchi/site` 静态目录或 Nginx 配置；`sync-site.ps1` 每次同步都会清理静态目录根下除 `apk/` 与 `latest.json` 外的内容。建议放在仅 root 可读的独立 env 文件，例如 `/etc/jinchi/campus-service.env`（`chmod 600`），由运行 `campus_service/server.py` 的 systemd 服务通过 `EnvironmentFile=` 加载，或在清单服务的 Docker Compose 中从同权限 `.env` 注入。修改后重启清单服务生效。
2. **管理员本机浏览器**：打开 HTTPS 的 `/admin/` 后输入同一个令牌。默认只存 `sessionStorage`（关闭标签页自动清除）；仅在可信设备勾选「在本机浏览器记住令牌」才存 `localStorage`；点击「清除本机令牌并退出」会同时清空两种存储和页面数据。令牌只在请求头中发送，不进入网址、Cookie、页面源码或静态资源。

上线前确认 `/v1/admin/*` 只能经 HTTPS 访问、清单服务不直接暴露公网，清单服务与 Nginx 不记录请求体或授权头。审核台页面响应需带 `Cache-Control: no-store` 与 `X-Robots-Tag: noindex, nofollow, noarchive`（见上方 Nginx 配置）。

## 校验方式

- `latest.json` 的 `sha256` 必须与下载到的 APK 一致（端内更新会在安装前强制比对）。
- 同一把 Release keystore 必须长期沿用，否则已安装设备无法覆盖安装。
- 旧版本客户端只忽略未知字段，因此清单字段只能向后兼容新增。

## 真机联调更新链路

不依赖线上域名也能完整验证「检查 → 下载 → 校验 → 安装」：

1. 用当前版本构建并安装：`.\scripts\gradle.ps1 assembleDebug '-PcampusEatsUpdateManifestUrl=http://127.0.0.1:8777/latest.json'`。
2. 临时提升 `app/version.properties` 的 `VERSION_CODE`/`VERSION_NAME` 并补一条 `CHANGELOG.md`，构建出「新版本」APK 后执行 `:release-tools:generateDistribution` 得到 `dist/`，随后还原这两个文件。
3. `python -m http.server 8777 --bind 127.0.0.1 --directory dist` 提供清单与 APK，`adb reverse tcp:8777 tcp:8777` 让手机访问本机回环。
4. 打开 App：首页出现更新横幅，进入「版本与更新」下载后应看到系统安装器，安装完成后版本号变为新版本，再手动检查应提示「已是最新版本」。

debug 构建通过 `app/src/debug/res/xml/network_security_config_debug.xml` 只对 `127.0.0.1`/`localhost` 放行明文，Release 仍强制 HTTPS；`adb reverse` 在断线重连后会失效，需要重新执行。
