# 食物插画 APK 对照

接入前使用 `9d237b9550259bd95be3a568edb66050df69c427`。接入后使用仅合入插画与翻牌改动的提交，记录两端完整 SHA。两次在同一台 Windows 主机、同一 JDK、Android SDK 35、Gradle Wrapper、签名和默认构建参数下，从各自干净的检出目录运行：

```powershell
git rev-parse HEAD
pwsh -File .\scripts\gradle.ps1 -Constrained assembleDebug
Get-Item app/build/outputs/apk/debug/app-debug.apk | Select-Object FullName,Length
Get-FileHash app/build/outputs/apk/debug/app-debug.apk -Algorithm SHA256
```

比较完整 debug APK 的 Length，差值除以 1,048,576 得到 MiB。保留两端默认 debug schema 资源，勿混入其他功能改动。检查 APK 中新增的 80 张 WebP、移除的旧翻牌 PNG，以及未包含的审稿图、样例和生产工具。资源文件总字节数不能代替包体实测。
