# 食单服务

在仓库根目录用 Python 3.10+ 运行。只依赖标准库。测试在本机回环地址使用临时数据库和内存收件箱，无需 SMTP 配置，不向外发信。

```powershell
python -B -m unittest discover -s campus_service -v
python -B campus_service/server.py --database campus_service/campus.sqlite3
```

默认监听 `127.0.0.1:8787`。发信使用隐式 TLS，在进程环境中提供 `SMTP_HOST`、`SMTP_PORT`（默认 465）、`SMTP_SENDER`、`SMTP_USER` 和 `SMTP_PASSWORD`。未配置时发码返回 503。不要提交邮箱凭据、运行数据库或日志。

应用构建通过 Gradle 属性 `-PcampusListServiceUrl=https://example.org/v1` 配置食单 API 根地址，默认留空。应用更新和个人备份不经过此服务。服务只适合本地开发；对外提供服务前需使用 HTTPS 反向代理、请求大小和速率限制、访问控制与数据备份策略，并只在服务器进程环境变量中配置 `CAMPUS_ADMIN_TOKEN`。不要把请求体或授权头写入日志。

## 协议

各接口接收 UTF-8 JSON 对象，使用 POST。成功返回 200 和 JSON 对象，失败返回非 2xx 与 `{"error":"..."}`。受限接口在 `Authorization` 中传 `Bearer <token>`。服务以会话确定当前作者，忽略请求体中的身份声明。

| 路径 | 请求字段 | 结果 |
| --- | --- | --- |
| `/v1/auth/code` | email | 向该邮箱发送验证码，返回空对象 |
| `/v1/auth/login` | email, code | 验证后注册或登录，返回 id、nickname、token |
| `/v1/auth/me` | 受限，空对象 | id、nickname |
| `/v1/auth/rename` | 受限，nickname | 更新后的 id、nickname |
| `/v1/auth/logout` | 会话，空对象 | 撤销该会话，返回空对象 |

验证码 10 分钟有效，每个邮箱每分钟最多重发一次，错 5 次或服务重启后需重新申请。会话 30 天有效，退出时本机清除令牌，离线退出无法撤销服务器上的会话。登录邮箱不作署名。作者资料只返回公开昵称与不含邮箱的标识。

## 首次投稿与人工审核

- 作者 POST `/v1/works/submit` 传 `{"content": ...}`，退回后改正再投时另传原作品 `id`。仅允许作者本人重投退回稿。投稿上限 1 MiB。内容见 `test_publication.sample()`，商家沿用规则包格式，去掉渠道，预订规则 id 按店从 r0 起编号。商家可选带 `contacts` 数组（`wechatId`、`phone`、`joinInstructions`、`qrBase64`），审核前由作者逐项勾选。
- 作者 POST `/v1/works/mine` 传空对象，返回 `works` 数组。作品有 id、status（pending、returned、published、removed）、reason、updated（Unix 秒）、contentVersion、content 和与 merchants 同序的 entryIds。首发前版次为 0。
- 管理员使用独立随机长令牌 `CAMPUS_ADMIN_TOKEN`，未配置时禁用。仅允许可信管理网络访问 admin 路由。以此令牌作为 Bearer，POST `/v1/admin/works` 传空对象取得全部作品（附带逐项联系方式引用摘要 `contactReview`）。逐项核对学校、校区、署名、简介、商家、规则、取餐点及每条联系方式，检查所有自由文本有无夹带联系方式、私人群名等隐私。自动校验无法识别全部变体。
- POST `/v1/admin/review` 传所核对作品的 id、entryIds 以及 action（approve 通过、return 退回、remove 下架），后两种必填 reason；含联系方式的作品通过时必须传与本次 `contactReview` 一致的 `reviewedContacts`。稿件已变时返回 409，请重新读取核对。
- POST `/v1/admin/contact-usages` 传 `field`、`ref`，返回该联系方式在各已发布作品、修订版次与条目的引用关系。
- 目录仅查询 SQLite 视图 `published(work_id, version, published, content, entries)`，时间为 Unix 秒，后两列是 JSON。下架后视图立即排除该作品，历史表 releases 不可直接作为公开数据源。

## 修订与历史版本

- 已发布作品沿用作者的 `/v1/works/submit`，传 id、content、baseVersion（最新已发布版次）、entryIds（与新 merchants 同序，沿用原条目标识，新增位置传 null，删除则省略对应项）。版本冲突或仍待审时拒绝覆盖。重复提交相同版本内容不会增加版次。
- 修订时，省略 themes、cover、recommendations 或出处会保留原值。明确清空主题、封面或推荐时，在请求顶层传 `"clearedFields":["themes","cover","recommendations"]` 中需要清空的字段名，同时从 content 省略对应字段。只移除部分推荐时提交完整剩余数组。章节及分校区规则若已存在则仅保留原版，旧协议不能新增或修改。
- 单次对比最新公开版，新增或修改联系方式、新增移除修改合计达到 10 家，或学校、校区、标题、署名、简介变化均须送审。其余普通规则明确提交后直接发布。
- 管理员审核已发布作品的修订时需另传本次 `admin/works` 中的 reviewToken，避免同一批条目退回再投后误审。待审和退回期间 published 仍保留上次公开版。
- 作者 POST `/v1/works/version` 传 id、version，返回该版作品，updated 为当时发布时间。可用稳定的 entryIds 比对两版内容。内容版次与 schemaVersion、senderAppVersion 独立。

## 公开目录

官网的 `catalog/index.html` 通过同源 POST `/v1/catalog` 访问目录。部署时需要把该路径代理到同一个食单服务，保持静态 `latest.json` 与 APK 路径不变，不要公开管理接口。两个目录接口都无需登录。

- `/v1/catalog` 接收空对象，或传 school、campus 做精确筛选。返回 works 数组，每项含 id、school、campus、name、author、note、contentVersion、updated（Unix 秒）、schemaVersion、senderAppVersion 和 merchants（仅 id、name，附有联系方式时标记 `hasContacts: true`）；有附联系方式商家时提供 `contactMerchantCount`。先按发布时间倒序，同秒优先有简介、取餐点或规则覆盖率高的作品。
- `/v1/catalog/import` 接收 `workId` 与 App 本机生成的匿名 `deviceToken`（不登录、不上传个人商家库）。服务端仅保存令牌摘要，同一设备对同一作品跨版本最多计 1 次，重复请求幂等。成功导入后返回 `importCount`；预览（`catalog/select`）、取消、失败和私下文件导入不计入。目录 `catalog`、选择 `catalog/select`、作者 `works/mine`/`works/version` 与管理员 `admin/works` 都返回同一 `importCount`。
- `/v1/catalog/select` 接收 id、contentVersion 和不重复的 entryIds 数组；仅当作品包含独立单品/场所推荐时允许传空数组，此时只返回推荐内容。接口返回本次所选的非联系资料（不含任何联系方式），格式同作者作品，省略 status 和 reason，商家顺序与请求一致，并附带绑定作品、版次和精确商家顺序的短期 `confirmToken`（有效期 30 分钟）。所选项不匹配返回 400，版次已失效或下架返回 404。该接口不计导入次数。
- `/v1/catalog/deliver` 只在用户确认导入后调用，请求体严格为 `id`、`contentVersion`、`entryIds`、`confirmToken`（不接收本机商家库或已有联系方式）。令牌不存在、作用域不匹配或过期返回 403，版次已失效或下架返回 404，缺少字段或多余字段返回 400。成功后返回当前 `importCount`、`updated` 和仅包含所选商家的内容，其中联系方式在交付时按全局停用记录逐字段过滤；若某商家没有剩余联系方式则省略 contacts，不返回确认令牌。交付本身不增加导入次数。确认令牌按精确范围在有效期内可重复使用，任一组合作品或版次变化都需重新预览。
- `/v1/catalog/notices` 接收 `items`（最多 100 项，每项严格为 `workId` 与 `entryId`）。返回已导入商家当前被停用的联系方式字段级提醒 `notices`（`workId`、`entryId`、`field`、`updated`），不含联系方式原值、停用理由或举报信息，供客户端提示用户自行核对，不自动修改本机数据。
- 用 `python -B design/site-433/catalog/check.py` 运行窄屏联调测试。需要 Playwright，可设置环境变量 BROWSER_CHANNEL 为 chrome。测试仅访问临时回环服务。

## 商家停止分享举报与核实

无需作者账号即可按作品与商家条目发起举报；提交举报不自动下架作品或停用联系方式，且接口不返回作品中保存的微信号、电话、二维码或入群说明。普通资料纠错不进入该流程。

- 访客 POST `/v1/reports/submit` 传 `workId`、`entryId`、`kind`（仅接受 `stop_sharing`；传 `correction` 等普通纠错返回 400）、`source`（`web` 或 `app`）、可选 `targetField`、`reporterName`、`reporterContact`、`claim`、`evidence` 及可选 `evidenceImages`（最多 2 张 PNG/JPEG Base64，单张不超过 256 KiB）。返回 `id`、仅本次返回一次的 `receiptToken` 以及当前状态 `submitted`。
- 举报人以 `Authorization: Bearer <receiptToken>` 调用 POST `/v1/reports/status`（传 `id`）查看结果、简要理由 `reason` 和后续建议 `nextStep`；调用 POST `/v1/reports/supplement`（传 `id`、`note` 和/或 `evidenceImages`）在待核实或待补件状态补充材料。未带令牌返回 401，其他角色或他人令牌返回 403。
- 管理员以 `CAMPUS_ADMIN_TOKEN` 调用 POST `/v1/admin/reports`（可按 `reportStatus`、`workId` 筛选）查看举报材料及严格限定在对应 `(workId, entryId)` 内的 `merchantContacts`；调用 POST `/v1/admin/reports/review` 传 `id`、`reviewToken`、`action`（`request_supplement`、`reject`、`verify_disable`）、`reason`、`nextStep`（`verify_disable` 另传归属于该 `(workId, entryId)` 的 `verifiedContacts`）。`verify_disable` 确认后立即停用所选单项联系方式字段并返回 `disabled` 状态；举报人查询结果只返回简要 `disabled` / `restored` 状态、理由和后续建议，不含涉事项引用或联系方式原文。作者接口与公开接口均不暴露举报人身份、联系方式和举证材料。

## 单项联系方式停用与复核

- 停用按联系方式 `(field, ref)` 全局记录，适用于原食单、历史版本和引用同一项的复制食单；只过滤被停用的单项字段，保留第二位联系人、同一商家其他字段、其他商家和规则。停用项会在公开目录概览的 `hasContacts` 以及后续联系方式交付中复核过滤；作者修订换用新联系方式后仍需审核，重发旧版或改写同一号码不会恢复分发。
- 作者 POST `/v1/works/contact-restrictions`（受限，空对象）返回 `restrictions`（仅自己作品，包含 `workId`、`workName`、`merchantName`、`entryId`、`field`、`ref`、脱敏 `maskedValue`、`reason`、`nextStep`、受影响 `versions`、最近 `appeal` 状态）与 `emailNotifications`。不会包含举报人、联系方式原文或举证材料。
- 作者 POST `/v1/works/contact-appeals`（受限）传 `workId`、`entryId`、`field`、`ref`、`message`（1–500 字），仅允许对归属自己且确有引用该停用项的作品申请复核，同一项已有待处理申请时返回 409；复核期间持续停用。
- 作者 POST `/v1/works/notifications`（受限）传 `{"enabled": true|false}` 保存邮件通知偏好，传空对象读取；默认开启。停用、复核通过/驳回时在数据库提交后向受影响且开启偏好的作者发送邮件（失败静默不回滚审核/停用结果）。邮件不含举报人信息。
- 管理员 POST `/v1/admin/contact-restrictions`（受限，可按 `appealStatus` 筛选）查看当前停用项与作者复核申请（含脱敏值、作者昵称、作品/商家和申请说明）；POST `/v1/admin/contact-appeals/review` 传 `id`、`action`（`approve` 恢复 / `reject` 维持停用）和必填 `resolution`（≤500 字）。批准恢复会解除该项停用并把关联举报标记为 `restored`；驳回或批准都记录处理说明并通知作者。

## 食单反馈与作者邮件

普通资料纠错或补充通过食单反馈发给具体作品的作者，不进入公开评论、举报审核或管理员队列；`reports/submit` 的 `correction` 等类型继续返回 `correction_uses_author_feedback`。

- 访客或提交者 POST `/v1/feedback/submit` 传 `workId`、`entryId`、`kind`（`correction` 资料有误 / `supplement` 补充资料）、`message`（1–500 字），不接收提交者身份或作者邮箱等多余字段。服务端校验该作品当前已发布且 `entryId` 属于该版，记录作者、作品版次、食单/商家展示名和反馈内容，返回受理回执（id、status、workId、workName、merchantName、workVersion、kind、created），不返回作者登录邮箱或提交者信息。作品下架、版次不存在或条目不符返回 404。
- 若作者开启邮件通知，提交后会在数据库提交后向该作者的登录邮箱发送标题含食单名、正文含商家名和反馈消息的测试/生产邮件；邮件只含作者需要处理的反馈，不含提交者身份或作者邮箱回显。作者关闭邮件通知时仍保存站内反馈，仅不发邮件；SMTP 投递失败不回滚已保存的反馈。
- 作者 POST `/v1/works/feedback`（受限，空对象）只返回本人作品收到的反馈，含 workId、workVersion、entryId、workName、merchantName、kind、message、status（open、adopted、ignored）、resolution、created、updated；不包含作者邮箱或提交者隐私。换机重新登录仍可恢复反馈与处理状态。
- 作者 POST `/v1/works/feedback/handle`（受限）传 `id` 与 `action`（`adopt` 采纳到草稿 / `ignore` 忽略）。仅反馈所属作者可操作，其他作者返回 404；已处理项再次操作返回 409。后端只记录处理状态，客户端采纳时把反馈追加到对应商家规则说明的本机草稿，需作者核对后按现有审核规则明确提交，不会自动发布。

## 管理员审核界面

- 受保护的静态审核台位于 `design/site-433/admin/`，同源访问路径为 `/admin/`。页面源码和静态资源不包含令牌；令牌只保存在管理员本机浏览器，以及云服务器运行本服务时的环境变量 `CAMPUS_ADMIN_TOKEN` 中，请求仅通过 `Authorization: Bearer` 发往同源 `/v1/admin/*`。
- 浏览器默认把令牌存入 `sessionStorage`（关闭标签页即清除）；勾选「在本机浏览器记住令牌」才写入 `localStorage`；「清除本机令牌并退出」同时清空两种存储和页面数据。不要在网址、Cookie、日志或静态目录里保存令牌。
- 审核台支持四类操作：食单投稿（状态筛选、联系方式与 `contactReview` 逐项核对确认、通过、退回、下架）、商家停止分享举报（状态筛选、仅管理员可见的举报人信息与举证材料、要求补件、驳回、核实并立即停用所选联系方式并填写理由与后续建议）、「停用与复核」（查看停用项与脱敏值、批准恢复在线分发、驳回并填写复核说明）以及「下载统计」（支持「全部日期」与按自然日筛选，按版本用堆叠条形图展示官网与 App 内下载次数，只展示聚合数字，不展示访客 IP）。所有接口错误给出中文提示，403/409 会清理或刷新后重审。
- 下载统计由 `downloads.py` 从 Nginx 访问日志增量采集并写入 `/var/lib/jinchi/apk-downloads.json`，管理员以 `POST /v1/admin/download-stats`（空对象）读取聚合结果。官网下载链接带 `src=web` 和每次点击生成的 `did`，用于对浏览器分段下载去重；App 内更新带 `src=app`，按完整 APK 成功请求计数。默认忽略自动检测/命令行 UA，不按机型排除测试设备，可用 `--exclude-ua` 追加排除。服务不会读取原始日志或存储访客 IP。
- 本地联调：设置 Playwright 与 `BROWSER_CHANNEL=chrome` 后运行 `python -B design/site-433/admin/check.py`。测试只访问临时回环服务，覆盖令牌门禁、本地/会话存储、作品与举报审核动作、下载统计展示、退出清理和窄屏布局。
- 部署时需由 Nginx 对 `/admin/` 禁止缓存并加 `X-Robots-Tag: noindex, nofollow, noarchive`，把 `/v1/` 代理到仅监听回环的本服务，并在服务进程环境中配置高熵 `CAMPUS_ADMIN_TOKEN`（不写入仓库或静态目录）。完整配置见 `docs/release.md`。
