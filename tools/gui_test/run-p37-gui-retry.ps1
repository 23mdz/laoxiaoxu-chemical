# run-p37-gui-retry.ps1 - P3.7 retry: peat drop, salt output into inventory,
# product/recycling screenshots and tooltips without pause-screen overlap.
param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$SaveName = "p37-worldgen",
    [string]$OutDir = "",
    [int]$WorldLoadSeconds = 40
)
$ErrorActionPreference = "Stop"
if (-not $OutDir) { $OutDir = Join-Path $PSScriptRoot "evidence\p37" }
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
function Mining([int]$HoldMs = 1400) { Invoke-GuiClick $script:window.Hwnd 629 332 -Left -HoldMs $HoldMs; Start-Sleep -Milliseconds 600 }
function ResumeWorld {
    Cmd 'tp @s 16608.5 64 16366.5 180 45' 500
    Invoke-GuiClick $script:window.Hwnd 629 180
    Start-Sleep -Milliseconds 700
}
function OpenTable {
    Cmd 'setblock 16620 64 16368 minecraft:crafting_table replace' 500
    Cmd 'tp @s 16620.5 65 16369.5 180 45' 600
    Invoke-GuiClick $script:window.Hwnd 629 332 -Right
    Start-Sleep -Seconds 2
}
function CloseScreen { Invoke-PressKey 0x1B; Start-Sleep -Milliseconds 700 }
function OpenInv { Invoke-PressKey 0x45; Start-Sleep -Seconds 1 }
function CloseInv { Invoke-PressKey 0x45; Start-Sleep -Milliseconds 700 }

try {
    Note "launch client (1.37.0)" {
        & (Join-Path $PSScriptRoot "launch-client.ps1") -InstanceDir $InstanceDir -SkipJarUpdate
        $script:window = Find-GameWindow -TimeoutSeconds 60
        Focus-GameWindow $script:window.Hwnd -TopMost
        Set-GameWindowRect $script:window.Hwnd 0 0 1280 720
        Send-KeyboardLayoutEnUS $script:window.Hwnd | Out-Null
    }
    Note "enter p37-worldgen" {
        $log = Join-Path $InstanceDir "logs\latest.log"
        $deadline = (Get-Date).AddSeconds(180)
        while ((Get-Date) -lt $deadline) {
            if ((Test-Path $log) -and (Select-String -Path $log -Pattern "Sound engine started" -Quiet -ErrorAction SilentlyContinue)) { break }
            Start-Sleep -Seconds 3
        }
        Start-Sleep -Seconds 3
        Focus-GameWindow $script:window.Hwnd -TopMost
        Invoke-GuiClick $script:window.Hwnd 629 623
        Start-Sleep -Seconds 2
        Invoke-GuiClick $script:window.Hwnd 629 283
        Start-Sleep -Seconds 4
        Invoke-GuiClick $script:window.Hwnd 629 140
        Start-Sleep -Milliseconds 700
        Invoke-GuiClick $script:window.Hwnd 469 574
        Start-Sleep -Seconds $WorldLoadSeconds
        Snap "01-world.png"
    }
    Note "peat: stand 64, shovel down 3 blocks" {
        Cmd 'gamemode survival' 700
        Cmd 'item replace entity @s hotbar.0 with minecraft:iron_shovel' 500
        Cmd 'effect give @s minecraft:resistance 300 4 true' 300
        Cmd 'effect give @s minecraft:slow_falling 300 1 true' 300
        Cmd 'tp @s 16608.5 64 16366.5 180 90' 900
        Snap "20-peat-before.png"
        Mining 1200
        Mining 1200
        Mining 1600
        Snap "21-peat-mined.png"
        OpenInv
        Snap "22-peat-inventory.png"
        CloseInv
    }
    Note "salt chain: brine -> 2 salt -> inventory" {
        ResumeWorld
        Cmd 'item replace entity @s hotbar.0 with chemical:rock_salt 2' 500
        Cmd 'item replace entity @s hotbar.1 with air' 300
        Cmd 'item replace entity @s hotbar.3 with air' 300
        Cmd 'item replace entity @s hotbar.4 with air' 300
        Cmd 'chemical give substance water 480' 700
        OpenTable
        Snap "60-table.png"
        Invoke-GuiClick $script:window.Hwnd 484 466
        Invoke-GuiClick $script:window.Hwnd 528 216
        Invoke-GuiClick $script:window.Hwnd 560 216 -Right
        Invoke-GuiClick $script:window.Hwnd 520 466
        Invoke-GuiClick $script:window.Hwnd 592 216
        Start-Sleep -Seconds 1
        Snap "61-brine-recipe.png"
        Invoke-GuiClick $script:window.Hwnd 716 252
        Start-Sleep -Seconds 1
        Snap "62-brine-cursor.png"
        Invoke-GuiClick $script:window.Hwnd 592 466
        Invoke-GuiClick $script:window.Hwnd 592 466
        Invoke-GuiClick $script:window.Hwnd 528 216
        Start-Sleep -Seconds 1
        Snap "63-salt-recipe.png"
        Invoke-GuiClick $script:window.Hwnd 716 252
        Start-Sleep -Seconds 1
        Snap "64-salt-cursor.png"
        Invoke-GuiClick $script:window.Hwnd 628 466
        Start-Sleep -Milliseconds 700
        Snap "65-salt-stored.png"
        CloseScreen
        OpenInv
        Snap "66-salt-inventory.png"
        CloseInv
    }
    Note "product items and tooltips (no pause screen)" {
        Cmd 'give @s chemical:polymer_sheet 2' 300
        Cmd 'give @s chemical:polymer_pipe 2' 300
        Cmd 'give @s chemical:polymer_adhesive 1' 300
        Cmd 'give @s chemical:polymer_coating 1' 300
        Cmd 'give @s chemical:filter_membrane 1' 300
        Cmd 'give @s chemical:plastic_fuel 2' 300
        Cmd 'give @s chemical:plastic_waste 2' 300
        Cmd 'give @s chemical:polymer_insulation_block 1' 300
        OpenInv
        Snap "70-products.png"
        foreach ($slot in @(
            @{x=484;y=350;name="74-tooltip-sheet"},
            @{x=520;y=350;name="75-tooltip-pipe"},
            @{x=556;y=350;name="76-tooltip-adhesive"},
            @{x=592;y=350;name="77-tooltip-coating"},
            @{x=628;y=350;name="78-tooltip-filter"})) {
            Move-MouseToClient $script:window.Hwnd $slot.x $slot.y
            Start-Sleep -Milliseconds 700
            Snap $slot.name
        }
        CloseInv
    }
    Note "recycle: 2 waste -> 2 fuel, stored" {
        ResumeWorld
        Cmd 'item replace entity @s hotbar.0 with chemical:plastic_waste 2' 500
        Cmd 'item replace entity @s hotbar.2 with air' 300
        OpenTable
        Invoke-GuiClick $script:window.Hwnd 484 466
        Invoke-GuiClick $script:window.Hwnd 528 216
        Invoke-GuiClick $script:window.Hwnd 560 216
        Start-Sleep -Seconds 1
        Snap "71-recycle-recipe.png"
        Invoke-GuiClick $script:window.Hwnd 716 252
        Invoke-GuiClick $script:window.Hwnd 592 466
        Start-Sleep -Milliseconds 700
        Snap "72-fuel-stored.png"
        CloseScreen
        OpenInv
        Snap "73-products-fuel.png"
        CloseInv
    }
    Note "quit" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Snap "80-pause.png"
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 8
        Snap "81-title.png"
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
        $b = Join-Path $InstanceDir $backup
        $t = Join-Path $InstanceDir ($backup -replace '\.p3-gui-backup$', '')
        if (Test-Path $b) { Copy-Item $b $t -Force -ErrorAction SilentlyContinue }
    }
    Copy-Item (Join-Path $InstanceDir "logs\latest.log") (Join-Path $OutDir "latest.log") -Force -ErrorAction SilentlyContinue
    $jar = Join-Path $InstanceDir "mods\chemical-1.37.0.jar"
    $jarInfo = if (Test-Path $jar) { [ordered]@{ path = $jar; bytes = (Get-Item $jar).Length; sha256 = (Get-FileHash $jar -Algorithm SHA256).Hash } } else { $null }
    [ordered]@{
        generated = (Get-Date).ToString('s'); script = "tools/gui_test/run-p37-gui-retry.ps1"; world = $SaveName
        steps = $script:steps; mod_jar = $jarInfo; error = $script:errorMessage
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    } | ConvertTo-Json -Depth 8 | Set-Content (Join-Path $OutDir "run.json") -Encoding utf8
    if ($script:errorMessage) { exit 1 }
}
Write-Host ("P3.7 retry done: " + $OutDir)
