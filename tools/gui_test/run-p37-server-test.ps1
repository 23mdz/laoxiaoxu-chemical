# run-p37-server-test.ps1 - P3.7 dedicated-server natural resource/loot/SLP test.
# Uses the p37-worldgen snapshot world, forceloads the saved resource chunks,
# checks the natural blocks over RCON, runs the salt-ore loot table with the
# correct block/tool, and fixes the SLP JSON (BOM/array) parsing.
param(
    [string]$LevelName = "p37_server_world",
    [int]$GamePort = 25572,
    [int]$RconPort = 25582,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [int]$BootTimeoutSeconds = 600
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\p37\server"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
. (Join-Path $PSScriptRoot "rcon.ps1")
$transcript = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList
$ctx = $null
$process = $null
$errorMessage = $null
function Chk([string]$n, [string]$s, [string]$d) {
    [void]$checks.Add([pscustomobject]@{ check = $n; status = $s; detail = $d })
    Write-Host ("[{0,-6}] {1} :: {2}" -f $s, $n, $d)
}
function Rc([string]$c, [int]$t = 30000) {
    $r = Send-RconCommand $ctx $c $t
    [void]$transcript.Add("> $c"); if ($r) { [void]$transcript.Add($r) }
    return $r
}
function ReconnectRcon {
    if ($ctx) { try { Disconnect-Rcon $ctx } catch { } }
    $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
}
try {
    $world = Join-Path $root "run\$LevelName"
    if (-not (Test-Path (Join-Path $world "level.dat"))) {
        Copy-Item -Recurse (Join-Path $root "tools\logs\p37-worldgen-world") $world
        Remove-Item (Join-Path $world "session.lock") -Force -ErrorAction SilentlyContinue
        Remove-Item (Join-Path $world "playerdata") -Recurse -Force -ErrorAction SilentlyContinue
    }
    & (Join-Path $PSScriptRoot "prepare-server.ps1") -LevelName $LevelName -Port $GamePort -RconPort $RconPort -RconPassword $RconPassword | Out-Host
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.log") -Force -ErrorAction SilentlyContinue
    $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Start-Sleep -Seconds 5
    Chk "dedicated server reached Done" $(if ((Get-Content (Join-Path $evidence "console.log") -Raw) -match 'Done \(') { "PASS" } else { "FAIL" }) "console.log"
    $forceload = Rc "forceload add 16600 16344 16624 16368"
    Chk "forceloaded the resource chunks" $(if ($forceload -match 'force loaded|chunks') { "PASS" } else { "FAIL" }) (($forceload -replace "`r?`n", " | "))
    Start-Sleep -Seconds 10
    # The server can lag hard during the forced chunk load; reconnect before
    # continuing (assignment must stay in this script scope, not a function).
    try { Disconnect-Rcon $ctx } catch { }
    $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Start-Sleep -Seconds 3
    $salt = Rc "data get block 16609 29 16351"
    Chk "natural salt_ore at (16609,29,16351)" $(if ($salt -match 'salt_ore') { "PASS" } else { "FAIL" }) (($salt -replace "`r?`n", " ").Substring(0, [Math]::Min(260, (($salt -replace "`r?`n", " ").Length))))
    $peat = Rc "data get block 16608 59 16366"
    Chk "natural peat_block at (16608,59,16366)" $(if ($peat -match 'peat_block') { "PASS" } else { "FAIL" }) (($peat -replace "`r?`n", " ").Substring(0, [Math]::Min(200, (($peat -replace "`r?`n", " ").Length))))
    $lime = Rc "data get block 16616 -2 16350"
    Chk "natural limestone at (16616,-2,16350)" $(if ($lime -match 'limestone') { "PASS" } else { "FAIL" }) (($lime -replace "`r?`n", " ").Substring(0, [Math]::Min(200, (($lime -replace "`r?`n", " ").Length))))
    $sulfur = Rc "data get block 16607 -30 16351"
    Chk "natural sulfur_ore at (16607,-30,16351)" $(if ($sulfur -match 'sulfur_ore') { "PASS" } else { "FAIL" }) (($sulfur -replace "`r?`n", " ").Substring(0, [Math]::Min(200, (($sulfur -replace "`r?`n", " ").Length))))
    $loot = Rc "loot spawn 16609 30 16351 mine 16609 29 16351 minecraft:diamond_pickaxe"
    Start-Sleep -Seconds 1
    $item = Rc 'data get entity @e[type=minecraft:item,nbt={Item:{id:"chemical:rock_salt"}},limit=1] Item'
    Chk "salt ore loot table drops rock_salt" $(if ($item -match 'rock_salt') { "PASS" } else { "FAIL" }) (($item -replace "`r?`n", " ").Substring(0, [Math]::Min(300, (($item -replace "`r?`n", " ").Length))))
    $routes = Rc "chemical routes ethyl_acetate 4"
    Chk "server routes/recipe data answers" $(if ($routes -match 'ethyl_acetate') { "PASS" } else { "FAIL" }) (($routes -replace "`r?`n", " ").Substring(0, [Math]::Min(300, (($routes -replace "`r?`n", " ").Length))))
    $slp = Join-Path $evidence "slp-pings.json"
    Remove-Item $slp -Force -ErrorAction SilentlyContinue
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot "ping-server.ps1") -Port $GamePort -Count 2 -IntervalSeconds 2 -OutFile $slp 2>&1 | ForEach-Object { Write-Host "  $_" }
    $raw = [System.IO.File]::ReadAllText($slp).TrimStart([char]0xFEFF)
    $pings = @($raw | ConvertFrom-Json)
    $slpOk = $pings.Count -eq 2 -and $pings[0].version -and $pings[1].version
    Chk "SLP 2/2 handshakes (1.20.1)" $(if ($slpOk) { "PASS" } else { "FAIL" }) ("count={0}, versions={1}" -f $pings.Count, (($pings | ForEach-Object { $_.version }) -join ","))
    Rc "stop" | Out-Null
}
catch {
    $errorMessage = $_.Exception.Message
    Write-Host ("ERROR: " + $errorMessage)
}
finally {
    if ($ctx) { try { Rc "stop" | Out-Null } catch { }; try { Disconnect-Rcon $ctx } catch { }; $ctx = $null }
    if ($process -and -not $process.HasExited) { try { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } catch { } }
    $listener = Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue
    if ($listener) { try { Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue } catch { } }
    foreach ($name in @("server.properties", "ops.json", "whitelist.json")) {
        $backup = Join-Path $root "run\$name.p3-gui-test.bak"
        if (Test-Path $backup) { Copy-Item $backup (Join-Path $root "run\$name") -Force -ErrorAction SilentlyContinue }
    }
    $failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
    [ordered]@{
        generated = (Get-Date).ToString('s'); script = "tools/gui_test/run-p37-server-test.ps1"
        level = $LevelName; ports = [ordered]@{ game = $GamePort; rcon = $RconPort }
        checks = $checks; failed = $failed; error = $errorMessage
        note = "Worldgen blocks read from the p37-worldgen snapshot; channel/product recipe coverage is the upstream WorldgenResourceSelfTest 160/0 and PolymerProductSelfTest 221/0, not re-run here."
    } | ConvertTo-Json -Depth 8 | Set-Content (Join-Path $evidence "results.json") -Encoding utf8
    $transcript | Set-Content (Join-Path $evidence "rcon-transcript.txt") -Encoding utf8
    Write-Host ("=== P3.7 server: {0} checks, {1} failed ===" -f $checks.Count, $failed)
    if ($errorMessage -or $failed -gt 0) { exit 1 }
}
exit 0
