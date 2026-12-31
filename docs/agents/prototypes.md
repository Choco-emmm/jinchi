# UI 原型与设计验收基准

改界面、重做页面或做视觉验收前，先看这里，不要只看工单文字和现有截图。原型分散在相邻工作树里，如果路径失效，先在 `D:\coding\campus-eats-worktrees` 下按文件名找。

## 基准与优先级

冲突时按以下顺序取较新的确认结论：

1. 第二轮已确认设计决策：`s475-proof/ui-grill/directions/decisions.md`（含 Q1–Q74；Q13–Q21 视觉与反馈，Q68–Q74 高频页边界收口）。
2. 第二轮视觉稿与交互稿：`s475-proof/ui-grill/directions/`、`s475-proof/ui-grill/shidan/try/round2/`，以及 `cross-platform-design/docs/specs/food-list-design-notes.md`。
3. 第一轮完整交互原型（信息架构、任务路径、操作密度）：`prototype-layout-150/design/jinchi-prototype.html`（A 版）；布局决策文档 `spec-447/docs/specs/app-layout.md`，静态参照 `spec-447/docs/specs/app-layout-a-reference.html`。

说明：第一轮负责整体信息架构和详细交互；第二轮负责视觉重构和后续修订。设计决策明确改了的行为（例如开团页去掉「去翻这顿」、线上日历去掉「全部日期」）不再按旧原型保留。

## 页面入口

第一轮（全量布局与交互）：

- `prototype-layout-150/design/jinchi-prototype.html`：今日翻牌、AI 帮我选、本餐备选、开团/跟团/收货、校园团餐和线上团购日历、囤货、商家、我的、新手引导、同校清单导入。选择 A 版体验。
- `spec-447/docs/specs/app-layout.md`：布局设计决策。
- `spec-447/docs/specs/app-layout-a-reference.html`：A 版静态验收参照。

第二轮（视觉与交互修订）：

- `s475-proof/ui-grill/directions/index.html`：今日、开团截单黑板、囤货、商家、我的视觉方向。
- `s475-proof/ui-grill/directions/lunch.html`：翻牌、选餐与用餐流程。
- `s475-proof/ui-grill/directions/follow.html`：开团、跟团、取餐。
- `s475-proof/ui-grill/directions/first.html`：新手引导与首次关联。
- `s475-proof/ui-grill/directions/delivery.html`：外卖配送与待办。
- `s475-proof/ui-grill/shidan/try/round2/index.html`：食单、发现、收藏、创作最终原型。
- `s475-proof/ui-grill/directions/decisions.md`：已确认交互和视觉要求。
- `cross-platform-design/docs/specs/food-list-design-notes.md`：食单设计决策。

## 使用要求

- 每个页面动工前先对照对应原型及其已确认决策，不能只按工单文字实现到功能可用。
- 验收至少准备 360dp 浅色截图，并尽量与原型截图并排核对；页面有独立视觉特点（今日海报、开团黑板、囤货食品架、取餐凭条、分享明信片、食单杂志感），不能全部套成同一套通用卡片。
- 修改信息架构（如底部导航、开团/囤货分合）前先确认，因为第一轮 A 版与当前产品结构可能存在有意变更。
- 设计稿中的示例数据只用于布局演示；实现时用合成夹具拍图，不把示例事实写成真实能力。
## 食单分享海报

导出海报按[已确认的奶油白明信片与编号推荐列表](../qa/share-posters/README.md)验收。此项更新仅覆盖导出海报，其他食单页面仍按上方原型核对。
