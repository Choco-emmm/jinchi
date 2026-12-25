# Spec 2（#476）集成验收 #534 现场记录

- 日期：2026-12-25
- 验收对象：`codex/s476` · `10647fe1`（含 #560–#565）
- 设备：USB 备用机 `66J0218B29010907`（`cn.choconote.jinchi.debug`）
- APK：`app-debug.apk`，versionName `1.0.12` / versionCode `14`
- SHA-256：`f18d35736940c699a5f3900df3419960879dc5d7ba76e0979d9abc1f214cd9fe`
- 本目录 24 个文件为本轮同一 APK 的现场截图 / 辅助记录；测试数据均为合成数据。

## 本轮已实测

| 验收点 | 操作 | 结果 | 证据 |
| --- | --- | --- | --- |
| 翻牌与推荐理由 | 首页翻牌 TestStall，展开“为什么推荐它” | 正常显示“待探商家”“近 14 天收到 1 次好评”“今天已经吃过”“你记录过 1 次早餐用餐” | `01-deck.png` |
| 商家菜单与单品详情 | 进入 TestStall → BeefRamen | 单品参考价 ¥12、历史实际支付 ¥12、仅关联 1 条单品明细；单品短评区不混入整餐短评 | `02-merchant-detail.png`、`03-menu-item.png` |
| 食堂—档口—商家关联 | 新建食堂 SanFan（GDUT · UniversityTown），新增档口 TaiDaoDan，填写二楼 / A03 / near_escalator | 自动生成并关联同名商家；档口详情显示所属食堂，食堂详情显示 “关联商家：TaiDaoDan” | `06-place-editor.png`、`09-canteen-detail.png`、`10b-stall-editor-filled.png`、`11-canteen-with-stall.png`、`12-stall-detail.png` |
| 菜单单品归集 | 在关联商家下新建 PadKrapow ¥12 | 食堂详情“菜品（1）”出现 `PadKrapow / TaiDaoDan · ¥12.00 / 想试未吃` | `15-stall-menu.png`、`17-canteen-menu-item.png` |
| 食堂独立记餐 | 食堂详情点“记一餐”并直接保存（仅场所，不选商家和菜品） | 返回食堂后“用餐记录（1）”出现 `2026-12-25 14:50`，独立记餐成功 | `18-canteen-meal-editor.png`、`20-canteen-after-record.png` |
| 不依赖本地 OCR；AI 关闭仍可手动记餐 | 进入记餐页 | 显示“识图暂不可用”“AI 图片识别已关闭，可在 AI 设置中开启”，下方仍可手动填商家/价格/菜名并保存 | `18-canteen-meal-editor.png` |
| 场所列表类型筛选 | 场所页 | 显示全部 / 食堂 / 档口 / 普通餐厅 / 饮品店 / 通用场所，新建的档口与食堂分别归类 | `05-places.png`、`11-canteen-with-stall.png` |

## 现场发现的待处理问题

- 档口编辑页向下滚动后，顶部内容会穿到透明状态栏下方，状态栏图标与内容重叠（见 `10b-stall-editor-filled.png`）。留待 #477 共享布局/内边距阶段处理，当前记为已知视觉问题。

## 尚未完成的 #534 验收项

- 首次配置（清空数据后重新走引导与权限/AI 授权）、跨日跟团、多点配送、外卖、部分收货、连减撤销后转用餐不二次扣减、撤销库存保留文字评价、追更、文件升级、备份增量合并与回滚。
- 多食堂翻牌范围与权重；食堂—档口—单品全链路中的单品短评写入与整餐评价分离复验（本轮只确认展示隔离）。
- App / 官网 / 服务端隐私与兼容核对、最大内容量 / 长列表 / 空态 / 异常样例、移除本地 OCR 后的发布包大小与基线对比。
- 全量 `verifyCampus` 结果需在最终验收提交上重跑并写入报告；基线已有一次通过记录（3482 unique / 0 failed）。