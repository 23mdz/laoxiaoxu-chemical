# launch-client.ps1 - prepares and starts the real Gradle-built Chemical client
# (the HMCL "ch-test" instance) against the P3 dedicated test server.
#
# It only touches launcher-side files of that test instance:
#   mods/chemical-1.34.0.jar   (replaced by the current build; old jar backed up)
#   options.txt                (backed up, deterministic GUI scale/render distance)
#   servers.dat                (backed up, pre-registers the test server so the
#                               address never has to be typed)
# The user's survival save (`saves/`) is never opened or changed.
#
# Usage:
#   pwsh -File tools/gui_test/launch-client.ps1 [-JarPath <jar>] [-TimeoutSeconds 240]
#
# The script prints the game window info and leaves the client running;
# tools/gui_test/gui-driver.ps1 drives it, tools/gui_test/stop-client.ps1 quits it.

param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$JarPath = "",
    [string]$Player = "laoxiaoxu",
    [int]$Width = 1280,
    [int]$Height = 720,
    [int]$TimeoutSeconds = 240,
    [switch]$SkipJarUpdate
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\client"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null

if (-not (Test-Path $InstanceDir)) { throw "client instance not found: $InstanceDir" }
if (-not $Player) { throw "player name required" }

. (Join-Path $PSScriptRoot "gui-driver.ps1")
Initialize-GuiDriver

# --- 1. current mod jar appears in the instance --------------------------
if (-not $SkipJarUpdate) {
    if (-not $JarPath) {
        $candidates = @(
            (Join-Path $root "build\libs\chemical-1.34.0.jar"),
            (Join-Path $root "release\chemical-1.34.0.jar")
        )
        $JarPath = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
        if (-not $JarPath) { throw "no build/libs/chemical-1.34.0.jar - run .\gradlew.bat jar first" }
    }
    $JarPath = (Resolve-Path $JarPath).Path
    $mods = Join-Path $InstanceDir "mods"
    New-Item -ItemType Directory -Force -Path $mods | Out-Null
    $target = Join-Path $mods "chemical-1.34.0.jar"
    if (Test-Path $target) {
        $backup = Join-Path $mods "chemical-1.34.0.jar.p3-gui-backup"
        if (-not (Test-Path $backup)) { Copy-Item $target $backup }
    }
    $existing = Get-ChildItem $mods -Filter "chemical-*.jar" -ErrorAction SilentlyContinue
    foreach ($other in $existing) {
        if ($other.FullName -ne $target) { Remove-Item $other.FullName -Force }
    }
    Copy-Item $JarPath $target -Force
    Write-Host ("  mod jar: {0} -> {1} ({2} bytes)" -f $JarPath, $target, (Get-Item $target).Length)
}

# --- 2. deterministic launcher options -----------------------------------
$optionsPath = Join-Path $InstanceDir "options.txt"
if (Test-Path $optionsPath) {
    $optionsBackup = "$optionsPath.p3-gui-backup"
    if (-not (Test-Path $optionsBackup)) { Copy-Item $optionsPath $optionsBackup }
    $wanted = [ordered]@{
        "guiScale"           = "2"
        "renderDistance"     = "8"
        "simulationDistance" = "8"
        "fullscreen"         = "false"
        "pauseOnLostFocus"   = "false"
        "autoJump"           = "false"
        "tutorialStep"       = "none"
        "enableVsync"        = "false"
        "maxFps"             = "120"
        "fov"                = "70"
        "chatOpacity"        = "1.0"
        "chatScale"          = "1.0"
        "language"           = "en_us"
        "onboardAccessibility" = "false"
    }
    $lines = Get-Content $optionsPath
    $seen = @{}
    for ($i = 0; $i -lt $lines.Count; $i++) {
        foreach ($key in @($wanted.Keys)) {
            if ($lines[$i] -like "$key`:*") {
                $lines[$i] = "$key`:$($wanted[$key])"
                $seen[$key] = $true
            }
        }
    }
    foreach ($key in $wanted.Keys) {
        if (-not $seen.ContainsKey($key)) { $lines += "$key`:$($wanted[$key])" }
    }
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllLines($optionsPath, [string[]]$lines, $utf8NoBom)
}

# --- 3. pre-register the dedicated server --------------------------------
$serversDat = Join-Path $InstanceDir "servers.dat"
if (Test-Path $serversDat) {
    $serversBackup = "$serversDat.p3-gui-backup"
    if (-not (Test-Path $serversBackup)) { Copy-Item $serversDat $serversBackup }
}
& python (Join-Path $PSScriptRoot "make-servers-dat.py") --instance $InstanceDir `
    --name "P3 GUI Server" --address "127.0.0.1:25565"

# --- 4. launch ------------------------------------------------------------
$launchBat = Join-Path $evidence "client-launch.generated.bat"
& python (Join-Path $PSScriptRoot "make-client-launch.py") --instance $InstanceDir `
    --player $Player --width $Width --height $Height --out $launchBat
if ($LASTEXITCODE -ne 0) { throw "client launch generation failed" }

Remove-Item Env:CHEMICAL_SELFTEST -ErrorAction SilentlyContinue
$stdout = Join-Path $evidence "client-stdout.log"
$stderr = Join-Path $evidence "client-stderr.log"
if (Test-Path $stdout) { Remove-Item $stdout -Force }
Write-Host "launching client ..."
$process = Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "`"$launchBat`"" `
    -WorkingDirectory $InstanceDir -RedirectStandardOutput $stdout -RedirectStandardError $stderr `
    -PassThru -WindowStyle Minimized

$window = Find-GameWindow -TimeoutSeconds $TimeoutSeconds
Focus-GameWindow $window.Hwnd -TopMost
Set-GameWindowRect $window.Hwnd 0 0 $Width $Height
Send-KeyboardLayoutEnUS $window.Hwnd | Out-Null

[pscustomobject]@{
    process_id = $window.ProcessId
    title      = $window.Title
    hwnd       = $window.Hwnd.ToInt64()
    client_log = (Join-Path $InstanceDir "logs\latest.log")
} | ConvertTo-Json | Set-Content (Join-Path $evidence "client-window.json") -Encoding utf8

Write-Host "client window: '$($window.Title)' pid=$($window.ProcessId)"
Write-Host "client log   : $(Join-Path $InstanceDir 'logs\latest.log')"
Write-Host "evidence     : $evidence"
