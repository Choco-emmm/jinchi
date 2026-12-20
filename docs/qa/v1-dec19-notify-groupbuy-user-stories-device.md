# 12 月 19 日通知捕获与开团活动真机联动验收（调试包）

测试时间：2026-12-19 20:3x–23:56（Asia/Shanghai），含第一轮基线（19:59 安装包）、第二轮修复复跑 / 扩展覆盖（22:08 安装包）、第三轮手动转换去重 / 忽略来源补测（22:35 安装包）、第四轮真实 DeepSeek AI 辅助解析（22:56–23:05）、第五轮智能增强 / AI 托管真机覆盖（23:1x–23:56）、第六轮 AI 智能配置真机端到端（2026-12-20 10:27–10:45）与第七轮智能配置「新增附件载体」真机复验（2026-12-20 13:18–13:35）。
测试设备：备用机 HMA-AL00 / Android 10，serial `66J0218B29010907`。
被测包：`cn.choconote.jinchi.debug`，`versionName=0.1.0`；第七轮安装更新时间 `2026-12-20 13:11:38`，APK SHA-256 `91f66ae15f93aee7ded7799467510df8f15cef578dd2c6b5ccccb89d5f6a4d34`（第六轮为 `4bac1ae8…`）。
发送端：Windows 桌面微信，仅向白名单群「测试01」发送；手机微信保持后台，今吃调试版保持前台。
说明：测试期间 `com.campuseats` 也在活跃监听列表，其旧通知「开团捕获 · 吃吃吃」为残留，不计入结果；只统计调试包 UI、捕获日志与调试包通知。第五轮中途再次见到该旧包残留通知后已 `am force-stop com.campuseats`（并 force-stop `com.campuseats.qa1217`）。未手工改 App DB，未删除 / 撤回测试消息。

## 本轮修复

1. **明确开团自动成场**（`GroupBuyCaptureService.watchDrafts`）：线上团购为带明确日期且有开团 / 接龙 / 取餐锚点的消息补齐消息级日期归场键 `BookingIdentityKey.forRelayDate(yyyy-MM-dd)`；只有截单时刻的日期不单独造场（「12月14日开团，今晚12点截单」仍是一场）。
2. **未来截单不再被倒计时 / 停接污染的聚合窗口吸收**（`GroupBuyCaptureService.ingestNotification`）：`statusNotice` 纳入 `BookingStatusNotice.matches`、停接词、倒计时、`FutureCutoffDetector.hasCutoffMoment`；命中时 evict 聚合窗口并只使用本条正文，`triggerMissed` 早退门同步跳过。
3. **真机扩展中发现并修复的显式日期停接问题**：
   - `resolveScope` 对线上团购在既有无日期接龙标识之外，补用显式日期归场键，使「12月21日午餐已经停止接龙」可唯一定位 12/21 活动并自动关单；
   - `StopClosureLeadClassifier` 对「本团取消 / 整团取消」等 `BookingStatusNotice.stops` 短句补停接兜底，避免落成通用待核实线索而丢失「确认停接归属」入口；
   - 新增定向回归测试（`SourceStopClosureTest`、`StopClosureLeadClassifierTest`）。
4. **手动转为开团活动沿用目标商家形态，并与同日既有线上活动幂等归并**（第三轮修复）：
   - `GroupBuyRepository.mergeConvertedActivity(existingId, draft)` 在事务内复用 `mergeCaptured(..., targeted = true)` 合并既有活动，保留人工编辑 / 已加入 / 已关闭 / 跨形态保护；新增 `LeadConversionOutcome(activities, createdCount)`；
   - `CaptureLeadRepository.convertSingleDetailed` / `convertDetailed`：活动形态改为跟随目标商家 `supplyMode`（不再因线索带取餐时刻强制校园团餐）；线上团购归场键优先取原文接龙日期，其次显式餐期日期 `BookingIdentityKey.forRelayDate`；转换时同商家、同形态、未关闭且 `bookingKey` / 校园餐期匹配的既有活动直接复用，未命中才新建；
   - `GroupBuyHomeSlots.onConvertLead` 改为调用 detailed 接口，toast 按结果显示「已匹配已有活动，未新增」「已生成 N 场，匹配 M 场已有活动」或「已生成开团活动」；
   - `GroupBuyRepository.locateOpenActivities` 对线上团购排除已过截单场次（`onlineInProgress`），避免同日已过期旧团与新团并存时，恢复接单 / 停接定位成多候选歧义；
   - 新增 `CaptureLeadRepositoryTest` 3 条回归（改绑回线上转场形态与日期 key、同日既有线上活动复用不重复、校园同场复用而其他餐段仍新建）和 `GroupBuyRepositoryTest#locateOpenActivities_onlineExcludesCutoffPassedActivitySoSameDayReplacementIsUnique`。

涉及文件（随本轮代码收口提交并入 master）：

- `app/src/main/java/com/campuseats/capture/GroupBuyCaptureService.kt`
- `app/src/main/java/com/campuseats/capture/StopClosureLeadClassifier.kt`
- `app/src/main/java/com/campuseats/storage/GroupBuyRepository.kt`
- `app/src/main/java/com/campuseats/ui/groupbuy/GroupBuyHomeSlots.kt`
- `app/src/test/java/com/campuseats/capture/WatchCaptureServiceTest.kt`
- `app/src/test/java/com/campuseats/capture/FutureCutoffTest.kt`
- `app/src/test/java/com/campuseats/capture/SourceStopClosureTest.kt`
- `app/src/test/java/com/campuseats/capture/StopClosureLeadClassifierTest.kt`
- `app/src/test/java/com/campuseats/storage/CaptureLeadRepositoryTest.kt`
- `app/src/test/java/com/campuseats/storage/GroupBuyRepositoryTest.kt`

## 自动化验证

- 定向回归 `SourceStopClosureTest` + `StopClosureLeadClassifierTest` + `WatchCaptureServiceTest` + `FutureCutoffTest`：68 项通过，0 失败（日志 `D:\coding\campus-eats\.git\campus-builds\run-20261219-220653-071-69816.log`）。
- 第二轮完整 `.\scripts\gradle.ps1 -Constrained`（`verifyCampus`）：退出码 0，`:verifyCampus` 成功（日志 `D:\coding\campus-eats\.git\campus-builds\run-20261219-221147-215-55320.log`）。共 2502 个 unique 测试，4 skipped；首轮有 2 个已知 UI flaky（`FalsePositiveUiTest#recommendationRequiresUserAction`、`PantryScreenshotImportUiTest#pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches`），脚本自动重试 x2 均恢复，最终 `failed=0`。
- 第三轮定向回归 `CaptureLeadRepositoryTest` + `GroupBuyRepositoryTest`：70 项通过，0 失败（日志 `D:\coding\campus-eats\.git\campus-builds\run-20261219-223346-090-57312.log`）。
- 第三轮重新打包 `assembleDebug`：成功（日志 `D:\coding\campus-eats\.git\campus-builds\run-20261219-223455-264-46572.log`）；新调试 APK `app\build\outputs\apk\debug\app-debug.apk`，128,292,223 bytes，文件时间 `2026-12-19 22:35:01`，SHA-256 `2b7bac08ddda7c17bad6004647dcf85db68d3c5cc5a32560471da4319a59356e`；已通过 `adb push` + `pm install -r` 安装到备用机，安装更新时间 `2026-12-19 22:35:19`。
- 第三轮完整 `.\scripts\gradle.ps1`（`verifyCampus`）：退出码 0，`:verifyCampus` 成功（日志 `D:\coding\campus-eats\.git\campus-builds\run-20261219-224259-769-69900.log`）。应用模块共 2506 个 unique 用例，首轮 2501 通过、1 项已知 UI flaky 重试恢复（`PantryScreenshotImportUiTest#pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches`，脚本自动重试 x2 后通过）、4 项在线用例跳过、最终 `failed=0`；`:app:lintDebug` 通过；构建产物 SHA-256 与已安装的 `2b7bac08…` 一致。

## 真机复跑与扩展结果

来源「测试01」→ 绑定商家 `JChi19-USB`（线上团购），启用中，`按条件 · 命中 11 词 · 纯本地`，横幅开启。修复后复跑保持在测试01 白名单群内进行。

| 编号 | 消息 / 操作 | 结果 | 结论 |
| --- | --- | --- | --- |
| R1B / R2 | `【回归R1B/R2】明天午餐接龙，明天10:30截单` | 捕获日志「已匹配已有活动，未新增」`8bdbfbb0`；活动卡 `开团 12/19 21:29 · 截单 12/20 10:30` | ✅ 同日期归并，不再被多场活跃候选阻断 |
| R3 | `【回归R3】12月21日午餐开团，25元一份` | 「已生成开团活动」`a17f6cb5-e1ba-4ca3-b7ad-a6516bd3bc3c`；调试包横幅「开团捕获 · JChi19-USB」 | ✅ 明确日期自动成场 + 横幅 |
| N8 → T7 | `【回归N8】还有30分钟截单，抓紧啦` → `【回归T7】明天上午10:30截单` | N8 入停接线索 `0f3cb183`；T7 独立生成新活动 `24f87138`，横幅「截单预告 · JChi19-USB」 | ✅ 未来截单不再被倒计时 / 停接污染 |
| S1（修复前） | `【回归S1】12月21日午餐已经停止接龙` | 修复前日志「已捕获线索」并误并入普通线索 `1aaa9b1c`，未关活动 | ❌ 暴露线上显式日期停接定位缺陷；已修复并由 S1J 复验 |
| S1C | `【回归S1C】星期天接龙已经停止接龙` | 「已联动停接」`8bdbfbb0` | ✅ 唯一停接自动关单 |
| S2 | `【回归S2】星期天接龙重新开放` | 「已匹配已有活动，未新增」`8bdbfbb0`；随后 D1 可更新该场截单 | ✅ 停接后重新开放 |
| D1 | `【回归D1】星期天接龙还有30分钟截单` | 「已更新截单时间」`8bdbfbb0`；横幅「截单更新 · JChi19-USB」 | ✅ 唯一候选倒计时更新截单 |
| C0 | `【回归C0】有人取消了一份` | 捕获日志无新记录，活动状态不变 | ✅ 个人取消不误关 |
| A2 | `@所有人 快来看看新品【回归A2】` | 捕获日志无新记录，未落线索 / 未建活动 | ✅ @all 弱信号不误建空活动 |
| C1 | `【回归C1】星期天接龙整团取消` | 「已联动停接」`8bdbfbb0` | ✅ 整团取消自动关单 |
| C2 | `【回归C2】星期天接龙恢复接单` | 「已匹配已有活动，未新增」`8bdbfbb0` | ✅ 恢复接单 |
| S1G（修复前） | `【回归S1G】12月23日午餐本团取消` | 捕获为普通「待核实」线索，无停接专属动作 | ❌ 暴露 `BookingStatusNotice` 短句与展示层分类不一致；已修复并由 S1K 复验 |
| S1H | `【回归S1H】12月24日午餐停接` | 停接线索卡：`触发依据：停接词「停接」；归属商家：JChi19-USB`、`同作用域存在多场活动，停接线索待确认`、展示候选活动；点「确认停接归属」选首项场次后线索移除，历史筛选仅 `JChi19B` 变为「已停接」，其余 4 场仍在可订中 | ✅ 停接候选 + 确认停接归属仅关闭所选场 |
| 改绑商家 | 线索卡 `改绑商家` → `星野早餐验证店` → 再改绑回 `JChi19-USB` | 改绑后线索留在收件箱、槽位显示校园午餐但仍待核实，未自动生成活动；改绑回线上后槽位恢复线上展示且仍不自动生成活动 | ✅ 改绑行为符合「留待确认」；同时见下方后续问题 |
| 转为开团活动 | 线索卡 `转为开团活动` | 弹窗「批量转为开团活动」，识别 `12/20 午餐 截单 10:30 取餐 12:00；12/21 午餐`；生成 1 场，活动总数 4→5 | ✅ 手动转换可用；同时见下方后续问题 |
| 丢弃 | 旧污染停接线索 `0f3cb183` → `丢弃` | Toast「已丢弃该线索」，待核实线索 0 | ✅ |
| 屏蔽此群 / 恢复 | 线索卡 `屏蔽此群（不再捕获）`；随后在「群消息识别 → 忽略的来源」点 `恢复监听` | 待核实线索清空；设置显示 `忽略的来源 · 1` / `绑定前忽略 · 测试01`；恢复后显示「暂无屏蔽的群聊或来源」 | ✅ 屏蔽与恢复闭环 |
| 原样重放 R3 | 再次发送 `【回归R3】12月21日午餐开团，25元一份` | 「已匹配已有活动，未新增」`a17f6cb5`，活动总数保持 5 | ✅ 幂等，不重复建场 |
| 原样重放 C2（数据污染场景） | 手动转换产生额外 12/20 活动后，再次发送 `【回归C2】星期天接龙恢复接单` | 「已捕获线索」新线索 `184a4f61`（继续接单场次待核实）；未新增活动 | ⚠️ 因手动转换额外造出同日候选导致不唯一，记录为后续问题（随后屏蔽群已清理） |
| S1J（修复后） | `【回归S1J】12月21日午餐已经停止接龙` | 待核实线索保持 0；历史筛选显示 `【回归R3】12月21日午餐开团` 状态「已停接」 | ✅ 线上显式日期停接可唯一定位并自动关单 |
| S1K（修复后） | `【回归S1K】12月25日午餐本团取消` | 停接线索卡：`触发依据：停接词「停止接单」；归属商家：JChi19-USB`、`同作用域存在多场活动，停接线索待确认`，含 `确认停接归属`；已丢弃清理 | ✅ 短句「本团取消」进入停接候选卡 |
| AI 辅助解析 | 线索卡 `AI 辅助解析` | 当时未配置端点：显示 `前往配置 AI 模型` 并提示「尚未配置 AI 辅助解析端点，请先前往设置」 | ✅ 未配置守卫通过；真实 AI 解析在第四轮补测 |

### 第三轮真机复验（22:28–22:4x，安装包 `2b7bac08…`）

| 编号 | 消息 / 操作 | 结果 | 结论 |
| --- | --- | --- | --- |
| F1 | `【回归F1】星野早餐验证店 12月20日午餐开团，11:50取餐` | 既有 `8bdbfbb0` 原截单 `12/19 22:18` 已过，线上旧团过截单后独立新开团 `3d941418-02ae-459a-975f-f9452ed88602`；活动总数 5→6；卡片 `JChi19-USB / 线上团购·其他 / 未处理 / 开团 12/19 22:28 · 截单以群通知为准`，摘要原文 F1 | ✅ 线上过截单后新开团独立成场 |
| F2 | `【回归F2】12月20日午餐如果停止接龙，11:50取餐` | 生成待核实 1 条，识别 `12/20 取餐 11:50`；`转为开团活动` 弹窗显示 `已识别场次：12/20 午餐 取餐 11:50`；`生成 1 场` 后 toast `已匹配已有活动，未新增`，收件箱清空、活动总数保持 6 | ✅ 线上同日既有活动复用，不新增重复场次 |
| F3 | `【回归F3】12月26日午餐如果停止接龙，11:50取餐` | 生成待核实 1 条；转场 toast `已生成开团活动`；活动总数 6→7；新活动 `d3a2ad50-7fd8-46b3-8fc6-403e0fd2e62a`，卡片 `JChi19-USB / 线上团购·自提 / 未处理 / 开团 12/19 22:32 · 截单 12/26 11:20（预计） · 派送 12/26 11:50 / 估算`，不再显示「校园团餐·到点自提」 | ✅ 转场形态跟随目标商家线上团购 |
| 原文本重放 C2 | 再次发送 `【回归C2】星期天接龙恢复接单` | 与原第二轮 C2 文本完全相同，未产生新线索 / 新活动：待核实 0、总数 7；不能单独作为重放链路结论 | ⏸ 视为通知去重命中，改用新标记复验 |
| C2 重放（新标记） | `【回归C2重放】星期天接龙恢复接单` | 待核实保持 0、活动总数保持 7，未新增「继续接单场次待核实」歧义线索；F1 `3d941418` 保持开放；系统通知横幅遮住应用 toast，未截到提示文案 | ✅ 排除已过截单旧团后恢复接单唯一命中，不再歧义 |
| F4 | `【回归F4】12月27日午餐如果停止接龙，11:50取餐` | 生成待核实 1 条，识别 `12/27 取餐 11:50`；点 `忽略此来源` 后 toast `已忽略「测试01」，后续不再捕获`；线索仍留在收件箱待人工处理（与实现一致） | ✅ 忽略来源写入成功 |
| F5 | `【回归F5】12月28日午餐如果停止接龙，11:50取餐` | 忽略期间发送；待核实仍 1 条（F5 未新增捕获） | ✅ 忽略来源后不再捕获 |
| 忽略来源恢复 | `群消息识别 → 忽略的来源 · 1 → 始终忽略 · 测试01 → 恢复监听` | 忽略列表恢复 `暂无屏蔽的群聊或来源`；来源卡仍为 `测试01 / JChi19-USB · 微信群 / 按条件 · 命中 11 词 · 纯本地` | ✅ 恢复监听闭环 |
| F6 | `【回归F6】12月29日午餐如果停止接龙，11:50取餐` | 恢复监听后发送；待核实 1→2 条（F4 与 F6 各 1 条） | ✅ 恢复后重新捕获 |
| 收尾清理 | 依次点两条线索 `丢弃` | 两次 toast `已丢弃该线索`，待核实 0 条；活动总数保持 7 场；忽略来源 0 | ✅ 收尾干净 |

### 第四轮：真实 AI 辅助解析（DeepSeek，22:56–23:05，安装包 `2b7bac08…`）

配置说明：在 `我的 → 自动捕获与解析 → AI 模型设置` 选择 `DeepSeek` 预设（`deepseek-flash`），API Key 从本机环境变量读取后仅通过真机输入框写入，未写入仓库、日志或文档；测试完成后已点 `清除本机 API Key`，确认文案恢复为未保存状态（保留平台预设但无 Key，处于未配置状态）。

| 编号 | 消息 / 操作 | 结果 | 结论 |
| --- | --- | --- | --- |
| 连接测试 | `AI 模型设置 → 测试连接` | 页面显示 `连接成功（781 ms）`；L2CALL `model=deepseek-flash image=false status=200 elapsedMs=760` | ✅ 真实 DeepSeek 端点连通 |
| 首次 AI 调用 | 线索 `【AI真机1】12月30日午餐如果停止接龙，11:50取餐` 点 `AI 辅助解析` | 首次 L2CALL `failed elapsedMs=5 error=UnknownHostException`；设备 ping `api.deepseek.com` 解析到 `14.29.51.120` 且 8–25 ms 正常；直接重试 | ⚠️ 瞬时失败一次，重试成功，不阻塞 |
| AI-1 | 同一条线索重试 `AI 辅助解析` | L2CALL `model=deepseek-flash image=false status=200 elapsedMs=4347`；出现 `AI 草稿 · 待确认，不会自动转活动`；场次 `12/30 午餐 取餐 11:50`；摘要 `12月30日午餐若停止接龙，11:50取餐`；候选商家显示 `AI真机1`（测试前缀被模型当成商家名，属测试标记干扰） | ✅ 真实模型返回并生成待确认草稿，不自动转活动 |
| AI-2 | 新消息 `星野早餐验证店 12月31日午餐如果停止接龙，11:55取餐` 点 `AI 辅助解析` | L2CALL `status=200 elapsedMs=2901`；候选商家 `星野早餐验证店`；场次 `12/31 午餐 取餐 11:55`；摘要 `星野早餐验证店12月31日午餐接龙，停止接龙后11:55取餐。` | ✅ 商家、日期、餐段、取餐时间与摘要提取正确 |
| AI-2 转场 | 点 `转为开团活动` → `生成 1 场` | 弹窗显示 `已识别场次：12/31 午餐 取餐 11:55`，摘要自动带入 AI 草稿文案；toast `已生成开团活动`；活动总数 7→8；新活动 `8efce0e5-6ec9-4c74-b80f-ad6272e2dcf4`，卡片 `JChi19-USB / 线上团购·自提 / 开团 12/19 23:01 · 截单 12/31 11:25（预计） · 派送 12/31 11:55`，时间来源 `AI 识别`，摘要为 AI 文案；AI 草稿的候选商家仅作展示，转场归属仍按线索绑定商家 `JChi19-USB` | ✅ AI 草稿并入转场并保留 AI 识别场次信息 |
| 清理 | 新活动点 `跳过`；剩余线索点 `丢弃`；设置页点 `清除本机 API Key` | toast `已切换为「已跳过」`、`已丢弃该线索`、`已清除本机 API Key`；待核实 0 条；活动共 8 场（含本轮 1 场已跳过）；忽略来源 0；设置页 Key 文案恢复未保存态 | ✅ 收尾干净，未在真机保留密钥 |

### 第五轮：智能增强（AI_ENHANCED）与 AI 托管（AI_HOSTED）（23:1x–23:56，安装包 `2b7bac08…`）

配置与清理说明：从本机环境变量读取 DeepSeek 密钥，仅通过「AI 模型设置」输入框写入调试包（`deepseek-flash`），未写入仓库、日志或本文档；全部测试结束后已点「清除本机 API Key」并确认字段恢复未保存态。测试中途通知栏再次出现旧 release 包 `com.campuseats` 的残留通知（商户「吃吃吃」、1/4 活动，不计入结果），已 `am force-stop com.campuseats`；全程只统计 `cn.choconote.jinchi.debug` 的 UI、捕获日志、调试包通知与 L2CALL 日志。来源「测试01」初始为 `按条件 · 命中 11 词 · 纯本地`，绑定 `JChi19-USB`（线上团购）。

| 编号 | 消息 / 操作 | 结果 | 结论 |
| --- | --- | --- | --- |
| E1 模式与同意 | 来源「测试01」→ 修改规则 → 触发 → 选 `智能增强 · 暂停外发，请复核触发条件` → 保存 | 弹逐来源 AI 外发同意框；先「取消」确认未保存，再重选并「同意并保存」；来源卡显示 `按条件 · 命中 11 词 · 智能增强`；11 个触发词保持 `开团，开啦，正在开团，参团，跟团，下单，接龙，上新，开售，报名，团啦` | ✅ 逐来源同意 + 触发词保留 |
| E2 不命中不外发 | 发送 `【增强过滤】今天天气不错`，等待 4s | AI 审计顶部保持 `Token 2093 · 12-19 23:24`，无新增调用；捕获日志新增 23:41 `已忽略`；活动总数保持 8 | ✅ 本地先筛，未命中不请求模型 |
| E3 命中但归场歧义 | 发送 `12月24日午餐接龙，11:55自提` | L2CALL `status=200 elapsedMs=8537`；AI 审计新增 `Token 3666 · 12-19 23:41`（通知托管 · 已脱敏 · 成功）；捕获日志 `已忽略`，活动总数保持 8 | ⚠️ 命中触发词且已调 AI，但多场线上活动并存时 `applyHostedActions` 需要 `BookingIdentityKey.onlineRelay`（仅认分享文本 / 链接或 `周X接龙`），`12月24日` 显式日期无归场键被安全忽略；记录为后续优化 |
| E4 命中且成功开团 | 发送 `星期三接龙，11:55自提` | L2CALL `status=200 elapsedMs=14303`；AI 审计 `Token 4722 · 12-19 23:46`；捕获日志 `已生成开团活动`；活动总数 8→9；新卡 `JChi19-USB / 校园团餐·到点自提 / 未处理 / 用餐场次：12月23日 午餐 / 开团 12/19 23:45 · 截单以群通知为准 · 取餐 12/23 11:55 / AI 识别 / 星期三接龙` | ✅ 智能增强用 AI 解析并自动成场；形态观察见后续问题 |
| H1 切 AI 托管与同意 | 修改规则 → 触发 → 选 `AI 托管 · 不限触发词，仍遵守屏蔽规则` → 保存 | 说明文案替换触发词区域（「何时触发：收到符合限制的通知就识别，仍需根据正文判断是否开团」），保留可选发送人限制；保存弹「为「测试01」开启 AI 托管？」同意框，列明服务 `api.deepseek.com`、通知正文与关联上下文范围、已开启脱敏、忽略来源 / 屏蔽词 / 发送人限制仍生效、改回本地即可停止外发；先「取消」确认未保存，重选后「同意并保存」→ 来源卡 `AI 托管 · 不限触发词` | ✅ 无触发词模式需单独同意，范围透明 |
| H2 闲聊仍调 AI 但 SKIP | 发送 `大家中午好，今天好冷` | L2CALL `status=200 elapsedMs=879`；AI 审计 `Token 1719 · 12-19 23:49`；捕获日志 `已忽略`；活动总数保持 9 | ✅ AI 托管无需触发词，由模型判断跳过，不建空活动 |
| H3 有效接龙自动成场 | 发送 `星期四接龙，11:55自提` | L2CALL `status=200 elapsedMs=6824`；AI 审计 `Token 3204 · 12-19 23:51`；调试包系统通知 `开团捕获 · JChi19-USB`；捕获日志 `已生成开团活动`；活动 9→10，筛选出现 `待核实 1`；待核实卡 `JChi19-USB / 校园团餐·到点自提 / 未处理 / 用餐场次：12月24日 午餐 / 待补截单 · 取餐 12/24 11:55 / AI 识别 + 等待群里补充 / 星期四接龙，11:55自提 / 查看与核实 · 跳过` | ✅ 缺截单不编造，落待核实活动 |
| H4 停接走本地兜底 | 发送 `星期日接龙停止接单` | 无新增 L2CALL（未调 AI）；捕获日志 23:56 `已捕获线索` 展示原文 `星期日接龙停止接单`；未自动关闭任何活动（首次发送 `Sent=False` 后重试，群内留下重复文本，捕获侧只落一条线索） | ✅ `BookingStatusNotice.matches` 单条消息走本地确定性兜底；多候选不误关，落待核实捕获线索 |
| 收尾清理 | 来源切回纯本地；清 API Key；丢弃停接线索；跳过新增的两场活动；force-stop 旧包与 qa 包 | 来源恢复 `按条件 · 命中 11 词 · 纯本地`；toast `已清除本机 API Key`，字段标签恢复为 `API Key`；线索 toast `已丢弃该线索` 后 `待核实 0 条`；两场均 toast `已切换为「已跳过」`，活动筛选 `待核实 0`；活动总数 `共 10 场`；`com.campuseats`、`com.campuseats.qa1217` 已 force-stop，前台为调试包 | ✅ 收尾后来源 / 密钥 / 收件箱干净，仅保留 2 场已跳过活动记录 |

### 第六轮：AI 智能配置真机端到端（2026-12-20 10:27–10:45，安装包 `4bac1ae8…`）

配置与清理说明：本机环境变量 `DEEPSEEK_API_KEY` 仅通过「我的 → 今吃帮助 → 配置 AI 模型 → DeepSeek → API Key → 保存配置」写入真机调试包（`deepseek-flash`，`https://api.deepseek.com`），未写入仓库、日志或本文档；测试结束后已点「清除本机 API Key」，字段恢复占位 `API Key`，截图 `notify-test-r5\model-key-cleared.png`。来源「测试01」绑定 `JChi19-USB`（线上团购），无锁定规则，分析前近 7 天 53 条通知；本轮 `S-01` 应用建议后 3 个屏蔽词与 1 条发团规律说明保留在测试来源中（开团词仍 11 词，纯本地）。

| 编号 | 消息 / 操作 | 结果 | 结论 |
| --- | --- | --- | --- |
| 首次尝试（修复前） | `JChi19-USB` 详情点 `✨ 从近期通知智能配置` 两次 | 两次等待约 30 秒后 snackbar `模型请求失败或返回格式无效，请重试`；L2CALL `model=deepseek-flash failed elapsedMs=30206 / 30172 error=SocketTimeoutException`；同设备 `测试连接` 成功 `350 ms`（L2CALL `status=200 elapsedMs=312`） | ❌ 53 条通知未限长，真实请求触发 30s 读超时；立即补样本上限修复 |
| 根因修复 | `SourceSmartConfigService.analyze` + `NotificationSamples.formatNotificationSamples` | 智能配置样本最多取最新 24 条唯一正文、单条最多 240 字符、样本总预算 1600 字符（超出按最新行保留），上下文合计数千字符内；新增 `SourceSmartConfigTest#largeInboxIsBoundedToRecentSamplesForFastAnalysis` 与 `NotificationSamplesTest#cappedSamplesKeepNewestMessagesWithinBudget` | ✅ 定向 30 项通过；重新构建安装 `4bac1ae8…`（原设备 Key 保留） |
| 修复后复测 | 再次点 `✨ 从近期通知智能配置` | L2CALL `model=deepseek-flash image=false status=200 elapsedMs=16826`；弹出 `智能配置 · 测试01`：`新增屏蔽词 · 增量追加` 含 `大家中午好`、`今天天气不错`、`app-debug.apk`；`发团规律说明` 为「近7天该发送人主要发布午餐开团/接龙并附11:50或11:55取餐时间，同时混有取消、停接、恢复接单及问候/文件类通知。」；4 项默认勾选 | ✅ 真实模型在 30s 内返回结构化建议，可逐项确认 |
| 应用建议（S-01） | 点 `应用已选` | 弹窗关闭；商家详情 `锁定规则` 下显示 `发团规律说明` 及上述规则；`近 7 天` 通知数 53→47（新增屏蔽词已排除样本）；群消息识别页来源卡 `按条件 · 命中 11 词 · 纯本地`，本地识别词表 `开团 11 词 · 停接 10 词 · 屏蔽 30 词`（新增 3 个屏蔽词）；截图 `notify-test-r5\smart-applied.png` | ✅ 仅确认后保存，触发词未变，不替换锁定规则（本轮无锁定规则） |
| 隐私 / 业务状态过滤（S-02） | 审核真实返回建议与本机保存结果 | 屏蔽词仅 3 个寒暄 / 文件名短语，无手机号、订单号、地址；`取消 / 停接 / 恢复接单 / 开团 / 接龙` 等业务状态词未被建议为屏蔽词或触发词；规则说明仅写入发团规律，未改本地开团 / 停接词表；脱敏与响应过滤由 `SourceSmartConfigTest`（脱敏外发、锁定规则不替换、删除通知只用安全屏蔽词等）覆盖 | ✅ 真机建议内容安全 + 自动化脱敏 / 过滤通过 |
| 收尾清理 | `我的 → 今吃帮助 → 配置 AI 模型 → 清除本机 API Key` | 截图确认 API Key 输入框占位恢复 `API Key`（非已保存）；来源「测试01」保留本轮已应用的 3 个屏蔽词 + 1 条规律说明，仍为纯本地 | ✅ 密钥已清除，应用状态为 S-01 预期结果 |

### 第七轮：AI 智能配置「新增附件载体」真机复验（2026-12-20 13:18–13:35，安装包 `91f66ae1…`）

配置与清理说明：覆盖安装新调试包后通知监听一度断连（首页「修复监听」→ 通知使用权页关闭再开启「今吃调试版」后恢复，健康卡 `通知捕获运行正常`）。从本机环境变量 `DEEPSEEK_API_KEY` 写入调试包 `deepseek-flash`，未写入仓库、日志或本文档；测试结束已点「清除本机 API Key」，输入框标签恢复 `API Key`。来源「测试01」绑定 `JChi19-USB`，测试前 `按条件 · 命中 11 词 · 纯本地`，附件载体 / 发送人均未配置。

| 编号 | 消息 / 操作 | 结果 | 结论 |
| --- | --- | --- | --- |
| 监听恢复 | 修复前发送 `[小程序] 进来看看吧！【r6AI配置】`；随后系统通知使用权关闭再开启 | 修复前通知未被处理，详情保持 47 条；恢复后发送 `[小程序] 进来看看吧！【r7AI配置】`，健康卡 13:18 有正文 38 字，详情 47→48 条 | ✅ 重装后监听断连需重开系统权限；恢复后通知正常入库 |
| 首次分析（样本语义不足） | 48 条样本（只有单张 `[小程序] 进来看看吧` 卡片，无同主题开团文字）点 `✨ 从近期通知智能配置` | AI 外发审计新增 `智能配置 · 已脱敏 · 成功`，Token 7836 · 13:19；页面提示 `当前配置已经合适，无需调整`，无预览弹窗 | ⚠️ 真实调用成功但当样本缺少明确开团表达时不硬推附件载体（与 prompt「明确开团消息被标未命中」约束一致） |
| 补齐北理式配对样本 | 发送 `【r7AI配置】明天午餐群接龙，跟团下单`（模拟小程序卡片 + 后续开团文字；手机微信需先唤醒，通知才更新到达） | 详情 48→49 条；捕获日志 13:27 `已生成开团活动` `aff6655f-f200-4170-9366-ff466cec6135` | ✅ 形成「卡片未命中 + 后随开团文字命中」的北理式样本 |
| 第二次分析 | 49 条样本点 `✨ 从近期通知智能配置` | 约 18s 弹出 `智能配置 · 测试01`：`新增附件载体 · 增量追加` → `小程序`，该行 `checkable=true checked=true`（默认勾选）；唯一建议项 | ✅ 模型发现小程序卡片漏配并给出默认勾选的附件载体建议 |
| 应用与持久化 | 点 `应用已选` | toast `已应用 1 项智能配置`；群消息识别来源卡变为 `按条件 · 命中 11 词 · 附件 1 类 · 纯本地`；打开来源触发条件确认：`纯本地识别`✅、`按条件触发`✅、`@所有人`未勾选、`小程序`✅；11 个触发词保持 `跟随全局` 未改 | ✅ 只增量加入 `triggerAttachments=[MINI_PROGRAM]`，保留原触发词 / 纯本地 / 按条件 |
| 应用后入库 | 发送 `[小程序] 进来看看吧！【r8生效验证】` | 详情 49→50 条；正文无餐次 / 日期，无新活动或线索 | ✅ 新通知正常入库；该极简卡片不构成可成场正文 |
| 收尾清理 | `AI 模型设置 → 清除本机 API Key` | toast `已清除本机 API Key`；`model_key` 占位恢复 `API Key`；来源保持已应用的 `附件 1 类` 配置（测试来源） | ✅ 设备不保留密钥 |

## User story 矩阵

| 编号 | 经典 user story | 预期 | 最终结果 | 证据 / 说明 |
| --- | --- | --- | --- | --- |
| US-01 | 已授权通知监听的设备上，来源绑定商家后收到群消息时 App 能收到微信系统通知并进入捕获链路 | 进入捕获处理 | 通过 | 第一轮 T01 等及第二轮 R1B/R2/R3/T7/S1C/S2/D1/S1H/S1J/S1K 均进入捕获流程；监听在线（force-stop 后需在系统通知使用权页重开，已记录） |
| US-02 | 手机微信处于前台时不会产生系统通知，微信回后台后新消息可被捕获 | 前台不产生通知；后台可捕获 | 通过（测试条件说明） | 第一轮 T02 手机微信前台未生成通知；回后台重发 T02B 后捕获 |
| US-03 | 绑定来源命中开团词且消息明确可成场时自动生成 / 合并开团活动，并提示「开团捕获」 | AutoPromoted 并增加 / 合并活动 | 通过（修复后） | 第一轮 T01–T04 全部落线索；修复后 R3 自动生成 `a17f6cb5` + 横幅，R1B/R2 合并 `8bdbfbb0`，T7 生成 `24f87138` |
| US-04 | 同一来源连续开团消息合并去重，不重复刷出多张相同线索 / 多场重复活动 | 同线索合并或按场次归并 | 通过（修复后） | R1B/R2 并入同日期活动；重放 R3 匹配已有活动不新增；活动总数保持 5 |
| US-05 | 纯寒暄消息不落线索、不建活动 | 忽略 | 通过 | 第一轮 N01 无捕获记录、UI 无变化 |
| US-06 | 含开团词但为疑问句 / 询问语气不触发 | 忽略 | 通过 | 第一轮 N02「有人开团吗？」无捕获记录 |
| US-07 | 纯履约到货 / 订单通知不建场 | 忽略 | 通过 | 第一轮 N09 无捕获记录 |
| US-08 | 明确停接 / 满员消息：仅 1 个可唯一定位活动时可自动关单；多候选不可误关，转为停接线索待确认 | 唯一场次自动关闭；多候选不误关 | 通过 | S1C 关闭 `8bdbfbb0`、C1 关闭 `8bdbfbb0`、S1J 关闭 R3、S1H 确认停接仅关 JChi19B；S1K 多候选落停接线索待确认 |
| US-09 | 倒计时截单消息：唯一场次更新截单时间；多候选不误改 | 唯一场次更新；多候选转线索 | 通过 | D1 更新 `8bdbfbb0` 截单并弹「截单更新」；第一轮 N08 多候选未改截单并落停接线索 |
| US-10 | 未来截单预告（未来具体时刻）更新唯一活动截单时间，或无法唯一定位时生成待核实活动保留原文 | 不当作停接；更新或建待核实活动 | 通过（修复后） | T7 单独生成 `24f87138` 待核实活动并弹「截单预告」，不再并入停接线索 |
| US-11 | 停接消息后若出现重新开团 / 继续接单，可恢复或新建对应场次 | 恢复 / 新建 | 通过 | S1C 关闭后 S2 重开 `8bdbfbb0`；C1 关闭后 C2 重开；随后 D1 可继续更新该场 |
| US-12 | 个人取消 / 整团取消 / 暂停后恢复通知按规则处理（不误关或恢复） | 对应状态变更或保留线索 | 通过 | C0 个人取消忽略；C1 整团取消关 `8bdbfbb0`；C2 恢复；A2 @all 忽略 |
| US-13 | 多日期 / 多餐段消息聚合为单卡候选槽位，提示待确认归属，不胡乱合并到某一唯一场次 | 多候选待确认 | 通过 | 第一轮 T01–T04 聚合 12/20、12/21 两个候选；S1H / S1K 单场停接候选 |
| US-14 | 新建捕获线索 / 自动成场时按来源横幅开关弹出「新捕获线索」或「开团捕获」通知 | 新记录提示；不重复刷屏 | 通过 | 第一轮 T01「新捕获线索」；R3「开团捕获」；T7「截单预告」；D1「截单更新」；合并 / 重放未重复弹 |
| US-15 | 同一来源 / 商家的多条消息可在线索卡中回溯原文 | 原文完整或可展开查看 | 部分通过（UX 观察） | 第一轮合并摘要 120 字截断使 T04 不可见，后续未见展开入口；建议保留为后续 UX 项 |
| US-16 | 捕获线索可手工 AI 辅助解析 / 转为开团活动 | 生成草稿或活动并保留场次信息 | 通过 | 真实 DeepSeek：AI-1 / AI-2 均返回待确认草稿（候选商家、场次、摘要），AI-2 转场带入摘要与 `AI 识别` 时间来源；此前验证未配置端点时正确提示并给「前往配置 AI 模型」入口；F2 / F3 转场复用 / 新建亦通过 |
| US-17 | 捕获线索可改绑商家、忽略来源、屏蔽群、丢弃、确认停接归属 | 按操作更新归属 / 规则 / 状态 | 通过 | 改绑商家、确认停接归属、丢弃、屏蔽并恢复、`忽略此来源`（F4 写入 + F5 不再捕获 + 设置页恢复监听 + F6 重新捕获）均已真机验证 |
| US-18 | 未绑定来源的新群开团消息静默进入线索收件箱待绑定，不自动成场 | 静默落线索 | 未执行 | 白名单只有「测试01」且已绑定商家；未新建群 / 未改来源白名单 |
| US-19 | @all / 弱信号消息先等待正文合并，不误建空活动 | 等待合并或忽略 | 通过 | A2 `@所有人 快来看看新品【回归A2】` 无捕获日志、无新线索 / 活动 |
| US-20 | 原样重放同一条通知不重复建场、不重复弹提醒 | 幂等匹配已有活动 | 通过（修复后） | 重放 R3 精确匹配 `a17f6cb5`，活动总数不变；C2 新标记重放无新待核实 / 新活动，活动总数保持 7、歧义线索消失；完全相同文本的原 C2 重复发送未形成新记录（去重命中） |

### 智能增强、AI 托管与相关智能能力 user story

说明：状态区分「真机通过」「自动化通过（真机未执行）」「部分真机 + 自动化」。第六轮已补做 S-01 / S-02 真机端到端，并修复智能配置样本未限长导致 30s 超时的问题；其余列为现有关键自动化测试，随第六轮全量 `verifyCampus` 一并回归（2511 唯一用例，最终 `failed=0`）。

| 编号 | 经典 user story | 预期 | 最终结果 | 证据 / 说明 |
| --- | --- | --- | --- | --- |
| S-01 | 来源近期通知里模式稳定、可归纳时，用户可点「从近期通知智能配置」获得建议并确认应用 | 有证据才建议；用户确认后才应用；缺配置 / 样本时跳过 | 真机通过（修复后） | 第六轮：首次 53 条通知因样本未限长连续 30s `SocketTimeoutException`；改为最新 24 条唯一正文 / 单条 240 字 / 总预算 1600 字后，真实 DeepSeek `status=200 elapsedMs=16826`，弹窗给出 3 个屏蔽词 + 1 条发团规律说明，确认应用后来源卡 `屏蔽 30 词`、开团 11 词不变；`SourceSmartConfigTest`、`SmartConfigUiTest`、`NotificationSamplesTest` |
| S-02 | 智能配置不能把隐私或业务状态误变成屏蔽词 / 触发词，修正和忽略后不能复活旧建议 | 只上传脱敏目标上下文并过滤响应；仅对受影响本地来源建议托管；混合消息尊重发送人 / 屏蔽 / 忽略 | 真机通过（内容安全）+ 自动化 | 第六轮真实建议仅 `大家中午好`、`今天天气不错`、`app-debug.apk` 三个安全屏蔽词 + 1 条描述性规律说明，无手机号 / 订单 / 地址或取消 / 停接 / 开团等业务状态屏蔽词 / 触发词，开团 11 词不变；`SourceSmartConfigTest`（删除通知只用安全屏蔽词、自定义屏蔽词本地化、锁定规则不替换、仅脱敏目标上下文外发等） |
| S-03 | 用户从截图入口识别时，先判断图片类型再走订单 / 群团购视觉识别；模糊或不可读图片不猜测 | 明确类型只发必要视觉数据；不可读给恢复入口；超时 / 不确定不调用 | 自动化通过（真机未执行） | `SmartCaptureRouterTest`（图片分类与订单识别只发视觉数据、明确群截图单次请求、不可读不发送空引用、超时不确定不猜） |
| S-04 | 用户在来源规则里开启「智能增强」时，理解会外发哪些内容并逐来源同意；取消不保存 | 逐来源同意；同意后仅命中触发词才进入 AI；触发词保持 | 真机通过 | E1：取消未保存；同意并保存后来源卡 `按条件 · 命中 11 词 · 智能增强`，11 词不变 |
| S-05 | 智能增强下，屏蔽来源 / 屏蔽词 / 发送人限制和不命中触发词的普通消息不应产生模型费用 | 本地预筛后零外发 | 真机通过 + 自动化 | E2 审计无新增、捕获日志 `已忽略`、活动数不变；`GroupBuyAutofillAndHosted268Test#enhancedFiltersBlockedAndNonTriggerMessagesBeforeCallingModel`、`#senderAndIgnoreRestrictionsApplyBeforeLocalAggregationAndBeforeAi` |
| S-06 | 智能增强命中后，AI 只看到与触发消息相关的上下文；身份不明时不把后续消息续报给模型 | 以触发消息为锚点，同发送人窗口内消息才随锚点外发；无模型配置回退本地 | 自动化通过（真机未执行） | `SourceMessageContextTest`；实现见 `GroupBuyCaptureService.selectModelMessages` |
| S-07 | 智能增强命中并给出开团动作时，应落到正确场次；无法确定归属时不乱建 / 不乱关 | 有归场键才合并 / 新建；歧义安全忽略或待核实 | 真机通过（含观察） | E4 `星期三接龙` 成场；E3 `12月24日…接龙` 缺归场键安全忽略（待优化）；`GroupBuyHostedActionsContextTest`、`HostedActionEvidenceGuardTest` |
| S-08 | 用户切到「AI 托管」时，明确同意无触发词也外发消息与上下文，并可随时切回本地停止 | 单独同意；文案列明服务、范围、脱敏、屏蔽规则仍生效、如何停止 | 真机通过 | H1：取消未保存；同意后来源卡 `AI 托管 · 不限触发词`；弹窗说明 `api.deepseek.com`、正文与关联上下文、已脱敏、忽略来源 / 屏蔽词 / 发送人限制仍生效 |
| S-09 | AI 托管下无触发词的闲聊也会交给模型判断；模型认为不是开团时应跳过，不建空活动 | 调用 AI 但 SKIP | 真机通过 | H2 `大家中午好，今天好冷`：Token 1719、捕获日志 `已忽略`、活动数保持 9；自动化 `hostedUnderstandsMessagesWithoutTriggerWordsAndHonorsSenderAndBlockRules` |
| S-10 | AI 托管识别到有效接龙但缺截单等关键时间时，应自动建场并明确标待核实，不能编造截单 | 有开团锚点即建场；缺关键时间落待核实 | 真机通过 | H3 `星期四接龙，11:55自提`：Token 3204、通知 `开团捕获 · JChi19-USB`、`待核实 1`、卡片 `待补截单` + `等待群里补充`；自动化 `low_confidence_create_landsVerificationActivity_withoutLead`、`create_missingKeyTime_landsVerificationActivity_withoutLead` |
| S-11 | AI 托管下收到单条停接 / 状态通知时，优先本地确定性兜底；多候选无法唯一归属时不误关 | 本地处理；唯一则关，多候选落线索 | 真机通过 | H4 `星期日接龙停止接单`：无新增 L2CALL，捕获日志 `已捕获线索`，未误关；与本地 S1H / S1K 一致 |
| S-12 | AI 托管网络失败或用户中途切回本地时，要能重试、取消后续请求、丢弃迟到结果并回退本地规则 | 最多 3 次尝试 / 可重试失败才重试；切本地取消；全失败本地兜底留标记；手动重跑检查当前屏蔽名单 | 自动化通过（真机未执行） | `HostedRetryFallbackTest`（重试成功、全部失败本地兜底、非重试错误不重试、切本地取消失败请求与迟到动作、重跑清标记、过期标记隐藏、重跑检查屏蔽名单） |
| S-13 | AI 托管的一条消息含多个动作（停旧开新 / 合并更新 / 菜单配送变更 / 履约通知）时，应原子、幂等且不破坏人工修正 | 多动作原子；重复消费去重；跨来源隔离；保护手动修正；线上无餐段；过截单路由；履约通知 SKIP | 自动化通过（真机部分：缺截单待核实） | `GroupBuyHostedActionsContextTest`、`HostedContextAndCutoff238Test`、`HostedSummaryAndGate260Test`、`GroupBuyAutofillAndHosted268Test`、`GroupBuyHostedActionsContextTest#hostedAction_skip_persistsNothing` |
| S-14 | 模型一次给出多个互相冲突的日期 / 场次时，只能用原文证据保留动作，不能凭空开多场 | 独立日期邀请才保留多场；否则折叠为一条或降 LOW + openingIntentUncertain；冲突日期收敛 | 自动化通过（真机未执行） | `HostedActionEvidenceGuardTest`（冲突模型日期折叠、独立周六 / 周日邀请保留、无证据多日期落一条待核实且不编造时间） |
| S-15 | 每次 AI 外发都可在审计里看到模块、来源、脱敏摘要、结果和 Token 用量；日志按 7 天保留 | 有调用即审计；无调用不新增；可清除 | 真机通过（展示）+ 自动化 | 真机 AI 审计：`Token 2093 / 3666 / 4722 / 1719 / 3204`、`通知托管 · 已脱敏 · 成功`、E2 无新增；`AiEgressAuditRepositoryTest`、`AiTokenUsageRepositoryTest` |
| S-16 | 用户可选择视觉识别的模式（仅本地 / 自动 AI / 仅 AI 等），环境或配置不满足时不应发送空 / 本地引用 | 决策矩阵与文案一致；超时 / 不确定不猜；模式按环境解析 | 自动化通过（真机未执行） | `VisionRecognitionPolicyTest`、`VisionEnvironmentResolverTest`、`UserPreferencesVisionModeTest`、`SmartCaptureRouterTest` |
| S-17 | 用户拍订单截图或小票时，本地或 AI 能提取商品、合计、日期、快递与来源；同名不同价不合并，AI 不编造商品 | 本地离线解析；AI 接受代码块 JSON 并把元转分；可给商家建议但不造明细 | 自动化通过（真机未执行） | `OrderScreenshotParsingTest`、`OrderRecognitionServiceTest`、`ManualOrderAiSmokeTest` |
| S-18 | 用户传菜单截图时，可按视觉模式直传 AI 或回退本地 OCR；自动 AI 失败需提示且保留本地结果；离线不外发 | AI 直传提取菜单行；失败回退本地 OCR；离线仅本地；仅 AI 未配置时禁用提示 | 自动化通过（真机未执行） | `MenuRecognitionServiceTest`（AI 直传、自动 AI 失败回退、离线零调用、仅 AI 未配置守卫） |
| S-19 | 用户打开 AI 每日推荐 / AI 帮我选时，候选准入、缓存、降级与备选比较要可靠；开启囤货后可选囤货；默认不泄露未同意内容 | 准入按真实今天判断；过期失效；失败 / 未配置本地降级；拒绝未知码与避开商家；本地翻牌离线不写召回；备选比较带场次菜单、取餐、截单；同意边界控制备注；囤货按开关纳入 | 自动化通过（真机未执行） | `DailyRecommendationServiceTest`、`RecommendationPromptConsentTest`、`DailyRecommendationSectionUiTest`、`DailyRecommendationHostIntegrationTest`、`GroupBuyRecommendationIntegrationTest`、`RecommendationEngineTest`、`MealAiDeckTest` |
| S-20 | 用户打开 AI 采购建议时，上下文带可购商家、在途 / 现货与私密囤货，但排除无关 / 过期候选，失败时保留本地建议且不把商家私密备注发出去 | 可购上下文完整；归档零售商 / 72 小时前线上活动 / 不可达分区附属候选排除；缓存跨日与需求变更失效；失败本地降级；私密备注不外发 | 自动化通过（真机未执行） | `PurchaseAdviceServiceTest`、`PurchaseAdviceParserTest`、`PurchaseAdviceUiTest`、`ScheduledAdviceServiceTest` |
| S-21 | 用户手动修正或确认商家规律后，系统可生成「AI 推测规律」供确认，但锁定 / 忽略规则不被覆盖，未配置或解析失败时保留样本不丢 | 显式修正入队；高优先级快速 distill；锁定 / 忽略规则不变；禁用来源 / 本地来源不触发模型；并发去重；脱敏；生效规则进入下一轮上下文 | 自动化通过（真机未执行） | `MerchantOperatingProfileServiceTest`、`MerchantLearningServiceTest`（规则晋升 / 忽略 / 清除、混合来源隔离、不可解析响应保留样本、并发只发一次、脱敏） |
| S-22 | 所有智能能力都遵守上下文最小化：两个已绑定来源互不串上下文、商家私密备注不进请求、未列 / 未知发送人不进 AI 托管 | 来源隔离；私密备注之外发；发送人 / 屏蔽 / 忽略规则前置 | 部分真机 + 自动化 | 真机 E1 / H1 同意弹窗与审计「已脱敏」；自动化 `GroupBuyHostedActionsContextTest`（两来源快照隔离、省略私密备注、仅本地 / 未绑定来源零外发）、`GroupBuyAutofillAndHosted268Test`（未列 / 未知发送人拒绝）、`RecommendationPromptConsentTest`、`PurchaseAdviceServiceTest#merchantPrivateNote_neverReachesPurchaseRequestBody` |
| S-23 | 未配置 AI、离线或调用失败时，各智能增强能力不崩溃、不阻塞主流程，并能明确显示已回退 / 未调用 | 未配置零调用；可回退本地则回退；需人工处理的提示配置入口 | 部分真机 + 自动化 | 真机第四轮未配置 `AI 辅助解析` 提示前往配置；本轮 E2 本地预筛零外发；自动化 `HostedRetryFallbackTest`、`SourceSmartConfigTest#missingConfigurationOrSamplesSkipsInference`、`DailyRecommendationServiceTest#notConfiguredNeverCallsTransportAndFallsBackLocally`、`PurchaseAdviceServiceTest#notConfiguredNeverCallsTransportAndReturnsLocalPanel`、`MenuRecognitionServiceTest#aiOnlyNotConfigured_disablesWithoutOcrOrAi` |
| S-24 | 智能配置能从近期通知发现「小程序卡片未命中当前触发」的漏配缺口，建议新增附件载体并在用户确认后持久化，同时保留原触发词与解析模式 | 仅在近期样本中有明确开团表达且载体出现在样本中时建议；默认勾选；只增量应用附件载体，保留原触发词 / 纯本地 / 条件模式 | 真机通过（第七轮，需北理式配对样本） | 真机：仅单张模糊卡片时真实模型返回无建议；补齐「[小程序] 进来看看吧」卡片 + 后续「明天午餐群接龙，跟团下单」后，智能配置弹出默认勾选的 `新增附件载体 · 小程序`，应用后来源卡显示 `附件 1 类`，触发条件页 `小程序` 已勾选且 11 词 / 纯本地 / 按条件保留；`SourceSmartConfigTest#unmatchedMiniProgramCardSuggestsAddingAttachmentCondition` |

## 新增发现 / 后续问题

1. **已修复：手动转换 + 改绑回线上的活动形态与重复活动问题**：第二轮发现线索先改绑校园团餐再改绑回线上团购 `JChi19-USB` 后，转场会生成 `校园团餐·到点自提` 并与既有 12/20 线上活动并存，导致重放 C2 变成「继续接单场次待核实」歧义线索。第三轮已改为按目标商家形态转场、同日同形态既有活动幂等复用，并让 `locateOpenActivities` 排除已过截单的线上旧团；F2 / F3 / C2 重放与对应单测均通过。旧污染活动此前已标记跳过。
2. **文案观察**：F3 生成的新线上活动卡片显示 `线上团购·自提`（不再是 `校园团餐·到点自提`），与同页其他线上活动显示的 `线上团购·其他` 并存；形态已正确，但线上活动的子标签文案是否统一可再按产品口径确认。
3. **重放与去重观察**：与原第二轮完全同文的 `【回归C2】星期天接龙恢复接单` 再次发送后未产生任何新线索 / 活动，推测命中通知或捕获去重；改用新标记 `【回归C2重放】` 后完成重放验证（待核实 0、活动数 7 不变、无歧义线索），但系统通知横幅遮住应用 toast，未截到提示文案。后续如需精确断言「已匹配已有活动」，可在不受系统通知横幅遮挡时再补截图。
4. **完整验证中的 1 个 UI flaky**：`PantryScreenshotImportUiTest#pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches` 首轮失败（`IllegalStateException` at `PantryScreenshotImportUiTest.kt:246`），自动重试 x2 后恢复；最终 `failed=0`，不阻塞，但建议继续降低该 OCR 用例对时序的敏感性。
5. **AI 真机观察**：首次真实调用遇到一次瞬时 `UnknownHostException`（L2CALL failed 5 ms），随后同一线索重试记录 `status=200 elapsedMs=4347`，第二条消息 `status=200 elapsedMs=2901`；真机 ping 域名正常。测试标记 `【AI真机1】` 被模型误作候选商家名，改发自然文案 `星野早餐验证店 ...` 后候选商家提取正确，说明标记式测试消息会干扰语义抽取，AI 用例应使用自然文案。测试完成后已清除真机 API Key。
6. **仍未真机覆盖**：未绑定来源（US-18，白名单仅「测试01」且已绑定）、线索原文展开（US-15 UX 观察）。`忽略此来源` 与真实 AI 辅助解析（US-16）已在第三 / 第四轮完成。
7. **测试环境提示**：备用机 `run-as` 报 `/data has wrong owner`，`pull-db.ps1` 不可用，证据均取自 App 页面 / `uiautomator` / `dumpsys notification`；`force-stop` 或安装后监听可能断连，需首页「修复监听」→ 系统通知使用权页关闭再开启「今吃调试版」；手机微信通知偶有 10–30 秒延迟，断言前均轮询唯一标记。
8. **智能增强显式日期归场缺口（已修复，自动化通过，待真机复验）**：第五轮真机中 `12月24日午餐接龙，11:55自提` 在多场线上活动并存时因 `BookingIdentityKey.onlineRelay` 只认分享文本 / 链接或 `周X接龙` 被安全忽略。收口修复：`GroupBuyTimeParser.onlineRelayDate` 支持显式日期 / 相对日期直接修饰接龙或开团（如 `12月24日午餐接龙`、`12月21日午餐开团`、`明天午餐接龙` → `接龙日期:yyyy-MM-dd`），不把单独的截单日期或「已经停止接龙」当新场次；`BookingIdentityKey.onlineRelay` 与托管批次分组、`applyHostedActions`、`hostedDraft` 统一使用，新增 `GroupBuyHostedActionsContextTest#onlineExplicitDateRelayWithMultipleOpenActivitiesCreatesDatedSession` 与 `#onlineRelayKeyUsesDateDirectlyModifyingRelayOnly`。
9. **AI 托管形态（已拍板修复，自动化通过，待真机复验）**：确认为线上商家 `JChi19-USB` 下模型输出 `supplyMode: CAMPUS_GROUP_MEAL` 覆盖了商家形态。收口改为 AI 托管活动形态固定跟随绑定商家的供给形态，不再解析 / 采信模型返回的 `supplyMode`；托管 prompt 移除该字段并明确「固定跟随已知商家」；新增 `GroupBuyHostedActionsContextTest#onlineHostedActionFollowsMerchantSupplyModeInsteadOfModelOverride` 固定线上商家遇到模型误判仍落线上团购且无餐段。
10. **AI 托管停接落线索观察**：`星期日接龙停止接单` 因 `BookingStatusNotice.matches` 单条消息优先走本地停接兜底且同作用域多场候选无法唯一归属，落待核实捕获线索、不误关；行为安全且与 S1H / S1K 一致，后续可评估是否给这类线索提供「确认停接归属」快捷候选。
11. **桌面微信发送重试风险**：本轮发送停接文本时脚本返回 `Sent=False InputLeft=文本`，重试后群内出现重复文本；未删除 / 撤回，调试包按去重只落一条线索。后续真机脚本应在重试前先 `probe`，或给发送消息加幂等检查，避免重复测试消息。
12. **智能能力真机覆盖剩余空白**：第五轮重点在通知捕获链路下的智能增强与 AI 托管真机；第六轮已完成智能配置（S-01 / S-02）真机端到端。AI 识图（订单截图 / 菜单识别）、AI 每日推荐、AI 采购建议、商家运行画像 / AI 推测规律目前仍为自动化测试覆盖，未做真机端到端（S-03、S-16～S-21）；下一轮可按上表逐项补真机验收。
13. **验证口径（第五轮收口）**：第五轮真机未改业务代码；代码收口阶段合并前四轮修复与以上两项托管修复后重新执行全量 `.\scripts\gradle.ps1 -Constrained`（`run-20261220-042332-272-83424.log`）：2509 个唯一用例，首轮 2503 通过，2 项既有 UI flaky（`GroupSourceUiTest#detailSourceAddsAndTogglesSource`、`PantryScreenshotImportUiTest#pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches`）自动重试 x2 恢复，最终 0 失败、4 跳过；`:app:lintDebug` 通过；新 debug APK SHA-256 `3fa6f05862656922867fc08917ef09633b9786dc2c4c3106b3874cd34a4b1631`。本轮两项修复以自动化回归为准，尚未在备用机真机复验。
14. **AI 智能配置真机超时（已修复）**：第六轮首次真实调用两次均在 30s 触发 `SocketTimeoutException`；同设备 `测试连接` 正常（350ms），主机近似请求成功，确认是 53 条近期通知未限长导致智能配置提示词过大、`deepseek-flash` 响应超时。修复：`SourceSmartConfigService` 调用 `formatNotificationSamples` 时限制最新 24 条唯一正文、单条 240 字符、样本总预算 1600 字符（按最新行保留，超出正文追加 `…`）；新增 `SourceSmartConfigTest#largeInboxIsBoundedToRecentSamplesForFastAnalysis` 与 `NotificationSamplesTest#cappedSamplesKeepNewestMessagesWithinBudget`。真机复测 `status=200 elapsedMs=16826`，返回可应用建议。
15. **验证口径（第六轮修复）**：定向 `NotificationSamplesTest` + `SourceSmartConfigTest` + `SmartConfigUiTest` 30 项通过（`run-20261220-103551-223-29972.log`）；全量 `.\scripts\gradle.ps1 -Constrained`（`run-20261220-104046-945-69488.log`）2512 项中 2511 个唯一用例，首轮 2506 通过、1 项既有 UI flaky（`PantryScreenshotImportUiTest#pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches`）自动重试 x2 恢复、4 跳过、最终 0 失败；`:app:lintDebug` 通过；新 debug APK SHA-256 `4bac1ae84b8a4af4478e910672718f64d419740ea8ec057e2d630f217fab3c99`，已覆盖安装到备用机（`lastUpdateTime=2026-12-20 10:37:34`）。
16. **通知健康卡口径收口（已修复）**：首发只接入微信通知；此前健康卡在渠道过滤前记录所有 App 通知，且 `needsVisibilityHint` 只看最新一条记录，其他 App / 旧版落盘的非微信无正文记录会误触发「无正文」或「通知详情可能被隐藏」。现 `isNotificationHealthSource` 限定微信来源，记录 / 仓库读取 / 健康卡展示均过滤非微信记录（旧数据也隐藏），文案改为只记录微信通知；新增 `NotificationHealthRecorderTest#record_ignoresNonWechatNotificationsAndKeepsWarningClear`、`UserPreferencesNotificationHealthTest#nonWechatRecords_areIgnored` 与 `NotificationHealthCardUiTest` 旧版非微信记录用例。定向 21 项通过（`run-20261220-112926-835-81376.log`）；全量 `.\scripts\gradle.ps1 -Constrained`（`run-20261220-113012-384-83340.log`）2515 个唯一用例，首轮 2510 通过、1 项既有 UI flaky 自动重试恢复、4 跳过、最终 0 失败；`:app:lintDebug` 通过；新 debug APK SHA-256 `45f547cd4b39f61082855c80d9419d1e01c438f878ce5a274aa79e763bd4d454`，已覆盖安装到备用机（`lastUpdateTime=2026-12-20 11:37:22`）。
17. **北理雪媚娘未识别排查 + 智能增强前置卡片上下文（已修复，自动化通过）**：用户备份显示该来源 `parseMode` 为 `AI_GROUP_HOSTED`（AI 托管，不是智能增强），并含本群屏蔽词 `今天配送` / `即将截单`；截图群聊右上角为免打扰，备份中该商家只有 12/14 与 12/18 两场遗留活动，没有 12/20 场，备份本身不含收件箱 / 捕获日志。智能增强真实上下文规则：以触发消息为锚点，仅带同一发送人在触发后 30 分钟窗口内的续报（历史最多 8 条），触发前单独到达的小程序卡片会被丢弃。修复：`GroupBuyCaptureService.selectModelMessages` 允许把**同一发送人、触发前 30 分钟内、带小程序 / 链接 / 图片载体或明确日期**的前置消息作为上下文随触发消息发送；普通闲聊仍不外发，身份不明与触发后窗口边界行为不变。新增 `SourceMessageContextTest#enhancedIncludesSameSenderCardBeforeTriggerAsContext`、`#enhancedIncludesBeiliCardBeforeGroupBuyTriggerAndSkipsBlockedDelivery`；定向 `SourceMessageContextTest` 9 项通过（`run-20261220-120830-413-68724.log`）；全量 `.\scripts\gradle.ps1 -Constrained`（`run-20261220-115527-131-87416.log`）2516 个唯一用例，首轮 2511 通过、1 项既有 UI flaky（`PantryScreenshotImportUiTest#pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches`）自动重试 x2 恢复、4 跳过、最终 0 失败；`:app:lintDebug` 通过；新 debug APK SHA-256 `28b28895ec06b6bd596deee5cb7aebbb994c071e8b70ab80ba493010ad6d6a8c`。
18. **潮汕姐弟甜品屋「放到周二早餐吃」误成早餐场 + 智能配置补齐触发条件建议（修复自动化通过；智能配置附件载体真机复验通过）**：
    - 误判链路：备份中该来源为纯本地识别、仅配置 DINNER 预订窗口；群聊原文是「今天有新鲜烘烤的面包和雪媚娘～中午大部分就截单转移库存啦 / 面包可以常温放到周二早餐吃」。`MealIdentity.declaredMeal` 在整段任意位置命中「早餐」，`GroupBuyTimeParser.parse` 又把「放到周二早餐吃」解析成 `12/22 早餐` 槽位，`singleMealSlot` 选中后绕过晚餐窗口，用收到时刻 `12/19 23:28` 作为 openAt、截单 / 取餐为空，落成可订中的错误早餐活动；同时旧版来源 `keywordList.open` / `triggerKeywords` 混入了 `截单` 等停接词。
    - 修复：`MealIdentity.stripConsumptionAdvice` 清除「常温 / 放到 / 留到 / 当……早餐吃」等保质期、食用建议片段，`declaredMeal` 与 `GroupBuyTimeParser.parse` 共用；`resolveKeywords` 对旧词表中同时出现在 `stop` 的词不再保留在生效 `open` 中（停接优先，不把「截单」当开团词）。原始潮汕通知在纯本地 + 晚餐窗口下不再生成任何开团活动；已有误建活动不会自动删除，需手动清理。
    - 智能配置增强：`SourceSmartConfigService` 向模型补充当前 `triggerMode / triggerAtAll / 附件载体 / 发送人 / 触发词`，并在每条近期通知样本行首标注 `[命中当前触发]` 或 `[未命中当前触发（附件载体未勾选：小程序；发送人未勾选：xxx）]`；`CONFIG_PROMPT` 允许 `sourceSuggestion` 返回 `addTriggerAttachments`（仅 MINI_PROGRAM / LINK / IMAGE）与 `addTriggerSenders`，并约束普通图片 / 库存卡片不推荐、只推荐只发开团通知的发送人、不删除已有条件。`parseSourceSmartConfig` 本地校验载体须在样本出现、发送人须来自样本昵称前缀且该发送人无混杂非开团消息；`SourceSmartConfigPlan` 产出默认勾选的「新增附件载体 / 新增发送人」增量项，`SourceSmartConfigApplier` 与 `WatchSourceRepository.applySmartConfig` 持久化 `triggerAttachments / triggerSenders`，`SmartConfigSection` 增量分组标题覆盖 `attach:` / `sender:`。北理场景下模型会看到卡片的「未命中当前触发（附件载体未勾选：小程序）」并可在应用后自动补选小程序载体，保留原触发词 `跟团下单` 与其他配置。
    - 新增测试：`MealIdentity303Test#shelfLifeAdviceIsNotMealSessionEvidence`、`GroupBuyTimeParserTest#shelfLifeAdviceDoesNotCreateBreakfastSlot`、`KeywordResolutionTest#legacyStopWordCopiedIntoOpenOnlyCountsAsStop`、`ZeroBlockActivityCaptureTest#shelfLifeAdviceInInventoryNotice_doesNotCreateBreakfastActivity`、`SourceSmartConfigTest#unmatchedMiniProgramCardSuggestsAddingAttachmentCondition`。定向 78 项全部通过；SmartConfigUiTest + SourceSmartConfigTest 29 项通过；全量 `.\scripts\gradle.ps1 -Constrained`（`run-20261220-130027-751-64088.log`）2522 个唯一用例，首轮 2517 通过、1 项既有 UI flaky（`PantryScreenshotImportUiTest#pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches`）自动重试 x2 恢复、4 跳过、最终 0 失败；`:app:lintDebug` 与 `:verifyCampus` 通过；新 debug APK SHA-256 `91f66ae15f93aee7ded7799467510df8f15cef578dd2c6b5ccccb89d5f6a4d34`。
19. **智能配置附件载体真机复验（通过，含语义样本提示）**：第七轮用真实 DeepSeek 验证——只有单张语义模糊的 `[小程序] 进来看看吧` 卡片时返回成功但无建议（不硬推）；补齐「小程序卡片 + 后随 `明天午餐群接龙，跟团下单`」北理式配对样本后，弹出默认勾选的 `新增附件载体 · 增量追加 → 小程序`，确认应用后来源卡 `按条件 · 命中 11 词 · 附件 1 类 · 纯本地`，触发条件页 `小程序` 已勾选、`@所有人` 未勾选，原 11 个触发词与纯本地 / 按条件模式保留；测试后已清除本机 API Key。证据见 `notify-test-r6\poll3_9.xml`（勾选态）、`source_after_apply.xml`、`source_trigger.xml`、`model_key_cleared.xml` 与 `audit_entry.xml`（Token 7836 · 12-20 13:19 智能配置成功）。
20. **潮汕 12/19 晚「明天周日的下单链接」仍误成早餐场（已修复）**：原文结尾为「面包最近天冷常温保存可到周二早餐」，没有「吃」字；旧 `consumptionAdvice` 正则第二分支强制要求「吃」，导致保质期建议未被清洗，`declaredMeal` 仍命中 `BREAKFAST`，`GroupBuyTimeParser` 把「周二」解析为 12/22 并走 `singleMealSlot`，最终生成 12/22 早餐活动而不是 12/20 晚餐（备份中 `027a6c33-...` 即该错误产物）。修复：保留原「……某餐吃」匹配，同时允许无「吃」的保存建议在餐段词后直接到句末 / 标点（如「常温保存可到周二早餐」）时被清洗；真正的「常温面包早餐开团啦」仍保留早餐。新增 `MealIdentity303Test#shelfLifeAdviceIsNotMealSessionEvidence`（补无「吃」与早餐正例断言）与 `ZeroBlockActivityCaptureTest#sundayOrderLinkWithNoEatShelfLifeAdvice_createsSundayDinnerNotBreakfast`（12/19 23:25 CST 原文 + 仅晚餐窗口 → 12/20 `DINNER`，带截单 / 取餐）；定向 47 项通过（`run-20261220-141335-143-53280.log`）；全量 `.\scripts\gradle.ps1 -Constrained`（`run-20261220-141926-749-53784.log`）2529 个唯一用例，首轮 2523 通过、2 项既有 UI flaky 自动重试 x2 恢复、4 跳过、最终 0 失败；`:app:lintDebug` 与 `:verifyCampus` 通过；新 debug APK SHA-256 `6870972b44d75b0386adcdd648085b83817d646b9dd5487c40433bfb0512b2af`。

## 结论

前三轮修复均已完成自动化与真机验证：第一轮两个核心阻塞（绑定来源明确开团不自动成场、未来截单被倒计时 / 停接污染）、第二轮显式日期停接定位与「本团取消」短句分类、第三轮改绑后转场形态 / 同日重复活动与过期线上活动定位歧义均已修复；第四轮用本机环境变量中的 DeepSeek 密钥完成真实 AI 辅助解析与 AI 草稿转场验证（测试后已清除密钥）；第五轮在真实 DeepSeek 配置下完成智能增强 / AI 托管真机覆盖：智能增强逐来源同意、不命中零外发、命中调 AI 成功建场（`星期三接龙`）、显式日期归场歧义安全忽略（收口阶段已修复并补自动化，待真机复验）；AI 托管逐来源同意、无触发词闲聊仍调 AI 并 SKIP、有效接龙缺截单落待核实、停接走本地兜底落线索不误关，且审计 / Token / 脱敏均可见；收口阶段同时固定 AI 托管活动形态跟随绑定商家供给形态。第六轮用本机 DeepSeek 密钥完成 AI 智能配置真机端到端：发现并修复 53 条未限长通知导致的 30s 超时后，真实返回 3 个安全屏蔽词 + 1 条发团规律说明，用户确认后应用成功且开团 11 词不变，随后清除本机 API Key。随后按首发只接微信的口径收口通知健康卡：只记录 / 展示微信来源，旧版其他平台记录也隐藏，不再让其他 App 的无正文通知触发误报。当前自动化覆盖含智能配置、智能路由、视觉模式与订单 / 菜单识别、AI 每日推荐、AI 采购建议、商家运行画像 / AI 推测规则、审计与 Token、重试 / 降级等 24 条智能能力 user story（S-01 / S-02 / S-24 已真机通过，其余部分真机 / 自动化）。第七轮以真实 DeepSeek 复验智能配置附件载体：单张语义模糊卡片不带建议；北理式「卡片 + 后续群接龙文字」样本会得到默认勾选的 `新增附件载体 · 小程序`，应用后保留 11 个开团词 / 纯本地 / 按条件并持久化；测试后已清除本机 API Key，来源「测试01」保留 `附件 1 类`。收尾时备用机待核实捕获线索 0 条；活动共 10 场（含新增后标记跳过 2 场及此前 1 场）；忽略来源 0 条；API Key 已清除；来源「测试01」保留本轮应用的 3 个屏蔽词（屏蔽 30 词）与 1 条规律说明，仍为 `按条件 · 命中 11 词 · 附件 1 类 · 纯本地`；`com.campuseats` 与 `com.campuseats.qa1217` 已 force-stop。仍未真机覆盖未绑定来源（US-18）、线索原文截断 UX 观察，以及 AI 识图 / AI 每日推荐 / AI 采购建议 / 商家运行画像的真机端到端。

## 证据清单

证据目录：

- 第六轮（AI 智能配置真机，2026-12-20）：`C:\Users\renpe\AppData\Local\Doubao\User Data\Default\.doubao\agent_mode\workspace\.sessions\38461209128995074\agents\m_0cwrzrSpb50\notify-test-r5\`
  - 真机证据：`start.xml`、`merchants.xml`、`merchant-detail.xml`、`merchant-configured.xml`、`merchant-ready.xml`、`smart-before.png`、`smart-result.png`、`smart-result2.png`、`smart-wait.xml`、`smart-wait2.xml`、`smart-applied.png`、`model-key-cleared.png`、`cur.xml` / `cur.png`；L2CALL 修复前 `failed elapsedMs=30206 / 30172 SocketTimeoutException`，修复后 `status=200 elapsedMs=16826`
- 第七轮（智能配置附件载体真机复验，2026-12-20 13:18–13:35）：`C:\Users\renpe\AppData\Local\Doubao\User Data\Default\.doubao\agent_mode\workspace\.sessions\38461209128995074\agents\m_0cwrzrSpb50\notify-test-r6\`
  - 监听恢复 / 入库计数：`today_after_r7.xml`、`detail_r7_b.xml`（48 条）、`detail_after_pair.xml`（49 条）、`detail_after_effect.xml`（50 条）
  - 分析 / 审计：`audit_entry.xml`（13:19 智能配置成功 Token 7836）、`audit_top.xml`、`poll3_9.xml`（新增附件载体 · 小程序，checked=true）
  - 应用与持久化：`after_apply.xml`（已应用 1 项）、`source_after_apply.xml`（附件 1 类）、`source_trigger.xml`（纯本地识别 / 按条件触发 / 小程序 checked=true）
  - 收尾：`model_key_cleared.xml`（API Key 恢复占位）
  - 脚本 / 主机对照：`ui-helper.ps1`、`test-deepseek-smartconfig.ps1`
- 第五轮（智能增强 / AI 托管 / 智能能力）：`C:\Users\renpe\AppData\Local\Doubao\User Data\Default\.doubao\agent_mode\workspace\.sessions\38461209128995074\agents\m_0cwrzrSpb50\notify-test-r4\`
  - 配置 / 审计 / Key 清理：`ui-audit-before-enhanced2.xml`、`ui-audit-after-nonmatch.xml`、`ui-audit-after-enhanced-ok.xml`、`ui-audit-after-hosted-chat.xml`、`audit-hosted-chat.png`、`ui-audit-after-hosted-create.xml`、`audit-hosted-create.png`、`ui-model-before-clear.xml`、`ui-model-clear-key-find.xml`、`ui-clear-key-dialog.xml`、`ui-model-key-cleared.xml`
  - 智能增强：`enhanced-selected.png`、`consent-enhanced.png`、`enhanced-saved.png`、`ui-groupbuy-baseline.png`、`after-enhanced.png`、`after-enhanced-bottom2.png`、`ui-capture-logs-enhanced-fresh.xml`～`ui-capture-logs-enhanced-fresh4.xml`、`ui-capture-logs-after-enhanced-ok.xml`、`ui-capture-logs-after-enhanced-ok2.xml`、`ui-groupbuy-after-enhanced-ok.xml`、`ui-groupbuy-list-after-enhanced.xml`、`ui-groupbuy-after-wed.xml`、`ui-groupbuy-after-wed2.xml`、`ui-groupbuy-new-wed.xml`、`ui-groupbuy-new-wed2.xml`、`ui-find-new-wed-1.xml`、`ui-find-new-wed-2.xml`、`ui-after-wed-top.xml`
  - AI 托管：`ui-rule-dialog-hosted-start.xml`、`ui-rule-expanded-for-hosted.xml`、`ui-trigger-dialog-hosted.xml`、`hosted-selected.png`、`ui-hosted-selected.xml`、`ui-consent-hosted.xml`、`consent-hosted.png`、`ui-hosted-consent-cancel.xml`、`ui-hosted-selected2.xml`、`hosted-selected2.png`、`ui-consent-hosted2.xml`、`ui-hosted-saved.xml`、`ui-settings-hosted-start.xml`、`ui-settings-hosted-bottom2.xml`、`ui-settings-hosted-trouble2.xml`、`ui-settings-hosted-trouble3.xml`、`ui-capture-logs-after-hosted.xml`～`ui-capture-logs-after-hosted5.xml`、`capture-logs-hosted.png`、`ui-groupbuy-after-hosted-create.xml`、`ui-hosted-top-filters.xml`、`ui-hosted-top-filters2.xml`、`ui-hosted-pending-filter.xml`、`ui-hosted-pending-card.xml`、`ui-groupbuy-bottom-after-hosted.xml`
  - 停接 / 恢复 / 收尾：`ui-capture-logs-after-stop.xml`～`ui-capture-logs-after-stop4.xml`、`ui-rule-restore-start.xml`、`ui-trigger-restore-dialog.xml`、`ui-local-selected.xml`、`ui-restored-local.xml`、`ui-cleanup-start.xml`、`ui-cleanup-lead-actions.xml`、`ui-cleanup-lead-discarded.xml`、`ui-cleanup-pending.xml`、`ui-cleanup-after-skip-pending.xml`、`ui-cleanup-wed-5.xml`、`ui-cleanup-after-skip-wed.xml`、`ui-cleanup-final-top.xml`
- 第四轮（真实 AI）：`C:\Users\renpe\AppData\Local\Doubao\User Data\Default\.doubao\agent_mode\workspace\.sessions\38461209128995074\agents\m_0cwrzrSpb50\notify-test-r3\`
  - 配置：`ui-model-settings.xml`、`ui-model-deepseek.xml`、`ui-model-key-entered.xml`、`ui-model-saved.xml`、`ui-model-conn-result3.xml`、`ai-model-conn-success.png`、`ui-ai-key-cleared.xml`、`ui-ai-key-cleared2.xml`
  - AI-1：`ui-ai-lead.xml`、`ui-ai-assist-10s.xml`（瞬时失败）、`ui-ai-assist-retry.xml`、`ai-assist-success.png`、`ui-ai-assist-draft.xml`、`ai-assist-draft.png`
  - AI-2：`ui-ai2-top2.xml`、`ui-ai2-assist.xml`、`ai2-assist-success.png`、`ui-ai2-assist-btns.xml`、`ui-ai2-convert-dialog.xml`、`ui-ai2-converted.xml`、`ai2-converted.png`、`ui-ai2-timeline.xml`、`ai2-activity-before-skip.png`、`ai2-activity-skipped.png`、`ui-ai2-skipped.xml`
  - 清理：`ui-ai2-cleaned.xml`、`ui-ai2-final-top.xml`
- 第三轮：`C:\Users\renpe\AppData\Local\Doubao\User Data\Default\.doubao\agent_mode\workspace\.sessions\38461209128995074\agents\m_0cwrzrSpb50\notify-test-r3\`
  - 基线：`ui-start.xml`、`ui-groupbuy-start.xml`、`ui-groupbuy-activities-before.xml`、`ui-groupbuy-activities-before2.xml`
  - F1：`ui-after-f1-top.xml`、`ui-after-f1-mid.xml`、`ui-after-f1-activities1.xml`
  - F2：`ui-after-f2-top.xml`、`ui-f2-lead-card.xml`、`ui-f2-convert-dialog.xml`、`after-f2-convert.png`、`ui-after-f2-convert.xml`、`ui-after-f2-convert-list1.xml`
  - F3：`ui-after-f3-top.xml`、`ui-f3-lead.xml`、`ui-f3-convert-dialog.xml`、`after-f3-convert.png`、`ui-after-f3-convert.xml`、`ui-after-f3-list.xml`
  - C2 重放：`ui-c2-gb.xml`、`ui-c2-list1.xml`、`ui-c2-list2.xml`、`ui-c2-list3.xml`、`ui-c2-list4.xml`、`after-c2-replay-toast.png`、`ui-c2-replay.xml`、`ui-c2-top.xml`
  - 忽略来源：`ui-f4.xml`、`ui-f4-card.xml`、`ui-f4-card2.xml`、`after-f4-ignore-source.png`、`ui-f4-after-ignore.xml`、`ui-f5.xml`、`ui-settings.xml`、`ui-settings2.xml`、`ui-settings-ignored.xml`、`ui-settings-ignored2.xml`、`ui-settings-restored.xml`、`ui-f6-gb.xml`
  - 收尾清理：`ui-cleanup-leads.xml`、`ui-after-discard1.xml`、`ui-after-discard2.xml`
- 第二轮：`C:\Users\renpe\AppData\Local\Doubao\User Data\Default\.doubao\agent_mode\workspace\.sessions\38461209128995074\agents\m_0cwrzrSpb50\notify-test-r2\`
  - 修复复跑：`after-r1b-activity.xml`、`after-r3-timeline.xml`、`after-r3-scrolled.png`、`capture-log-*.xml`、`after-d1-log.xml`、`after-s1c-defocus.xml`、`after-s2-log.xml`
  - 扩展消息：`after-c0-a2-log.xml`、`after-c1-log.xml`、`after-c2-log.xml`、`after-replay-log6.xml`、`after-replay-r3-log.xml`
  - 手工操作：`ui-after-ai-assist.xml`、`ui-rebind-sheet2.xml`、`ui-after-rebind-test.xml`、`ui-rebind-back.xml`、`ui-convert-dialog.xml`、`ui-after-convert.xml`、`after-s1h.xml`、`ui-stop-picker.xml`、`ui-after-stop-pick-timeline.xml`、`ui-tl-history-closed.xml`、`ui-after-mute-group.xml`、`ui-restored-muted.xml`
  - 修复后真机复验：`ui-after-s1j-top.xml`、`ui-s1j-history.xml`、`ui-after-s1k.xml`、`ui-after-s1k-discard.xml`
- 第一轮：`C:\Users\renpe\AppData\Local\Doubao\User Data\Default\.doubao\agent_mode\workspace\.sessions\38461209128995074\agents\m_0cwrzrSpb50\notify-test\`