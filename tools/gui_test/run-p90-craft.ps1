param([string]$InstanceDir='D:\hmcl\.minecraft\versions\ch-test')
$ErrorActionPreference='Stop'
$Out='F:\mod\Chemical\tools\gui_test\evidence\p37\retry3'; New-Item -ItemType Directory -Force -Path $Out|Out-Null
. 'F:\mod\Chemical\tools\gui_test\gui-driver.ps1'; Initialize-GuiDriver
$w=$null;$err=$null
function Snap($n){Save-WindowScreenshot $w.Hwnd (Join-Path $Out $n)|Out-Null}
function C($c){Send-GameCommand $w.Hwnd $c 850}
function Foreground{
  [P3GuiNative]::ShowWindow($w.Hwnd,9)|Out-Null
  [P3GuiNative]::BringWindowToTop($w.Hwnd)|Out-Null
  [P3GuiNative]::SetForegroundWindow($w.Hwnd)|Out-Null
  Start-Sleep -Milliseconds 250
}
function Click($x,$y,$right=$false){Foreground; if($right){Invoke-GuiClick $w.Hwnd $x $y -Right}else{Invoke-GuiClick $w.Hwnd $x $y -Left}; Start-Sleep -Milliseconds 250}
function OpenTable{
  C 'setblock 20 101 20 minecraft:crafting_table replace'
  C 'tp @s 20.5 101 21.5 180 48'
  Foreground; Invoke-GuiClick $w.Hwnd 629 332 -Right; Start-Sleep 2
}
try{
  & 'F:\mod\Chemical\tools\gui_test\launch-client.ps1' -InstanceDir $InstanceDir -SkipJarUpdate
  $w=Find-GameWindow -TimeoutSeconds 60;Focus-GameWindow $w.Hwnd -TopMost;Set-GameWindowRect $w.Hwnd 0 0 1280 720;Send-KeyboardLayoutEnUS $w.Hwnd|Out-Null
  $log=Join-Path $InstanceDir 'logs\latest.log';$d=(Get-Date).AddSeconds(180)
  while((Get-Date)-lt $d){if((Test-Path $log)-and(Select-String $log -Pattern 'Sound engine started' -Quiet -ErrorAction SilentlyContinue)){break};Start-Sleep 3};Start-Sleep 3
  Invoke-GuiClick $w.Hwnd 629 623;Start-Sleep 2
  Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4
  Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  Snap '00-world.png'
  C 'gamemode survival'
  C 'fill 19 100 19 22 100 22 minecraft:stone replace'
  C 'item replace entity @s hotbar.0 with chemical:rock_salt 2'
  C 'item replace entity @s hotbar.1 with air'
  C 'item replace entity @s hotbar.2 with air'
  C 'item replace entity @s hotbar.3 with air'
  C 'item replace entity @s hotbar.4 with air'
  C 'clear @s'
  C 'item replace entity @s hotbar.0 with chemical:rock_salt 2'
  C 'chemical give substance water 480'
  OpenTable
  Snap '10-table.png'
  Click 484 466
  Click 528 216
  Click 560 216 $true
  Start-Sleep 1
  Snap '11-brine-grid.png'
  Click 520 466
  Click 592 216
  Start-Sleep 1
  Snap '12-brine-recipe.png'
  Click 716 252
  Start-Sleep 1
  Snap '13-brine-cursor.png'
  Click 484 350
  Start-Sleep 1
  Snap '14-brine-stored.png'
  Click 484 350
  Click 528 216
  Start-Sleep 1
  Snap '15-salt-recipe.png'
  Click 716 252
  Start-Sleep 1
  Snap '16-salt-cursor.png'
  Click 520 350
  Start-Sleep 1
  Snap '17-salt-stored.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-PressKey 0x45;Start-Sleep 1
  Snap '18-salt-inventory.png'
  Invoke-PressKey 0x45;Start-Sleep 1
  # recycle 2 separate waste stacks -> fuel
  C 'item replace entity @s hotbar.3 with chemical:plastic_waste 1'
  C 'item replace entity @s hotbar.4 with chemical:plastic_waste 1'
  C 'item replace entity @s hotbar.0 with air'
  OpenTable
  Click 592 466
  Click 528 216
  Click 628 466
  Click 560 216
  Start-Sleep 1
  Snap '20-fuel-recipe.png'
  Click 716 252
  Start-Sleep 1
  Snap '21-fuel-cursor.png'
  Click 556 350
  Start-Sleep 1
  Snap '22-fuel-stored.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-PressKey 0x45;Start-Sleep 1
  Snap '23-fuel-inventory.png'
  Invoke-PressKey 0x45;Start-Sleep 1
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 8
}catch{$err=$_.Exception.Message;Write-Host "ERROR $err";try{Snap 'error.png'}catch{}}finally{
  try{& 'F:\mod\Chemical\tools\gui_test\stop-client.ps1'|Out-Null}catch{}
  foreach($b in @('options.txt.p3-gui-backup','servers.dat.p3-gui-backup')){$bp=Join-Path $InstanceDir $b;$tp=Join-Path $InstanceDir ($b -replace '\.p3-gui-backup$','');if(Test-Path $bp){Copy-Item $bp $tp -Force -ErrorAction SilentlyContinue}}
  Copy-Item (Join-Path $InstanceDir 'logs\latest.log') (Join-Path $Out 'latest.log') -Force -ErrorAction SilentlyContinue
  [ordered]@{generated=(Get-Date).ToString('s');script='tools/gui_test/run-p90-craft.ps1';error=$err;jar=(Get-FileHash (Join-Path $InstanceDir 'mods\chemical-1.40.0.jar') -Algorithm SHA256).Hash}|ConvertTo-Json|Set-Content (Join-Path $Out 'run.json') -Encoding utf8
  if($err){exit 1}
}
Write-Host "P90 craft done $Out"
