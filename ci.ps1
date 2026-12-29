<#
.SYNOPSIS
    MetroAndroid 发版前 CI 门禁（Windows PowerShell 原生版，无需 Git Bash）。

.DESCRIPTION
    执行与 .github/workflows/ci.yml 相同的 9 步回归，任何一步失败都以非零码退出。

.PARAMETER Online
    允许 Gradle 联网拉依赖（CI 或首次运行用）。

.PARAMETER Help
    显示本脚本用法。

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File ci.ps1
    powershell -ExecutionPolicy Bypass -File ci.ps1 -Online
#>
[CmdletBinding()]
param(
    [switch]$Online,
    [switch]$Help
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
Set-Location -LiteralPath $root

# 保持 PowerShell 与 Python / Node 子进程的 UTF-8 输出一致。
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$env:PYTHONUTF8 = '1'
$env:PYTHONIOENCODING = 'utf-8'

if ($Help) {
    $inHelp = $false
    foreach ($line in (Get-Content -LiteralPath $PSCommandPath -Encoding UTF8)) {
        if ($line -match '^<#') { $inHelp = $true; continue }
        if ($inHelp -and $line -match '^#>') { break }
        if ($inHelp) { Write-Output $line }
    }
    exit 0
}

# PowerShell 5.1 在 ErrorActionPreference=Stop 下会把原生 stderr 当成终止错误。
function Invoke-Native([string]$Exe, [string[]]$CmdArgs, [switch]$Quiet) {
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        if ($Quiet) { & $Exe @CmdArgs 2>$null | Out-Null }
        else { & $Exe @CmdArgs 2>&1 | Out-Host }
        return $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $old
    }
}

# JAVA_HOME 可能被误设成 ...\bin，自动纠正到 JDK 根目录。
if ($env:JAVA_HOME) {
    $javaHome = $env:JAVA_HOME
    if ((Split-Path -Leaf $javaHome) -ieq 'bin' -and
        (Test-Path -LiteralPath (Join-Path (Split-Path -Parent $javaHome) 'bin\java.exe'))) {
        $env:JAVA_HOME = Split-Path -Parent $javaHome
    }
}

# Windows 商店的 python3 可能只是占位存根，需实际执行一次。
$py = $null
foreach ($candidate in @('python3', 'python', 'py')) {
    $cmd = Get-Command $candidate -ErrorAction SilentlyContinue
    if ($cmd -and (Invoke-Native $cmd.Source @('-c', 'pass') -Quiet) -eq 0) {
        $py = $cmd.Source
        break
    }
}
if (-not $py) { throw '未找到可用 Python：装 Python 3 后重试' }

if ($Online) { $env:REGRESSION_ONLINE = '1' }

$code = Invoke-Native $py @('tools/regression_check.py', '--no-build')
exit $code
