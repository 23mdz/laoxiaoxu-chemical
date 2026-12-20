# fix_pclfe_profile.ps1 - repair the missing top-level "jar" field in
# PCLFE-generated Forge version profiles.
#
# A Forge profile without "jar" can make PCLFE load the vanilla client jar and
# the Forge client jar as separate modules. The game then fails before mods
# load. This script only edits the launcher profile JSON; it does not change
# Chemical, Forge, or Java.
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File tools\fix_pclfe_profile.ps1 <path> [-Apply] [-Force]
#
# <path> may be a Forge profile JSON, a .minecraft directory (containing
# versions\), or a versions directory. Without -Apply the script is read-only.

[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [string]$Path = "",
    [switch]$Apply,
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$script:Scanned = 0
$script:Skipped = 0
$script:NeedFix = 0
$script:Fixed = 0
$script:Warnings = 0
$script:Unresolved = 0
$script:Errors = 0

function Write-Usage
{
    Write-Host @"
用法:
  powershell -ExecutionPolicy Bypass -File tools\fix_pclfe_profile.ps1 <路径> [-Apply] [-Force]

<路径> 可以是:
  * 一个 Forge profile JSON，例如 ...\versions\1.20.1-forge-47.3.19\1.20.1-forge-47.3.19.json
  * PCLFE 的 .minecraft 目录（其下应有 versions 目录）
  * versions 目录

默认只预览，不写文件；确认后加 -Apply 才会备份并写入。
  -Force  如果 profile 已有但与 id 不一致的 jar，强制改为 id。
"@
}

function Get-PropertyValue
{
    param($Object, [string]$Name)
    if ($null -eq $Object) { return $null }
    $prop = $Object.PSObject.Properties[$Name]
    if ($null -eq $prop) { return $null }
    return $prop.Value
}

function Test-IsForgeProfile
{
    param($Profile)
    $id = [string](Get-PropertyValue $Profile "id")
    if ($id -match "(?i)forge") { return $true }
    $libraries = Get-PropertyValue $Profile "libraries"
    if ($null -ne $libraries)
    {
        foreach ($lib in @($libraries))
        {
            $name = [string](Get-PropertyValue $lib "name")
            if ($name -match "(?i)minecraftforge|fmlloader") { return $true }
        }
    }
    return $false
}

function ConvertTo-JsonString
{
    param([string]$Value)
    return $Value.Replace('\', '\\').Replace('"', '\"')
}

function Set-JarField
{
    param(
        [string]$Text,
        [string]$Id,
        [bool]$ReplaceExisting,
        [string]$LineEnding
    )
    $escapedId = ConvertTo-JsonString $Id
    if ($ReplaceExisting)
    {
        $pattern = '("jar"\s*:\s*")(?:\\.|[^"\\])*(")'
        $regex = New-Object System.Text.RegularExpressions.Regex $pattern
        if (-not $regex.IsMatch($Text))
        {
            throw "没有找到可替换的顶层 jar 字段。"
        }
        return $regex.Replace($Text, {
                param($match)
                $match.Groups[1].Value + $escapedId + $match.Groups[2].Value
            }, 1)
    }
    $match = [regex]::Match($Text, '^\s*\{')
    if (-not $match.Success)
    {
        throw "JSON 文件不是以 { 开头，无法安全补写 jar 字段。"
    }
    return $Text.Substring(0, $match.Length) + $LineEnding + '  "jar": "' + $escapedId + '",' +
        $Text.Substring($match.Length)
}

function Get-BackupPath
{
    param([string]$FilePath)
    $stamp = Get-Date -Format "yyyyMMdd-HHmmss"
    $base = $FilePath + ".bak-" + $stamp
    $candidate = $base
    $n = 1
    while (Test-Path -LiteralPath $candidate)
    {
        $candidate = $base + "-" + $n
        $n++
    }
    return $candidate
}

function Update-ProfileFile
{
    param(
        [System.IO.FileInfo]$File,
        [string]$RawText,
        [string]$Id,
        [bool]$ReplaceExisting,
        [bool]$ApplyNow
    )
    $lineEnding = "`n"
    if ($RawText.Contains("`r`n")) { $lineEnding = "`r`n" }
    $newText = Set-JarField -Text $RawText -Id $Id -ReplaceExisting $ReplaceExisting -LineEnding $lineEnding

    # Validate the new text before touching the file.
    $check = $newText | ConvertFrom-Json
    if ([string](Get-PropertyValue $check "jar") -ne $Id)
    {
        throw "生成的 JSON 校验失败：jar 不等于 id。"
    }
    if (-not $ApplyNow) { return "" }

    $backup = Get-BackupPath -FilePath $File.FullName
    Copy-Item -LiteralPath $File.FullName -Destination $backup -Force
    try
    {
        $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
        [System.IO.File]::WriteAllText($File.FullName, $newText, $utf8NoBom)
        $written = [System.IO.File]::ReadAllText($File.FullName, [System.Text.Encoding]::UTF8)
        $verify = $written | ConvertFrom-Json
        if ([string](Get-PropertyValue $verify "jar") -ne $Id)
        {
            throw "写入后校验失败：jar 不等于 id。"
        }
    }
    catch
    {
        Copy-Item -LiteralPath $backup -Destination $File.FullName -Force
        throw
    }
    return $backup
}

function Resolve-Profiles
{
    param([string]$InputPath)
    if ([string]::IsNullOrWhiteSpace($InputPath)) { throw "缺少路径参数。" }
    if (-not (Test-Path -LiteralPath $InputPath)) { throw "路径不存在: $InputPath" }
    $resolved = (Resolve-Path -LiteralPath $InputPath).ProviderPath
    if (Test-Path -LiteralPath $resolved -PathType Leaf)
    {
        if ([System.IO.Path]::GetExtension($resolved) -ine ".json")
        {
            throw "指定的文件不是 .json: $resolved"
        }
        return @(Get-Item -LiteralPath $resolved)
    }

    $versionsDir = $null
    $candidate = Join-Path $resolved "versions"
    if (Test-Path -LiteralPath $candidate -PathType Container)
    {
        $versionsDir = (Resolve-Path -LiteralPath $candidate).ProviderPath
    }
    elseif ((Split-Path -Leaf ($resolved.TrimEnd('\', '/'))) -ieq "versions")
    {
        $versionsDir = $resolved
    }
    if ($null -eq $versionsDir)
    {
        throw "未在 $resolved 下找到 versions 目录。请传入 .minecraft 目录、versions 目录或单个 profile JSON。"
    }

    $files = @()
    foreach ($dir in @(Get-ChildItem -LiteralPath $versionsDir -Directory -ErrorAction SilentlyContinue))
    {
        foreach ($file in @(Get-ChildItem -LiteralPath $dir.FullName -Filter "*.json" -File -ErrorAction SilentlyContinue))
        {
            $files += $file
        }
    }
    if ($files.Count -eq 0) { throw "在 $versionsDir 下没有找到版本 JSON。" }
    return $files
}

if ([string]::IsNullOrWhiteSpace($Path))
{
    Write-Usage
    exit 2
}

try
{
    $profiles = @(Resolve-Profiles -InputPath $Path)
}
catch
{
    Write-Host ("错误: " + $_.Exception.Message) -ForegroundColor Red
    Write-Usage
    exit 1
}

if (-not $Apply) { Write-Host "== 预览模式（未写入）；确认后加 -Apply ==" }
Write-Host ("目标: " + $Path)
Write-Host ""

foreach ($file in $profiles)
{
    $script:Scanned++
    try
    {
        $rawText = [System.IO.File]::ReadAllText($file.FullName, [System.Text.Encoding]::UTF8)
        $json = $rawText | ConvertFrom-Json
    }
    catch
    {
        $script:Errors++
        Write-Host ("[错误] " + $file.FullName)
        Write-Host ("       JSON 无法解析，未改动: " + $_.Exception.Message) -ForegroundColor Red
        continue
    }

    if (-not (Test-IsForgeProfile $json))
    {
        $script:Skipped++
        Write-Host ("[跳过] " + $file.FullName + "（不是 Forge profile）")
        continue
    }

    $id = [string](Get-PropertyValue $json "id")
    $inherits = [string](Get-PropertyValue $json "inheritsFrom")
    $hasJar = $null -ne $json.PSObject.Properties["jar"]
    $currentJar = ""
    if ($hasJar)
    {
        $rawJar = Get-PropertyValue $json "jar"
        if ($null -ne $rawJar) { $currentJar = [string]$rawJar }
    }
    if ([string]::IsNullOrWhiteSpace($id))
    {
        $script:Errors++
        Write-Host ("[错误] " + $file.FullName)
        Write-Host "       Forge profile 缺少顶层 id 字段，未改动。" -ForegroundColor Red
        continue
    }

    $jarFile = Join-Path $file.DirectoryName ($id + ".jar")
    if (-not (Test-Path -LiteralPath $jarFile -PathType Leaf))
    {
        $script:Warnings++
        $script:Unresolved++
        Write-Host ("[警告] " + $file.FullName)
        Write-Host ("       未找到版本 jar: " + $jarFile + "（Forge 安装可能不完整，需要重新安装 Forge）") -ForegroundColor Yellow
    }

    $missing = (-not $hasJar) -or [string]::IsNullOrWhiteSpace($currentJar)
    $mismatch = (-not $missing) -and ($currentJar -ne $id)
    $shouldWrite = $false
    $replaceExisting = $false
    if ($missing)
    {
        $shouldWrite = $true
        $replaceExisting = $false
    }
    elseif ($mismatch)
    {
        if ($Force)
        {
            $shouldWrite = $true
            $replaceExisting = $true
        }
        else
        {
            $script:Unresolved++
            Write-Host ("[需处理] " + $file.FullName)
            Write-Host ("       id=" + $id + "，inheritsFrom=" + $inherits + "，现有 jar=" + $currentJar) -ForegroundColor Yellow
            Write-Host "       jar 与 id 不一致；本次未改动，如确认要用 id 覆盖请加 -Force。" -ForegroundColor Yellow
            continue
        }
    }

    if (-not $shouldWrite)
    {
        Write-Host ("[无需修复] " + $file.FullName)
        Write-Host ("       id=" + $id + "，inheritsFrom=" + $inherits + "，jar=" + $currentJar)
        continue
    }

    $script:NeedFix++
    $shownCurrent = "(缺失)"
    if (-not $missing) { $shownCurrent = $currentJar }
    $action = "补写 jar 字段"
    if ($replaceExisting) { $action = "覆盖非预期 jar 字段" }
    try
    {
        if ($Apply)
        {
            $backup = Update-ProfileFile -File $file -RawText $rawText -Id $id -ReplaceExisting $replaceExisting -ApplyNow $true
            $script:Fixed++
            Write-Host ("[已修复] " + $file.FullName)
            Write-Host ("       id=" + $id + "，jar: " + $shownCurrent + " -> " + $id)
            Write-Host ("       备份: " + $backup)
        }
        else
        {
            # Still validate the proposed text in preview mode.
            $null = Update-ProfileFile -File $file -RawText $rawText -Id $id -ReplaceExisting $replaceExisting -ApplyNow $false
            Write-Host ("[可修复] " + $file.FullName)
            Write-Host ("       id=" + $id + "，jar: " + $shownCurrent + " -> " + $id + "（" + $action + "，预览未写入）")
        }
    }
    catch
    {
        $script:Errors++
        Write-Host ("[错误] " + $file.FullName)
        Write-Host ("       修复失败，未保留改动: " + $_.Exception.Message) -ForegroundColor Red
    }
}

Write-Host ""
Write-Host "==== 汇总 ===="
Write-Host ("扫描 JSON: " + $script:Scanned + "；跳过非 Forge: " + $script:Skipped +
    "；需要修复: " + $script:NeedFix + "；已修复: " + $script:Fixed +
    "；警告: " + $script:Warnings + "；未解决: " + $script:Unresolved + "；错误: " + $script:Errors)
if ($script:NeedFix -gt 0 -and -not $Apply)
{
    Write-Host "这是预览，文件尚未修改；确认无误后加 -Apply 应用（会先生成 .bak-时间戳 备份）。"
}
if ($script:Errors -gt 0 -or $script:Unresolved -gt 0)
{
    exit 1
}
exit 0
