<#
.SYNOPSIS
    从本机直接同步新版官网（及可选正式版 APK + latest.json）到腾讯云主机，避免 GitHub Actions 跨境同步耗时。
.EXAMPLE
    # 仅同步新版官网（不改线上 APK 和 latest.json，约 2-3 秒）
    .\scripts\sync-site.ps1 -SiteOnly

    # 同步已构建/已下载的正式版 APK + latest.json + 新版官网（先传 APK 并核对 SHA-256，最后切 latest.json）
    .\scripts\sync-site.ps1 -ApkPath .\app\build\outputs\apk\release\app-release.apk

    # 从 GitHub Release 拉取指定版本 APK 再从本机同步到云主机
    .\scripts\sync-site.ps1 -FromRelease v1.0.2
#>
param(
    [switch]$SiteOnly,
    [string]$ApkPath = "",
    [string]$FromRelease = "",
    [string]$DeployHost = $env:JINCHI_DEPLOY_HOST,
    [string]$DeployUser = $(if ($env:JINCHI_DEPLOY_USER) { $env:JINCHI_DEPLOY_USER } else { "root" }),
    [string]$RemotePath = $env:JINCHI_DEPLOY_PATH,
    [string]$KeyPath = $env:JINCHI_DEPLOY_KEY
)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$SiteSource = Join-Path $RepoRoot "design\site-433"

. (Join-Path $PSScriptRoot "script-env.ps1")
Add-SystemPathEntries

if (-not $DeployHost) { throw "缺少服务器地址：请传入 -DeployHost 或设置环境变量 JINCHI_DEPLOY_HOST" }
if (-not $RemotePath) { throw "缺少远端目录：请传入 -RemotePath 或设置环境变量 JINCHI_DEPLOY_PATH" }
if (-not $KeyPath -or -not (Test-Path $KeyPath)) { throw "缺少 SSH 私钥：请传入 -KeyPath 或设置环境变量 JINCHI_DEPLOY_KEY" }

$sshArgs = @("-i", $KeyPath, "-o", "IdentitiesOnly=yes", "-o", "BatchMode=yes", "-o", "ConnectTimeout=15", "-o", "ServerAliveInterval=15")
$remoteTarget = "$DeployUser@$DeployHost"

function Invoke-Ssh([string]$cmd) {
    & ssh @sshArgs $remoteTarget $cmd
    if ($LASTEXITCODE -ne 0) { throw "SSH 执行失败（退出码 $LASTEXITCODE）：$cmd" }
}

function Invoke-Scp([string]$localFile, [string]$remoteDest) {
    & scp @sshArgs $localFile "${remoteTarget}:${remoteDest}"
    if ($LASTEXITCODE -ne 0) { throw "SCP 上传失败（退出码 $LASTEXITCODE）：$localFile -> $remoteDest" }
}

$stageRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("jinchi-sync-" + [guid]::NewGuid().ToString("N").Substring(0, 8))
New-Item -ItemType Directory -Force -Path $stageRoot | Out-Null

try {
    # 1. 确保 design/site-433/index.html 与各章源码一致
    Write-Host "[1/4] 组装官网静态页面..." -ForegroundColor Cyan
    Push-Location $SiteSource
    try {
        python build.py
        if ($LASTEXITCODE -ne 0) { throw "build.py 执行失败" }
    } finally {
        Pop-Location
    }

    $distDir = Join-Path $stageRoot "dist"
    New-Item -ItemType Directory -Force -Path $distDir | Out-Null

    if ($SiteOnly) {
        Write-Host "[2/4] 整理纯官网静态文件（保留线上 apk/ 与 latest.json）..." -ForegroundColor Cyan
        $excludedDirs = @("__pycache__", "apk")
        $excludedNames = @("README.md", "latest.json", "release-notes.md")
        Get-ChildItem -Path $SiteSource -Recurse -File | ForEach-Object {
            $rel = $_.FullName.Substring($SiteSource.Length).TrimStart('\', '/')
            $parts = $rel -split '[\\/]'
            if ($parts | Where-Object { $_.StartsWith('.') -or ($_ -in $excludedDirs) }) { return }
            if ($_.Name -in $excludedNames -or $_.Name.EndsWith('.py') -or $_.Name.EndsWith('.pyc') -or $_.Name.EndsWith('.apk') -or $_.Name.EndsWith('.template.html')) { return }
            $dest = Join-Path $distDir $rel
            New-Item -ItemType Directory -Force -Path (Split-Path $dest -Parent) | Out-Null
            Copy-Item $_.FullName $dest -Force
        }
    } else {
        if ($FromRelease) {
            Write-Host "[2/4] 从 GitHub Release $FromRelease 下载正式版 APK..." -ForegroundColor Cyan
            $dlDir = Join-Path $stageRoot "release-apk"
            New-Item -ItemType Directory -Force -Path $dlDir | Out-Null
            & gh release download $FromRelease --repo Choco-emmm/jinchi --pattern "jinchi-*.apk" --dir $dlDir --clobber
            if ($LASTEXITCODE -ne 0) { throw "下载 Release $FromRelease APK 失败" }
            $ApkPath = (Get-ChildItem $dlDir -Filter "jinchi-*.apk" | Select-Object -First 1).FullName
        }
        if (-not $ApkPath -or -not (Test-Path $ApkPath)) {
            throw "未找到 APK，请使用 -SiteOnly、-ApkPath <路径> 或 -FromRelease <vX.Y.Z>"
        }
        $resolvedApk = (Resolve-Path $ApkPath).Path
        Write-Host "[2/4] 生成分发目录（latest.json + 官网 + 版本化 APK）..." -ForegroundColor Cyan
        Push-Location $RepoRoot
        try {
            & .\gradlew.bat :release-tools:generateDistribution "-PapkPath=$resolvedApk" "-PoutDir=$distDir" --console=plain
            if ($LASTEXITCODE -ne 0) { throw "generateDistribution 失败" }
        } finally {
            Pop-Location
        }

        # 先传 APK 并校验远端 SHA-256
        $manifest = Get-Content (Join-Path $distDir "latest.json") -Raw -Encoding UTF8 | ConvertFrom-Json
        $apkRel = $manifest.latest.apkUrl
        $expectedSha = $manifest.latest.sha256.ToLower()
        $localVersionedApk = Join-Path $distDir ($apkRel -replace '/', '\')
        $localSha = Get-Sha256Hex $localVersionedApk
        if ($localSha -ne $expectedSha) { throw "本地 APK SHA-256 不一致" }

        Write-Host "[3/4] 上传 $apkRel 并校验远端 SHA-256..." -ForegroundColor Cyan
        Invoke-Ssh "mkdir -p '$RemotePath/apk'"
        Invoke-Scp $localVersionedApk "$RemotePath/$apkRel"
        Invoke-Ssh "cd '$RemotePath' && echo '$expectedSha  $apkRel' | sha256sum -c -"
    }

    # 打包并同步静态站点文件（排除 apk/ 与 latest.json）
    Write-Host "[3/4] 打包并极速同步官网静态资源..." -ForegroundColor Cyan
    $siteTar = Join-Path $stageRoot "site.tar.gz"
    $siteStage = Join-Path $stageRoot "site-only"
    New-Item -ItemType Directory -Force -Path $siteStage | Out-Null
    Get-ChildItem -Path $distDir | Where-Object { $_.Name -notin @("apk", "latest.json") } | ForEach-Object {
        Copy-Item $_.FullName -Destination (Join-Path $siteStage $_.Name) -Recurse -Force
    }
    & tar -czf $siteTar -C $siteStage .
    if ($LASTEXITCODE -ne 0) { throw "tar 打包失败" }

    $remoteTar = "/tmp/jinchi-site-sync.tar.gz"
    Invoke-Scp $siteTar $remoteTar
    $extractCmd = @"
set -euo pipefail
mkdir -p '$RemotePath/apk'
find '$RemotePath' -mindepth 1 -maxdepth 1 ! -name 'apk' ! -name 'latest.json' -exec rm -rf {} +
tar -xzf '$remoteTar' -C '$RemotePath'
rm -f '$remoteTar'
chmod -R u+rwX,go+rX,go-w '$RemotePath'
"@
    Invoke-Ssh ($extractCmd -replace "`r`n", "`n")

    if (-not $SiteOnly) {
        Write-Host "[4/4] 切换 latest.json 并保留最近 5 个版本 APK..." -ForegroundColor Cyan
        Invoke-Scp (Join-Path $distDir "latest.json") "$RemotePath/latest.json"
        Invoke-Ssh "chmod 644 '$RemotePath/latest.json'"
        $pruneScript = (Get-Content (Join-Path $RepoRoot "scripts\prune-release-apks.sh") -Raw) -replace "`r`n", "`n"
        $manifest = Get-Content (Join-Path $distDir "latest.json") -Raw -Encoding UTF8 | ConvertFrom-Json
        $apkRel = $manifest.latest.apkUrl
        $pruneScript | & ssh @sshArgs $remoteTarget "cd '$RemotePath' && tr -d '\r' | sed '1s/^\xef\xbb\xbf//' | bash -s -- '$apkRel'"
        if ($LASTEXITCODE -ne 0) { throw "清理旧 APK 失败" }
    } else {
        Write-Host "[4/4] 纯官网同步完成（未改动线上 latest.json 与 APK）。" -ForegroundColor Green
    }

    Write-Host "同步完成！验证地址：https://jinchi.choconote.cn/" -ForegroundColor Green
} finally {
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $stageRoot
}
