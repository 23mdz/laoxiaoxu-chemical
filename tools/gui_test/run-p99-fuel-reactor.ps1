param([string]$InstanceDir='D:\hmcl\.minecraft\versions\ch-test')
$ErrorActionPreference='Stop'
$Out='F:\mod\Chemical\tools\gui_test\evidence\p37\fuel-retry'; $Ui='F:\mod\Chemical\tools\gui_test\evidence\p39\ui-fix'
New-Item -ItemType Directory -Force -Path $Out,$Ui|Out-Null
. 'F:\mod\Chemical\tools\gui_test\gui-driver.ps1'; Initialize-GuiDriver
$w=$null;$err=$null
function Snap($dir,$n){Save-WindowScreenshot $w.Hwnd (Join-Path $dir $n)|Out-Null}
function C($c){Send-GameCommand $w.Hwnd $c 800}
function Fg{[P3GuiNative]::ShowWindow($w.Hwnd,9)|Out-Null;[P3GuiNative]::BringWindowToTop($w.Hwnd)|Out-Null;[P3GuiNative]::SetForegroundWindow($w.Hwnd)|Out-Null;Start-Sleep -Milliseconds 200}
function L([int]$x,[int]$y){Fg;Invoke-GuiClick $w.Hwnd $x $y -Left;Start-Sleep -Milliseconds 350}
function OpenTable{C 'setblock 20 101 20 minecraft:crafting_table replace';C 'tp @s 20.5 101 21.5 180 48';Fg;Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2}
try{
  & 'F:\mod\Chemical\tools\gui_test\launch-client.ps1' -InstanceDir $InstanceDir -SkipJarUpdate
  $w=Find-GameWindow -TimeoutSeconds 60;Focus-GameWindow $w.Hwnd -TopMost;Set-GameWindowRect $w.Hwnd 0 0 1280 720;Send-KeyboardLayoutEnUS $w.Hwnd|Out-Null
  $log=Join-Path $InstanceDir 'logs\latest.log';$d=(Get-Date).AddSeconds(180)
  while((Get-Date)-lt $d){if((Test-Path $log)-and(Select-String $log -Pattern 'Sound engine started' -Quiet -ErrorAction SilentlyContinue)){break};Start-Sleep 3};Start-Sleep 3
  Invoke-GuiClick $w.Hwnd 629 623;Start-Sleep 2;Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4;Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  C 'gamemode survival';C 'fill 19 100 19 22 100 22 minecraft:stone replace';C 'clear @s'
  C 'item replace entity @s hotbar.0 with chemical:plastic_waste 1'
  C 'item replace entity @s hotbar.1 with chemical:plastic_waste 1'
  OpenTable
  Snap $Out '00-fuel-grid.png'
  L 484 466
  L 528 216
  L 520 466
  L 560 216
  Start-Sleep 1
  Snap $Out '01-fuel-recipe.png'
  L 716 252
  Start-Sleep 1
  Snap $Out '02-fuel-result-cursor.png'
  L 484 350
  Start-Sleep 1
  Snap $Out '03-fuel-stored.png'
  C 'save-all flush';Start-Sleep 2
  Copy-Item (Get-ChildItem (Join-Path $InstanceDir 'saves\p3-gui-line\playerdata') -Filter *.dat | Select-Object -First 1).FullName (Join-Path $Out 'playerdata-fuel.dat') -Force -ErrorAction SilentlyContinue
  Invoke-PressKey 0x1B;Start-Sleep 1
  C 'give @s chemical:plastic_fuel 2'
  C 'save-all flush';Start-Sleep 2
  Invoke-PressKey 0x45;Start-Sleep 1
  Snap $Out '04-fuel-give-inventory.png'
  Copy-Item (Get-ChildItem (Join-Path $InstanceDir 'saves\p3-gui-line\playerdata') -Filter *.dat | Select-Object -First 1).FullName (Join-Path $Out 'playerdata-give.dat') -Force -ErrorAction SilentlyContinue
  Invoke-PressKey 0x45;Start-Sleep 1
  # Reactor advanced
  C 'tp @s 40.5 200 2.5 180 5'
  Fg;Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Snap $Ui 'reactor-basic-real3.png'
  L 532 548
  Start-Sleep 2
  Snap $Ui 'reactor-advanced-real3.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  C 'save-all flush';Start-Sleep 2
  Invoke-PressKey 0x1B;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 10
}catch{$err=$_.Exception.Message;Write-Host "ERROR $err";try{Snap $Out 'error.png'}catch{}}finally{
  try{& 'F:\mod\Chemical\tools\gui_test\stop-client.ps1'|Out-Null}catch{}
  foreach($b in @('options.txt.p3-gui-backup','servers.dat.p3-gui-backup')){$bp=Join-Path $InstanceDir $b;$tp=Join-Path $InstanceDir ($b -replace '\.p3-gui-backup$','');if(Test-Path $bp){Copy-Item $bp $tp -Force -ErrorAction SilentlyContinue}}
  Copy-Item (Join-Path $InstanceDir 'logs\latest.log') (Join-Path $Out 'latest.log') -Force -ErrorAction SilentlyContinue
  [ordered]@{generated=(Get-Date).ToString('s');script='tools/gui_test/run-p99-fuel-reactor.ps1';error=$err;jar=(Get-FileHash (Join-Path $InstanceDir 'mods\chemical-1.40.0.jar') -Algorithm SHA256).Hash}|ConvertTo-Json|Set-Content (Join-Path $Out 'run.json') -Encoding utf8
  if($err){exit 1}
}
Write-Host "P99 done"
