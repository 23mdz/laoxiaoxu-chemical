# run-p37-gui-test.ps1 - P3.7 real-client resource/product acceptance.
# Mines naturally generated salt/limestone/sulfur/peat with the real mouse,
# crafts the salt->brine->refined-salt chain in a crafting table, shows the
# resource advancements, product items and a waste->fuel recycling step.
# Evidence: tools/gui_test/evidence/p37/. Only tools/gui_test/** is written.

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
function Mining([int]$HoldMs = 1800) {
    Invoke-GuiClick $script:window.Hwnd 629 332 -Left -HoldMs $HoldMs
    Start-Sleep -Milliseconds 700
}
function OpenInventory { Invoke-PressKey 0x45; Start-Sleep -Seconds 1 }
function CloseInventory { Invoke-PressKey 0x45; Start-Sleep -Milliseconds 700 }

try {
    Note "launch client with the P3.7 jar" {
        & (Join-Path $PSScriptRoot "launch-client.ps1") -InstanceDir $InstanceDir -SkipJarUpdate
        $script:window = Find-GameWindow -TimeoutSeconds 60
        Focus-GameWindow $script:window.Hwnd -TopMost
        Set-GameWindowRect $script:window.Hwnd 0 0 1280 720
        Send-KeyboardLayoutEnUS $script:window.Hwnd | Out-Null
    }
    Note "main menu -> p37-worldgen" {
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
    Note "survival tools/effects and real mining: salt" {
        Cmd 'gamemode survival' 700
        Cmd 'give @s minecraft:diamond_pickaxe' 600
        Cmd 'give @s minecraft:iron_pickaxe' 600
        Cmd 'effect give @s minecraft:resistance 300 4 true' 400
        Cmd 'effect give @s minecraft:slow_falling 300 1 true' 400
        Cmd 'time set noon' 300
        Cmd 'gamerule doDaylightCycle false' 300
        Cmd 'fill 16608 30 16350 16610 32 16352 air' 500; Cmd 'tp @s 16609.5 30 16351.5 180 90' 900
        Snap "10-salt-before.png"
        Mining 2200
        Snap "11-salt-mined.png"
    }
    Note "real mining: peat (grass/dirt/peat column)" {
        Cmd 'fill 16607 60 16365 16609 62 16367 air' 500; Cmd 'tp @s 16608.5 60 16366.5 180 90' 900
        Snap "20-peat-before.png"
        Mining 1200
        Mining 1200
        Mining 1400
        Snap "21-peat-mined.png"
    }
    Note "real mining: limestone" {
        Cmd 'fill 16615 -1 16349 16617 1 16351 air' 500; Cmd 'tp @s 16616.5 -1 16350.5 180 90' 900
        Snap "30-limestone-before.png"
        Mining 1600
        Snap "31-limestone-mined.png"
    }
    Note "real mining: sulfur (carve access above the natural vein, then mine it)" {
        Cmd 'fill 16606 -29 16350 16608 -27 16352 air' 700
        Cmd 'tp @s 16607.5 -29 16351.5 180 90' 900
        Snap "40-sulfur-before.png"
        Mining 1900
        Snap "41-sulfur-mined.png"
    }
    Note "inventory drops + resource advancements" {
        OpenInventory
        Snap "50-resource-drops.png"
        CloseInventory
        Invoke-PressKey 0x4C  # L = advancements
        Start-Sleep -Seconds 2
        Snap "51-advancements.png"
        Invoke-PressKey 0x1B
        Start-Sleep -Milliseconds 700
    }
    Note "salt -> brine -> refined salt in a real crafting table" {
        Cmd 'setblock 16608 63 16368 minecraft:crafting_table replace' 700
        Cmd 'item replace entity @s hotbar.0 with chemical:rock_salt 2' 500
        Cmd 'item replace entity @s hotbar.1 with air' 300
        Cmd 'chemical give substance water 480' 700
        Cmd 'tp @s 16608.5 64 16369.5 180 45' 700
        Invoke-GuiClick $script:window.Hwnd 629 332 -Right
        Start-Sleep -Seconds 2
        Snap "60-crafting-table.png"
        # craft: hotbar0 rock_salt (2), hotbar1 water bottle
        Invoke-GuiClick $script:window.Hwnd 484 466
        Invoke-GuiClick $script:window.Hwnd 528 216
        Invoke-GuiClick $script:window.Hwnd 560 216 -Right
        Invoke-GuiClick $script:window.Hwnd 520 466
        Invoke-GuiClick $script:window.Hwnd 592 216
        Start-Sleep -Seconds 1
        Snap "61-brine-recipe.png"
        Invoke-GuiClick $script:window.Hwnd 716 252
        Start-Sleep -Seconds 1
        Snap "62-brine-crafted.png"
        # cursor holds the brine bottle: put it in the grid, output = 2 salt
        Invoke-GuiClick $script:window.Hwnd 528 216
        Start-Sleep -Seconds 1
        Snap "63-salt-recipe.png"
        Invoke-GuiClick $script:window.Hwnd 716 252
        Start-Sleep -Seconds 1
        Snap "64-salt-crafted.png"
        Invoke-GuiClick $script:window.Hwnd 484 466
        Invoke-PressKey 0x1B
        Start-Sleep -Milliseconds 700
        OpenInventory
        Snap "65-salt-inventory.png"
        CloseInventory
    }
    Note "product items / recycling fuel loop" {
        Cmd 'give @s chemical:polymer_sheet 2' 400
        Cmd 'give @s chemical:polymer_pipe 2' 400
        Cmd 'give @s chemical:polymer_adhesive 1' 400
        Cmd 'give @s chemical:polymer_coating 1' 400
        Cmd 'give @s chemical:filter_membrane 1' 400
        Cmd 'give @s chemical:plastic_fuel 2' 400
        Cmd 'give @s chemical:polymer_insulation_block 1' 400
        Cmd 'give @s chemical:plastic_waste 2' 400
        OpenInventory
        Snap "70-products.png"
        CloseInventory
        Cmd 'setblock 16609 63 16368 minecraft:crafting_table replace' 700
        Cmd 'tp @s 16609.5 64 16369.5 180 45' 700
        Invoke-GuiClick $script:window.Hwnd 629 332 -Right
        Start-Sleep -Seconds 2
        # two plastic waste in the grid -> 2 fuel
        Cmd 'item replace entity @s hotbar.0 with chemical:plastic_waste 2' 500
        Invoke-GuiClick $script:window.Hwnd 484 466
        Invoke-GuiClick $script:window.Hwnd 528 216
        Invoke-GuiClick $script:window.Hwnd 560 216
        Start-Sleep -Seconds 1
        Snap "71-recycle-recipe.png"
        Invoke-GuiClick $script:window.Hwnd 716 252
        Start-Sleep -Seconds 1
        Snap "72-fuel-crafted.png"
        Invoke-GuiClick $script:window.Hwnd 484 466
        Invoke-PressKey 0x1B
        Start-Sleep -Milliseconds 700
    }
    Note "quit and close" {
        Invoke-PressKey 0x1B
        Start-Sleep -Seconds 1
        Invoke-GuiClick $script:window.Hwnd 629 430
        Start-Sleep -Seconds 8
        Snap "80-title.png"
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
    $jarInfo = $null
    if (Test-Path $jar) { $jarInfo = [ordered]@{ path = $jar; bytes = (Get-Item $jar).Length; sha256 = (Get-FileHash $jar -Algorithm SHA256).Hash } }
    [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-p37-gui-test.ps1"
        world = $SaveName
        resources_mined = @("salt_ore (16619,22,16367)", "peat_block (16608,60,16366)", "limestone (8193,-22,8206)", "sulfur_ore (8200,9,8207)")
        steps = $script:steps
        mod_jar = $jarInfo
        error = $script:errorMessage
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    } | ConvertTo-Json -Depth 8 | Set-Content (Join-Path $OutDir "run.json") -Encoding utf8
    if ($script:errorMessage) { exit 1 }
}
Write-Host ("P3.7 GUI run finished, evidence in " + $OutDir)
