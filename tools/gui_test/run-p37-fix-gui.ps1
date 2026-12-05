param([string]$InstanceDir='D:\hmcl\.minecraft\versions\ch-test')
$ErrorActionPreference='Stop'
$Out='F:\mod\Chemical\tools\gui_test\evidence\p37\retry2'; New-Item -ItemType Directory -Force -Path $Out|Out-Null
. 'F:\mod\Chemical\tools\gui_test\gui-driver.ps1'; Initialize-GuiDriver
$w=$null;$err=$null
function Snap($n){Save-WindowScreenshot $w.Hwnd (Join-Path $Out $n)|Out-Null}
function C($c){Send-GameCommand $w.Hwnd $c 800}
function ShiftClick($x,$y){Invoke-KeyDown 0x10;Invoke-GuiClick $w.Hwnd $x $y;Invoke-KeyUp 0x10;Start-Sleep -Milliseconds 500}
function OpenTable{
  C 'setblock 16620 64 16368 minecraft:crafting_table replace'
  C 'tp @s 16620.5 65 16369.5 180 45'
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
}
function CloseTable{Invoke-PressKey 0x1B;Start-Sleep -Milliseconds 800}
function InvOpen{Invoke-PressKey 0x45;Start-Sleep 1}
function InvClose{Invoke-PressKey 0x45;Start-Sleep -Milliseconds 800}
try{
  & 'F:\mod\Chemical\tools\gui_test\launch-client.ps1' -InstanceDir $InstanceDir -SkipJarUpdate
  $w=Find-GameWindow -TimeoutSeconds 60;Focus-GameWindow $w.Hwnd -TopMost;Set-GameWindowRect $w.Hwnd 0 0 1280 720;Send-KeyboardLayoutEnUS $w.Hwnd|Out-Null
  $log=Join-Path $InstanceDir 'logs\latest.log';$d=(Get-Date).AddSeconds(180)
  while((Get-Date)-lt $d){if((Test-Path $log)-and(Select-String $log -Pattern 'Sound engine started' -Quiet -ErrorAction SilentlyContinue)){break};Start-Sleep 3}
  Start-Sleep 3
  Invoke-GuiClick $w.Hwnd 629 623;Start-Sleep 2
  Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4
  Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  Snap '00-world.png'
  C 'gamemode survival'
  # --- salt brine -> 2 salt, store via hotbar2 then shift-click output
  C 'item replace entity @s hotbar.0 with chemical:rock_salt 2'
  C 'item replace entity @s hotbar.1 with air'
  C 'item replace entity @s hotbar.2 with air'
  C 'chemical give substance water 480'
  OpenTable
  Invoke-GuiClick $w.Hwnd 484 466
  Invoke-GuiClick $w.Hwnd 528 216
  Invoke-GuiClick $w.Hwnd 560 216 -Right
  Invoke-GuiClick $w.Hwnd 520 466
  Invoke-GuiClick $w.Hwnd 592 216
  Start-Sleep 1
  Snap '10-brine-recipe.png'
  Invoke-GuiClick $w.Hwnd 716 252;Start-Sleep 1
  Snap '11-brine-cursor.png'
  Invoke-GuiClick $w.Hwnd 556 466;Start-Sleep 1
  Snap '12-brine-hotbar2.png'
  Invoke-GuiClick $w.Hwnd 556 466
  Invoke-GuiClick $w.Hwnd 528 216
  Start-Sleep 1
  Snap '13-salt-recipe.png'
  ShiftClick 716 252
  Start-Sleep 1
  Snap '14-salt-shift.png'
  CloseTable
  InvOpen
  Snap '15-salt-inventory.png'
  InvClose
  # --- 2 separate waste stacks -> fuel, shift-click output
  C 'item replace entity @s hotbar.0 with chemical:plastic_waste 1'
  C 'item replace entity @s hotbar.1 with chemical:plastic_waste 1'
  OpenTable
  Invoke-GuiClick $w.Hwnd 484 466
  Invoke-GuiClick $w.Hwnd 528 216
  Invoke-GuiClick $w.Hwnd 520 466
  Invoke-GuiClick $w.Hwnd 560 216
  Start-Sleep 1
  Snap '20-fuel-recipe.png'
  ShiftClick 716 252
  Start-Sleep 1
  Snap '21-fuel-shift.png'
  CloseTable
  InvOpen
  Snap '22-fuel-inventory.png'
  InvClose
  # --- product use 1: 2 sheets -> pipe (shift)
  C 'item replace entity @s hotbar.0 with chemical:polymer_sheet 1'
  C 'item replace entity @s hotbar.1 with chemical:polymer_sheet 1'
  OpenTable
  Invoke-GuiClick $w.Hwnd 484 466
  Invoke-GuiClick $w.Hwnd 528 216
  Invoke-GuiClick $w.Hwnd 520 466
  Invoke-GuiClick $w.Hwnd 560 216
  Start-Sleep 1
  Snap '30-pipe-recipe.png'
  ShiftClick 716 252
  Start-Sleep 1
  Snap '31-pipe-shift.png'
  CloseTable
  # --- product use 2: synthetic fiber + sheet -> filter
  C 'item replace entity @s hotbar.0 with chemical:synthetic_fiber 1'
  C 'item replace entity @s hotbar.1 with chemical:polymer_sheet 1'
  OpenTable
  Invoke-GuiClick $w.Hwnd 484 466
  Invoke-GuiClick $w.Hwnd 528 216
  Invoke-GuiClick $w.Hwnd 520 466
  Invoke-GuiClick $w.Hwnd 560 216
  Start-Sleep 1
  Snap '40-filter-recipe.png'
  ShiftClick 716 252
  Start-Sleep 1
  Snap '41-filter-shift.png'
  CloseTable
  InvOpen
  Snap '42-products-after.png'
  InvClose
  # --- quit
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 8
}catch{$err=$_.Exception.Message;Write-Host "ERROR $err";try{Snap 'error.png'}catch{}}finally{
  try{& 'F:\mod\Chemical\tools\gui_test\stop-client.ps1'|Out-Null}catch{}
  foreach($b in @('options.txt.p3-gui-backup','servers.dat.p3-gui-backup')){$bp=Join-Path $InstanceDir $b;$tp=Join-Path $InstanceDir ($b -replace '\.p3-gui-backup$','');if(Test-Path $bp){Copy-Item $bp $tp -Force -ErrorAction SilentlyContinue}}
  Copy-Item (Join-Path $InstanceDir 'logs\latest.log') (Join-Path $Out 'latest.log') -Force -ErrorAction SilentlyContinue
  [ordered]@{generated=(Get-Date).ToString('s');script='tools/gui_test/run-p37-fix-gui.ps1';error=$err;jar=(Get-FileHash (Join-Path $InstanceDir 'mods\chemical-1.40.0.jar') -Algorithm SHA256).Hash}|ConvertTo-Json|Set-Content (Join-Path $Out 'run.json') -Encoding utf8
  if($err){exit 1}
}
Write-Host "P37 fix GUI done $Out"
