# 0026. 开团和囤货各自拥有一级入口

用户查看即将截单的团和消耗手边的现货时，原先需要先进入「开团·囤货」再切换页签。两个页面各自已有筛选、搜索和新增操作，合并入口增加了一层选择，也挤占了列表首屏。决定将底部导航调整为「今日、开团、囤货、商家、我的」，按用户启用的模块隐藏开团或囤货。

## 影响

本次修订 [ADR-0017](0017-durable-context-pipeline-merchant-operating-profile-and-action-home.md) 和 [ADR-0022](0022-home-priorities-and-meal-planning.md) 的四栏约定，并将布局改版范围扩展至全应用。保留首页偏好、紧急提醒、模块开关与各业务的独立状态。「同校清单」继续从商家和我的进入。详见[第一阶段整体布局规格](https://github.com/Choco-emmm/jinchi/issues/475)。

状态为已采纳。
