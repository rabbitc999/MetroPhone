# MetroAndroid/build.ps1 -- One-click release build (native PowerShell, no Git Bash needed).
#
# Usage (PowerShell in this directory):
#   .\build.ps1                Build map assets + full debug/release APKs, collect into dist/
#   .\build.ps1 -Gate          Run offline regression gate before building
#   .\build.ps1 -Online        Do not pass --offline to Gradle
#   .\build.ps1 -NoBundle      Skip the bundle zip
#   .\build.ps1 -Help
#
# Stages (checks JDK / Python / Node first, auto-corrects JAVA_HOME pointing to bin):
#   1. Map: node map/build.mjs -> assets/html/map.js and assets/map/ (16 cities).
#   2. Android: gradlew.bat :app:assembleFullDebug :app:assembleFullRelease (offline by default).
#   3. Collect into dist/ and generate SHA256SUMS.txt plus the bundle zip:
#        dist/MetroView-<version>-full-debug.apk
#        dist/MetroView-<version>-full-release.apk
#        dist/map/<city>.json                    16 city metro networks
#        dist/SHA256SUMS.txt
#        dist/MetroView-<version>-bundle.zip
#
# Only files managed by this script are cleaned from dist/; release notes stay untouched.

[CmdletBinding()]
param(
    [switch]$Gate,
    [switch]$Online,
    [switch]$NoBundle,
    [switch]$Help
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

# Keep UTF-8 consistent between PowerShell and Python/Node child processes on Windows.
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$env:PYTHONUTF8 = '1'
$env:PYTHONIOENCODING = 'utf-8'

function Fail([string]$Message) { throw $Message }

if ($Help) {
    $lines = Get-Content -LiteralPath $PSCommandPath
    foreach ($line in $lines[1..($lines.Count - 1)]) {
        if ($line -match '^#\s?(.*)$') { Write-Output $Matches[1] } else { break }
    }
    exit 0
}

function Find-Executable([string[]]$Names) {
    foreach ($name in $Names) {
        $cmd = Get-Command $name -ErrorAction SilentlyContinue
        if ($cmd) { return $cmd.Source }
    }
    return $null
}

# PowerShell 5.1 turns native stderr into a terminating error under ErrorActionPreference=Stop.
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

# ---- Python: Windows Store python3 can be a stub, so execute it once ----
$py = $null
foreach ($candidate in @('python3', 'python', 'py')) {
    $cmd = Get-Command $candidate -ErrorAction SilentlyContinue
    if ($cmd) {
        if ((Invoke-Native $cmd.Source @('-c', 'pass') -Quiet) -eq 0) { $py = $cmd.Source; break }
    }
}
if (-not $py) { Fail 'Python 3 not found' }

# ---- Read version from app/build.gradle.kts ----
$gradleFile = Join-Path $root 'app/build.gradle.kts'
$match = [regex]::Match((Get-Content -LiteralPath $gradleFile -Raw -Encoding UTF8), 'versionName\s*=\s*"([^"]+)"')
if (-not $match.Success) { Fail 'app/build.gradle.kts missing versionName' }
$version = $match.Groups[1].Value
Write-Host "Version: $version"

# ---- Node: map/build.mjs needs Node.js 22.13+ stripTypeScriptTypes ----
$node = Find-Executable @('node')
if (-not $node) { Fail 'Node.js 22.13+ not found (required by map/build.mjs)' }
if ((Invoke-Native $node @('-e', "require('node:module').stripTypeScriptTypes") -Quiet) -ne 0) {
    Fail 'Node.js 22.13+ required (stripTypeScriptTypes unavailable)'
}

# ---- JDK: auto-correct JAVA_HOME pointing to bin ----
$javaHome = $null
if ($env:JAVA_HOME) {
    $javaHome = $env:JAVA_HOME
    if (Test-Path -LiteralPath (Join-Path $javaHome 'bin\java.exe')) {
        # already a JDK root
    } elseif (Test-Path -LiteralPath (Join-Path $javaHome '..\bin\java.exe')) {
        $javaHome = (Resolve-Path -LiteralPath (Join-Path $javaHome '..')).Path
    } else {
        Fail "JAVA_HOME invalid: $javaHome (should be JDK root, not bin)"
    }
} else {
    $javaCmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($javaCmd) {
        $javaHome = (Resolve-Path -LiteralPath (Join-Path (Split-Path -Parent $javaCmd.Source) '..')).Path
    } else {
        foreach ($base in @('C:\Program Files\Java', 'C:\Program Files\Android\Android Studio\jbr', 'C:\Program Files\Eclipse Adoptium')) {
            if (Test-Path -LiteralPath (Join-Path $base 'bin\java.exe')) { $javaHome = $base; break }
            $jdk = Get-ChildItem -Path $base -Directory -Filter 'jdk-*' -ErrorAction SilentlyContinue |
                Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\java.exe') } |
                Select-Object -First 1
            if ($jdk) { $javaHome = $jdk.FullName; break }
        }
    }
}
if (-not $javaHome -or -not (Test-Path -LiteralPath (Join-Path $javaHome 'bin\java.exe'))) {
    Fail 'JDK not found: set JAVA_HOME to JDK root'
}
$env:JAVA_HOME = $javaHome

# ---- Prepare dist/ (only clean managed artifacts) ----
$dist = Join-Path $root 'dist'
$distMap = Join-Path $dist 'map'
$bundleName = "MetroView-$version-bundle.zip"
New-Item -ItemType Directory -Path $distMap -Force | Out-Null
foreach ($pattern in @('MetroView-*.apk', 'MetroView-*-bundle.zip', 'SHA256SUMS.txt')) {
    Get-ChildItem -LiteralPath $dist -Filter $pattern -File -ErrorAction SilentlyContinue | ForEach-Object {
        try { Remove-Item -LiteralPath $_.FullName -Force -ErrorAction Stop } catch { }
    }
}
Get-ChildItem -LiteralPath $distMap -File -ErrorAction SilentlyContinue |
    Where-Object { $_.Extension -in @('.json', '.bmetro') } | ForEach-Object {
        try { Remove-Item -LiteralPath $_.FullName -Force -ErrorAction Stop } catch { }
    }

# ---- Optional regression gate ----
if ($Gate) {
    Write-Host '== 0/3 Regression gate =='
    $code = Invoke-Native $py @('tools/regression_check.py', '--no-build')
    if ($code -ne 0) { Fail "Regression gate failed ($code)" }
}

# ---- 1/3 Map assets ----
Write-Host '== 1/3 Build map assets =='
$code = Invoke-Native $node @('map/build.mjs')
if ($code -ne 0) { Fail "map/build.mjs failed ($code)" }

# ---- 2/3 Android APKs ----
Write-Host '== 2/3 Build Android full debug / release APKs =='
$gradleArgs = @(':app:assembleFullDebug', ':app:assembleFullRelease', '--console=plain')
if (-not $Online) { $gradleArgs += '--offline' }
$code = Invoke-Native (Join-Path $root 'gradlew.bat') $gradleArgs
if ($code -ne 0) { Fail "Gradle build failed ($code)" }

$apkDebugSrc = Join-Path $root 'app/build/outputs/apk/full/debug/app-full-debug.apk'
$apkReleaseSrc = Join-Path $root 'app/build/outputs/apk/full/release/app-full-release.apk'
if (-not (Test-Path -LiteralPath $apkDebugSrc -PathType Leaf)) { Fail "Missing debug APK: $apkDebugSrc" }
if (-not (Test-Path -LiteralPath $apkReleaseSrc -PathType Leaf)) { Fail "Missing release APK: $apkReleaseSrc" }

# ---- 3/3 Collect into dist/ ----
Write-Host '== 3/3 Collect into dist/ =='
$apkDebugOut = Join-Path $dist "MetroView-$version-full-debug.apk"
$apkReleaseOut = Join-Path $dist "MetroView-$version-full-release.apk"
Copy-Item -LiteralPath $apkDebugSrc -Destination $apkDebugOut -Force
Copy-Item -LiteralPath $apkReleaseSrc -Destination $apkReleaseOut -Force

$mapFiles = Get-ChildItem -LiteralPath (Join-Path $root 'map/json') -File |
    Where-Object { $_.Extension -in @('.json', '.bmetro') }
if ($mapFiles.Count -eq 0) { Fail 'map/json has no data files' }
foreach ($data in $mapFiles) {
    Copy-Item -LiteralPath $data.FullName -Destination (Join-Path $distMap $data.Name) -Force
}
Write-Host "Produced: $apkDebugOut"
Write-Host "Produced: $apkReleaseOut"
Write-Host "Produced: $distMap ($($mapFiles.Count) files)"

function Get-RelativeName([string]$Base, [string]$FullName) {
    return $FullName.Substring($Base.Length + 1).Replace('\', '/')
}

$exclude = if ($NoBundle) { '' } else { $bundleName }
$loose = @(Get-ChildItem -LiteralPath $dist -Recurse -File |
    Where-Object { $_.Name -ne 'SHA256SUMS.txt' -and $_.Name -ne $exclude } |
    Sort-Object -Property @{ Expression = { Get-RelativeName $dist $_.FullName } })

$sumLines = @()
foreach ($file in $loose) {
    $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $sumLines += "$hash  $(Get-RelativeName $dist $file.FullName)"
}
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText((Join-Path $dist 'SHA256SUMS.txt'), (($sumLines -join "`n") + "`n"), $utf8NoBom)
Write-Host "Produced: $(Join-Path $dist 'SHA256SUMS.txt')"

if (-not $NoBundle) {
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $bundlePath = Join-Path $dist $bundleName
    $archive = [System.IO.Compression.ZipFile]::Open($bundlePath, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        $relNames = New-Object 'System.Collections.Generic.List[string]'
        foreach ($file in $loose) {
            $rel = Get-RelativeName $dist $file.FullName
            $level = if ($file.Extension -in @('.apk', '.zip')) {
                [System.IO.Compression.CompressionLevel]::NoCompression
            } else {
                [System.IO.Compression.CompressionLevel]::Optimal
            }
            [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $file.FullName, $rel, $level)
            $relNames.Add($rel)
        }
        [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
            $archive, (Join-Path $dist 'SHA256SUMS.txt'), 'SHA256SUMS.txt', [System.IO.Compression.CompressionLevel]::Optimal)
        foreach ($doc in @('README.md', 'LICENSE', "dist/release-notes-$version.md")) {
            $source = Join-Path $root $doc
            $name = Split-Path -Leaf $doc
            if ((Test-Path -LiteralPath $source -PathType Leaf) -and (-not $relNames.Contains($name))) {
                [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
                    $archive, $source, $name, [System.IO.Compression.CompressionLevel]::Optimal)
            }
        }
    } finally {
        $archive.Dispose()
    }
    Write-Host "Produced: $bundlePath"
}

Write-Host ''
Write-Host '== Outputs =='
Get-ChildItem -LiteralPath $dist | Sort-Object Name | Format-Table Name, Length -AutoSize
