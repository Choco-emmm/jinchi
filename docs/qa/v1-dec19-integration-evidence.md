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
