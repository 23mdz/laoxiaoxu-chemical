# run-line-panel-reverify.ps1 - P3.4-E real-GUI re-verification after the
# P3.4-D client-panel fixes (task-30):
#   * ProcessScreen metrics/diagnostics now sync to the client
#   * parameter rows show their current value
#   * the pump RPM slider is quantised to 1 RPM and shows the real value
#
# It enters the existing P3.4-C line world (p3-gui-line, the world of the
# docs/p3/gui-test-plan.md §13 acceptance), screenshots the CSTR / flash / HX
# panels and the pump dashboard, triggers the flash single-phase diagnostic on
# purpose (to prove the diagnostics line is not blank), restores the pressure,
# then saves, quits and re-enters to screenshot a panel again.
#
# The mods jar is NOT replaced: task-30 deployed the fixed jar to the ch-test
# instance and this script only records its SHA-256. Everything is real mouse /
# keyboard input on the client window via gui-driver.ps1.
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-panel-reverify.ps1
#
# Evidence: tools/gui_test/evidence/line/reverify/

param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$OutDir = "",
    [int]$WorldLoadSeconds = 45
)

$ErrorActionPreference = "Stop"
if (-not $OutDir) { $OutDir = Join-Path $PSScriptRoot "evidence\line\reverify" }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
. (Join-Path $PSScriptRoot "gui-driver.ps1")
Initialize-GuiDriver

$script:steps = New-Object System.Collections.ArrayList
$script:window = $null
$script:errorMessage = $null
$started = Get-Date

function Note([string]$Name, [scriptblock]$Action) {
    $at = [math]::Round(((Get-Date) - $script:started).TotalSeconds, 1)
    Write-Host ("[{0,7:F1}s] {1}" -f $at, $Name)
    [void]$script:steps.Add([pscustomobject]@{ step = $Name; at_seconds = $at })
    & $Action
}
function Snap([string]$Name) { Save-WindowScreenshot $script:window.Hwnd (Join-Path $OutDir $Name) | Out-Null }
function Cmd([string]$Command, [int]$SettleMs = 1000) { Send-GameCommand $script:window.Hwnd $Command $SettleMs }
function OpenGui {
    Invoke-GuiClick $script:window.Hwnd 629 332 -Right
    Start-Sleep -Seconds 2
}
function CloseGui {
    Invoke-PressKey 0x1B
    Start-Sleep -Milliseconds 900
}

# ProcessScreen (P3.4-D): 300x176 GUI units, centred. At 1258x664 physical
# (guiScale=2): left=328, top=156; row centres y=226/270/314, - centre x=570,
# + centre x=614. The pump dashboard is unchanged (240x250): left=388, top=82,
# RPM slider x=408..768, centre y=330.
$PROCESS_MINUS_X = 570
$PROCESS_PLUS_X = 614
$PROCESS_ROW0_Y = 226
$PROCESS_ROW1_Y = 270
$PROCESS_ROW2_Y = 314

$VANTAGE = '9.5 200 1.5 180 -14'
$CSTR_VIEW = '10.5 200 -2.5 90 -40'
$FLASH_VIEW = '9.5 200 0.5 180 -20'
$HX_VIEW = '9.5 200 0.5 180 -48'
$FEED_PUMP_VIEW = '8.5 200 -4.5 0 5'

try {
    Note "launch the client with the deployed fixed jar" {
        & (Join-Path $PSScriptRoot "launch-client.ps1") -InstanceDir $InstanceDir -SkipJarUpdate
        $script:window = Find-GameWindow -TimeoutSeconds 60
        Focus-GameWindow $script:window.Hwnd -TopMost
        Set-GameWindowRect $script:window.Hwnd 0 0 1280 720
        Send-KeyboardLayoutEnUS $script:window.Hwnd | Out-Null
    }

    Note "main menu" {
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
        Snap "r01-main-menu.png"
    }

    Note "singleplayer world list (p3-gui-line is the line world)" {
        Invoke-GuiClick $script:window.Hwnd 629 283
        Start-Sleep -Seconds 4
        Invoke-GuiClick $script:window.Hwnd 629 62
        Start-Sleep -Milliseconds 300
        Invoke-KeyDown 0x11; Invoke-PressKey 0x41; Invoke-KeyUp 0x11; Invoke-PressKey 0x08
        Start-Sleep -Milliseconds 700
        Snap "r02-world-list.png"
    }

    Note "enter the line world and look at the line" {
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "r03-world-loaded.png"
        Cmd ('tp @s ' + $VANTAGE) 900
        Snap "r04-line-vantage.png"
    }

    Note "CSTR panel: metrics + parameter value label" {
        Cmd ('tp @s ' + $CSTR_VIEW) 900
        OpenGui
        Snap "r05-cstr-panel.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_PLUS_X $PROCESS_ROW0_Y
        Start-Sleep -Seconds 2
        Snap "r06-cstr-label-85.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_MINUS_X $PROCESS_ROW0_Y
        Start-Sleep -Seconds 2
        Snap "r07-cstr-label-80.png"
        CloseGui
        Snap "r08-cstr-closed.png"
    }

    Note "flash panel: metrics; pressure + -> 10.7 kPa must show FLASH_SINGLE_PHASE diagnostics" {
        Cmd ('tp @s ' + $FLASH_VIEW) 900
        OpenGui
        Snap "r09-flash-panel.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_PLUS_X $PROCESS_ROW1_Y
        Start-Sleep -Seconds 3
        Snap "r10-flash-diagnostic.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_MINUS_X $PROCESS_ROW1_Y
        Start-Sleep -Seconds 3
        Snap "r11-flash-recovered.png"
        CloseGui
        Snap "r12-flash-closed.png"
    }

    Note "heat exchanger panel: metrics + coolant/flow/UA labels" {
        Cmd ('tp @s ' + $HX_VIEW) 900
        OpenGui
        Snap "r13-hx-panel.png"
        CloseGui
        Snap "r14-hx-closed.png"
    }

    Note "pump dashboard at 20 RPM: status line and slider label" {
        Cmd ('tp @s ' + $FEED_PUMP_VIEW) 900
        OpenGui
        Snap "r15-pump-20rpm.png"
        CloseGui
        Snap "r16-pump-closed.png"
    }

    Note "save and quit to title" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Snap "r17-pause-menu.png"
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 10
        Snap "r18-title-screen.png"
    }

    Note "re-enter the world and screenshot the panels again" {
        Invoke-GuiClick $script:window.Hwnd 629 283
        Start-Sleep -Seconds 4
        Invoke-GuiClick $script:window.Hwnd 629 62
        Start-Sleep -Milliseconds 300
        Invoke-KeyDown 0x11; Invoke-PressKey 0x41; Invoke-KeyUp 0x11; Invoke-PressKey 0x08
        Start-Sleep -Milliseconds 700
        Snap "r19-world-list-reentry.png"
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "r20-reentered.png"
        Cmd ('tp @s ' + $CSTR_VIEW) 900
        OpenGui
        Snap "r21-cstr-panel-after-reentry.png"
        # nudge the target up and back down: forces a fresh server solve/publish
        # even if the first post-load update tag arrived before the chunk was ready
        Invoke-GuiClick $script:window.Hwnd $PROCESS_PLUS_X $PROCESS_ROW0_Y
        Start-Sleep -Seconds 2
        Snap "r22-cstr-panel-85-after-reentry.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_MINUS_X $PROCESS_ROW0_Y
        Start-Sleep -Seconds 2
        Snap "r23-cstr-panel-80-after-reentry.png"
        CloseGui
        Snap "r24-cstr-closed-after-reentry.png"
        Cmd ('tp @s ' + $FEED_PUMP_VIEW) 900
        OpenGui
        Snap "r25-pump-20rpm-after-reentry.png"
        CloseGui
        Snap "r26-pump-closed-after-reentry.png"
    }

    Note "quit to title and close the client" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 8
        Snap "r27-title-screen-final.png"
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
    $jar = Join-Path $InstanceDir "mods\chemical-1.34.0.jar"
    $jarInfo = $null
    if (Test-Path $jar) {
        $jarInfo = [ordered]@{
            path = $jar
            bytes = (Get-Item $jar).Length
            sha256 = (Get-FileHash $jar -Algorithm SHA256).Hash
        }
    }
    $run = [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-line-panel-reverify.ps1"
        purpose = "P3.4-E re-verification of the ProcessScreen metrics/diagnostics sync, parameter value labels and the pump RPM slider after task-30"
        instance = $InstanceDir
        world = "p3-gui-line"
        window = "1280x720 outer, guiScale=2"
        mod_jar = $jarInfo
        steps = $script:steps
        error = $script:errorMessage
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    }
    $json = $run | ConvertTo-Json -Depth 8
    [System.IO.File]::WriteAllText((Join-Path $OutDir "run.json"), $json,
        (New-Object System.Text.UTF8Encoding($false)))
    if ($script:errorMessage) { exit 1 }
}
Write-Host ("panel re-verification finished, evidence in " + $OutDir)
