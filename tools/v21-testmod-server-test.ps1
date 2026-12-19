# v21-testmod-server-test.ps1 - production dedicated-server verification for the
# reobfuscated chemical_test_industry addon jar.
#
# This is NOT the ForgeGradle dev `runServer` (which runs named-mapping classes and
# would reject the production jar). It boots the official Forge 1.20.1-47.4.29
# dedicated server installed into run/v21-testmod-server by the Forge installer,
# with these production jars in <server>/mods:
#   chemical-0.0.1-alpha.jar                    (root mod, reobfuscated by reobfJar)
#   chemical_test_industry-0.1.0-reobf.jar      (addon, reobfuscated by reobfTestIndustryJar)
#
# Modes:
#   commands  boot the server, then drive real RCON commands:
#               forceload add 0 0
#               setblock 0 100 0 chemical_test_industry:retort
#               data get block 0 100 0
#               execute if block 0 100 0 chemical_test_industry:retort run say ...
#               setblock 0 101 0 chemical_test_industry:retort
#               data get block 0 101 0
#               setblock 0 100 0 air ; setblock 0 101 0 air ; stop
#   smoke     boot with CHEMICAL_TEST_INDUSTRY_SMOKE=1; the addon itself checks
#             registries (block/item/block_entity/menu/4 ports) and places, ticks
#             and removes a retort in a forced chunk, then halts the server.
#
# Usage (Windows PowerShell 5.1):
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/v21-testmod-server-test.ps1 -Mode commands
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/v21-testmod-server-test.ps1 -Mode smoke
#
# Logs: tools/logs/v21-testmod-server-<mode>.log, ...err.log, v21-testmod-rcon.log
#       (commands mode) and tools/logs/v21-testmod-<mode>-check.log (PASS/FAIL lines).

param(
    [ValidateSet('commands', 'smoke')][string]$Mode = 'commands',
    [string]$Root = (Split-Path -Parent $PSScriptRoot),
    [string]$ServerDir = '',
    [int]$RconPort = 25575,
    [string]$RconPassword = 'v21testmod',
    [int]$StartTimeoutSeconds = 300,
    [int]$StopTimeoutSeconds = 180
)

$ErrorActionPreference = 'Stop'
if (-not $ServerDir) { $ServerDir = Join-Path $Root 'run\v21-testmod-server' }
$logDir = Join-Path $Root 'tools\logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$serverLog = Join-Path $logDir "v21-testmod-server-$Mode.log"
$serverErrLog = Join-Path $logDir "v21-testmod-server-$Mode.err.log"
$checkLog = Join-Path $logDir "v21-testmod-$Mode-check.log"
$rconLog = Join-Path $logDir 'v21-testmod-rcon.log'

$checks = New-Object System.Collections.ArrayList
function Add-Check([string]$Name, [bool]$Ok, [string]$Detail) {
    [void]$checks.Add([pscustomobject]@{ Check = $Name; Ok = $Ok; Detail = $Detail })
    $status = if ($Ok) { 'PASS' } else { 'FAIL' }
    Write-Host ("[{0}] {1}{2}" -f $status, $Name, $(if ($Detail) { " :: $Detail" } else { '' }))
}

# The server must contain exactly the production jars under test.
$modDir = Join-Path $ServerDir 'mods'
$requiredMods = @('chemical-0.0.1-alpha.jar', 'chemical_test_industry-0.1.0-reobf.jar')
foreach ($mod in $requiredMods) {
    if (-not (Test-Path (Join-Path $modDir $mod))) {
        throw "Server mods folder is missing $mod (copy the production jars first)."
    }
}
$java = 'F:\mod\tools\jdk17\bin\java.exe'
if (-not (Test-Path $java)) { throw "Java 17 not found at $java" }
$argsFile = Join-Path $ServerDir 'libraries\net\minecraftforge\forge\1.20.1-47.4.29\win_args.txt'
if (-not (Test-Path $argsFile)) { throw "Forge 1.20.1-47.4.29 win_args.txt not found: $argsFile" }

foreach ($f in @($serverLog, $serverErrLog, $checkLog)) {
    if (Test-Path $f) { Remove-Item $f -Force }
}
if ($Mode -eq 'commands' -and (Test-Path $rconLog)) { Remove-Item $rconLog -Force }

# Make startup failures loud: stale crash reports must not satisfy a later run.
$crashDir = Join-Path $ServerDir 'crash-reports'
if (Test-Path $crashDir) {
    Get-ChildItem $crashDir -Filter 'crash-*.txt' -ErrorAction SilentlyContinue |
        Remove-Item -Force -ErrorAction SilentlyContinue
}

if ($Mode -eq 'smoke') {
    $env:CHEMICAL_TEST_INDUSTRY_SMOKE = '1'
} else {
    Remove-Item Env:CHEMICAL_TEST_INDUSTRY_SMOKE -ErrorAction SilentlyContinue
}

Write-Host "=== v21-testmod production server test (mode=$Mode) ==="
Write-Host "server=$ServerDir"
Write-Host "java=$java"
foreach ($mod in $requiredMods) {
    $h = (Get-FileHash (Join-Path $modDir $mod) -Algorithm SHA256).Hash
    Write-Host "mod=$mod sha256=$h"
}

$proc = Start-Process -FilePath $java `
    -ArgumentList @('@user_jvm_args.txt', '@libraries/net/minecraftforge/forge/1.20.1-47.4.29/win_args.txt', 'nogui') `
    -WorkingDirectory $ServerDir `
    -RedirectStandardOutput $serverLog `
    -RedirectStandardError $serverErrLog `
    -WindowStyle Hidden -PassThru

$deadline = (Get-Date).AddSeconds($StartTimeoutSeconds)
$ready = $false
$text = ''
while ((Get-Date) -lt $deadline) {
    if (Test-Path $serverLog) {
        $text = Get-Content $serverLog -Raw -ErrorAction SilentlyContinue
        if ($text -match 'Done \([0-9.]+s\)! For help, type') { $ready = $true; break }
        if ($text -match 'Forge mod loading has failed|Encountered an error during|Failed to start the minecraft server|A fatal error has been detected') { break }
    }
    if ($proc.HasExited) { break }
    Start-Sleep -Milliseconds 500
}
if (Test-Path $serverLog) { $text = Get-Content $serverLog -Raw -ErrorAction SilentlyContinue }

if ($Mode -eq 'commands') {
    if ($ready) {
        . (Join-Path $PSScriptRoot 'gui_test\rcon.ps1')
        $ctx = Connect-Rcon -Server '127.0.0.1' -Port $RconPort -Password $RconPassword -TimeoutMs 15000
        $cmds = @(
            'forceload add 0 0',
            'setblock 0 100 0 chemical_test_industry:retort',
            'data get block 0 100 0',
            'execute if block 0 100 0 chemical_test_industry:retort run data get block 0 100 0 id',
            'setblock 0 101 0 chemical_test_industry:retort',
            'data get block 0 101 0 charge_permille',
            'setblock 0 100 0 air',
            'setblock 0 101 0 air',
            'stop'
        )
        $transcript = New-Object System.Collections.ArrayList
        [void]$transcript.Add("# v21-testmod RCON transcript $(Get-Date -Format 'yyyy-MM-ddTHH:mm:ss')")
        foreach ($cmd in $cmds) {
            $response = Send-RconCommand $ctx $cmd
            [void]$transcript.Add("> $cmd")
            if ($response) { [void]$transcript.Add($response) }
            Start-Sleep -Milliseconds 300
        }
        Disconnect-Rcon $ctx
        Set-Content -Path $rconLog -Value $transcript -Encoding UTF8
    } else {
        Write-Host 'server never reached Done (, skipping RCON'
    }
}

$exited = $proc.WaitForExit($StopTimeoutSeconds * 1000)
if (-not $exited) {
    try { $proc.Kill() } catch { }
    Write-Host 'server did not stop in time; killed'
}
try { $proc.Refresh() } catch { }
$exitCode = if ($proc.HasExited) { $proc.ExitCode } else { 'still-running' }
if (Test-Path $serverLog) { $text = Get-Content $serverLog -Raw -ErrorAction SilentlyContinue }
$errText = if (Test-Path $serverErrLog) { Get-Content $serverErrLog -Raw -ErrorAction SilentlyContinue } else { '' }
$rconText = if (Test-Path $rconLog) { Get-Content $rconLog -Raw -ErrorAction SilentlyContinue } else { '' }

$allText = "$text`n$errText`n$rconText"
Add-Check 'server booted (Done ()' ($text -match 'Done \([0-9.]+s\)! For help, type') 'v21-testmod-server-' + $Mode + '.log'
Add-Check 'server process exited' $exited ('exit=' + $exitCode)
Add-Check 'addon jar appears in mod discovery/loading log' ($text -match 'chemical_test_industry') 'chemical_test_industry in server log'
Add-Check 'addon registration smoke OK' ($text -match '\[TESTMOD-SMOKE\] registration OK') 'block/item/block_entity/menu/ports=4/models'
Add-Check 'addon menu registered' ($text -match '\[TESTMOD-SMOKE\] registration OK[^\r\n]*menu=true') 'menu=true'
Add-Check 'addon declares 4 ports' ($text -match '\[TESTMOD-SMOKE\] registration OK[^\r\n]*ports=4') 'ports=4'
Add-Check 'no NoSuchMethodError' (-not ($allText -match 'NoSuchMethodError')) 'full server log + stderr + RCON'
Add-Check 'no Registry Object not present' (-not ($allText -match 'Registry Object not present')) 'full server log + stderr + RCON'
Add-Check 'no mod loading exception' (-not ($allText -match 'ModLoadingException|Forge mod loading has failed')) 'full server log'
Add-Check 'no crash report written' (-not (Test-Path $crashDir) -or -not (Get-ChildItem $crashDir -Filter 'crash-*.txt' -ErrorAction SilentlyContinue)) 'crash-reports/'

if ($Mode -eq 'commands') {
    Add-Check 'RCON setblock retort succeeded' ($rconText -match '(?s)> setblock 0 100 0 chemical_test_industry:retort.*?Changed the block') 'v21-testmod-rcon.log'
    Add-Check 'RCON data get returned retort NBT' ($rconText -match 'charge_permille' -and $rconText -match 'completed_batches' -and $rconText -match 'chemical_test_industry:retort') 'v21-testmod-rcon.log'
    Add-Check 'RCON block predicate saw retort' ($rconText -match '(?s)> execute if block 0 100 0 chemical_test_industry:retort run data get block 0 100 0 id.*?has the following block data: "chemical_test_industry:retort"') 'execute if block'
    Add-Check 'RCON second retort at 0 101 0' ($rconText -match '(?s)> setblock 0 101 0 chemical_test_industry:retort.*?Changed the block') 'v21-testmod-rcon.log'
    Add-Check 'RCON data get path returned charge_permille' ($rconText -match '(?s)> data get block 0 101 0 charge_permille\s*\r?\n\s*0, 101, 0 has the following block data: \d+') 'v21-testmod-rcon.log'
    Add-Check 'server stopped via RCON stop' ($text -match 'Stopping server') 'v21-testmod-server-commands.log'
} else {
    Add-Check 'world smoke placed retort block entity' ($text -match '\[TESTMOD-SMOKE\] world_smoke place[^\r\n]*block_entity=RetortBlockEntity') 'world_smoke log line'
    Add-Check 'world ticker charged the retort' ($text -match '\[TESTMOD-SMOKE\] world_ticker[^\r\n]*ticker=OK') 'world_ticker log line'
    Add-Check 'world smoke finished OK' ($text -match '\[TESTMOD-SMOKE\] DONE OK') 'DONE OK'
    Add-Check 'headless cross-mod line converged' ($text -match '\[TESTMOD-SMOKE\] headless_line[^\r\n]*status=CONVERGED') 'headless_line log line'
    Add-Check 'headless line OK marker' ($text -match '\[TESTMOD-SMOKE\] headless_line OK') 'headless_line OK'
}

$fail = @($checks | Where-Object { -not $_.Ok }).Count
$lines = @("# v21-testmod server test mode=$Mode $(Get-Date -Format 'yyyy-MM-ddTHH:mm:ss')")
$lines += "server=$ServerDir"
$lines += "log=$serverLog"
$lines += "rcon=$rconLog"
$lines += "pass=$(@($checks | Where-Object { $_.Ok }).Count) fail=$fail"
$lines += ($checks | ForEach-Object { "{0} {1} :: {2}" -f $(if ($_.Ok) { 'PASS' } else { 'FAIL' }), $_.Check, $_.Detail })
Set-Content -Path $checkLog -Value $lines -Encoding UTF8
Write-Host "result: pass=$(@($checks | Where-Object { $_.Ok }).Count) fail=$fail log=$checkLog"
if ($fail -gt 0) { exit 1 }
exit 0
