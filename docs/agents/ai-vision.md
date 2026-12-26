# AI vision: capability, policy & failures

识图能力的判定、独立能力开关门禁与排障顺序（见 [ADR-0028](../adr/0028-ai-only-image-recognition.md) 与 `core/VisionRecognitionPolicy.kt`）。改提示词或解析器前，先确认这里的判定链路没有被绕过。

## 能力判定优先级

从高到低，先命中先返回：

1. **人工手改标记**（`vision_override`，设置页「支持识图 / 不支持识图」）——用户显式判断，永不被实测覆盖。
2. **实测缓存**（`vision_probe_cache`，键后缀 `|probe:vN`）——「测试识图」点一次得到的结论；探测算法版本升级会换键，旧结论自然失效。
3. **模型预设**——当前预设不声明能力，恒为 `UNKNOWN`。

`UNKNOWN` 不等于「不支持」：只要独立开关与授权均已就绪，允许直传尝试，失败如实反馈。只有明确报文（`does not support image` / `不支持图片` 等完整短语）才判 `NOT_SUPPORTED`；`invalid image`、截断、解码失败属于探测图自身故障，必须归 `UNKNOWN` 且不写缓存。

## 独立能力开关与门禁（已取消旧三档与本地 OCR）

本地 ML Kit OCR 与旧版全局三档（`AUTO` / `OFFLINE_ONLY` / `AI_ONLY`）已移除（`VisionMode` 枚举仅保留用于迁移历史 `vision_mode` 偏好）。图片内容识别只由用户授权的视觉模型完成，失败绝不回退本地 OCR，也绝不静默切换其他模型。

`VisionRecognitionPolicy.decideEntry(env)` / `decideImage(env)` 的放行条件如下：

| 检查项 | 未满足时的结果 | 说明 |
| --- | --- | --- |
| 用户未选「不再显示」 | `EntryHidden` | 界面隐藏全部识图入口，可从 AI 设置恢复 |
| `visionEnabled`（AI 图片识别开关） | `EntryDisabled(NOT_ENABLED)` | 与 `textParseEnabled`、群消息识别/托管开关相互独立 |
| `configured`（已配置模型与 Key） | `EntryDisabled(NOT_CONFIGURED)` | 引导前往 AI 设置配置模型 |
| `visionPrivacyAcknowledged`（图片外发授权） | `EntryDisabled(NOT_AUTHORIZED)` | 与文字解析及本地偏好解耦，升级旧「仅本地」不会自动授权 |
| `support != NOT_SUPPORTED` | `EntryDisabled(NOT_SUPPORTED)` | 明确不支持视觉时禁用入口并提示更换模型 |
| `isOnline`（联网状态） | `EntryDisabled(OFFLINE)` | 提示联网重试或继续手动填写 |

上述条件全部满足时返回 `DirectUpload`。文本解析另由 `aiTextAllowed(env) = textParseEnabled && configured` 独立判断，未开启或离线时直接走纯本地规则或手填。

## 失败信号速查

| 界面信号 | 先查什么 |
| --- | --- |
| 「图片读取失败」 | URI scheme：照片选择器返回 `content://…`，必须用 `ContentResolver.openInputStream` 读取，不能只判 `File(path).exists()`。查看 logcat 中 `AndroidImageDataUrlProvider`。 |
| 「模型不支持」/ 入口禁用 | 先看设置页手改标记是否停在「不支持识图」；再看 `vision_probe_cache` 是否有旧的 `NOT_SUPPORTED`。清除标记后点「测试识图」重新实测。 |
| 识别成功但商家 / 实付 / 品名为空 | 提示词与 `BillParser` 契约漂移。模型应按「商家：/ 实付：/ 品名：」标签逐行输出；`MealCaptureContractTest` 锁住该格式与原始票据两条链路。 |
| 测试连接成功、测试识图失败 | 看失败报文是否含 `invalid image` / `truncated`：这是探测图坏了，不是模型不支持。`ArchitectureGuardrailTest` 会校验内嵌 PNG 可解码、≥16×16、含 IEND。 |

## 设备侧排障

先用 `adb devices -l` 获取目标设备序列号 `<serial>`，再显式传入 `-Serial`：

```powershell
# 读取当前生效的识图判定、手改标记与实测缓存
.\scripts\vision-diag.ps1 -Serial <serial>

# 只清手改标记（保留实测缓存；会先停应用并备份 DataStore）
.\scripts\vision-diag.ps1 -Serial <serial> -ClearOverride
```

清标记也可以走界面：设置 → AI 模型 → 「识图能力」→ 清除标记。清除后必须点一次「测试识图」，让实测缓存重新写入；仅升级 APK 不会推翻已有的手改标记。

设备实验室的私有地址与个人路径不写入本文件，见未入库的 `docs/agents/device-lab.local.md`。
