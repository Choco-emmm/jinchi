# A06 · AI 帮我选（面板）QA 记录

- 票号：#483（父规格 #475 第一阶段 · 画面 02）
- 工作树：`D:\coding\campus-eats-worktrees\s475-483`，分支 `codex/s475-483`
- 对照原型：`prototype-layout-150/design/jinchi-prototype.html` 的 `sheet('AI 帮我选 · '+meal, …)`、`suggestMeal()` 与 `prototype-brand.css`

## 1. 概览

把翻牌卡底部「AI 帮我选」按钮从「滚动定位到页面下方既有 AI 推荐区」改为「直接弹出底部面板」。面板展示目标餐次、可留空的单次要求、饮食偏好入口与推荐操作；结果保留来源、理由、再推荐、历史与备选路径。面板主体复用既有 `DailyRecommendationSection` / `DailyRecommendationHost` / `DefaultHomeSlots` 能力与模型配置、授权逻辑，不另写模型调用，也不伪造结果。

## 2. 入口变更（原入口 → 新入口）

| 项 | A05（旧） | A06（新） |
| --- | --- | --- |
| 触发位置 | 翻牌卡底「AI 帮我选」按钮（`eat_ask_ai_button`） | 同一按钮，布局不变 |
| 行为 | 滚动 bringIntoView 到页面下方 AI 推荐区（`daily_recommendation_anchor`），只唤起位置 | 直接打开底部面板 `ai_choose_sheet`（`ModalBottomSheet`），标题 `AI 帮我选 · <目标餐次>` |
| 页面下方常驻区 | 翻牌卡下方常驻 `DailyRecommendationSection` | 不再常驻；AI 推荐统一由卡底面板承载。宿主协作者仍在应用启动时挂载，提前生成策略不变 |
| 三按钮布局 | 换一个 / AI 帮我选 / 就吃这个 | 保持不变；窄屏 / 大字下沿用既有堆叠或分行布局 |

## 3. 面板内容与条件

复用 `DailyRecommendationSection`，面板内包含：

- **饮食偏好入口**：`eat_profile_shortcut`（跳转口味画像）；生效中临时状态 chips 展示。
- **单次要求**：`eat_oneshot_input`，可留空；提交 `eat_oneshot_submit`。留空提交不携带本餐备注，不触发本地翻牌。
- **历史召回**：`eat_last_ai_toggle` / `eat_last_ai_block`（需求 `eat_last_ai_demand`、时间 `eat_last_ai_time`、卡片 `eat_last_ai_card`），展示上次需求与生成时间。
- **推荐结果**：`eat_ai_card`，含来源徽章（稳妥复购等）与理由；卡片点击进入商家详情（备选路径之一）。
- **再推荐 / 换一批**：已配置时 `eat_ai_request_button`（让 AI 重新推荐）；未配置或兜底时 `eat_local_flip_button`（换一批本地）。
- **未配置入口**：`eat_ai_settings_entry`，跳转 BYOK 配置页；兜底提示说明当前为本地离线推荐。

## 4. 业务边界（保护条款）

- 打开面板、本地翻牌都**不额外发起模型请求**；只有用户主动提交才沿用当前授权与模型配置。
- 既有提前生成（`autoDailyRecommendation`）与定时任务策略不变；`rememberDailyRecommendationHost` 的挂载位置与装配逻辑未改。
- 未配置时给出配置入口说明；AI 失败可回本地翻牌兜底，面板不卡死、不伪造在线结果。
- 本餐条件只作用于翻牌选店，不反向写入 AI 推荐上下文；全局候选池规则仍在「我的 → 推荐候选池规则」。

## 5. 测试证据

### 5.1 单元 / 组合测试

- `DailyRecommendationSectionUiTest`（18 用例）：空输入提交（不携带需求、不触发本地翻牌）、请求中按钮禁用、成功结果徽章与理由、失败兜底提示、未配置本地翻牌、历史召回可达、偏好入口可达、再推荐与单次需求互不干扰、推荐卡片点击进入商家详情、未配置配置入口可达且不调模型。
- `DailyRecommendationHostIntegrationTest`（6 用例）：
  - 离线翻牌回退 / 比较只走当前会话，不调 L2；
  - 从翻牌卡打开面板不产生额外 L2 请求（宿主层校验）。
- `AiChooseSheetVisualProofTest`（2 用例）：浅色/深色、窄屏/大字面板原生绘制。
- `EatDecisionSectionUiTest`（13 用例）：决策卡三按钮（换一个、AI 帮我选、就吃这个）同行布局与点击顺序；点 AI 帮我选不触发翻牌、下单或会话。
- `HomeHierarchyUiTest`（14 用例）：首页槽位装配回归，确认旧锚点移除后区块仍可挂载。
- `EatAndMealRecordUiTest`（12 用例）、`DeckVisualProofTest`（4 用例）：决策卡记录链路与翻牌视觉回归。
- `HomeBookableMealsUiTest`（21 用例）：速览 / 团购区块回归，不引用 AI 推荐区块。

### 5.2 视觉证据

Robolectric 原生绘制，输出到 `build/reports/ai-choose/`：

- `light-result.png`（浅色 · 常规）
- `dark-result.png`（深色 · 常规）
- `narrow-large-light.png`（窄屏 · 大字 · 浅色）
- `narrow-large-dark.png`（窄屏 · 大字 · 深色）

## 6. 回归检查

- 翻牌卡三按钮（换一个、AI 帮我选、就吃这个）布局与既有测试兼容；换牌、选定商家、本餐备选比较 / 移除备选回归不变。
- 偏好可达、历史可达、再推荐、备选路径（卡片进商家详情；本餐备选比较入口仍在翻牌卡）均保留。
- 既有 AI 推荐区相关用例已随入口变更同步调整；未改与本票无关的旧行为。

## 7. 遗留与本票不做

- 面板内未实现「加入备选」；备选比较仍走翻牌卡「本餐备选」入口。
- 真机视觉复核留待 A 阶段联调；本票不打包、不 push、不评论或关闭票单。
