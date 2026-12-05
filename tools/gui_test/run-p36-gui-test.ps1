# run-p36-gui-test.ps1 - P3.6-6 real-client acceptance for multi-channel
# reactions (toluene nitration) and the route browser.
#
# The client world p3-gui-line is reused (P3.5 datapack already present).  At
# x=40,z=0 the script builds a beaker on a heating mantle, charges toluene +
# nitric acid + sulfuric acid + water at 85 C, waits for the channel table, then:
#   * right-clicks the vessel -> ReactorScreen basic channel table (name/rate/
#     cumulative) and clicks the advanced tier -> conditions/catalyst activity;
#   * opens the lab manual -> Routes -> RouteScreen, screenshots the target/route
#     tree, toggles Advanced, and runs /chemical routes ethyl_acetate 4;
#   * saves, quits, re-enters and re-opens the vessel/guide to show the restored
#     interface (and the per-session cumulative reset).
#
# Evidence: tools/gui_test/evidence/p36/ (screenshots, latest.log, run.json).
# Only tools/gui_test/** is written; the client is closed in finally.

param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$SaveName = "p3-gui-line",
    [string]$OutDir = "",
    [int]$WorldLoadSeconds = 40,
    [int]$ReactionWaitSeconds = 35
)

$ErrorActionPreference = "Stop"
if (-not $OutDir) { $OutDir = Join-Path $PSScriptRoot "evidence\p36" }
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
function CloseScreen { Invoke-PressKey 0x1B; Start-Sleep -Milliseconds 700 }
function OpenVesselScreen {
    Cmd 'item replace entity @s hotbar.0 with chemical:config_wand' 600
    Cmd 'tp @s 40.5 200 1.5 180 7' 600
    Invoke-GuiClick $script:window.Hwnd 629 332 -Right
    Start-Sleep -Seconds 2
}
function OpenGuide {
    # If the previous Escape actually opened the pause menu (no world screen
    # was open), the first command is rejected and this click resumes the game.
    Cmd 'tp @s 40.5 200 1.5 180 -60' 600
    Invoke-GuiClick $script:window.Hwnd 629 180
    Start-Sleep -Seconds 1
    Cmd 'tp @s 40.5 200 1.5 180 -60' 500
    Cmd 'item replace entity @s hotbar.0 with chemical:lab_manual' 700
    Invoke-GuiClick $script:window.Hwnd 629 332 -Right
    Start-Sleep -Seconds 2
}

try {
    Note "launch client with the P3.6 jar" {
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
        Snap "00-world-list.png"
    }
    Note "enter $SaveName, build and charge the multi-channel beaker" {
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "01-world-loaded.png"
        Cmd 'fill 38 200 -2 43 204 2 air replace' 700
        Cmd 'fill 38 199 -2 43 199 2 stone replace' 700
        Cmd 'setblock 40 200 0 chemical:heating_mantle replace' 500
        # The mantle defaults to a 250 C target. Turn it off BEFORE the beaker
        # is placed, otherwise it heats the freshly charged vessel during the
        # multi-command charge and nitric acid decomposes before the toluene
        # nitration channels can compile.
        Cmd 'data merge block 40 200 0 {targetTemperature:22.0,powerWatts:0}' 500
        Cmd 'setblock 40 201 0 chemical:beaker replace' 500
        # Short commands only: a single data-merge NBT longer than 256 chars is
        # rejected by the chat command limit, so set the container and append
        # each species separately.
        Cmd 'data merge block 40 201 0 {apparatus:"beaker",container:{capacity:5000,sealed:1b,temperature:85.0,pressureBoostKpa:0.0}}' 700
        Cmd 'data modify block 40 201 0 container.contents append value {id:"toluene",mass:9.214,purity:1.0,dissolved:0b,ground:0b}' 600
        Cmd 'data modify block 40 201 0 container.contents append value {id:"nitric_acid",mass:6.301,purity:1.0,dissolved:0b,ground:0b}' 600
        Cmd 'data modify block 40 201 0 container.contents append value {id:"sulfuric_acid",mass:50.0,purity:1.0,dissolved:0b,ground:0b}' 600
        Cmd 'data modify block 40 201 0 container.contents append value {id:"water",mass:1000.0,purity:1.0,dissolved:0b,ground:0b}' 600
        Cmd 'data merge block 40 200 0 {targetTemperature:85.0,powerWatts:0}' 900
        Cmd 'data get block 40 201 0 container' 1000
        Snap "02c-charge.png"
        Cmd 'data get block 40 200 0' 800
        Snap "02b-mantle.png"
        Cmd 'tp @s 40.5 200 1.5 180 7' 500
        Snap "02-rig-built.png"
        Cmd 'chemical debug reactor' 1000
        Snap "03-vessel-debug.png"
        Write-Host ("waiting {0} s for the channel table ..." -f $ReactionWaitSeconds)
        Start-Sleep -Seconds $ReactionWaitSeconds
        Cmd 'data get block 40 201 0 container' 1200
        Snap "04-vessel-contents.png"
    }
    Note "ReactorScreen basic channel table + advanced tier" {
        OpenVesselScreen
        Snap "10-reactor-basic.png"
        Invoke-GuiClick $script:window.Hwnd 532 548
        Start-Sleep -Seconds 2
        Snap "11-reactor-advanced.png"
        CloseScreen
        Snap "12-reactor-closed.png"
    }
    Note "GuideScreen -> Routes / RouteScreen" {
        OpenGuide
        Snap "20-guide.png"
        Invoke-GuiClick $script:window.Hwnd 842 142
        Start-Sleep -Seconds 3
        Snap "21-routescreen-basic.png"
        Invoke-GuiClick $script:window.Hwnd 822 570
        Start-Sleep -Seconds 2
        Snap "22-routescreen-advanced.png"
        # one target step (targets are ordered by the browser; keep the raw
        # screen evidence even if the first target is not ethyl acetate)
        Invoke-GuiClick $script:window.Hwnd 384 570
        Start-Sleep -Seconds 2
        Snap "23-routescreen-next-target.png"
        CloseScreen
        Cmd 'chemical routes ethyl_acetate 4' 1500
        Snap "24-routes-command.png"
    }
    Note "save, quit, re-enter and verify the restored interface" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Snap "30-pause.png"
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 10
        Snap "31-title.png"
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
        Snap "40-reentered.png"
        OpenVesselScreen
        Snap "41-reactor-after-reentry.png"
        CloseScreen
        Cmd 'data get block 40 201 0 container' 1200
        Snap "42-contents-after-reentry.png"
        Cmd 'chemical debug reactor' 1000
        Snap "43-debug-after-reentry.png"
        OpenGuide
        Invoke-GuiClick $script:window.Hwnd 842 142
        Start-Sleep -Seconds 3
        Snap "44-routes-after-reentry.png"
        CloseScreen
    }
    Note "quit to title and close client" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 8
        Snap "45-title-final.png"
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
    $jar = Join-Path $InstanceDir "mods\chemical-1.36.0.jar"
    $jarInfo = $null
    if (Test-Path $jar) { $jarInfo = [ordered]@{ path = $jar; bytes = (Get-Item $jar).Length; sha256 = (Get-FileHash $jar -Algorithm SHA256).Hash } }
    [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-p36-gui-test.ps1"
        world = $SaveName
        reaction = "p36_toluene_nitration_o_p (toluene 9.214 g + nitric_acid 6.301 g + sulfuric_acid 50 g + water 1000 g, 85 C)"
        devices = @("ReactorScreen", "GuideScreen", "RouteScreen")
        window = "1280x720 outer, guiScale=2"
        mod_jar = $jarInfo
        steps = $script:steps
        error = $script:errorMessage
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    } | ConvertTo-Json -Depth 8 | Set-Content (Join-Path $OutDir "run.json") -Encoding utf8
    if ($script:errorMessage) { exit 1 }
}
Write-Host ("P3.6 GUI run finished, evidence in " + $OutDir)
