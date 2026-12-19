# 今吃 v1.0.0 首发补充验收记录

2026-12-19，集成分支 codex/integrate-v1-dec18。依据[本轮反馈](v1-dec19-user-feedback.md)、[上一轮清单](v1-dec18-user-feedback.md)和 [#384](https://github.com/Choco-emmm/jinchi/issues/384)。以下通过项仅代表已经覆盖的 Debug 场景。首发总验收仍开放。

## 构建和环境

- 业务实现 ca932d5、3efe518，安装文件为 app/build/outputs/candidates/jinchi-3efe518-debug.apk。SHA-256 为 b237e98bd106ec036575d22c68d4953708bf87e17d0aed7adc9fbfbabae8d680，已比对 USB 备用机安装包。包名 cn.choconote.jinchi.debug，0.1.0 (1)，Android Debug 证书。保留现有版本与安装数据，未签发正式版本。
- HMA-AL00，Android 10，1080 × 2244。ReleaseFeedbackDeviceTest 使用临时 Room、DataStore、内存测试密钥、合成样本及外部服务替身。12/12 通过，另以同一随机测试库分别启动两次 instrumentation，偏好写入及跨进程回读各 1/1 通过。设备测试代码截至 c9735eb。没有使用个人库做合成数据测试。
- 设备上的消息回放从 ingestNotification 进入，验证解析到落库。没有从微信等真实消息渠道投递，不计为通知监听、后台保活或双机验收。未调用付费模型。原始备份、通知、密钥和设备标识不随报告提交。

## 集中回归

- df6ad7d，12:32 起，通过 scripts/gradle.ps1 执行 :app:assembleDebugAndroidTest verifyCampus :app:testDebugUnitTest --rerun :release-tools:test --rerun --continue。运行记录 run-20261219-123202-049-63444.log。应用共 2452 项，2447 首次通过，1 项重试通过，0 最终失败，4 项 ManualOrderAiSmokeTest 在线用例跳过。发行工具 22/22。lintDebug 为 0 错误、28 警告、11 提示。
- PantryScreenshotImportUiTest.pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches 全量首跑等待首张截图 OCR 行超时，自动重试通过。商家归档、来源与截图导入三个测试类定向 39/39 首次通过。原有两处囤货弹窗改为显式宽度后，全量未再出现测量循环引起的 OOM。保留截图用例时序波动风险。
- c9735eb 只追加实机离线 OCR 覆盖。12:38 增量 verifyCampus 与 :app:assembleDebugAndroidTest 通过，JVM 任务复用上次结果，记录 run-20261219-123804-513-47976.log。该批次与 3efe518 安装文件的 SHA-256 一致。设备测试包已与应用分开安装，测后移除独立测试包。
- 设备复现使用 adb devices -l 确认备用机，对每条设备命令显式给出 -s 参数。覆盖安装 debug 主包与独立 androidTest 包，使用 AndroidJUnitRunner 运行 com.campuseats.ReleaseFeedbackDeviceTest。传入 captureDeck=true 导出合成牌面。单独运行 promotionUndoEditRefreshAndDatabaseReopen 两次，传入同一新的 tasteRoundTrip UUID，第一次 verifyRestart=false，第二次 verifyRestart=true，读回后删除测试库。不得清空已有应用数据。

## 逐项结果

后续[备用机微信通知补验](v1-dec19-notification-device.md)已确认周末两场独立送达和带标记重放表现。下表保留最初测试边界，原样重投及停接取消仍待验证。

| 项目及关联工单 | 当前状态 | 实际证据和边界 |
| --- | --- | --- |
| 01 采购时效 · #360 #388 | 已修复并验证 | GroupBuyRepositoryTest、PurchaseAdviceServiceTest、ScheduledAdviceServiceTest、SourceStopClosureTest 覆盖明确截止、可靠规律、72 小时、生效中的预告、生成中跨截止、处置、续期与缓存。实机 71 小时可入选，满 72 小时退出，跳过项和总览本地失效，无伪造截止，模型替身共 1 次。校园团餐单独判断。仅采用可明确解析的人工规律，不推测模糊时间。 |
| 02 同店重复和独立场 · #386 #364 | 已修复可复现路径，待实机通知送达 | BoundSourceOpenCaptureTest、HostedActionEvidenceGuardTest、GroupBuyHostedActionsContextTest、GroupBuyRepositoryTest。实机服务入口重复投递单配送声明加两条含小数的商品行只存一场，周日、周六、再周日共两场。无完整原通知，不能认定真实案例只有这一种原因。 |
| 03 人工规律与隐私 · #362 | 已修复并验证 | SourceSmartConfigTest 与实机冲突响应。锁定例外随配置输入，私人备注不进入帮配。模型建议替换说明、降级、屏蔽例外时计划为空，应用层再次校验。 |
| 04 截单与取消 · #362 #386 | 已修复并验证消息语义，待实机通知送达 | SourceStopClosureTest、FalsePositiveUiTest、SourceSmartConfigTest。未来截单更新目标时间，不提前关。实机服务回放个人取消和私聊均未关团，午餐停接不伤晚餐，晚餐取消后明确重开，仍为两场。受保护信号不加入整条屏蔽。 |
| 05 固定偏好 · #384 | 已修复并验证 | TasteProfileAiZoneUiTest、TasteProfileDirtyCallbackUiTest。实机加入、撤销、再加入、直接编辑、重新提炼、第二连接读取及新进程重进页面均保留编辑值。改后加入及后续保存由 Compose 回归覆盖。 |
| 06 配置差异 · #362 | 已修复并验证 | SourceSmartConfigTest 覆盖跨日、周期及等价对照，实机相同窗口没有建议，仅改截止时只出现「午餐截单 10:00 → 10:30」。 |
| 07 换条件 · #393 #399 | 已修复并验证 | MealDeckTest、MealAiDeckTest、EatAndMealRecordUiTest 及实机。六候选首轮显示 1 / 5。展开不重发，切尝新重发，保留一个备选，清空旧排序，零模型请求。另按 #84 修正首页每日推荐默认关闭，开启才允许当天餐段自动请求。 |
| 08 上一张与比较 · #393 #394 #402 | 已修复并验证 | 实机约 320 dp 宽、1.4 倍字号、长理由，第二张顶部上一张可点，返回无额外请求。合并备选入口。[浅色](evidence/2026-12-19/deck-light.png)和[深色](evidence/2026-12-19/deck-dark.png)均为测试组件合成画面。 |
| 09 推荐理由 · #393 #394 | 已修复并验证替身路径 | MealAiDeckTest、DailyRecommendationHostIntegrationTest 与推荐解析回归。商家及场次匹配，歧义不套用 AI 文案，区分本地依据。历史可折叠。实机向牌组注入合成长理由并校对目标商家，没有验收线上模型质量。 |
| 10 更新画像 · #384 | 已修复并验证 | TasteProfileAiZoneUiTest、TasteProfileServiceTest。实机在延迟返回时显示正在分析、按钮禁用，只请求一次，完成后核查画像。失败、记录不足、未配置及无变化走自动化。 |
| 11 商家库返回 · #384 #381 | 已修复并验证 | SmartConfigUiTest 覆盖组合搜索、筛选、滚动后进详情再返回。实机合成样本保留关键词和筛选。另在安装包手动切含已归档，滚动后往返详情，筛选标记保留，两卡中心纵坐标 1077.5 与 1481.5 px 前后一致。 |
| 12 空间自动保存 · #391 | 已修复并验证 | SpaceInflightOverviewBarUiTest、PurchaseAdviceUiTest。实机输入 27 后立即切页，重进保留，非法 27x 不覆盖原值，备注离开保存。状态即时切换，取消独立保存按钮。 |
| 13 商家库智能配置 · #362 | 已修复并验证 | SmartConfigUiTest 及实机。两来源 4→5 条出现 1 家提示，点单店标记定位分析入口，返回忽略后提示消失。默认启动及整个引导零模型请求。未配置、已有规则和无效样本走自动化。新建入口移出卡片覆盖层。 |

## 旧数据和未结项

同批三条异常记录的可见时间来源为两条本地规则、一条估算。合成回放证实，单一配送星期下的商品数字可能被当成日期。解析层限制无独立证据的拆场，托管结果逐场校验。旧库只对同商家、同来源、同摘要、无场次键、同批且日期与单一履约星期冲突的行做保守只读投影。保留矛盾证据供核实，不删除或改写原记录、关联订单、人工修正或处置。缺少原始通知和模型请求，历史投递次数与实际触发路径仍未知。

- #389 实机点击截图识别进入系统 DocumentsUI，取消返回列表，手动入库直达清单并展示「老家寄的」。没有选择个人相册内容。单独与整套各一次通过 offlineReceiptPickerAndDuplicateProtection。选图及读取使用替身，Android Canvas 生成合成订单图，调用真实 ML Kit 中文 OCR。验证预填贝果、改名、追加不可读图保留草稿、追加重复和重进后重复提交均被拦截，最终只存 1 条。
- 已按验收证据关闭 #389、#390、#391、#395。#390、#391 实机同名批次搜索、跨列表、入库 10 消耗 3 校正为 8，重开原始数量与消耗不变。筛选后扣减至 0 再立即撤销，恢复 1 并清空耗尽时间。#395 使用外部跳转替身验证，未下单。
- #364、#386 仍需已授权测试群向备用机实际送达合成消息，核对通知接收、两独立场、重复转发、单条失败重试及提示计数。不将应用内部直接回放当成系统送达。
- #381、#398、#402 尚缺全入口深浅色、弹窗、权限、失败和后台恢复完整矩阵。#385 仍需系统分享等路径。#400 保留底层旧数据，按最新 ADR-0022 隐藏首发暂定及独立规划入口，旧版本升级、个人备份和提醒联动仍需正式候选复核。
- #382、#383 缺正式签名配置及正式同包候选。主力机迁入、旧版覆盖升级、双机通知、系统权限和完整离线验收未执行。没有改动主力机、发布、部署或推送。真实模型用量与费用未知。

## 12 月 19 日追加：首页「换条件」交互澄清（e1cdfdf）

- 针对反馈「首页的换条件有点让人不懂操作和意义」，把原先散落的选店倾向、来源、分组、店铺印象收进同一个「调整本餐条件」面板；入口位于「本餐条件」摘要右侧。摘要用完整文案列出全部生效条件，例如「均衡（常吃与尝新兼顾） · 全部来源 · 全部分组 · 全部印象」。面板内逐项解释：选店倾向只调整翻牌顺序、不排除商家；来源是发牌范围；面板顶部说明「只影响这一餐，不会改动长期饮食偏好。改动后按新条件重新发牌，已留的本餐备选会保留」。首屏不再默认展开条件；点已选中的条件不重发，实际修改后收起面板并按新条件开一轮。两轮无新备选的引导改为复用同一面板（「调整本餐条件」/「先不用」）；已配置 AI 时的一句话需求也收进面板，离线可只用上面的条件。
- 自动化：EatDecisionSectionUiTest、EatAndMealRecordUiTest、MealDeckTest 共 29/29 首次通过。全量 verifyCampus 记录 run-20261219-133512-608-35112.log：2458 项，2456 唯一用例，2450 首次通过、2 项重试通过、4 项跳过、0 失败；首跑波动的两项为 PantryScreenshotImportUiTest 与 TasteProfileAiZoneUiTest，自动重试通过。
- 实机：HMA-AL00 覆盖安装本次 debug 包（SHA-256 前 12 位 fb837cb92338，未清数据），`ReleaseFeedbackDeviceTest#narrowLargeTextDeckRetainsAlternativesAndClearsRankingOnFilterChange` 1/1 通过（展开不重发、选尝新后收起并重发且保留 1 个备选、清空旧 AI 排序），随后整套 `ReleaseFeedbackDeviceTest` 12/12 通过。测后已移除独立测试包，仅保留 debug 应用包。
- 实机截图与 UI 树：[收起状态](evidence/2026-12-19/conditions-closed.png)、[展开面板](evidence/2026-12-19/conditions-open.png)、[切到尝新后](evidence/2026-12-19/conditions-changed.png)，对应 ui-conditions-*.xml；设备输出见 device-deck-conditions-result.txt、device-release-feedback-full-e1cdfdf.txt。该机当前午餐无候选，只核对条件区交互；牌面重发由自动化、设备用例与替身覆盖。未打包新候选 APK。

## 12 月 19 日追加：翻牌与空态恢复原型创意视觉

- 针对反馈「我们卡片原来的创意设计呢，怎么变得这么平淡了」，核对 `conditions-changed.png`：该截图处于「当前餐次暂无可推荐的商家」空态，旧实现退化成白底细描边卡片；翻牌卡本身也把原型里的粗描边、亮橙描边按钮、黄底网格、紫绿叠层和橘饱大图缩成了 1dp 描边卡片与角落 72dp 小图。现按主仓 `prototypes/today`（`today.css` / `deck.png` / `lunch.png` / `roll.svg`）和 D1 橘饱设定恢复：
  - `Color.kt` 增加翻牌专用色：黄底封面 `#FFDA71`、奶白正面 `#FFF1CE`、薰衣草 `#CFC2FA` + 豆绿 `#BBDF8A` 背层、可可描边 `#33231C` 及对应深色色阶；所有颜色收进 `ui/theme`，通过 `ArchitectureGuardrailTest`。
  - `EatDecisionSection.kt`：`MerchantDeck` 改为 2dp 可可描边 + 3dp 硬边投影 + ±4.5° 旋转的紫/绿背层；未揭晓封面使用 22dp 网格黄底、`✦ JINCHI ✦` 印章、大号橘饱（`deck_roll`）和亮橙黑描边「点牌揭晓」按钮；揭晓卡正面为奶白底，108dp 居中原创品类插画（团餐或偶数 ID 用拉面碗，其余用橘饱）、居中商家名、标签与推荐理由，底部「换一家」纸白黑框 +「就吃它」亮橙黑框双按钮、「留备选」为描边药丸、「详情」居中；空态 `EatEmptyCard` 复用黄底网格 + 橘饱 + 亮橙黑描边主按钮；「本餐条件」摘要改为暖纸描边框，条件面板改用深可可选中态药丸。
- 自动化：定向 JVM 66/66 首次通过（EatDecisionSectionUiTest 6、EatAndMealRecordUiTest 12、MealDeckTest 11、HomeHierarchyUiTest、HomeBookableMealsUiTest、CampusEatsThemeTest、DeckVisualProofTest 2）。DeckVisualProofTest 新增封面与空态截图。全量 verifyCampus（run-20261219-153322-046-51388.log）：2458 项 / 2457 唯一用例 / 2452 首次通过 / 4 跳过 / 1 项唯一失败：PantryScreenshotImportUiTest OCR 等待超时（重试两次同样超时，属该文件既有已知波动）；单独重跑 PantryScreenshotImportUiTest 18/18 通过（run-20261219-153807-709-63368.log）。此前一次全量先暴露硬编码颜色护栏失败，移入 `Color.kt` 后 ArchitectureGuardrailTest 已通过。
- 视觉证据（Robolectric 合成）：[封面](evidence/2026-12-19/deck-creative-cover.png)、[揭晓正面](evidence/2026-12-19/deck-creative-front.png)、[深色正面](evidence/2026-12-19/deck-creative-dark.png)、[空态](evidence/2026-12-19/deck-creative-empty.png)。
- 实机：HMA-AL00 覆盖安装本次 debug 包（SHA-256 前 12 位 a7cd326ce012，未清数据），整套 `ReleaseFeedbackDeviceTest` 12/12 通过（含 `-e captureDeck true`，输出 device-release-feedback-visual-a7cd326ce012.txt），退出时已卸载测试包。实机大字号深浅色揭晓卡截图：[浅色](evidence/2026-12-19/device-deck-light-large-text.png)、[深色](evidence/2026-12-19/device-deck-dark-large-text.png)；重启应用后滑到首页当前餐次空态，确认实机已呈现黄底网格 + 橘饱 + 亮橙主按钮：[首页空态](evidence/2026-12-19/home-creative-restored.png)（对应 ui-home-creative.xml）。该机当前无午餐候选，未在首页实机翻到商家牌面，牌面由测试组件截图与设备用例覆盖。未打包正式候选 APK，未推送。

## 12 月 19 日追加：囤货入库「购入数量不能少于入库数量」修复（51d36cf）

- 针对截图反馈「芝麻庞多米 4 份 ¥25.00，商品总价模式，红字：第 1 条购入数量不能少于入库数量」：复核 `buildPantryImportDrafts` 的 `purchased < qty` 校验；弹窗切到「按商品总价填写」时会把原始购入数量固定为当时数量（1），之后用「＋ 增加」或改数量只更新 `quantityText`，`purchasedText` 仍为 1，于是无法提交；且「原始购入数量」原先只在折叠的「存放、日期和提醒设置」中显示，主表单既看不到也改不了。
- 修复：`PantryImportDraft.kt` 新增 `PantryImportRow.withQuantityText`，总价模式且新数量大于原购入数量时同步 `purchasedText`，数量减小时保留较大的原购入数量用于折算单价；弹窗数量输入、「− 减少」「＋ 增加」统一走该方法并清空旧错误。订单锁定口径或可编辑的「原始购入数量」移到价格字段正下方主表单直接可见（订单场景只读显示「订单购入数量：x 单位」）；原有校验与单条多件折算语义不变。
- 自动化：`PurchaseAllocationTest` 5/5（新增 4 份总价 2500 折算单价 625、缩回 2 份保留购入 4 份、单价模式不同步购入数量）；`PantryScreenshotImportUiTest` 新增回归用例（预填 1 份单价 25 元 → 切「按商品总价填写」→ 点 3 次「＋ 增加」到 4 份 → 购入数量直接可见为 4 → 确认无报错，保存 quantity=4 / paid=2500 / referencePrice=625）。全量 verifyCampus 记录 run-20261219-160037-515-68712.log：2459 唯一用例、2454 首次通过、1 项重试通过（既有 OCR 时序波动 pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches）、0 失败、4 项在线用例跳过；lintDebug 无报错。
- 实机：HMA-AL00 覆盖安装本次 debug 包（SHA-256 前 12 位 b6714be1b798，未清数据），`ReleaseFeedbackDeviceTest` 12/12 通过（device-release-feedback-site-b6714be1b798.txt），测后卸载测试包。囤货弹窗逐字段复现由上述 Compose 回归覆盖，本轮未在实机另走一遍截图识别/订单入库弹窗。

## 12 月 19 日追加：按官网视觉重塑首页翻牌、条件与空态（6629afd）

- 针对反馈「插画不要用以前的，用我们现在这套、官网的视觉（design/brand-review）」及「根据官网视觉把UI重塑一下」：弃用 7ef9da3 使用的旧原型 `deck_roll.webp` / `deck_bowl.webp` 与黄底网格 + 紫绿叠层方案，改用 `design/brand-review/round8.html`（与 `release/site` 同一套官网视觉）的插画与设计语言。
- 素材：`deck_hero.png` 为 round8 首屏官方插画（05.1 笑脸大碗 + 圆尾橘饱）；`deck_art_bowl.png` 取自 `release/site/assets/bowl.svg`；`deck_art_rice.png`、`deck_art_gyoza.png`、`deck_art_toast.png` 取自 round8 翻牌菜单内联 `<symbol>`（饭 / 饺子 / 吐司）。揭晓卡按店名关键词与供给形态稳定映射：面包烘焙→吐司、面汤粉→拉面、饺馄饨小笼包→饺子、校园团餐→饭，其余按商家 ID 稳定四选一。
- 视觉：`Color.kt` 换成官网色板（墨 `#291F16`、亮红 `#FF532E` / 深红 `#D93D1B`、纸 `#FFF9EB` / `#FFFCF5`、黄油 `#FFE4A8`、黄 `#FFCE47`、牛油果 `#D5EAA9`、蜜桃 `#FFDFCE`、细线 `#E5D6BF` 及深色适配）。`EatDecisionSection.kt`：翻牌正面为纸白卡 + 3dp 墨描边 + 硬偏移投影 + 红色虚线内框 + 红色「今日隐藏菜单」、黄油色块上的官网大碗与橘饱 + 绿色「开饭啦！」贴纸 + 亮红胶囊「点牌揭晓」，副文案改为官网「点击卡片或按钮揭晓下一顿」；揭晓卡为 `.flip-art` 式插画槽 + 深红来源/参考价行 + 加粗商家名 + 左对齐理由 + 黄油/牛油果/蜜桃贴纸标签；背层改为黄油/牛油果；「换一家」「就吃它」「留备选」「重新洗牌」统一为墨描边硬投影胶囊按钮；条件摘要、条件面板改为墨描边纸白卡 + 硬投影，选项药丸为墨描边、选中墨底纸字；「翻牌选店」改为黄底贴纸与进度，两轮无备选引导改为黄油贴纸卡；空态复用官网大碗橘饱、红色虚线内框与亮红主按钮。
- 自动化：定向 JVM `EatDecisionSectionUiTest`、`EatAndMealRecordUiTest`、`MealDeckTest`、`DeckVisualProofTest` 等全部通过；新牌面更高，`EatAndMealRecordUiTest#flipCard_switchesThroughTransitionAndFiresLightHapticOnEachFlip` 对翻页后的进度与商家名补了 `performScrollTo`。全量 verifyCampus 与 lintDebug 通过（run-20261219-160037-515-68712.log，ArchitectureGuardrailTest 通过）。
- 视觉证据（Robolectric 合成）：[封面](evidence/2026-12-19/deck-site-cover.png)、[揭晓正面](evidence/2026-12-19/deck-site-front.png)、[深色正面](evidence/2026-12-19/deck-site-dark.png)、[空态](evidence/2026-12-19/deck-site-empty.png)。实机 HMA-AL00（同一 b6714be1b798 debug 包）`ReleaseFeedbackDeviceTest` 12/12 通过并导出 1.4 倍大字号牌面：[浅色](evidence/2026-12-19/device-deck-site-light-b6714be1b798.png)、[深色](evidence/2026-12-19/device-deck-site-dark-b6714be1b798.png)；重启应用滑到首页当前餐次空态确认官网大碗橘饱、红色虚线框与亮红按钮已上机：[首页空态](evidence/2026-12-19/home-site-b6714be1b798.png)（对应 ui-home-site-b6714be1b798.xml）。此次只重塑首页选餐决策区（翻牌、条件面板、空态与引导卡），全局主题与其他页面仍沿用 P1 现烤吐司；未打包正式候选 APK，未推送。

## 12 月 19 日追加：修复硬投影圆角接缝与背层露边（阴影调整）

- 针对反馈「阴影怪怪的」：放大 `device-deck-site-light-b6714be1b798.png` 可见两处问题：① 卡片、条件摘要与按钮的圆角处，墨色硬投影与同色描边各自抗锯齿叠加，在投影里露出一条 1px 浅色细缝（虚线状，直边不明显）；② 背层旋转 ±3.2°、外移 ±5dp，右上角从主投影右侧探出一截绿/黄细条，再加上 7/8dp 投影 + 3dp 描边，右侧黑色带过厚，显得脏、重。
- 修复（`EatDecisionSection.kt`）：① 新增 `Modifier.deckSurface`，在同一个 `drawBehind` 里先画「卡片 ∪ 偏移卡片」的 `Path` 并集剪影（亮色下描边与投影同为墨色），再按边框宽度内缩填底色；投影与描边焊成一整块，圆角不再有浅色缝（深色下描边浅、投影深，仍分别绘制）。所有带投影的卡片、摘要、条件面板、引导卡、空态卡、胶囊按钮与贴纸统一走该表面。② 翻牌卡/空态卡硬投影由 7×8dp 收到 5×6dp（描边 3dp 不变，视觉仍是官网硬边偏移投影）；胶囊主按钮投影 3×4dp、纸白次按钮 2×3dp（对应官网 `.btn` / `.btn-paper`）。③ 背层改为左右各内缩 10dp、外移 ±2dp、上移 3dp、旋转 ±2°，只从顶边探出，不再在右侧投影外露出细色条。④ 去掉纯静态卡片的 `clip(shape)`（背景/描边本身已按形状绘制），仅保留可点击药丸的点击裁切。
- 自动化：定向 JVM `EatDecisionSectionUiTest`、`EatAndMealRecordUiTest`、`DeckVisualProofTest`、`ArchitectureGuardrailTest` 14/14 首次通过（run-20261219-163319-450-76652.log）；`DeckVisualProofTest` 合成图已刷新为本次形状（deck-site-cover/front/dark/empty.png）。
- 实机：HMA-AL00 覆盖安装本次 debug 包（SHA-256 前 12 位 48c67a7725ec，未清数据），整套 `ReleaseFeedbackDeviceTest` 12/12 通过（device-release-feedback-shadowfix.txt），测后卸载测试包。重新导出 1.4 倍大字号牌面并逐像素核对：卡片与按钮圆角投影内部像素均为连续 `#291F16`，浅色缝消失，背层不再露边：[浅色](evidence/2026-12-19/device-deck-site-shadowfix-light.png)、[深色](evidence/2026-12-19/device-deck-site-shadowfix-dark.png)。本轮仅调整首页选餐决策区阴影观感，未推送。

## 12 月 19 日追加：去阴影统一 Material3、首页概念收敛、品牌食物单图与开团线索修复

- 针对「阴影怪怪的」「不要阴影了，统一 UI 风格吧，我们这个版本先不要大改 UI」：撤回 6629afd / 93a6931 的官网粗野主义重描边、硬投影、贴纸与旋转背层，`Color.kt` 删除仅首页使用过的 Site* 官网 token，回到全局 P1 现烤吐司暖色 Material3。首页翻牌与条件区改为 0dp elevation、1dp `outlineVariant` 边框、18–24dp 圆角卡片与标准 Material3 按钮；保留翻牌动效和两层无阴影、无旋转的轻量叠放背层。
- 针对「首页规则和条件都是啥，有什么区别，翻牌和 AI 帮我选调哪个会影响哪个」：首页不再挂「规则」快捷入口，全局候选池规则只留在「我的 → 推荐候选池规则」；「本餐条件」只保留选店倾向、来源范围、分组、店铺印象，按钮改为「调整本餐条件 / 收起本餐条件」，摘要下写明「只影响下方翻牌选店；AI 帮我选按长期饮食偏好另给建议」，面板内说明只影响这一餐、不改长期饮食偏好、改动后重新发牌并保留已留备选；删掉首页与条件面板里的 AI 一句话输入和「让 AI 帮这餐排牌」入口，避免两套排序互相干扰；「AI 帮我选」标题下写明按长期偏好与自己的输入框推荐、不改翻牌也不受本餐条件影响。翻牌区标题为「翻牌选店 · 本地按本餐条件排序」。
- 针对「插画用我们现在这套 / 官网视觉 / 目录里不是有好多吗」「橘饱首发先不要出现，名字也不要」：从 `design/brand-review` 的 F1–F6 食物单图（`campus-art.js` / `after-class-art.js`）与 S1 六张选餐食物研究（`illustrations.js`）渲染 12 张透明底 PNG，按店名关键词与供给形态稳定映射：饭团、咖喱蛋包饭、奶油包、盐面包、抹茶、樱桃蛋糕卷、照烧饭、拉面、贝果、杯面、奶茶、麻辣烫；保留官网笑脸大碗仅用于封面与空态中心。删除旧 `deck_hero.png`（橘饱）和前一轮错配的官网照片贴纸素材；`LocalHelpEntry` 的橘饱帮助改为今吃帮助，`app/src` 已检索不到「橘饱」。
- 针对「明明识别到了场次，但点击转开团活动场次信息就会消失」「点改绑商家后会立即生成活动」「生成的活动也是待核实」：
  1. 同消息里同用餐日、同餐段且时刻互补的重复候选（如「12/20 午餐」与「12/20 午餐 取餐 11:50」）原先未归并，线索卡显示 2 个候选场次，转化弹窗默认只勾到无时刻的一条。新增 `normalizeLeadSlots` 在写入、读取与转化时归并互补场次，时刻冲突、不同餐段或不同日期仍分开；线索卡单场显示「已识别 1 个场次」；转化弹窗先合并本地识别与 AI 草稿场次（草稿只补字段不覆盖取餐时间），新增「已识别场次：…」摘要和逐行场次摘要与取餐时间输入，场次信息不再看似消失。
  2. 「改绑商家」原先无论是否已绑定都调 `onConvertLead`。新增 `CaptureLeadRepository.rebindMerchant`，只更新商家归属并清匹配档位，不创建活动、不改待核实状态；绑定弹窗在已有商家时只走 `onRebindLead` 并提示「已改绑商家，未生成开团活动」，未绑定线索仍保留 AC6 的「绑定并转活动」。
  3. 转化仅识别到取餐时间时截单为估算且开团为 null，被 `ActivityStageRules` 判为待核实。转化时与「确认无误」同口径把确认时刻补为开订时刻（不改 `ActivityStageRules` 规则），仅改商家的单场取餐线索生成后直接进入可订。
- 自动化：新增 `normalizeLeadSlots` 归并/冲突/跨餐段、同消息重复候选经 `createLead` 归并后转化可订、仅取餐时间转化可订、`rebindMerchant` 只改归属不建活动、单场线索弹窗显示已识别场次摘要、已绑定线索改绑不触发转化等回归。全量 `verifyCampus` 记录 run-20261219-171923-393-55324.log：2465 项，2461 首次通过，0 重试，4 项在线用例跳过，0 失败；`:app:lintDebug` 通过。
- 实机：HMA-AL00（Android 10，USB 备用机 66J0218B29010907）覆盖安装最终 debug 包（SHA-256 0db43644aeb388983da27b51740abd1996fae25b6b184ae88a31a046981f83df，未清数据），`ReleaseFeedbackDeviceTest` 13/13 通过（含新增 `leadDuplicateSlotsMergeThenRebindAndConvertStaysBookable`：重复场次归并 → 线索卡与转化弹窗保留 11:50 取餐时间 → 改绑后不生成活动且仍待核实 → 再转化生成唯一可订活动），测后卸载独立测试包。该机现有数据待核实线索为 0 条，实机截图覆盖首页与开团页正常态，线索缺陷端到端由上述设备用例与 JVM/Compose 回归覆盖。
- 视觉证据：Robolectric 合成[封面](evidence/2026-12-19/deck-final-cover.png)、[正面](evidence/2026-12-19/deck-final-front.png)、[深色](evidence/2026-12-19/deck-final-dark.png)、[空态](evidence/2026-12-19/deck-final-empty.png)；实机 1.4 倍大字号[浅色](evidence/2026-12-19/device-deck-final-light-0db43644.png)、[深色](evidence/2026-12-19/device-deck-final-dark-0db43644.png)，以及[首页](evidence/2026-12-19/home-final-0db43644.png)、[开团·囤货](evidence/2026-12-19/groupbuy-final-0db43644.png)。未打包正式候选 APK，未推送。

## 12 月 19 日追加：囤货现货进入翻牌与 AI 帮我选候选

- 针对反馈「AI 帮我选根本没办法选囤货吧，翻牌也是」：此前「推荐候选池规则 → 家里囤货现货」只把囤货写进 AI Prompt 的补充上下文，Prompt 又要求不挤占主推位，AI 返回短码与翻牌候选都只校验商家 ID，囤货无法成为推荐结果。现在开关开启且目标为今天时，现货批次会以 `pantry:` 合成候选进入翻牌（`RecommendationService`）与 AI 帮我选（`DailyRecommendationService`）。
- 推荐链路：新增 `recommend/PantryCandidate.kt` 统一收拢合成画像、临期优先评分、本地理由与 `Recommendation` / `RecalledCandidate` / `RecommendedMerchant` 映射；`CandidateBucket.PANTRY` 归入贴合当下槽位。Prompt 单独列 `P1..P6` 候选表并允许返回 `P` 码；解析器正则兼容 `[MP]` 短码，回写结果带 `pantryItem` 并通过 `pantry:` ID 参与备选比较；上次 AI 推荐快照持久化 `pantryItemId` / 来源并在回读时按当前现货恢复，已吃完则自动丢弃。离线兜底与本地翻牌（`localFlip`）同样可给出囤货卡；规则关闭、目标不是今天或选了店铺印象 / 分组时仍严格排除。
- 交互：翻牌与 AI 帮我选卡片新增囤货样式（品牌食物插画、囤货现货徽标、余量 / 存放 / 临期 / 参考价、理由），「本餐条件 → 来源范围」在存在囤货候选时出现「只看囤货」；「就吃它 / 吃掉一份」先弹确认框说明扣减份数与是否带出记一笔草稿，确认后扣减 1 份，商家来源自动打开记餐预填，私人来源提示已吃掉一份；囤货卡可「留备选」，比较弹窗与移除 / 过期回看均识别 `pantry:` 键。`RecommendationPoolRulesSheet` 文案同步为「把当前有现货的囤货条目放进翻牌与 AI 帮我选的候选」；ADR-0010 补修订说明。
- 自动化：新增翻牌开关 / 无商家 / 非今天与筛选排除、AI 可返回 `P1` 选中囤货、AI 备选比较只给囤货选项、本地兜底含囤货、AI 回看快照持久化与吃完丢弃、翻牌与 AI 卡片「吃掉一份」确认 UI 等回归。全量 `verifyCampus` 记录 run-20261219-175359-509-40540.log：2476 项 / 2475 唯一用例，2470 首次通过，1 项重试通过（既有 `PantryScreenshotImportUiTest#pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches` 时序波动），0 失败，4 项在线用例跳过；`:app:lintDebug` 通过。
- 实机：HMA-AL00（Android 10，备用机 66J0218B29010907）覆盖安装本次 debug 包（SHA-256 047f41f18727ed22c049a728152c78e2cc587f2653d4924802a22a5594d27777，未清数据），运行新增设备用例 `pantryStockEntersFlipDeckAndCanBeEatenAfterConfirmation` 1/1 通过：开启规则后真实 `RecommendationService` 产出囤货翻牌 → 揭晓 → 确认吃掉一份 → Room 余量 2→1 且未耗尽；测后卸载独立测试包。实机截图：[囤货翻牌](evidence/2026-12-19/pantry-flip-final.png)。未打包正式候选 APK，未推送。

## 12 月 19 日追加：备选比较说明无菜单依据、AI 比较读取场次与菜单、商家轻量本期菜单

- 针对追问「外卖没有菜单的话备选比较怎么比？菜单怎么来，本地和 AI 都能提取吗？」：补齐三处缺口，不改首页主视觉与交互骨架。
- 备选比较弹窗（`MealAlternativeComparisonDialog`）：菜单优先级为团购场次 `summary` > 商家轻量 `menuText`；有菜单直接显示「本期菜单：…」。无菜单时不再堆叠「取餐地点：暂无 / 取餐时间：暂无 / 截单：不适用 / 本期价格：未提供」，改为一眼可懂的「暂无菜单，按店铺印象、历史实付和吃过记录比较」，并删掉写死的「本期价格：未提供」。有场次时保留取餐地点 / 取餐时间 / 截单。
- AI 备选比较（`MealAiOption` / `MealCompareContext` / `DailyRecommendationService` / `RecommendationPromptBuilder`）：把当前备选的场次菜单摘要、取餐地点、取餐时间、截单时间送入候选池表格，并附商家 `menuText` 兜底；系统提示明确候选无菜单时只按商家印象、历史实付、吃过记录与备注做店铺层面比较，不得臆测菜品或价格；理由菜品来源允许候选菜单，避免与无菜单护栏冲突。普通「AI 帮我选」也会带今日可订场次的摘要与取餐截单信息。
- 商家轻量「本期菜单」（Room 41→42 迁移新增可空 `menuText`，全量备份携带、同校模板仍剥离；旧库为空）：`MerchantEditorScreen` 新增手动粘贴 / 编辑的多行输入与「截图识别菜单」按钮；`MenuRecognitionService` 复用识图三档策略，AI 档从菜单截图提取「菜名 ¥价格」行，离线 / 自动档 AI 失败只回退本地 OCR 文本并明确提示可手动整理，不做本地菜名价格规则解析；`MerchantDetailScreen` 展示「本期菜单」卡片。捕获链路更新其他字段时省略 `menuText` 保留原菜单，编辑页清空传空串可清除。
- 自动化：新增 `MenuRecognitionServiceTest`（AI 直传清洗、自动档限流回退本地 OCR、仅本地不调 AI、仅 AI 未配置禁用）、`DailyRecommendationServiceTest.flipComparePromptCarriesSessionMenuPickupCutoffAndMerchantMenuFallback`、备选比较无菜单提示与有商家菜单展示 Compose 回归、商家菜单粘贴保存 UI 测试、仓储保留/清空测试、Room 41→42 迁移测试、全量备份往返菜单测试。全量 `verifyCampus` 记录 run-20261219-182847-749-44208.log：2484 项 / 2483 唯一用例，2478 首次通过，1 项重试通过（既有 `TasteProfileAiZoneUiTest#promoteMovesAiTagIntoLockedLikes` 波动），0 失败，4 项在线用例跳过；`:app:lintDebug` 通过。补充备份往返定向 `BackupServiceTest` 99/99 通过。
- 实机：HMA-AL00（Android 10，备用机 66J0218B29010907）覆盖安装本次 debug 包（SHA-256 ec6c7ea99454f859ee4d84a0c6b9fcacb4091f3067bf0309242b697cda0761a8，未清数据），整套 `ReleaseFeedbackDeviceTest` 14/14 通过，测后卸载独立测试包；本轮未新增实机截图。未打包正式候选 APK，未推送。

## 12 月 19 日追加：修复编辑现货无法清除生产日期与到期日

- 针对反馈「在编辑现货页面不能清除生产或过期日期吗？」：`PantryDateButton` 只有在传入 `clearTag` 时才渲染「清除」按钮，编辑现货弹窗调用时漏传了 `clearTag`，虽然 `onClear` 已接好，界面上却没有入口。补齐 `pantry_produced_clear` / `pantry_expires_clear`，编辑页现在可以分别清除生产日期和到期日并保存为空；截图识别导入页原有清除入口不变。
- 自动化：`PantryEndToEndUiTest` 新增 `editPantry_clearsProducedAndExpiryDates`，真实打开编辑现货 → 分别点两处清除 → 按钮回退占位文案 → 保存后 Room 两个日期字段均为 null 且数量不变；该测试类 8/8 通过。全量 `verifyCampus` 记录 run-20261219-184148-306-76536.log：2484 唯一用例，2479 首次通过，1 项重试通过（既有 `PantryScreenshotImportUiTest` 时序波动），0 失败，4 项在线用例跳过；`:app:lintDebug` 通过。

## 12 月 19 日追加：讲清囤货截图重复提示、入库数量与购买总份数、编辑现货只读历史

- 针对「截图已在清单中是什么意思」「按商品总价的数量和原始购入数量是什么意思，为什么编辑现货没法改变」：
  1. 截图重复：弹窗内再次选到同一张截图不再用红色报错，改为中性说明「这张截图已经识别过，下方清单就是上次识别结果，没有重复添加商品」；确认入库时仓库层 `ScreenshotAlreadyImported` 拦截改为可行动提示「这张截图里的商品已经入过库，没有重复添加；可在现货列表编辑，或删除原批次后再重新入库」。
  2. 入库表单字段改为直白口径：`数量` → `入库数量`；`原始购入数量` → `购买总份数`，并就地补充「整单买了多少份；全入库时与入库数量相同，只入库一部分时按整单份数算单价」；订单锁定时仍只读显示订单购入数量与用途。校验文案同步为「入库数量需大于 0」「购买总份数不能少于入库数量」。
  3. 编辑现货：如实展示只读历史 `购买总份数 X（整单买入份数，用于折算单价；历史记录只读）`，说明这里只校正当前剩余数量、日期、存放和参考单价，原入库量、购买总份数、历史消耗和用餐记录不会被改写（保留原「原入库 N · 已消耗 M」标题，不开放购买历史改账）。
- 自动化：更新 `PantryScreenshotImportUiTest` 重复截图提示与购买总份数说明断言；`PantryEndToEndUiTest` 编辑现货新增购买总份数只读与说明断言。全量 `verifyCampus` 记录 run-20261219-185649-881-13204.log：2484 唯一用例，2479 首次通过，1 项重试通过（既有 `TasteProfileAiZoneUiTest#promoteMovesAiTagIntoLockedLikes` 波动），0 失败，4 项在线用例跳过；`:app:lintDebug` 通过。收尾单行清理后重编并复跑 `PantryScreenshotImportUiTest` 19/19（既有 OCR 时序用例重试通过）。
- 实机：HMA-AL00（Android 10，备用机 66J0218B29010907）覆盖安装本次 debug 包（SHA-256 38743738a54ad27bedcd4b8c09a43bb429c226384aeeffe96247edb00b46cd3c，未清数据），`ReleaseFeedbackDeviceTest` 14/14 通过（重复截图断言同步为新文案），测后卸载独立测试包。未推送。

## 12 月 19 日追加：编辑现货支持修正购买总份数，并补删除现货入口

- 针对追问「那用户要是想要编辑购买总份数呢？你又不给我删除现货，又不给我重新识别图片录入」：上一条把购买总份数做成只读并把删除当兜底，但界面上确实没有删除入口，这个闭环不成立。现在：
  1. 编辑现货新增可编辑「购买总份数」输入框（预填原值，`pantry_purchased_quantity_input`），并说明「整单买入份数，用于折算单价；可修正，原入库量与已消耗记录不变」。校验要求填写时为正整数且不少于原入库量，超界提示「购买总份数需大于 0」/「购买总份数不能少于原入库量」；`PantryRepository.editStock` 同口径兜底校验，`PantryItemEntity.fromDraft` 仅在草稿提供新值时更新 `purchasedQuantity`，仍保留 `initialStockQuantity`、`consumedQuantity`、`allocatedPaidCents` 历史。
  2. 编辑现货底部新增「删除这批现货」→ 二次确认「确认删除 / 取消」；确认后调用 `PantryRepository.delete` 移除该批现货（未清跟团订单记录，关联订单的提示已写明），关闭编辑框并提示「已删除…」。删除会移除该批 `sourceScreenshotHash`，因此同一张截图可重新识别入库。
- 自动化：新增 `PantryEndToEndUiTest#editPantry_updatesPurchasedQuantityKeepsHistoryAndRejectsBelowInitialStock`（界面改份数 4→6 持久化，初始入库 2/已消耗 1/实付 900 分保留，输 1 被拦截）、`#editPantry_deleteRequiresConfirmationAndRemovesStock`（二次确认后删除并刷新当前现货 0）；`PantryRepositoryTest#editStock_updatesPurchasedQuantityButKeepsInitialStockAndConsumptionHistory`、`PantryScreenshotImportRepositoryTest#deletingImportedBatchAllowsReimportingSameScreenshot`；`OrderPantryImportRepositoryTest` 断言编辑可更新购买总份数。定向 141 项全部通过；全量 `verifyCampus` 记录 run-20261219-191526-162-43932.log：2488 唯一用例，2482 首次通过，2 项重试通过（既有 `PantryScreenshotImportUiTest` OCR 时序与 `TasteProfileAiZoneUiTest` 波动），0 失败，4 项在线用例跳过；`:app:lintDebug` 通过。
- 实机：HMA-AL00（Android 10，备用机 66J0218B29010907）覆盖安装本次 debug 包（SHA-256 1babf6859ab3f4938b8693b858f275935133116bfbd89d63fb7825c2a2f36f5c，未清数据），`ReleaseFeedbackDeviceTest` 14/14 通过，测后卸载独立测试包。未推送。

## 12 月 19 日追加：翻牌规则入口常驻标题行，翻完操作区分层

- 针对「翻完一轮后的操作区」「『i』规则入口」两项体验调整：
  1. 翻牌区标题行「翻牌选店 · 本地按本餐条件排序」移到牌面之外、封面 / 揭晓 / 翻完三态常驻，右侧新增 44dp 触控的「i」图标（`contentDescription = "翻牌规则"`、`eat_deck_rules_button`）；进度 `1 / 5` 移到同一标题行右侧。点击弹出底部 `ModalBottomSheet`（`DeckRulesSheet.kt`），5 条短句说明加权随机、每轮最多 5 张且首张仅最高分 20 分以内抽取、跨轮优先未翻过、重新洗牌不影响已留备选和本餐条件、翻牌不调用 AI/不联网且独立于「AI 帮我选」，可下滑或点遮罩关闭。首屏不再出现规则段落。
  2. 翻完一轮后主动作改为实心 `Button`「再翻一组」，下方小字「优先翻本餐还没看过的」；「重新洗牌」降级为小号 `TextButton`，仅在 `unseen` 为空（本餐候选全部翻过）时显示，`unseen` 还有剩余时不出现。`startNextRound()` 保留 `seen` 只清空当前轮历史与游标，`reset()` 保留已留备选与本餐条件。
- 自动化：`EatDecisionSectionUiTest` 新增 `deckHeaderRulesIconOpensLocalFlipRulesSheet`（断言封面态规则图标可见、触控 bounds ≥ 44dp、点击后 Sheet 与 5 条规则文案存在、第 4/5 条关键口径）与 `finishedRoundShowsPrimaryNextRoundAndHidesShuffleWhileUnseenRemain`（6 店翻完第 1 轮、`unseen` 剩 1 家时只显示「再翻一组」与提示、不显示「重新洗牌」，规则入口三态常驻）；同步更新 `EatAndMealRecordUiTest` 翻完断言。定向 JVM 22/22 首次通过（run-20261219-192831-373-74576.log）；全量 `verifyCampus` 记录 run-20261219-192957-994-59704.log：2490 唯一用例，2485 首次通过，1 项重试通过（既有 `PantryScreenshotImportUiTest` OCR 时序波动），0 失败，4 项在线跳过；`:app:lintDebug` 通过。
- 实机：HMA-AL00（Android 10，备用机 66J0218B29010907）覆盖安装本次 debug 包（SHA-256 901a76b16f8d7a4e7f5d24aed93b41d2d133dc08b03cbe103a74e487efb18cc7，未清数据），`ReleaseFeedbackDeviceTest` 14/14 通过，测后卸载独立测试包。未推送。

## 12 月 19 日追加：编辑现货参考价折算、消耗后撤回 / 记一笔弹窗、记一餐识别入口前置、全局与临时规则入口说明

- **编辑现货参考价**：直接改「参考单价」原本能保存；本轮补齐更常见的困惑——改「购买总份数」后参考单价停在旧值。`PantryEditorDialog` 现在在未手动改过参考单价时，随购买总份数实时按 `实付已分摊总额 ÷ 购买总份数` 四舍五入重算参考单价，并提示「改购买总份数会自动重算，也可手动改」；手动改过参考单价后不再覆盖。仓储层 `PantryRepository.editStock` 同口径兜底：份数变化且草稿单价仍等于原单价、存在 `allocatedPaidCents` 时重算；`PurchaseAllocation` 抽出 `roundedUnitPriceCents` 与分摊公式共用。新增 `OrderPantryImportRepositoryTest` 两条（自动重算 225→150、手动 300 保留）并扩展 `PantryEndToEndUiTest#editPantry_updatesPurchasedQuantityKeepsHistoryAndRejectsBelowInitialStock`（改份数 4→6 后卡片显示参考价 ¥1.50，再手动改 3.50 保存后卡片显示 ¥3.50）。
- **消耗后弹窗**：新增共用 `PantryConsumeResultDialog`（`pantry_consume_notice`，标题「已消耗 1 份…」、剩余/吃完说明，按钮「记一笔」「撤回」「关闭」），替换囤货页原先 4 秒自动消失的底部轻提示，并接入商家详情内嵌现货区、首页翻牌 / AI 帮我选「吃掉一份」：三个入口消耗后都会弹出，撤回走快照恢复；「记一笔」私人来源也支持，改走未归属餐草稿并预填 `sourceLabel`/参考价，不再提示「暂不能记一笔」。`PantryEatConfirmDialog` 文案改为「扣减后随后可撤回或记一笔」；`PantryMerchantSectionHost` 改用可等待消耗/撤回回调。测试覆盖：`PantryEndToEndUiTest` 原有撤销/商家记一笔、新增私人来源未归属记一笔、商家详情消耗撤回、首页翻牌消耗弹窗撤回；设备用例 `immediatePantryUndoRestoresSyntheticStock` 通过。
- **记一餐识别入口**：`MealRecordEditorScreen` 将「选截屏 / 拍小票识别」从表单底部移到顶部第一块 `meal_capture_card`（「先识别，省得手填」+ 按钮 + 识别会预填仍可手改说明；禁用档与去设置入口一并前置），不再需要滚完表单才看到。`MealRecordEditorCaptureEntryUiTest` 改为首屏无滚动即断言可见。
- **截图指纹与多商品批次（回答）**：同一张截图导入的每个商品行都携带同一个 `sourceScreenshotHash`，重复校验扫描所有现存行（含历史批次）。因此多商品批次只删其中一件时，其余行仍保留指纹，同一张截图仍按重复拦截，避免把剩余商品再录一遍；只有这张截图对应的全部商品都删除后指纹才消失，才允许重新识别。新增 `PantryScreenshotImportRepositoryTest#deletingOneItemOfMultiItemScreenshotStillBlocksReimportUntilAllItemsDeleted` 固化该行为；同步把导入重复报错与删除确认文案改为「这张截图对应的全部批次删除后再重新识别」。
- **推荐候选池规则 vs 本餐条件（回答 + 入口收敛）**：两者作用域不同所以存放位置不同——「推荐候选池规则」是全局长期设置（哪些供给来源进入翻牌与 AI 候选、校园团餐取餐窗口），放「我的」；「本餐条件」只影响这一餐的本地翻牌（选店倾向 / 来源范围 / 分组 / 印象），放首页决策区。为避免用户找不到，本餐条件面板新增「全局长效规则：推荐候选池规则（来源开关 / 团餐取餐窗口）」按钮（`meal_open_pool_rules`），点击收起本餐面板并直达同一全局规则弹层；面板和「我的」卡片文案都明确标注全局长期 vs 本餐临时。`EatDecisionSectionUiTest#conditionsPanelLinksToGlobalPoolRulesAndClosesPanel` 与 `PantryEndToEndUiTest#mealConditionsPanel_opensGlobalPoolRulesSheetEndToEnd` 覆盖入口与真实弹层打开。
- 自动化：全量 `verifyCampus` 记录 run-20261219-195626-334-76032.log：2496 唯一用例，2491 首次通过，1 项既有 `PantryScreenshotImportUiTest` OCR 时序波动重试通过，0 失败，4 项在线跳过；`:app:lintDebug` 通过。全量后新增的端到端测试 `mealConditionsPanel_opensGlobalPoolRulesSheetEndToEnd` 已单独通过（run-20261219-200049-340-72060.log），其余本轮定向测试 `PantryEndToEndUiTest` 12/12、`PantryScreenshotImportUiTest` 19/19 均通过。
- 实机：HMA-AL00（Android 10，备用机 66J0218B29010907）覆盖安装本次 debug 包（SHA-256 1f01aced9244d32c2a0e77bdff9777bb586cba78e99f601ed7668295070ae611，未清数据），`ReleaseFeedbackDeviceTest` 14/14 通过，测后卸载独立测试包。未推送。
