# run-line-gui-test.ps1 - P3.4-C real-GUI acceptance run of the first complete
# ethyl-acetate production line (feed tank -> pump -> heater -> CSTR -> flash +
# recycle -> condenser/HX -> product tank; 8 blocks, 6 process device kinds).
#
# The client is the HMCL "ch-test" instance (Forge 47.4.29 + the current
# build/libs/chemical-1.34.0.jar). The world is the singleplayer copy of the
# prepared p3_gui_server dedicated-server level (prepare-client-world.ps1), so
# the scenario datapack and the charged line come from `scenario/datapack/`.
#
# Everything is driven through the real game window: synthetic mouse clicks and
# keyboard input via gui-driver.ps1, screenshots at every step. Parameters are
# set in the real device screens; the command chat is used only for commands
# the mod itself exposes (/chemical, /data get, /tp, /function).
#
# Usage (from the repository root, Windows PowerShell 5.1):
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-gui-test.ps1
#
# Prerequisites:
#   - world refreshed:  prepare-server.ps1  then
#                       prepare-client-world.ps1 -Force -SaveName p3-gui-line
#   - the client must not already be running (one client at a time)
#
# Evidence: tools/gui_test/evidence/line/ (screenshots, latest.log, run.json).
# `Stop-Client` is always called in the finally block.
#
# IMPORTANT (P3.4-D / task-30): the §13 evidence of this script was recorded
# with the pre-P3.4-D jar, where the ProcessScreen was 220x166 GUI units and the
# pump slider was 50-RPM quantised. The current jar has a 300x176 panel
# (parameter button centres x=570/614, row centres y=226/270/314) and a 1-RPM
# slider, so the PROCESS_*_X / PROCESS_*_Y / SLIDER constants below are stale
# for a full re-run against the current jar. Use
# tools/gui_test/run-line-panel-reverify.ps1 for the P3.4-E panel check, or
# update those constants (and the intended pump target) before re-running this
# full acceptance from scratch.

param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$SaveName = "p3-gui-line",
    [string]$OutDir = "",
    [switch]$SkipJarUpdate,
    [int]$WorldLoadSeconds = 45
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if (-not $OutDir) { $OutDir = Join-Path $PSScriptRoot "evidence\line" }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
. (Join-Path $PSScriptRoot "gui-driver.ps1")
Initialize-GuiDriver

$script:steps = New-Object System.Collections.ArrayList
$script:window = $null
$started = Get-Date

function Note([string]$Name, [scriptblock]$Action) {
    $at = [math]::Round(((Get-Date) - $script:started).TotalSeconds, 1)
    Write-Host ("[{0,7:F1}s] {1}" -f $at, $Name)
    [void]$script:steps.Add([pscustomobject]@{ step = $Name; at_seconds = $at })
    & $Action
}

function Snap([string]$Name) {
    Save-WindowScreenshot $script:window.Hwnd (Join-Path $OutDir $Name) | Out-Null
}

function Cmd([string]$Command, [int]$SettleMs = 1000) {
    Send-GameCommand $script:window.Hwnd $Command $SettleMs
}

function OpenGui {
    Invoke-GuiClick $script:window.Hwnd 629 332 -Right
    Start-Sleep -Seconds 2
}

function CloseGui {
    Invoke-PressKey 0x1B
    Start-Sleep -Milliseconds 900
}

# Device screen coordinates (1280x720 outer window -> 1258x664 client area,
# guiScale=2; measured on the real window, see docs/p3/gui-test-plan.md).
$PROCESS_MINUS_X = 650
$PROCESS_PLUS_X = 694
$PROCESS_ROW0_Y = 236
$PROCESS_ROW1_Y = 280
$PROCESS_ROW2_Y = 324
$SLIDER_RPM50_X = 430
$SLIDER_Y = 330

# Line coordinates (world).
$FEED_TANK = '8 201 -2'
$FEED_PUMP = '8 201 -3'
$HEATER = '9 201 -3'
$CSTR = '9 202 -3'
$FLASH = '9 202 -2'
$RECYCLE_PUMP = '8 202 -2'
$HX = '9 203 -2'
$PRODUCT_TANK = '10 203 -2'

# Stances (x y z yaw pitch): the numbers were measured on the real window.
$VANTAGE = '9.5 200 1.5 180 -14'
$FEED_TANK_VIEW = '8.5 200 0.5 180 -3'
$FEED_PUMP_VIEW = '8.5 200 -4.5 0 5'
$RECYCLE_PUMP_VIEW = '7.5 200 -1.5 270 -42'
$CSTR_VIEW = '10.5 200 -2.5 90 -40'
$FLASH_VIEW = '9.5 200 0.5 180 -20'
$HX_VIEW = '9.5 200 0.5 180 -48'
$HEATER_VIEW = '9.5 200 0.5 180 -2'
$PRODUCT_VIEW = '10.5 200 0.5 180 -50'

try {
    Note "launch the client and pin the window" {
        & (Join-Path $PSScriptRoot "launch-client.ps1") -InstanceDir $InstanceDir -SkipJarUpdate:$SkipJarUpdate
        $script:window = Find-GameWindow -TimeoutSeconds 60
        Focus-GameWindow $script:window.Hwnd -TopMost
        Set-GameWindowRect $script:window.Hwnd 0 0 1280 720
        Send-KeyboardLayoutEnUS $script:window.Hwnd | Out-Null
    }

    Note "main menu (wait for Sound engine started)" {
        $log = Join-Path $InstanceDir "logs\latest.log"
        $deadline = (Get-Date).AddSeconds(180)
        $seen = $false
        while ((Get-Date) -lt $deadline) {
            if ((Test-Path $log) -and (Select-String -Path $log -Pattern "Sound engine started" -Quiet -ErrorAction SilentlyContinue)) { $seen = $true; break }
            Start-Sleep -Seconds 3
        }
        if (-not $seen) { throw "the main menu was not reached within 180 s" }
        Start-Sleep -Seconds 4
        Focus-GameWindow $script:window.Hwnd -TopMost
        Invoke-GuiClick $script:window.Hwnd 629 623
        Start-Sleep -Seconds 2
        Snap "01-main-menu.png"
    }

    Note "singleplayer world list" {
        Invoke-GuiClick $script:window.Hwnd 629 283
        Start-Sleep -Seconds 4
        # clear the search box (defensive: stray keys would filter the list)
        Invoke-GuiClick $script:window.Hwnd 629 62
        Start-Sleep -Milliseconds 300
        Invoke-KeyDown 0x11; Invoke-PressKey 0x41; Invoke-KeyUp 0x11; Invoke-PressKey 0x08
        Start-Sleep -Milliseconds 700
        Snap "02-world-list.png"
    }

    Note "enter $SaveName" {
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "03-world-loaded.png"
    }

    Note "reset the line charge and parameters (data merge, keeps block entities)" {
        Cmd 'function p3_gui_test:reset_line' 1200
        Cmd 'chemical flowsheet commit false' 1200
        Snap "04-reset-line.png"
        Cmd ('tp @s ' + $VANTAGE) 900
        Snap "05-line-vantage.png"
    }

    Note "GUI: feed tank (8,201,-2)" {
        Cmd ('tp @s ' + $FEED_TANK_VIEW) 900
        OpenGui
        Snap "06-feed-tank-gui.png"
        CloseGui
        Snap "07-feed-tank-closed.png"
    }

    Note "GUI: feed pump dashboard (8,201,-3), 20 RPM extract" {
        Cmd ('tp @s ' + $FEED_PUMP_VIEW) 900
        OpenGui
        Snap "08-feed-pump-dashboard.png"
        CloseGui
        Snap "09-feed-pump-closed.png"
    }

    Note "GUI: recycle pump dashboard (8,202,-2), 60 RPM extract" {
        Cmd ('tp @s ' + $RECYCLE_PUMP_VIEW) 900
        OpenGui
        Snap "10-recycle-pump-dashboard.png"
        CloseGui
        Snap "11-recycle-pump-closed.png"
    }

    Note "GUI: CSTR target temperature 80 -> 85 C (click +)" {
        Cmd ('tp @s ' + $CSTR_VIEW) 900
        OpenGui
        Snap "12-cstr-gui.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_PLUS_X $PROCESS_ROW0_Y
        Start-Sleep -Seconds 2
        Snap "13-cstr-target-plus.png"
        CloseGui
        Snap "14-cstr-closed.png"
        Cmd ('data get block ' + $CSTR + ' settings') 1000
        Snap "15-cstr-settings-85c.png"
    }

    Note "GUI: CSTR target temperature 85 -> 80 C (click -)" {
        Cmd ('tp @s ' + $CSTR_VIEW) 900
        OpenGui
        Snap "16-cstr-gui-again.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_MINUS_X $PROCESS_ROW0_Y
        Start-Sleep -Seconds 2
        Snap "17-cstr-target-minus.png"
        CloseGui
        Cmd ('data get block ' + $CSTR + ' settings') 1000
        Snap "18-cstr-settings-80c.png"
    }

    Note "GUI: flash drum vacuum 5.7 -> 5.0 kPa (click -)" {
        Cmd ('tp @s ' + $FLASH_VIEW) 900
        OpenGui
        Snap "19-flash-gui.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_MINUS_X $PROCESS_ROW1_Y
        Start-Sleep -Seconds 2
        Snap "20-flash-pressure-minus.png"
        CloseGui
        Cmd ('data get block ' + $FLASH + ' settings') 1000
        Snap "21-flash-settings-5kpa.png"
    }

    Note "GUI: heat exchanger UA 150 -> 200 W/K (click +)" {
        Cmd ('tp @s ' + $HX_VIEW) 900
        OpenGui
        Snap "22-hx-gui.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_PLUS_X $PROCESS_ROW2_Y
        Start-Sleep -Seconds 2
        Snap "23-hx-ua-plus.png"
        CloseGui
        Cmd ('data get block ' + $HX + ' settings') 1000
        Snap "24-hx-settings-200.png"
    }

    Note "GUI: inline heater (9,201,-3), 5000 W" {
        Cmd ('tp @s ' + $HEATER_VIEW) 900
        OpenGui
        Snap "25-heater-gui.png"
        CloseGui
        Snap "26-heater-closed.png"
    }

    Note "flowsheet: compile and read topology/report/streams (observe mode)" {
        Cmd ('tp @s ' + $VANTAGE) 900
        Cmd 'chemical flowsheet' 1400
        Snap "27-flowsheet.png"
        Cmd 'chemical flowsheet devices' 1400
        Snap "28-flowsheet-devices.png"
        Cmd 'chemical flowsheet edges' 1400
        Snap "29-flowsheet-edges.png"
        Cmd 'chemical flowsheet report' 1400
        Snap "30-flowsheet-report.png"
        Cmd 'chemical flowsheet diagnostics' 1400
        Snap "31-flowsheet-diagnostics.png"
        Cmd 'chemical stream' 1400
        Snap "32-stream-observe.png"
    }

    Note "commit mode on and empty product tank at t=0" {
        Cmd 'chemical flowsheet commit true' 1200
        Snap "33-commit-on.png"
        Cmd 'chemical stream' 1400
        Snap "34-stream-after-commit.png"
        Cmd ('data get block ' + $PRODUCT_TANK + ' container.contents') 1200
        Snap "35-product-tank-t0.png"
    }

    Note "run 20 s: streams and product/cstr holdup" {
        Start-Sleep -Seconds 20
        Cmd 'chemical stream' 1400
        Snap "36-stream-20s.png"
        Cmd ('data get block ' + $PRODUCT_TANK + ' container.contents') 1200
        Snap "37-product-tank-20s.png"
        Cmd ('data get block ' + $CSTR + ' container') 1200
        Snap "38-cstr-holdup-20s.png"
    }

    Note "run 40 s: report, product, feed and reactor" {
        Start-Sleep -Seconds 20
        Cmd 'chemical flowsheet report' 1400
        Snap "39-report-40s.png"
        Cmd ('data get block ' + $PRODUCT_TANK + ' container.contents') 1200
        Snap "40-product-tank-40s.png"
        Cmd ('data get block ' + $FEED_TANK + ' container.contents') 1200
        Snap "41-feed-tank-40s.png"
        Cmd ('data get block ' + $CSTR + ' container.temperature') 1200
        Snap "42-cstr-temperature-40s.png"
    }

    Note "run 60 s: streams and final holdup before parameter changes" {
        Start-Sleep -Seconds 20
        Cmd 'chemical stream' 1400
        Snap "43-stream-60s.png"
        Cmd ('data get block ' + $PRODUCT_TANK + ' container.contents') 1200
        Snap "44-product-tank-60s.png"
        Cmd ('data get block ' + $CSTR + ' container') 1200
        Snap "45-cstr-holdup-60s.png"
    }

    Note "parameter change: CSTR target 80 -> 85 C in the GUI, observe the reactor" {
        Cmd ('tp @s ' + $CSTR_VIEW) 900
        OpenGui
        Snap "46-cstr-gui-before-change.png"
        Invoke-GuiClick $script:window.Hwnd $PROCESS_PLUS_X $PROCESS_ROW0_Y
        Start-Sleep -Seconds 3
        Snap "47-cstr-target-85-again.png"
        CloseGui
        Start-Sleep -Seconds 8
        Cmd ('data get block ' + $CSTR + ' container.temperature') 1200
        Snap "48-cstr-temperature-85.png"
        Cmd 'chemical stream' 1400
        Snap "49-stream-after-cstr-change.png"
    }

    Note "parameter change revert: CSTR target 85 -> 80 C" {
        Cmd ('tp @s ' + $CSTR_VIEW) 900
        OpenGui
        Invoke-GuiClick $script:window.Hwnd $PROCESS_MINUS_X $PROCESS_ROW0_Y
        Start-Sleep -Seconds 2
        Snap "50-cstr-target-back-80.png"
        CloseGui
        Cmd ('data get block ' + $CSTR + ' settings') 1000
        Snap "51-cstr-settings-back-80.png"
    }

    Note "parameter change: feed pump 20 -> 50 RPM in the GUI, observe the feed rate" {
        Cmd ('tp @s ' + $FEED_PUMP_VIEW) 900
        OpenGui
        Snap "52-feed-pump-dashboard-20rpm.png"
        Invoke-GuiClick $script:window.Hwnd $SLIDER_RPM50_X $SLIDER_Y
        Start-Sleep -Seconds 3
        Snap "53-feed-pump-slider-50rpm.png"
        CloseGui
        Cmd ('data get block ' + $FEED_PUMP + ' speed_rpm') 1000
        Snap "54-feed-pump-speed-50.png"
        Start-Sleep -Seconds 12
        Cmd 'chemical stream' 1400
        Snap "55-stream-after-pump-change.png"
        Cmd 'chemical flowsheet report' 1400
        Snap "56-report-after-pump-change.png"
    }

    Note "final inventories and settings (server-authoritative /data get)" {
        Start-Sleep -Seconds 10
        Cmd ('data get block ' + $PRODUCT_TANK + ' container.contents') 1200
        Snap "57-product-tank-final.png"
        Cmd ('data get block ' + $CSTR + ' container') 1200
        Snap "58-cstr-final.png"
        Cmd ('data get block ' + $FEED_TANK + ' container.contents') 1200
        Snap "59-feed-tank-final.png"
        Cmd ('data get block ' + $FLASH + ' container.contents') 1200
        Snap "60-flash-holdup-final.png"
        Cmd ('data get block ' + $HX + ' container.contents') 1200
        Snap "61-hx-holdup-final.png"
        Cmd ('data get block ' + $FEED_PUMP + ' tank.contents') 1200
        Snap "62-feed-pump-holdup-final.png"
        Cmd ('data get block ' + $RECYCLE_PUMP + ' tank.contents') 1200
        Snap "63-recycle-pump-holdup-final.png"
        Cmd ('data get block ' + $CSTR + ' container.temperature') 1200
        Snap "64-cstr-temperature-final.png"
        Cmd ('data get block ' + $FLASH + ' settings') 1000
        Snap "65-flash-settings-final.png"
        Cmd ('data get block ' + $HX + ' settings') 1000
        Snap "66-hx-settings-final.png"
        Cmd ('data get block ' + $FEED_PUMP + ' speed_rpm') 1000
        Snap "67-feed-pump-speed-final.png"
    }

    Note "save and quit to title" {
        Cmd ('tp @s ' + $VANTAGE) 900
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Snap "68-pause-menu.png"
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 10
        Snap "69-title-screen.png"
    }

    Note "re-enter the world and verify the saved state" {
        Invoke-GuiClick $script:window.Hwnd 629 283
        Start-Sleep -Seconds 4
        Invoke-GuiClick $script:window.Hwnd 629 62
        Start-Sleep -Milliseconds 300
        Invoke-KeyDown 0x11; Invoke-PressKey 0x41; Invoke-KeyUp 0x11; Invoke-PressKey 0x08
        Start-Sleep -Milliseconds 700
        Snap "70-world-list-reentry.png"
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "71-reentered.png"
        Cmd ('tp @s ' + $VANTAGE) 900
        Cmd 'chemical flowsheet' 1400
        Snap "72-flowsheet-after-reentry.png"
        Cmd ('data get block ' + $PRODUCT_TANK + ' container.contents') 1200
        Snap "73-product-tank-after-reentry.png"
        Cmd ('data get block ' + $CSTR + ' container') 1200
        Snap "74-cstr-after-reentry.png"
        Cmd ('data get block ' + $FEED_TANK + ' container.contents') 1200
        Snap "75-feed-tank-after-reentry.png"
        Cmd ('data get block ' + $FEED_PUMP + ' speed_rpm') 1000
        Snap "76-pump-speed-after-reentry.png"
        Cmd ('data get block ' + $FLASH + ' settings') 1000
        Snap "77-flash-settings-after-reentry.png"
        Cmd ('data get block ' + $HX + ' settings') 1000
        Snap "78-hx-settings-after-reentry.png"
    }

    Note "final quit to title and close the client" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 8
        Snap "79-title-screen-final.png"
    }
}
catch {
    Write-Host ("ERROR: " + $_.Exception.Message)
    try { Snap "error.png" } catch { }
    $script:errorMessage = $_.Exception.Message
}
finally {
    try {
        & (Join-Path $PSScriptRoot "stop-client.ps1") | Out-Null
    } catch {
        Write-Host ("stop-client failed: " + $_.Exception.Message)
    }
    Start-Sleep -Seconds 2
    # restore the launcher files the harness pinned for this run (the client is
    # closed now, so it can no longer rewrite them)
    foreach ($backup in @("options.txt.p3-gui-backup", "servers.dat.p3-gui-backup")) {
        $backupPath = Join-Path $InstanceDir $backup
        $targetPath = Join-Path $InstanceDir ($backup -replace '\.p3-gui-backup$', '')
        if (Test-Path $backupPath) {
            Copy-Item $backupPath $targetPath -Force -ErrorAction SilentlyContinue
        }
    }
    Copy-Item (Join-Path $InstanceDir "logs\latest.log") (Join-Path $OutDir "latest.log") -Force -ErrorAction SilentlyContinue
    Copy-Item (Join-Path $PSScriptRoot "evidence\client\client-stdout.log") (Join-Path $OutDir "client-stdout.log") -Force -ErrorAction SilentlyContinue
    $run = [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-line-gui-test.ps1"
        instance = $InstanceDir
        world = $SaveName
        window = "1280x720 outer, guiScale=2"
        scenario = "P3.4-C ethyl-acetate line: feed tank -> feed pump -> heater -> CSTR -> flash (up vapour) -> HX -> product tank; flash liquid -> recycle pump -> feed tank"
        device_positions = [ordered]@{
            feed_tank = @(8, 201, -2)
            feed_pump = @(8, 201, -3)
            heater = @(9, 201, -3)
            cstr = @(9, 202, -3)
            flash = @(9, 202, -2)
            recycle_pump = @(8, 202, -2)
            heat_exchanger = @(9, 203, -2)
            product_tank = @(10, 203, -2)
        }
        steps = $script:steps
        error = $script:errorMessage
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    }
    $json = $run | ConvertTo-Json -Depth 8
    [System.IO.File]::WriteAllText((Join-Path $OutDir "run.json"), $json,
        (New-Object System.Text.UTF8Encoding($false)))
    if ($script:errorMessage) { exit 1 }
}

Write-Host ""
Write-Host ("line GUI run finished: {0} steps, {1}s, evidence in {2}" -f `
    $script:steps.Count, [math]::Round(((Get-Date) - $started).TotalSeconds, 1), $OutDir)
