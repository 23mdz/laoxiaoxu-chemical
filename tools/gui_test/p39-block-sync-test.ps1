# p39-block-sync-test.ps1 - task-98 dual-client block-level sync evidence driver.
# Server: dedicated 127.0.0.1:25581 (RCON 25591). Clients: laoxiaoxu (A) and
# p3client2 (B), real Forge windows tiled at (0,0) and (1280,0), 1280x1300.
# The unfocused client keeps its ESC menu open (client behaviour) but the world
# is still rendered; cameras use pitch -25 so the test block is visible in the
# lower part of the frame, below that menu, for both clients in one screenshot.
# Usage: & tools\gui_test\p39-block-sync-test.ps1

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $root
. (Join-Path $PSScriptRoot 'block-sync-helper.ps1')
. (Join-Path $PSScriptRoot 'rcon.ps1')

$ev = Join-Path $root 'tools\gui_test\evidence\p39\dual\block-sync'
New-Item -ItemType Directory -Force -Path $ev | Out-Null
$log = Join-Path $ev 'server-console.log'
function Log([string]$s) {
    $line = "[{0}] {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss.fff'), $s
    Add-Content -Path $log -Value $line -Encoding UTF8
    Write-Output $line
}
function RC([string]$cmd) {
    $c = Connect-Rcon -Server 127.0.0.1 -Port 25591 -Password $env:CHEM_RCON_PASSWORD -TimeoutMs 6000
    $r = Send-RconCommand $c $cmd
    Disconnect-Rcon $c
    return $r
}
function GoldCount([string]$png, [int]$offsetX = 0) {
    # Count bright/dimmed gold pixels in the test view area (excludes hand at the
    # bottom-right and the hotbar), returns count and bounding box.
    Add-Type -AssemblyName System.Drawing
    $bmp = New-Object System.Drawing.Bitmap $png
    $minX = 99999; $maxX = -1; $minY = 99999; $maxY = -1; $count = 0
    for ($x = $offsetX + 120; $x -lt $offsetX + 900; $x += 3) {
        for ($y = 500; $y -lt 1250; $y += 3) {
            $c = $bmp.GetPixel($x, $y)
            # bright gold in a focused window; heavily dimmed (~40,37,21) when
            # the unfocused client draws its ESC menu over the world
            if ($c.R -ge 30 -and $c.G -ge 26 -and $c.B -le 32 -and ($c.R - $c.B) -ge 12 -and ($c.G - $c.B) -ge 6) {
                $count++
                if ($x -lt $minX) { $minX = $x }; if ($x -gt $maxX) { $maxX = $x }
                if ($y -lt $minY) { $minY = $y }; if ($y -gt $maxY) { $maxY = $y }
            }
        }
    }
    $bmp.Dispose()
    if ($maxX -lt 0) { return 'none' }
    return "count=$count bbox=($minX,$minY)-($maxX,$maxY)"
}
function Enforce-Layout {
    $pa = Get-ClientProcess 'laoxiaoxu'; $pb = Get-ClientProcess 'p3client2'
    [void][BSH]::MoveWindow($pa.MainWindowHandle, 0, 0, 1280, 1300, $true)
    [void][BSH]::MoveWindow($pb.MainWindowHandle, 1280, 0, 1280, 1300, $true)
    [void][BSH]::SetWindowPos($pa.MainWindowHandle, [IntPtr](-1), 0, 0, 1280, 1300, 0x0010 -bor 0x0040)
    [void][BSH]::SetWindowPos($pb.MainWindowHandle, [IntPtr](-1), 1280, 0, 1280, 1300, 0x0010 -bor 0x0040)
    Start-Sleep -Milliseconds 450
    return @{ A = $pa; B = $pb }
}
function Get-Slot([string]$player) { (RC "data get entity $player SelectedItemSlot") -replace '.*: ', '' }
function Select-GoldSlot($proc, [string]$player) {
    for ($i = 0; $i -lt 10; $i++) {
        $slot = [int](Get-Slot $player)
        if ($slot -eq 0) { return 0 }
        Invoke-WheelNoMove 1
        Start-Sleep -Milliseconds 180
    }
    return [int](Get-Slot $player)
}

$clients = Enforce-Layout
$a = $clients.A; $b = $clients.B
Log ("layout enforced: A=" + ((Get-WindowRectInfo $a).Left) + "," + ((Get-WindowRectInfo $a).Top) + " " + ((Get-WindowRectInfo $a).Width) + "x" + ((Get-WindowRectInfo $a).Height) + "; B=" + ((Get-WindowRectInfo $b).Left) + "," + ((Get-WindowRectInfo $b).Top) + " " + ((Get-WindowRectInfo $b).Width) + "x" + ((Get-WindowRectInfo $b).Height))

Log ("reset: " + (RC 'setblock 9 101 10 minecraft:air'))
Log ("reset: " + (RC 'setblock 9 101 12 minecraft:air'))
Log ("reset: " + (RC 'setblock 9 101 14 minecraft:air'))
Log ("tp A observer: " + (RC 'tp laoxiaoxu 2.5 100.0 11.5 -90.0 -25.0'))
Log ("tp B observer: " + (RC 'tp p3client2 2.5 100.0 12.5 -90.0 -25.0'))
Dismiss-SystemMenu $a
$rA = Enter-ClientInGame $a 0 0
Log ("A in-game focused=$($rA.Focused) menu=$($rA.MenuOpen)")

# ---- 01 before -------------------------------------------------------------
Save-DesktopCapture (Join-Path $ev '01-before-setblock.png') 2560 1300
Log ("01 desktop capture; gold A=" + (GoldCount (Join-Path $ev '01-before-setblock.png') 0) + " B=" + (GoldCount (Join-Path $ev '01-before-setblock.png') 1280))

# ---- 02 RCON setblock ------------------------------------------------------
$tCmd = Get-Date
Log ("02 RCON setblock 9,101,12 gold_block: " + (RC 'setblock 9 101 12 minecraft:gold_block'))
$tReply = Get-Date
Start-Sleep -Milliseconds 1000
Save-DesktopCapture (Join-Path $ev '02-server-setblock-both.png') 2560 1300
$tCap = Get-Date
Save-WindowCapture $a (Join-Path $ev '02-setblock-A-window.png') | Out-Null
Save-WindowCapture $b (Join-Path $ev '02-setblock-B-window.png') | Out-Null
Log ("02 +$([int]($tCap-$tReply).TotalMilliseconds)ms after RCON reply: desktop gold A=" + (GoldCount (Join-Path $ev '02-server-setblock-both.png') 0) + " B=" + (GoldCount (Join-Path $ev '02-server-setblock-both.png') 1280))

# ---- 03 RCON remove --------------------------------------------------------
Log ("03 RCON remove 9,101,12: " + (RC 'setblock 9 101 12 minecraft:air'))
$tRem = Get-Date
Start-Sleep -Milliseconds 1000
Save-DesktopCapture (Join-Path $ev '03-after-rcon-remove.png') 2560 1300
$tRemCap = Get-Date
Log ("03 +$([int]($tRemCap-$tRem).TotalMilliseconds)ms after RCON reply: desktop gold A=" + (GoldCount (Join-Path $ev '03-after-rcon-remove.png') 0) + " B=" + (GoldCount (Join-Path $ev '03-after-rcon-remove.png') 1280))

# ---- 04 A places at 9,101,10 ----------------------------------------------
$clients = Enforce-Layout; $a = $clients.A; $b = $clients.B
Log ("tp A placer: " + (RC 'tp laoxiaoxu 7.5 100.0 10.5 -90.0 0.0'))
Log ("tp B observer: " + (RC 'tp p3client2 2.5 100.0 12.5 -90.0 -25.0'))
Start-Sleep -Milliseconds 400
Dismiss-SystemMenu $a
$rA2 = Enter-ClientInGame $a 0 0
$slotA = Select-GoldSlot $a 'laoxiaoxu'
Log ("04 A focused=$($rA2.Focused) menu=$($rA2.MenuOpen) hotbarSlot=$slotA; A rect=" + ((Get-WindowRectInfo $a).Left) + "," + ((Get-WindowRectInfo $a).Top))
$tClick = Get-Date
$pt = Invoke-RightClickCenter $a
Log ("04 A steps aside: " + (RC 'tp laoxiaoxu 7.5 100.0 8.5 -90.0 0.0'))
Start-Sleep -Milliseconds 700
Save-DesktopCapture (Join-Path $ev '04-A-place-both.png') 2560 1300
$tCapA = Get-Date
Save-WindowCapture $a (Join-Path $ev '04-A-place-window.png') | Out-Null
$checkA = RC 'execute if block 9 101 10 minecraft:gold_block'
Log ("04 A real right-click $($tClick.ToString('HH:mm:ss.fff')) at ($($pt.X),$($pt.Y)); +$([int]($tCapA-$tClick).TotalMilliseconds)ms desktop capture; server check 9,101,10 -> $checkA; gold A=" + (GoldCount (Join-Path $ev '04-A-place-both.png') 0) + " B=" + (GoldCount (Join-Path $ev '04-A-place-both.png') 1280))

# ---- 05 B places at 9,101,14 ----------------------------------------------
$clients = Enforce-Layout; $a = $clients.A; $b = $clients.B
Log ("tp B placer: " + (RC 'tp p3client2 7.5 100.0 14.5 -90.0 0.0'))
Log ("tp A observer: " + (RC 'tp laoxiaoxu 2.5 100.0 11.5 -90.0 -25.0'))
Start-Sleep -Milliseconds 400
Dismiss-SystemMenu $b
$rB3 = Enter-ClientInGame $b 1280 0
$slotB = Select-GoldSlot $b 'p3client2'
Log ("05 B focused=$($rB3.Focused) menu=$($rB3.MenuOpen) hotbarSlot=$slotB; B rect=" + ((Get-WindowRectInfo $b).Left) + "," + ((Get-WindowRectInfo $b).Top))
$tClickB = Get-Date
$ptB = Invoke-RightClickCenter $b
Log ("05 B steps aside: " + (RC 'tp p3client2 7.5 100.0 16.5 -90.0 0.0'))
Start-Sleep -Milliseconds 700
Save-DesktopCapture (Join-Path $ev '05-B-place-both.png') 2560 1300
$tCapB = Get-Date
Save-WindowCapture $b (Join-Path $ev '05-B-place-window.png') | Out-Null
$checkB = RC 'execute if block 9 101 14 minecraft:gold_block'
Log ("05 B real right-click $($tClickB.ToString('HH:mm:ss.fff')) at ($($ptB.X),$($ptB.Y)); +$([int]($tCapB-$tClickB).TotalMilliseconds)ms desktop capture; server check 9,101,14 -> $checkB; gold A=" + (GoldCount (Join-Path $ev '05-B-place-both.png') 0) + " B=" + (GoldCount (Join-Path $ev '05-B-place-both.png') 1280))

# ---- 06 RCON breaks both ---------------------------------------------------
Log ("06 RCON break 9,101,10: " + (RC 'setblock 9 101 10 minecraft:air'))
Log ("06 RCON break 9,101,14: " + (RC 'setblock 9 101 14 minecraft:air'))
$tBrk = Get-Date
Start-Sleep -Milliseconds 1000
Save-DesktopCapture (Join-Path $ev '06-after-rcon-break-both.png') 2560 1300
$tBrkCap = Get-Date
Save-WindowCapture $a (Join-Path $ev '06-A-window.png') | Out-Null
Save-WindowCapture $b (Join-Path $ev '06-B-window.png') | Out-Null
Log ("06 +$([int]($tBrkCap-$tBrk).TotalMilliseconds)ms after RCON reply: desktop gold A=" + (GoldCount (Join-Path $ev '06-after-rcon-break-both.png') 0) + " B=" + (GoldCount (Join-Path $ev '06-after-rcon-break-both.png') 1280))

# ---- final state -----------------------------------------------------------
$list = RC 'list'
Log ("final list: $list")
Set-Content -Path (Join-Path $ev 'list.txt') -Value $list -Encoding UTF8
$srv = Join-Path $root 'run\logs\latest.log'
if (Test-Path $srv) {
    $excerpt = Select-String -Path $srv -Pattern 'joined the game|lost connection|left the game|RCON Client' | Select-Object -Last 60 | ForEach-Object { $_.Line }
    Add-Content -Path $log -Value '' -Encoding UTF8
    Add-Content -Path $log -Value '===== server log excerpt (run/logs/latest.log) =====' -Encoding UTF8
    $excerpt | Add-Content -Path $log -Encoding UTF8
}
Write-Output 'DONE'
