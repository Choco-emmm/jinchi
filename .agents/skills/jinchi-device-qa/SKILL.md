---
name: jinchi-device-qa
description: 今吃 Android 候选包实机复验、通知送达排查与验收交接。
disable-model-invocation: true
---

# 今吃实机验收

在目标集成工作树用 PowerShell 7.2+ 执行。先看 [设备操作约定](../../../docs/agents/android-dev.md) 和工单验收条件。默认 USB 备用机，主力机须用户明确授权。

## 选包和占用

用 `adb devices -l` 确认设备。检查 `git status -sb`、目标提交和实际 APK。需要构建才执行 `.\scripts\gradle.ps1 :app:assembleDebug :app:assembleDebugAndroidTest`。合并后的集中回归用 `.\scripts\gradle.ps1 verifyCampus :app:assembleDebugAndroidTest`。

设置 $serial、$apk、$task 为目标序列号、APK 路径和不含个人信息的任务标识。凭据保留在同一 PowerShell 进程中，不在聊天、日志或工单中打印。其他会话占用时转做独立测试。

```powershell
$session = '.\scripts\device-session.ps1'
& $session Status -Serial $serial
$lease = & $session Acquire -Serial $serial -Owner $task
$auth = @{ Serial = $serial; Token = $lease.token }
try {
    & $session Check @auth -Apk $apk
    # 在此执行授权范围内的复验
} finally {
    & $session Release @auth
}
```

- 默认 30 分钟，长任务用 `& $session Renew @auth -Minutes 60`。租约仅协调同一 Git 公共目录下使用脚本的工作树。直接 ADB 操作不会被拦截。
- 已获安装授权且需要更换包时，把第一次 Check 换成 `& $session Install @auth -Apk $apk`。只支持独立 debug APK 覆盖安装。当前租约锁定首个核实的 SHA-256。换候选先结束旧租约。保留用户数据。
- 实机自动化用 `& $session RunTests @auth -TestApk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`。使用同一构建的可信测试包。脚本安装独立测试 APK，运行 ReleaseFeedbackDeviceTest，核对结果与主包哈希并记录。测试可能重启主应用，完成后重新预检监听。仅在确认测试包为本会话新增且无需保留时卸载独立测试包。保留主应用。

## 微信通知

1. 在今吃「我的 → 群消息识别」显示授权的测试来源行。确认目标商家和触发条件。运行 `.\scripts\notification-preflight.ps1 -Serial $serial -Source 测试01 -RequireReady`。只读检查主用户、候选包、权限、实际连接、重复监听、已启用的本地来源。来源不可见或设备返回未知时人工核实。双包监听时标明干扰，按包名区分，不自行调整其他应用权限。
2. 仅在明确获准的测试会话发送合成消息。使用本轮唯一的英文数字标记。依次测试「星期天接龙自提」「星期六接龙」、原样重发第一条。通知语义另测未来停接、午餐停接、晚餐取消、个人取消、明确恢复。每条先核验再继续。
3. 发送前后用 `.\scripts\notification-preflight.ps1 -Serial $serial -Marker $marker` 对照 receipts 中的包名和 UTC 更新时间。只能看到活跃通知，可能被折叠、覆盖或移除。重发时旧时间戳不算送达。缺消息标记或独立时间证据时写未证实。通知正文不落盘。
4. 核对接收、解析、入库、场次、确认状态和结果提示。按商家及场次身份检查，不能只看列表数量。内部回放标记为 ServiceReplay。模拟失败后只重试失败条目。保护历史和个人数据。

## 交接

释放前逐项记录，例如 `& $session Record @auth -Case weekend-replay -Method SystemNotification -Result Blocked`。手工结论由操作者提供，未测填 Untested，证据不足填 Blocked。Record 再核验包身份。历史无构建清单时 build 为空，checkoutHead 仅指观察时的工作树。

对已有任务，`.\scripts\task-state.ps1 -Task $task -Serial $serial` 汇总当前工作树、任务快照、预检和当前安装哈希对应的最近 30 条记录。按实际验证范围更新工单。只分享脱敏结论。
