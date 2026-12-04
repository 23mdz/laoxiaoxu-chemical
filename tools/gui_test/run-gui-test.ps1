# run-gui-test.ps1 - scripted real-client GUI acceptance run for the P3.3
# flowsheet work ("container -> pump -> container" on a real client window).
#
# It drives the same synthetic mouse/keyboard sequence the interactive
# acceptance session used (see docs/p3/gui-test-plan.md). Every step takes a
# screenshot; the client log is copied next to them.
#
# Prerequisites:
#   - client world prepared:  tools/gui_test/prepare-client-world.ps1
#   - built mod jar:          .\gradlew.bat jar   (build/libs/chemical-1.34.0.jar)
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-gui-test.ps1
#
# Coordinates are physical client-area pixels for a 1280x720 client window with
# GUI scale 2 (options.txt is pinned by launch-client.ps1). They were measured
# on the real window; scripts that move the window or change guiScale must
# re-measure them.

param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$SaveName = "p3-gui-test",
    [string]$OutDir = "",
    [int]$CommandSettleMs = 1200,
    [int]$WorldLoadSeconds = 30,
    [switch]$SkipJarUpdate
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if (-not $OutDir) { $OutDir = Join-Path $PSScriptRoot "evidence\client\scripted" }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
. (Join-Path $PSScriptRoot "gui-driver.ps1")
Initialize-GuiDriver

$steps = New-Object System.Collections.ArrayList
$started = Get-Date
function Step([string]$Name, [scriptblock]$Action) {
    $at = ((Get-Date) - $scriptedStart).TotalSeconds
    Write-Host ("[{0,6:F1}s] {1}" -f $at, $Name)
    & $Action
    [void]$steps.Add([pscustomobject]@{ step = $Name; at_seconds = [math]::Round($at, 1) })
}

$scriptedStart = Get-Date
$window = $null
function Get-Window { if (-not $window) { $window = Find-GameWindow -TimeoutSeconds 10 }; return $window }

try {
    Step "launch client and wait for the window" {
        & (Join-Path $PSScriptRoot "launch-client.ps1") -InstanceDir $InstanceDir -SkipJarUpdate:$SkipJarUpdate
        $script:window = Find-GameWindow -TimeoutSeconds 30
    }

    Step "wait for the main menu (Sound engine started)" {
        $log = Join-Path $InstanceDir "logs\latest.log"
        $deadline = (Get-Date).AddSeconds(180)
        $seen = $false
        while ((Get-Date) -lt $deadline) {
            if ((Test-Path $log) -and (Select-String -Path $log -Pattern "Sound engine started" -Quiet -ErrorAction SilentlyContinue)) {
                $seen = $true
                break
            }
            Start-Sleep -Seconds 3
        }
        if (-not $seen) { throw "main menu was not reached within 180 s" }
        Start-Sleep -Seconds 3
        Focus-GameWindow (Get-Window).Hwnd -TopMost
        # a fresh instance can show the accessibility onboarding; "Continue"
        # sits at the bottom centre, where the normal main menu has no button,
        # so this click is harmless either way
        Invoke-GuiClick (Get-Window).Hwnd 629 623
        Start-Sleep -Seconds 2
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "01-main-menu.png")
    }

    Step "open singleplayer and the prepared test world" {
        Invoke-GuiClick (Get-Window).Hwnd 629 283
        Start-Sleep -Seconds 4
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "02-world-list.png")
        Invoke-GuiClick (Get-Window).Hwnd 629 140
        Start-Sleep -Milliseconds 600
        Invoke-GuiClick (Get-Window).Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "03-world-loaded.png")
    }

    Step "read the compiled flowsheet (observe mode)" {
        Send-GameCommand (Get-Window).Hwnd 'chemical flowsheet' $CommandSettleMs
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "04-flowsheet.png")
        Send-GameCommand (Get-Window).Hwnd 'chemical flowsheet devices' $CommandSettleMs
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "05-devices.png")
        Send-GameCommand (Get-Window).Hwnd 'chemical flowsheet edges' $CommandSettleMs
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "06-edges.png")
        Send-GameCommand (Get-Window).Hwnd 'chemical flowsheet report' $CommandSettleMs
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "07-report.png")
        Send-GameCommand (Get-Window).Hwnd 'chemical stream' $CommandSettleMs
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "08-stream.png")
    }

    Step "hand transport to the flowsheet (commit mode)" {
        Send-GameCommand (Get-Window).Hwnd 'chemical flowsheet commit true' $CommandSettleMs
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "09-commit-on.png")
    }

    Step "reset the rig and watch the committed flowsheet move 400 g" {
        Send-GameCommand (Get-Window).Hwnd 'function p3_gui_test:reset' 800
        Start-Sleep -Seconds 2
        Send-GameCommand (Get-Window).Hwnd 'chemical stream' $CommandSettleMs
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "10-stream-during-flow.png")
        Start-Sleep -Seconds 4
        Send-GameCommand (Get-Window).Hwnd 'chemical flowsheet report' $CommandSettleMs
        Send-GameCommand (Get-Window).Hwnd 'data get block -2 201 -2 container' 900
        Send-GameCommand (Get-Window).Hwnd 'data get block 1 201 -2 container' 900
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "11-mass-balance.png")
    }

    Step "open the pump dashboard with the config wand (right click)" {
        Invoke-GuiClick (Get-Window).Hwnd 629 300 -Right
        Start-Sleep -Seconds 3
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "12-pump-dashboard.png")
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
    }

    Step "save and quit to title" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 2
        Invoke-GuiClick (Get-Window).Hwnd 629 430
        Start-Sleep -Seconds 8
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "13-title-screen.png")
    }

    Step "re-enter the world and verify the holdup persisted" {
        Invoke-GuiClick (Get-Window).Hwnd 629 283
        Start-Sleep -Seconds 4
        Invoke-GuiClick (Get-Window).Hwnd 629 140
        Start-Sleep -Milliseconds 600
        Invoke-GuiClick (Get-Window).Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "14-reentered.png")
        Send-GameCommand (Get-Window).Hwnd 'chemical flowsheet' $CommandSettleMs
        Send-GameCommand (Get-Window).Hwnd 'data get block 1 201 -2 container' 900
        Save-WindowScreenshot (Get-Window).Hwnd (Join-Path $OutDir "15-persistence.png")
    }
}
finally {
    Step "quit the client and collect its log" {
        & (Join-Path $PSScriptRoot "stop-client.ps1") | Out-Null
        Copy-Item (Join-Path $InstanceDir "logs\latest.log") (Join-Path $OutDir "latest.log") -Force -ErrorAction SilentlyContinue
        [pscustomobject]@{
            generated = (Get-Date).ToString('s')
            instance = $InstanceDir
            world = $SaveName
            steps = $steps
            duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
        } | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $OutDir "run.json") -Encoding utf8
    }
}

Write-Host ""
Write-Host ("GUI run finished: {0} steps, {1}s, evidence in {2}" -f `
    $steps.Count, [math]::Round(((Get-Date) - $started).TotalSeconds, 1), $OutDir)
