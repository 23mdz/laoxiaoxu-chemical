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
  C 'gamemode creative'
  C 'item replace entity @s hotbar.0 with air'
  C 'tp @s 40.5 200 2.5 180 5'
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Snap 'reactor-basic-real2.png'
  Invoke-GuiClick $w.Hwnd 532 548;Start-Sleep 2
  Snap 'reactor-advanced-real2.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 8
  Snap 'reactor-title2.png'
  Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4
  Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  C 'tp @s 40.5 200 2.5 180 5'
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Snap 'reactor-basic-after-reentry2.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 8
}catch{$err=$_.Exception.Message;Write-Host "ERROR $err";try{Snap 'reactor-error2.png'}catch{}}finally{
  try{& 'F:\mod\Chemical\tools\gui_test\stop-client.ps1'|Out-Null}catch{}
  foreach($b in @('options.txt.p3-gui-backup','servers.dat.p3-gui-backup')){$bp=Join-Path $InstanceDir $b;$tp=Join-Path $InstanceDir ($b -replace '\.p3-gui-backup$','');if(Test-Path $bp){Copy-Item $bp $tp -Force -ErrorAction SilentlyContinue}}
  Copy-Item (Join-Path $InstanceDir 'logs\latest.log') (Join-Path $Out 'latest.log') -Force -ErrorAction SilentlyContinue
  [ordered]@{generated=(Get-Date).ToString('s');script='tools/gui_test/run-p87-reactor-fix.ps1';error=$err;jar=(Get-FileHash (Join-Path $InstanceDir 'mods\chemical-1.40.0.jar') -Algorithm SHA256).Hash}|ConvertTo-Json|Set-Content (Join-Path $Out 'run-reactor-fix.json') -Encoding utf8
  if($err){exit 1}
}
Write-Host "P3.9 reactor fix done $Out"
