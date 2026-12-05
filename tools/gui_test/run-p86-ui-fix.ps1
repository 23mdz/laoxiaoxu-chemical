param([string]$InstanceDir='D:\hmcl\.minecraft\versions\ch-test')
$ErrorActionPreference='Stop'
$Out='F:\mod\Chemical\tools\gui_test\evidence\p39\ui-fix'; New-Item -ItemType Directory -Force -Path $Out|Out-Null
. 'F:\mod\Chemical\tools\gui_test\gui-driver.ps1'; Initialize-GuiDriver
$w=$null;$err=$null
function Snap($n){Save-WindowScreenshot $w.Hwnd (Join-Path $Out $n)|Out-Null}
function C($c){Send-GameCommand $w.Hwnd $c 900}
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
  C 'gamemode creative'
  # 1) clean controller platform
  C 'item replace entity @s hotbar.0 with air'
  C 'fill 19 220 19 22 220 22 minecraft:stone replace'
  C 'setblock 20 221 20 chemical:controller replace'
  C 'tp @s 20.5 221 21.5 180 48'
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Snap '10-controller-fixed-real.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  # 2) toluene nitration reactor (beaker at 40,201,0)
  C 'tp @s 40.5 200 2.5 180 5'
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Snap '20-reactor-basic.png'
  Invoke-GuiClick $w.Hwnd 532 548;Start-Sleep 2
  Snap '21-reactor-advanced.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  # 3) B topology overlay
  C 'tp @s 9.5 200 1.5 180 -14'
  Invoke-PressKey 0x42;Start-Sleep 2
  Snap '30-overlay-fixed-real.png'
  Invoke-PressKey 0x42;Start-Sleep 1
  # 4) save/re-enter
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 8
  Snap '40-title.png'
  Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4
  Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  Snap '41-reentered.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 8
}catch{$err=$_.Exception.Message;Write-Host "ERROR $err";try{Snap 'error.png'}catch{}}finally{
  try{& 'F:\mod\Chemical\tools\gui_test\stop-client.ps1'|Out-Null}catch{}
  foreach($b in @('options.txt.p3-gui-backup','servers.dat.p3-gui-backup')){$bp=Join-Path $InstanceDir $b;$tp=Join-Path $InstanceDir ($b -replace '\.p3-gui-backup$','');if(Test-Path $bp){Copy-Item $bp $tp -Force -ErrorAction SilentlyContinue}}
  Copy-Item (Join-Path $InstanceDir 'logs\latest.log') (Join-Path $Out 'latest.log') -Force -ErrorAction SilentlyContinue
  [ordered]@{generated=(Get-Date).ToString('s');script='tools/gui_test/run-p86-ui-fix.ps1';error=$err;jar=(Get-FileHash (Join-Path $InstanceDir 'mods\chemical-1.40.0.jar') -Algorithm SHA256).Hash}|ConvertTo-Json|Set-Content (Join-Path $Out 'run.json') -Encoding utf8
  if($err){exit 1}
}
Write-Host "P3.9 UI fix done $Out"
