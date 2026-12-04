# run-line-conversion-check.ps1 - supplementary P3.4-C GUI measurement.
#
# The main acceptance run (run-line-gui-test.ps1) proved the line, GUI
# parameter changes and the save/reload persistence, but its single-pass
# conversion reading was taken only at the end, when the batch feed tank had
# already been diluted by the recycle stream. This short run repeats the same
# scenario from the reset charge and samples the feed tank and CSTR holdup at
# the SAME instants (10 s / 25 s / 40 s) so the single-pass conversion can be
# computed from paired compositions. All operations are again real GUI /
# command input on the real client; every step is screenshotted.
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-conversion-check.ps1
#
# The world is reset with /function p3_gui_test:reset_line (data merge only).

param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$OutDir = "",
    [int]$WorldLoadSeconds = 45
)

$ErrorActionPreference = "Stop"
if (-not $OutDir) { $OutDir = Join-Path $PSScriptRoot "evidence\line\conversion" }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
. (Join-Path $PSScriptRoot "gui-driver.ps1")
Initialize-GuiDriver

$script:steps = New-Object System.Collections.ArrayList
$script:window = $null
$started = Get-Date
$script:errorMessage = $null

function Note([string]$Name, [scriptblock]$Action) {
    $at = [math]::Round(((Get-Date) - $script:started).TotalSeconds, 1)
    Write-Host ("[{0,7:F1}s] {1}" -f $at, $Name)
    [void]$script:steps.Add([pscustomobject]@{ step = $Name; at_seconds = $at })
    & $Action
}
function Snap([string]$Name) { Save-WindowScreenshot $script:window.Hwnd (Join-Path $OutDir $Name) | Out-Null }
function Cmd([string]$Command, [int]$SettleMs = 1000) { Send-GameCommand $script:window.Hwnd $Command $SettleMs }

$FEED_TANK = '8 201 -2'
$CSTR = '9 202 -3'
$VANTAGE = '9.5 200 1.5 180 -14'

try {
    Note "launch the client" {
        & (Join-Path $PSScriptRoot "launch-client.ps1") -InstanceDir $InstanceDir -SkipJarUpdate
        $script:window = Find-GameWindow -TimeoutSeconds 60
        Focus-GameWindow $script:window.Hwnd -TopMost
        Set-GameWindowRect $script:window.Hwnd 0 0 1280 720
        Send-KeyboardLayoutEnUS $script:window.Hwnd | Out-Null
    }
    Note "main menu and world list" {
        $log = Join-Path $InstanceDir "logs\latest.log"
        $deadline = (Get-Date).AddSeconds(180)
        while ((Get-Date) -lt $deadline) {
            if ((Test-Path $log) -and (Select-String -Path $log -Pattern "Sound engine started" -Quiet -ErrorAction SilentlyContinue)) { break }
            Start-Sleep -Seconds 3
        }
        Start-Sleep -Seconds 4
        Focus-GameWindow $script:window.Hwnd -TopMost
        Invoke-GuiClick $script:window.Hwnd 629 623
        Start-Sleep -Seconds 2
        Invoke-GuiClick $script:window.Hwnd 629 283
        Start-Sleep -Seconds 4
        Invoke-GuiClick $script:window.Hwnd 629 62
        Start-Sleep -Milliseconds 300
        Invoke-KeyDown 0x11; Invoke-PressKey 0x41; Invoke-KeyUp 0x11; Invoke-PressKey 0x08
        Start-Sleep -Milliseconds 700
        Snap "c01-world-list.png"
    }
    Note "enter the world and reset the charge" {
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "c02-world-loaded.png"
        Cmd ('tp @s ' + $VANTAGE) 900
        Cmd 'function p3_gui_test:reset_line' 1200
        Cmd 'chemical flowsheet commit false' 1200
        Cmd 'chemical flowsheet' 1400
        Snap "c03-reset-and-flowsheet.png"
        Cmd 'chemical flowsheet commit true' 1200
        Snap "c04-commit-on.png"
    }
    Note "sample at 10 s" {
        Start-Sleep -Seconds 10
        Cmd ('data get block ' + $FEED_TANK + ' container.contents') 1200
        Snap "c05-feed-tank-10s.png"
        Cmd ('data get block ' + $CSTR + ' container.contents') 1200
        Snap "c06-cstr-holdup-10s.png"
        Cmd ('data get block ' + $CSTR + ' container.temperature') 1000
        Snap "c07-cstr-temperature-10s.png"
    }
    Note "sample at 25 s" {
        Start-Sleep -Seconds 15
        Cmd ('data get block ' + $FEED_TANK + ' container.contents') 1200
        Snap "c08-feed-tank-25s.png"
        Cmd ('data get block ' + $CSTR + ' container.contents') 1200
        Snap "c09-cstr-holdup-25s.png"
        Cmd ('data get block ' + $CSTR + ' container.temperature') 1000
        Snap "c10-cstr-temperature-25s.png"
    }
    Note "sample at 40 s" {
        Start-Sleep -Seconds 15
        Cmd ('data get block ' + $FEED_TANK + ' container.contents') 1200
        Snap "c11-feed-tank-40s.png"
        Cmd ('data get block ' + $CSTR + ' container.contents') 1200
        Snap "c12-cstr-holdup-40s.png"
        Cmd ('data get block ' + $CSTR + ' container.temperature') 1000
        Snap "c13-cstr-temperature-40s.png"
        Cmd 'chemical stream' 1400
        Snap "c14-stream-40s.png"
    }
    Note "save and quit" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Snap "c15-pause-menu.png"
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 10
        Snap "c16-title-screen.png"
    }
}
catch {
    Write-Host ("ERROR: " + $_.Exception.Message)
    try { Snap "error.png" } catch { }
    $script:errorMessage = $_.Exception.Message
}
finally {
    try { & (Join-Path $PSScriptRoot "stop-client.ps1") | Out-Null } catch { }
    Start-Sleep -Seconds 2
    foreach ($backup in @("options.txt.p3-gui-backup", "servers.dat.p3-gui-backup")) {
        $backupPath = Join-Path $InstanceDir $backup
        $targetPath = Join-Path $InstanceDir ($backup -replace '\.p3-gui-backup$', '')
        if (Test-Path $backupPath) {
            Copy-Item $backupPath $targetPath -Force -ErrorAction SilentlyContinue
        }
    }
    Copy-Item (Join-Path $InstanceDir "logs\latest.log") (Join-Path $OutDir "latest.log") -Force -ErrorAction SilentlyContinue
    $run = [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-line-conversion-check.ps1"
        purpose = "paired feed-tank / CSTR composition samples for the single-pass conversion (GUI run, same scenario)"
        steps = $script:steps
        error = $script:errorMessage
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    }
    $json = $run | ConvertTo-Json -Depth 8
    [System.IO.File]::WriteAllText((Join-Path $OutDir "run.json"), $json,
        (New-Object System.Text.UTF8Encoding($false)))
    if ($script:errorMessage) { exit 1 }
}
Write-Host ("conversion check finished, evidence in " + $OutDir)
