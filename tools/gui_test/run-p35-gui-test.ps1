# run-p35-gui-test.ps1 - P3.5-6a real-client GUI acceptance for the five P3.5
# devices (pfr_reactor, extractor, crystallizer, dryer, distillation_column).
#
# The client world p3-gui-line is loaded with the extended scenario datapack:
# the five independent rigs are built by p3_gui_test:build_p35 at world load
# (PFR line, extractor line, crystalliser line, dryer line, distillation line,
# all directly adjacent like the ServerLevel tests). This script:
#   * resets the rig charge/settings with /function p3_gui_test:reset_p35;
#   * for every device: real right-click GUI, advanced metrics panel, one
#     parameter click, screenshot, then /chemical flowsheet commit true;
#   * waits, reopens every GUI (running metrics/status), reads feed/product
#     containers with /data get;
#   * saves, quits to title, re-enters and re-checks a PFR and the distillation
#     column panel + holdup.
#
# Evidence: tools/gui_test/evidence/p35/ (screenshots, latest.log, run.json).
# Only tools/gui_test/** is written; the client is always closed in finally.

param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$SaveName = "p3-gui-line",
    [string]$OutDir = "",
    [int]$WorldLoadSeconds = 45
)

$ErrorActionPreference = "Stop"
if (-not $OutDir) { $OutDir = Join-Path $PSScriptRoot "evidence\p35" }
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
function Cmd([string]$Command, [int]$SettleMs = 900) { Send-GameCommand $script:window.Hwnd $Command $SettleMs }
function OpenDevice([string]$View) {
    Cmd ('tp @s ' + $View) 700
    Invoke-GuiClick $script:window.Hwnd 629 332 -Right
    Start-Sleep -Seconds 2
}
function CloseGui { Invoke-PressKey 0x1B; Start-Sleep -Milliseconds 900 }

# Device data: GUI stance, advanced-toggle pixel, parameter + button pixel.
$DEVICES = @(
    @{ name = "pfr";            view = "28.5 200 2.5 180 3";  adv = @(842, 184); param = @(614, 270) },
    @{ name = "extractor";      view = "28.5 200 6.5 180 3";  adv = @(842, 184); param = @(614, 314) },
    @{ name = "crystallizer";   view = "28.5 200 10.5 180 3"; adv = @(842, 184); param = @(570, 226) },
    @{ name = "dryer";          view = "28.5 200 14.5 180 3"; adv = @(842, 184); param = @(614, 226) },
    @{ name = "distillation";   view = "28.5 200 18.5 180 3"; adv = @(882, 136); param = @(576, 248) }
)
$CONTAINERS = @{
    pfr          = @{ feed = "26 201 0";  unit = "28 201 0";  product = "29 201 0" }
    extractor    = @{ feed = "26 201 4";  unit = "28 201 4";  product = "29 201 4"; second = "28 200 4" }
    crystallizer = @{ feed = "26 201 8";  unit = "28 201 8";  product = "29 201 8"; second = "28 200 8" }
    dryer        = @{ feed = "26 201 12"; unit = "28 201 12"; product = "29 201 12" }
    distillation = @{ feed = "26 201 16"; unit = "28 201 16"; product = "28 202 16"; second = "28 200 16" }
}

try {
    Note "launch client with the deployed P3.5 jar" {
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
        Snap "01-world-list.png"
    }
    Note "enter $SaveName and reset the P3.5 rigs" {
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "02-world-loaded.png"
        Cmd 'function p3_gui_test:reset_p35' 1200
        Cmd 'tp @s 31.5 200 8.5 270 5' 700
        Snap "03-p35-rig-overview.png"
    }

    Note "five device GUIs: advanced panel, one parameter click, then commit" {
        foreach ($device in $DEVICES) {
            $name = $device.name
            OpenDevice $device.view
            Invoke-GuiClick $script:window.Hwnd $device.adv[0] $device.adv[1]
            Start-Sleep -Seconds 1
            Snap ("10-{0}-panel.png" -f $name)
            Invoke-GuiClick $script:window.Hwnd $device.param[0] $device.param[1]
            Start-Sleep -Seconds 2
            Snap ("11-{0}-param.png" -f $name)
            CloseGui
            Cmd 'chemical flowsheet commit true' 1000
            Snap ("12-{0}-commit.png" -f $name)
        }
    }

    Note "run all five committed networks for 25 s" {
        Cmd 'tp @s 9.5 200 1.5 180 -14' 700
        Start-Sleep -Seconds 25
        Cmd 'tp @s 31.5 200 8.5 270 5' 700
        Snap "20-after-25s.png"
    }

    Note "running metrics + feed/product containers for every device" {
        foreach ($device in $DEVICES) {
            $name = $device.name
            $pos = $CONTAINERS[$name]
            OpenDevice $device.view
            Invoke-GuiClick $script:window.Hwnd $device.adv[0] $device.adv[1]
            Start-Sleep -Seconds 1
            Snap ("30-{0}-running.png" -f $name)
            CloseGui
            if ($name -eq "pfr" -or $name -eq "distillation") {
                Cmd 'chemical flowsheet report' 1200
                Snap ("31-{0}-report.png" -f $name)
            }
            Cmd ('data get block ' + $pos.feed + ' container') 1000
            Snap ("32-{0}-feed.png" -f $name)
            Cmd ('data get block ' + $pos.unit + ' container') 1000
            Snap ("33-{0}-unit.png" -f $name)
            Cmd ('data get block ' + $pos.product + ' container') 1000
            Snap ("34-{0}-product.png" -f $name)
            if ($pos.ContainsKey("second")) {
                Cmd ('data get block ' + $pos.second + ' container') 1000
                Snap ("35-{0}-second-product.png" -f $name)
            }
        }
    }

    Note "save and quit to title" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Snap "40-pause-menu.png"
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 10
        Snap "41-title-screen.png"
    }

    Note "re-enter and verify PFR + distillation holdup/GUI" {
        Invoke-GuiClick $script:window.Hwnd 629 283
        Start-Sleep -Seconds 4
        Invoke-GuiClick $script:window.Hwnd 629 62
        Start-Sleep -Milliseconds 300
        Invoke-KeyDown 0x11; Invoke-PressKey 0x41; Invoke-KeyUp 0x11; Invoke-PressKey 0x08
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "50-reentered.png"
        OpenDevice "28.5 200 2.5 180 3"
        Invoke-GuiClick $script:window.Hwnd 842 184
        Start-Sleep -Seconds 1
        Snap "51-pfr-after-reentry.png"
        CloseGui
        Cmd 'data get block 29 201 0 container' 1000
        Snap "52-pfr-product-after-reentry.png"
        OpenDevice "28.5 200 18.5 180 3"
        Invoke-GuiClick $script:window.Hwnd 882 136
        Start-Sleep -Seconds 1
        Snap "53-distillation-after-reentry.png"
        CloseGui
        Cmd 'data get block 28 202 16 container' 1000
        Snap "54-distillate-after-reentry.png"
    }

    Note "quit to title and close client" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 8
        Snap "55-title-screen-final.png"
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
        if (Test-Path $backupPath) { Copy-Item $backupPath $targetPath -Force -ErrorAction SilentlyContinue }
    }
    Copy-Item (Join-Path $InstanceDir "logs\latest.log") (Join-Path $OutDir "latest.log") -Force -ErrorAction SilentlyContinue
    $jar = Join-Path $InstanceDir "mods\chemical-1.35.0.jar"
    $jarInfo = $null
    if (Test-Path $jar) {
        $jarInfo = [ordered]@{ path = $jar; bytes = (Get-Item $jar).Length; sha256 = (Get-FileHash $jar -Algorithm SHA256).Hash }
    }
    [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-p35-gui-test.ps1"
        world = $SaveName
        devices = @("pfr_reactor", "extractor", "crystallizer", "dryer", "distillation_column")
        window = "1280x720 outer, guiScale=2"
        mod_jar = $jarInfo
        steps = $script:steps
        error = $script:errorMessage
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    } | ConvertTo-Json -Depth 8 | Set-Content (Join-Path $OutDir "run.json") -Encoding utf8
    if ($script:errorMessage) { exit 1 }
}
Write-Host ("P3.5 GUI run finished, evidence in " + $OutDir)
