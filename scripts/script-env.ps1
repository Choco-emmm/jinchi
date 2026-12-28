# 补齐受限会话（沙箱 / 钩子 / 精简 PATH）可能缺失的系统目录，供脚本调用 ssh、scp、tar 等系统工具。
# 不修改持久环境变量，只在当前进程内补 PATH 与 Windows PowerShell 模块目录。
function Add-SystemPathEntries {
    if (-not $env:WINDIR) { return }
    $entries = @(
        (Join-Path $env:WINDIR "System32"),
        (Join-Path $env:WINDIR "System32\OpenSSH")
    )
    $current = @($env:PATH -split ';' | Where-Object { $_ })
    foreach ($entry in $entries) {
        if ((Test-Path -LiteralPath $entry) -and ($current -notcontains $entry)) {
            $env:PATH = "$entry;$env:PATH"
        }
    }
    $modules = Join-Path $env:WINDIR "System32\WindowsPowerShell\v1.0\Modules"
    if ((Test-Path -LiteralPath $modules) -and (($env:PSModulePath -split ';') -notcontains $modules)) {
        $env:PSModulePath = "$modules;$env:PSModulePath"
    }
}

# 用 .NET 直接算 SHA-256：不依赖 PowerShell 模块自动加载（受限会话里 Get-FileHash 可能找不到）。
function Get-Sha256Hex([string]$Path) {
    $stream = [System.IO.File]::OpenRead($Path)
    try {
        $sha = [System.Security.Cryptography.SHA256]::Create()
        try {
            ($sha.ComputeHash($stream) | ForEach-Object { $_.ToString("x2") }) -join ""
        } finally { $sha.Dispose() }
    } finally { $stream.Dispose() }
}