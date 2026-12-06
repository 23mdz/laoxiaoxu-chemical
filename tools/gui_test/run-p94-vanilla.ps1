param([string]$InstanceDir='D:\hmcl\.minecraft\versions\ch-test')
$ErrorActionPreference='Stop'
$Out='F:\mod\Chemical\tools\gui_test\evidence\p37\recipe-diagnosis'; New-Item -ItemType Directory -Force -Path $Out|Out-Null
. 'F:\mod\Chemical\tools\gui_test\gui-driver.ps1'; Initialize-GuiDriver
$w=$null;$err=$null
function Snap($n){Save-WindowScreenshot $w.Hwnd (Join-Path $Out $n)|Out-Null}
function C($c){Send-GameCommand $w.Hwnd $c 800}
function Fg{[P3GuiNative]::ShowWindow($w.Hwnd,9)|Out-Null;[P3GuiNative]::BringWindowToTop($w.Hwnd)|Out-Null;[P3GuiNative]::SetForegroundWindow($w.Hwnd)|Out-Null;Start-Sleep -Milliseconds 200}
function ClickLeft([int]$X,[int]$Y){Fg;Invoke-GuiClick $w.Hwnd $X $Y -Left;Start-Sleep -Milliseconds 350}
function ClickRight([int]$X,[int]$Y){Fg;Invoke-GuiClick $w.Hwnd $X $Y -Right;Start-Sleep -Milliseconds 350}
function ShiftClick([int]$X,[int]$Y){Fg;Invoke-KeyDown 0x10;Invoke-GuiClick $w.Hwnd $X $Y -Left;Invoke-KeyUp 0x10;Start-Sleep -Milliseconds 500}
function OpenTable{C 'setblock 20 101 20 minecraft:crafting_table replace';C 'tp @s 20.5 101 21.5 180 48';Fg;Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2}
try{
  & 'F:\mod\Chemical\tools\gui_test\launch-client.ps1' -InstanceDir $InstanceDir -SkipJarUpdate
  $w=Find-GameWindow -TimeoutSeconds 60;Focus-GameWindow $w.Hwnd -TopMost;Set-GameWindowRect $w.Hwnd 0 0 1280 720;Send-KeyboardLayoutEnUS $w.Hwnd|Out-Null
  $log=Join-Path $InstanceDir 'logs\latest.log';$d=(Get-Date).AddSeconds(180)
  while((Get-Date)-lt $d){if((Test-Path $log)-and(Select-String $log -Pattern 'Sound engine started' -Quiet -ErrorAction SilentlyContinue)){break};Start-Sleep 3};Start-Sleep 3
  Invoke-GuiClick $w.Hwnd 629 623;Start-Sleep 2;Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4;Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  C 'gamemode survival';C 'fill 19 100 19 22 100 22 minecraft:stone replace';C 'clear @s'
  C 'item replace entity @s hotbar.0 with minecraft:oak_log 1'
  C 'item replace entity @s hotbar.1 with minecraft:oak_log 1'
  OpenTable
  Snap '00-table-vanilla.png'
  ClickLeft 484 466
  ClickLeft 528 216
  ClickLeft 520 466
  ClickLeft 560 216
  Start-Sleep 1
  Snap '01-planks-recipe.png'
  ClickLeft 716 252
  Start-Sleep 1
  Snap '02-planks-cursor.png'
  ClickLeft 484 350
  Start-Sleep 1
  Snap '03-planks-stored.png'
  ShiftClick 716 252
  Start-Sleep 1
  Snap '04-planks-shift.png'
  C 'save-all flush';Start-Sleep 2
  Invoke-PressKey 0x45;Start-Sleep 1
  Snap '05-planks-inventory.png'
  Invoke-PressKey 0x45;Start-Sleep 1
  Copy-Item (Get-ChildItem (Join-Path $InstanceDir 'saves\p3-gui-line\playerdata') -Filter *.dat | Select-Object -First 1).FullName (Join-Path $Out 'playerdata-vanilla.dat') -Force -ErrorAction SilentlyContinue
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 10
}catch{$err=$_.Exception.Message;Write-Host "ERROR $err";try{Snap 'error.png'}catch{}}finally{
  try{& 'F:\mod\Chemical\tools\gui_test\stop-client.ps1'|Out-Null}catch{}
  foreach($b in @('options.txt.p3-gui-backup','servers.dat.p3-gui-backup')){$bp=Join-Path $InstanceDir $b;$tp=Join-Path $InstanceDir ($b -replace '\.p3-gui-backup$','');if(Test-Path $bp){Copy-Item $bp $tp -Force -ErrorAction SilentlyContinue}}
  Copy-Item (Join-Path $InstanceDir 'logs\latest.log') (Join-Path $Out 'latest.log') -Force -ErrorAction SilentlyContinue
  [ordered]@{generated=(Get-Date).ToString('s');script='tools/gui_test/run-p94-vanilla.ps1';error=$err;jar=(Get-FileHash (Join-Path $InstanceDir 'mods\chemical-1.40.0.jar') -Algorithm SHA256).Hash}|ConvertTo-Json|Set-Content (Join-Path $Out 'run-vanilla.json') -Encoding utf8
  if($err){exit 1}
}
Write-Host "P94 vanilla done"
