param([string]$InstanceDir='D:\hmcl\.minecraft\versions\ch-test')
$ErrorActionPreference='Stop'
$Out='F:\mod\Chemical\tools\gui_test\evidence\p37\recipe-diagnosis'
. 'F:\mod\Chemical\tools\gui_test\gui-driver.ps1'; Initialize-GuiDriver
$w=$null
function Snap($n){Save-WindowScreenshot $w.Hwnd (Join-Path $Out $n)|Out-Null}
function C($c){Send-GameCommand $w.Hwnd $c 800}
try{
  & 'F:\mod\Chemical\tools\gui_test\launch-client.ps1' -InstanceDir $InstanceDir -SkipJarUpdate
  $w=Find-GameWindow -TimeoutSeconds 60;Focus-GameWindow $w.Hwnd -TopMost;Set-GameWindowRect $w.Hwnd 0 0 1280 720;Send-KeyboardLayoutEnUS $w.Hwnd|Out-Null
  $log=Join-Path $InstanceDir 'logs\latest.log';$d=(Get-Date).AddSeconds(180)
  while((Get-Date)-lt $d){if((Test-Path $log)-and(Select-String $log -Pattern 'Sound engine started' -Quiet -ErrorAction SilentlyContinue)){break};Start-Sleep 3};Start-Sleep 3
  Invoke-GuiClick $w.Hwnd 629 623;Start-Sleep 2;Invoke-GuiClick $w.Hwnd 629 283;Start-Sleep 4;Invoke-GuiClick $w.Hwnd 629 140;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 469 574;Start-Sleep 40
  C 'give @s chemical:salt 2'
  C 'give @s chemical:plastic_fuel 2'
  C 'save-all flush';Start-Sleep 2
  Invoke-PressKey 0x45;Start-Sleep 1
  Snap '40-give-salt-fuel-inventory.png'
  Invoke-PressKey 0x45;Start-Sleep 1
  Copy-Item (Get-ChildItem (Join-Path $InstanceDir 'saves\p3-gui-line\playerdata') -Filter *.dat | Select-Object -First 1).FullName (Join-Path $Out 'playerdata-give.dat') -Force -ErrorAction SilentlyContinue
  Invoke-PressKey 0x1B;Start-Sleep 1;Invoke-GuiClick $w.Hwnd 629 430;Start-Sleep 10
}finally{try{& 'F:\mod\Chemical\tools\gui_test\stop-client.ps1'|Out-Null}catch{};foreach($b in @('options.txt.p3-gui-backup','servers.dat.p3-gui-backup')){$bp=Join-Path $InstanceDir $b;$tp=Join-Path $InstanceDir ($b -replace '\.p3-gui-backup$','');if(Test-Path $bp){Copy-Item $bp $tp -Force -ErrorAction SilentlyContinue}}}
Write-Host "P94 give done"
