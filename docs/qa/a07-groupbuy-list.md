# A07 · 开团列表与筛选（票 #484，父规格 #475 第一阶段）

- 画面对应：父规格 #475 画面 03「开团活动时间线」、04「按日期浏览与餐次筛选」。
- 代码落点：`ui/groupbuy/GroupBuysAndLeadsSection.kt`、`ui/groupbuy/GroupBuyHomeSlots.kt`、`ui/groupbuy/GroupBuyNavGraph.kt`；共享餐次面板 `ui/home/HomeMealTargetSelector.kt`。
- 依赖：#485（开团详情）依赖本票；本票未改动进入详情的参数与回调签名。

## 1. 入口与分区

| 原入口 / 旧行为 | 新入口 / 条件 | 回归要点 |
| --- | --- | --- |
| 开团页主分区用横向胶囊切换「可订中 / 待核实 N / 全部 / 历史」 | 主分区改为下划线标签行（`segment_BOOKABLE` / `segment_PENDING_VERIFICATION` / `segment_ALL` / `segment_HISTORY`），待核实仍带数量后缀 | 切换分区只重排列表；已截单仍在「全部」可履约，历史分区承载归档场 |
| 形态、餐段、标签混在同一排胶囊 | 分层：类型轻量下拉（`filter_mode_ALL` / `filter_mode_CAMPUS_GROUP_MEAL` / `filter_mode_ONLINE_GROUP_BUY`）；次级标签轻量胶囊（`filter_tag_<index>`）；关键词独立搜索框（`activity_search`） | 类型、标签、关键词叠加互不清空；再次点击同一标签胶囊取消选中 |
| 团餐餐段用一排 `filter_meal_<MEAL>` 胶囊，仅按餐段过滤 | 共享餐次面板：横向日期条 + 同排等宽「全部 / 各可用餐段」；点日期只浏览，点餐段才提交；清除团餐筛选不重置翻牌目标 | 线上团购隐藏餐段入口；无校园团餐时不展示餐段入口 |
| 线索收件箱与批量跟团 / 删团操作 | 保留：捕获线索卡片、批量选择、记跟团入口（`quick_record_order`）不变 | 线索转活动、丢弃线索、批量操作回调签名不变 |

## 2. 餐次筛选面板行为

- 日期条只渲染真实可用日期（当前分区内校园团餐的用餐日），不补全未来 7 天空白天；日期标签按相对今天显示「今天 / 明天 / 周几 / 日」。
- 餐段条只渲染当前浏览日期上真实可用的餐段；「全部餐段」清除日期与餐段筛选。
- 选择校园团餐时按「用餐日 + 餐段」双重匹配；匹配不到时进入筛选空结果，与「完全无活动」区分。
- 线上团购形态下餐段入口不出现；切回校园团餐或全部类型后按是否存在校园团餐恢复展示。
- 清除团餐筛选只清空餐次状态，不改动翻牌目标、关键词、标签与分区。

## 3. 紧凑活动行结构

日期分组活动行按优先级呈现：

1. 商家名（主标）；校园团餐附用餐段标签（`activity_meal_<id>`）。
2. 一行时间 / 地点：开团、截单（预计标注保留）、取餐 / 派送时刻。
3. 一行消息摘要（超长省略）。
4. 一个主要动作：记录跟团 / 查看与核实 / 履约确认 / 关注等沿用既有卡片动作；跳过、更多菜单作为次要操作保留。

常规字号首屏目标三至四场；状态徽章、渠道入口、取餐点标签、关注 / 提醒等既有节点与测试标签保持不变。

## 4. 回归场景

- **空结果区分**：分区内完全无活动 → 空态引导；有活动但筛选 / 搜索无匹配 → 筛选无匹配空态，两者文案与节点不同。
- **待核实定向进入**：待核实分区进入定向核实；等待群里补充的活动保留「等待群里补充」徽章与「查看与核实」动作；提醒入口仅在可订且支持提醒时出现。
- **返回保留筛选**：从详情 / 其它页返回开团页后，分区、类型、标签、关键词与滚动位置保留；配置变更（旋转、主题、字号）后经 `rememberSaveable` 恢复。
- **关闭模块**：线索 / 活动取消编辑、丢弃线索后回到列表，已完成操作状态正确反映。
- **浅深色 / 窄屏 / 大字**：浅色、深色、320dp 窄屏与 1.6 字号下标签不挤叠、主要动作可点；餐次面板在两种主题下对齐。

## 5. 局部业务差异与未改动契约

- 团餐餐段模型沿用 `CampusMealSlot`（早餐 / 午餐 / 晚餐）；夜宵属于首页翻牌的 `MealSlot` 体系，本票不新增校园团餐夜宵段，原夜宵翻牌能力不受影响。
- 进入详情的入口仍为 `onOpenActivity: (GroupBuyActivity) -> Unit`，路由仍为 `AppRoutes.groupActivityDetail(activity.id)`；本票未调整共享入口签名，#485 可直接复用。
- 旧测试 `campusMealChipsDistinguishSameShopAndHideForOnline` 因餐段交互由「一排餐段胶囊」改为「日期 + 餐段面板」，已按新规格更新为 `campusMealPickerDistinguishesDayAndSlotAndHidesForOnline`；其余形态 / 标签 / 关键词 / 卡片动作契约测试保持通过。

## 6. 证据

- Robolectric 原生绘制 PNG：`build/reports/groupbuy/light-360.png`、`dark-360.png`、`narrow-large-320.png`、`picker-light.png`、`picker-dark.png`；任务完成后汇总到 `D:\coding\campus-eats-worktrees\s475-proof\484\`。
- 覆盖测试：`GroupBuyListVisualProofTest`、`GroupBuyUiTest`（餐次面板 / 形态 / 标签 / 搜索）、`ActivityCardActionUiTest`、`PendingVerificationSegmentUiTest`、`ActivityChannelEntryUiTest`。
