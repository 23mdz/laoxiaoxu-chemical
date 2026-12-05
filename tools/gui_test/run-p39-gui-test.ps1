param([string]$InstanceDir='D:\hmcl\.minecraft\versions\ch-test',[string]$SaveName='p3-gui-line')
$ErrorActionPreference='Stop'
$OutDir='F:\mod\Chemical\tools\gui_test\evidence\p39'; New-Item -ItemType Directory -Force -Path $OutDir|Out-Null
. 'F:\mod\Chemical\tools\gui_test\gui-driver.ps1'; Initialize-GuiDriver
$w=$null;$err=$null
function Snap($n){Save-WindowScreenshot $w.Hwnd (Join-Path $OutDir $n)|Out-Null}
function C($c){Send-GameCommand $w.Hwnd $c 900}
try{
  & 'F:\mod\Chemical\tools\gui_test\launch-client.ps1' -InstanceDir $InstanceDir -SkipJarUpdate
  $w=Find-GameWindow -TimeoutSeconds 60; Focus-GameWindow $w.Hwnd -TopMost; Set-GameWindowRect $w.Hwnd 0 0 1280 720; Send-KeyboardLayoutEnUS $w.Hwnd|Out-Null
  $log=Join-Path $InstanceDir 'logs\latest.log';$d=(Get-Date).AddSeconds(180)
  while((Get-Date)-lt $d){if((Test-Path $log)-and(Select-String $log -Pattern 'Sound engine started' -Quiet -ErrorAction SilentlyContinue)){break};Start-Sleep 3}
  Start-Sleep 3
  Invoke-GuiClick $w.Hwnd 629 623;Start-Sleep 2
  Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4
  Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  Snap '00-world.png'
  # CSTR ProcessScreen + StreamTableScreen
  C 'tp @s 9.5 200 -0.5 180 -20';Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Snap '10-process-cstr.png'
  Invoke-GuiClick $w.Hwnd 694 184;Start-Sleep 3
  Snap '11-stream-streams-basic.png'
  Invoke-GuiClick $w.Hwnd 470 516;Start-Sleep 2
  Snap '12-stream-devices-basic.png'
  Invoke-GuiClick $w.Hwnd 610 516;Start-Sleep 2
  Snap '13-stream-balance-basic.png'
  Invoke-GuiClick $w.Hwnd 748 516;Start-Sleep 2
  Snap '14-stream-balance-advanced.png'
  Invoke-GuiClick $w.Hwnd 330 516;Start-Sleep 2
  Snap '15-stream-streams-advanced.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  # TopologyOverlay
  C 'tp @s 9.5 200 1.5 180 -14';Start-Sleep 1
  Invoke-PressKey 0x42;Start-Sleep 2
  Snap '20-topology-overlay.png'
  Invoke-PressKey 0x42;Start-Sleep 1
  # Guide chapter 3 pages
  C 'item replace entity @s hotbar.0 with chemical:lab_manual';Start-Sleep 1
  C 'tp @s 40.5 200 2.5 180 -60';Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Snap '30-guide.png'
  Invoke-GuiClick $w.Hwnd 412 386;Start-Sleep 2
  Snap '31-guide-ch3-p1.png'
  Invoke-GuiClick $w.Hwnd 500 510;Start-Sleep 2
  Snap '32-guide-ch3-p2.png'
  Invoke-GuiClick $w.Hwnd 500 510;Start-Sleep 2
  Snap '33-guide-ch3-p3.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  # Controller panel
  C 'item replace entity @s hotbar.0 with air';Start-Sleep 1
  C 'setblock 12 200 1 chemical:controller replace';Start-Sleep 1
  C 'tp @s 12.5 200 2.5 180 20';Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Snap '40-controller.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  # save/re-enter
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 8
  Snap '50-title.png'
  Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4
  Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  Snap '51-reentered.png'
  C 'tp @s 9.5 200 -0.5 180 -20';Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 332 -Right;Start-Sleep 2
  Invoke-GuiClick $w.Hwnd 694 184;Start-Sleep 3
  Snap '52-stream-after-reentry.png'
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-PressKey 0x1B;Start-Sleep 1
  Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 8
}catch{$err=$_.Exception.Message;Write-Host "ERROR $err";try{Snap 'error.png'}catch{}}finally{
  try{& 'F:\mod\Chemical\tools\gui_test\stop-client.ps1'|Out-Null}catch{}
  foreach($b in @('options.txt.p3-gui-backup','servers.dat.p3-gui-backup')){$bp=Join-Path $InstanceDir $b;$tp=Join-Path $InstanceDir ($b -replace '\.p3-gui-backup$','');if(Test-Path $bp){Copy-Item $bp $tp -Force -ErrorAction SilentlyContinue}}
  Copy-Item (Join-Path $InstanceDir 'logs\latest.log') (Join-Path $OutDir 'latest.log') -Force -ErrorAction SilentlyContinue
  [ordered]@{generated=(Get-Date).ToString('s');script='tools/gui_test/run-p39-gui-test.ps1';steps=@();error=$err;jar=(Get-FileHash (Join-Path $InstanceDir 'mods\chemical-1.37.0.jar') -Algorithm SHA256).Hash}|ConvertTo-Json -Depth 6|Set-Content (Join-Path $OutDir 'run.json') -Encoding utf8
  if($err){exit 1}
}
Write-Host "P3.9 GUI done $OutDir"
