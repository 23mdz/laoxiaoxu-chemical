# run-p35-server-test.ps1 - P3.5-6a dedicated-server acceptance for the five
# P3.5 devices (PFR, extractor, crystallizer, dryer, distillation column),
# without a client, plus a performance/smoke leg.
#
# Leg A (RCON, P3.5 rig world):
#   * prepare an isolated level on ports 25568/25578 with the extended
#     scenario datapack (five independent rigs built by build_p35);
#   * RCON `chemical flowsheet` must report 5 networks, each CONVERGED with the
#     expected devices/edges (4/7/5/4/5 devices, 25 edges total);
#   * `chemical flowsheet commit true` (level-wide), run 120 s, sample all rig
#     containers with `data get`: feed drains, products accumulate, PFR/extractor/
#     crystallizer/column close their mass balance (dryer vents water vapour);
#   * while committed, poll `chemical flowsheet report` and compute the 10-stage
#     distillation column fixed-step solve-time P95/P99; record JVM/GC/CPU with
#     jstat/jcmd/Get-Process and the game-time TPS;
#   * save + full restart: container holdups/products restored; SLP x2.
#
# Leg B (optional, -SkipSelfTest to skip):
#   * boot the same dedicated server with CHEMICAL_SELFTEST=1; the mod's full
#     self-test suite runs (batch/apparatus/redstone/manual/flowsheet/line/P3.5
#     devices), including PerfSelfTest (20 reactors x 100 ticks), and halts the
#     server; parse [PASS]/[FAIL]/[PERF] into the results.
#
# Evidence: tools/gui_test/evidence/p35/server/
# Only tools/gui_test/** is written; other java processes are never killed.
# The script stops only its own server and own test port.

param(
    [string]$LevelName = "p3_gui_p35_server",
    [int]$GamePort = 25568,
    [int]$RconPort = 25578,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [int]$HoldSeconds = 120,
    [int]$PerfSamples = 120,
    [int]$BootTimeoutSeconds = 600,
    [switch]$SkipSelfTest
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\p35\server"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
$transcriptPath = Join-Path $evidence "rcon-transcript.txt"
$resultsPath = Join-Path $evidence "results.json"
$jdkBin = "F:\mod\tools\jdk17\bin"
$transcript = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList
$script:rcon = $null
$script:errorMessage = $null
$process = $null
$t0 = $null
$t120 = $null
$beforeRestart = $null
$afterRestart = $null
$perf = [ordered]@{}
$selftestSummary = $null
$gained = @{}
$feedDrop = @{}
$dryerLost = 0.0
$pfrCons = $null
$extCons = $null
$cryCons = $null
$colCons = $null

. (Join-Path $PSScriptRoot "rcon.ps1")

function Add-Check([string]$Name, [string]$Status, [string]$Detail) {
    [void]$checks.Add([pscustomobject]@{ check = $Name; status = $Status; detail = $Detail })
    Write-Host ("[{0,-6}] {1}{2}" -f $Status, $Name, $(if ($Detail) { " :: " + $Detail } else { "" }))
}
function Invoke-Rcon([string]$Command, [int]$TimeoutMs = 20000) {
    $response = Send-RconCommand $script:rcon $Command $TimeoutMs
    [void]$transcript.Add("> $Command")
    if ($response) { [void]$transcript.Add($response) }
    return $response
}
function Get-Container([string]$response) {
    $entries = @()
    foreach ($match in [regex]::Matches($response, 'mass:\s*([0-9eE+\-.]+)d,\s*ground:\s*[01]b,\s*id:\s*"([^"]+)"')) {
        $entries += [pscustomobject]@{
            id = $match.Groups[2].Value
            mass = [double]::Parse($match.Groups[1].Value, [System.Globalization.CultureInfo]::InvariantCulture)
        }
    }
    $total = 0.0
    foreach ($entry in $entries) { $total += $entry.mass }
    $byId = @{}
    foreach ($entry in $entries) { $byId[$entry.id] = $entry.mass }
    return [pscustomobject]@{ entries = $entries; total = [math]::Round($total, 4); byId = $byId }
}
function Sum-Id($container, [string]$id) {
    if ($container.byId.ContainsKey($id)) { return $container.byId[$id] }
    return 0.0
}
function Wait-ProcessExit($p, [int]$TimeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while (-not $p.HasExited -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 500 }
    return $p.HasExited
}
function Wait-GradleQuiet([int]$TimeoutSeconds = 300) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $quietSince = $null
    while ((Get-Date) -lt $deadline) {
        $builds = @(Get-CimInstance Win32_Process -Filter "name='java.exe'" -ErrorAction SilentlyContinue |
            Where-Object { $_.CommandLine -match 'GradleWrapperMain' })
        if ($builds.Count -eq 0) {
            if (-not $quietSince) { $quietSince = Get-Date }
            if (((Get-Date) - $quietSince).TotalSeconds -ge 30) { return $true }
        } else { $quietSince = $null }
        Start-Sleep -Seconds 5
    }
    return $false
}

# One entry per world container of the five independent rigs.
$CONTAINERS = @(
    @{ rig = "pfr";          key = "feed";    pos = "26 201 0";  path = "container" }
    @{ rig = "pfr";          key = "pump";    pos = "27 201 0";  path = "tank" }
    @{ rig = "pfr";          key = "unit";    pos = "28 201 0";  path = "container" }
    @{ rig = "pfr";          key = "product"; pos = "29 201 0";  path = "container" }
    @{ rig = "extractor";    key = "feed";    pos = "26 201 4";  path = "container" }
    @{ rig = "extractor";    key = "pump";    pos = "27 201 4";  path = "tank" }
    @{ rig = "extractor";    key = "unit";    pos = "28 201 4";  path = "container" }
    @{ rig = "extractor";    key = "extract"; pos = "29 201 4";  path = "container" }
    @{ rig = "extractor";    key = "raffinate"; pos = "28 200 4"; path = "container" }
    @{ rig = "extractor";    key = "solvent"; pos = "28 202 3";  path = "container" }
    @{ rig = "extractor";    key = "solvent_pump"; pos = "28 202 4"; path = "tank" }
    @{ rig = "crystallizer"; key = "feed";    pos = "26 201 8";  path = "container" }
    @{ rig = "crystallizer"; key = "pump";    pos = "27 201 8";  path = "tank" }
    @{ rig = "crystallizer"; key = "unit";    pos = "28 201 8";  path = "container" }
    @{ rig = "crystallizer"; key = "mother";  pos = "29 201 8";  path = "container" }
    @{ rig = "crystallizer"; key = "solid";   pos = "28 200 8";  path = "container" }
    @{ rig = "dryer";        key = "feed";    pos = "26 201 12"; path = "container" }
    @{ rig = "dryer";        key = "pump";    pos = "27 201 12"; path = "tank" }
    @{ rig = "dryer";        key = "unit";    pos = "28 201 12"; path = "container" }
    @{ rig = "dryer";        key = "product"; pos = "29 201 12"; path = "container" }
    @{ rig = "distillation"; key = "feed";    pos = "26 201 16"; path = "container" }
    @{ rig = "distillation"; key = "pump";    pos = "27 201 16"; path = "tank" }
    @{ rig = "distillation"; key = "unit";    pos = "28 201 16"; path = "container" }
    @{ rig = "distillation"; key = "distillate"; pos = "28 202 16"; path = "container" }
    @{ rig = "distillation"; key = "bottoms"; pos = "28 200 16"; path = "container" }
)

function Get-LineState {
    $state = [ordered]@{}
    foreach ($entry in $CONTAINERS) {
        $state[$entry.rig + "/" + $entry.key] = Get-Container (Invoke-Rcon ("data get block " + $entry.pos + " " + $entry.path))
    }
    $totals = [ordered]@{}
    foreach ($rig in @("pfr", "extractor", "crystallizer", "dryer", "distillation")) {
        $total = 0.0
        foreach ($entry in $CONTAINERS) {
            if ($entry.rig -eq $rig) { $total += $state[$rig + "/" + $entry.key].total }
        }
        $totals[$rig] = [math]::Round($total, 4)
    }
    return [pscustomobject]@{ containers = $state; totals = $totals }
}
function Rig-Conservation($before, $after, [string]$rig, [string[]]$exclude = @()) {
    $beforeMass = 0.0
    $afterMass = 0.0
    foreach ($entry in $CONTAINERS) {
        if ($entry.rig -ne $rig) { continue }
        $b = $before.containers[$rig + "/" + $entry.key]
        $a = $after.containers[$rig + "/" + $entry.key]
        foreach ($species in @($b.byId.Keys) + @($a.byId.Keys) | Select-Object -Unique) {
            if ($exclude -contains $species) { continue }
            $beforeMass += (Sum-Id $b $species)
            $afterMass += (Sum-Id $a $species)
        }
    }
    return [pscustomobject]@{ rig = $rig; before = [math]::Round($beforeMass, 4); after = [math]::Round($afterMass, 4); drift = [math]::Round($afterMass - $beforeMass, 4) }
}
function Get-Percentile($values, [double]$p) {
    if (-not $values -or $values.Count -eq 0) { return $null }
    $sorted = @($values | Sort-Object)
    $index = [math]::Min($sorted.Count - 1, [math]::Max(0, [math]::Ceiling($p * $sorted.Count) - 1))
    return [math]::Round($sorted[$index], 4)
}
function Get-JvmSnapshot([int]$processId) {
    $snap = [ordered]@{}
    try { $snap.jcmd_version = (& "$jdkBin\jcmd.exe" $processId VM.version 2>&1 | Select-Object -First 3) -join " | " } catch { }
    try { $snap.jcmd_flags = (& "$jdkBin\jcmd.exe" $processId VM.flags 2>&1 | Select-Object -First 2) -join " | " } catch { }
    try { $snap.heap = (& "$jdkBin\jcmd.exe" $processId GC.heap_info 2>&1 | Select-Object -First 6) -join " | " } catch { }
    try { $snap.jstat = (& "$jdkBin\jstat.exe" -gc $processId 2>&1 | Select-Object -First 2) -join " | " } catch { }
    return $snap
}

Write-Host "=== P3.5-6a dedicated-server device/completeness/performance acceptance ==="
Set-Content -Path $transcriptPath -Value "# RCON transcript $(Get-Date -Format 's')" -Encoding utf8

$listener = Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue
if ($listener) { throw "port $GamePort is already in use; refusing to touch it" }
$clientWindows = @(Get-Process -Name java, javaw -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowTitle -match 'Minecraft' })
Add-Check "no Minecraft client window before the server test" $(if ($clientWindows.Count -eq 0) { "PASS" } else { "FAIL" }) ("java windows: " + $clientWindows.Count)

try {
    & (Join-Path $PSScriptRoot "prepare-server.ps1") -Fresh -LevelName $LevelName -Port $GamePort -RconPort $RconPort -RconPassword $RconPassword | Out-Host
    Copy-Item (Join-Path $root "run\server.properties") (Join-Path $evidence "server.properties.used") -Force
    $quiet = Wait-GradleQuiet 300
    Add-Check "waited for other Gradle builds before boot" $(if ($quiet) { "PASS" } else { "INFO" }) "no GradleWrapperMain build for 30 s"
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.leg-a.log") -Force
    $script:rcon = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Add-Check "dedicated server reached 'Done ('" $(if ((Get-Content (Join-Path $evidence "console.leg-a.log") -Raw) -match 'Done \(') { "PASS" } else { "FAIL" }) "console.leg-a.log"
    $packs = Invoke-Rcon "datapack list"
    Add-Check "scenario datapack file/p3_gui_test enabled" $(if ($packs -match 'file/p3_gui_test') { "PASS" } else { "FAIL" }) (($packs -replace "`r?`n", " | "))
    # let the scheduler solve every network once (the first query can otherwise
    # catch the freshly compiled runs as PAUSED_UNLOADED/steps=0)
    Start-Sleep -Seconds 5

    # ---------------------------------------------- 6 networks / topology
    # `chemical flowsheet` (full topology+edges) is >4 KB for 6 networks and the
    # vanilla RCON reply is capped, so parse the compact `devices` view for the
    # topology/status checks and keep the full-command first line as evidence.
    $devicesInfo = Invoke-Rcon "chemical flowsheet devices"
    $flatDevices = ($devicesInfo -replace "`r?`n", " | ")
    Add-Check "console flowsheet devices reports 6 networks (P3.4 line + five P3.5 rigs)" $(if ($devicesInfo -match 'flowsheet networks: 6') { "PASS" } else { "FAIL" }) $flatDevices
    $devPairs = @([regex]::Matches($devicesInfo, 'devices=(\d+) \([^)]*\) edges=(\d+)'))
    $pairs = @($devPairs | ForEach-Object { "$($_.Groups[1].Value)/$($_.Groups[2].Value)" })
    $expectedPairs = @("8/8", "7/6", "5/4", "5/4", "4/3", "4/3")
    $pairOk = ($pairs.Count -eq 6)
    foreach ($expected in $expectedPairs) { if ($pairs -notcontains $expected) { $pairOk = $false } }
    $deviceTotal = 0; $edgeTotal = 0
    foreach ($m in $devPairs) { $deviceTotal += [int]$m.Groups[1].Value; $edgeTotal += [int]$m.Groups[2].Value }
    Add-Check "topology: 6 networks / 33 devices / 28 edges (8/8,7/6,5/4,5/4,4/3,4/3)" $(if ($pairOk -and $deviceTotal -eq 33 -and $edgeTotal -eq 28) { "PASS" } else { "FAIL" }) ("pairs: {0}; devices={1}, edges={2}" -f ($pairs -join ", "), $deviceTotal, $edgeTotal)
    $convergedCount = @([regex]::Matches($devicesInfo, 'status=CONVERGED')).Count
    Add-Check "all 6 networks are CONVERGED" $(if ($convergedCount -ge 6) { "PASS" } else { "FAIL" }) ("CONVERGED occurrences: " + $convergedCount)
    Add-Check "device summaries expose PFR/extractor/crystallizer/dryer/column parameters" (
        $(if ($devicesInfo -match 'pfr segments=' -and $devicesInfo -match 'extractor stages=' -and
              $devicesInfo -match 'crystallizer solute=' -and $devicesInfo -match 'dryer duty=' -and
              $devicesInfo -match 'distillation N=10') { "PASS" } else { "FAIL" })
    ) $flatDevices.Substring(0, [Math]::Min(1000, $flatDevices.Length))
    $stream = Invoke-Rcon "chemical stream"
    $streamSections = @([regex]::Matches($stream, '(\d+) edge\(s\), status=(\w+)'))
    $streamEdges = 0
    foreach ($match in $streamSections) { $streamEdges += [int]$match.Groups[1].Value }
    Add-Check "console stream reports 6 CONVERGED networks / 28 edges" $(if ($streamSections.Count -eq 6 -and $streamEdges -eq 28 -and @($streamSections | Where-Object { $_.Groups[2].Value -ne 'CONVERGED' }).Count -eq 0) { "PASS" } else { "FAIL" }) ("sections={0}, edges={1}" -f $streamSections.Count, $streamEdges)
    $flowsheet = Invoke-Rcon "chemical flowsheet"
    Add-Check "console flowsheet command reports 6 networks" $(if ($flowsheet -match 'flowsheet networks: 6') { "PASS" } else { "FAIL" }) ("first line: " + (($flowsheet -split "`n")[0]))
    # baseline before commit: the first committed step can write a model->world
    # transient, so the charge baseline must be read while still in OBSERVE
    $t0 = Get-LineState
    # Slow the extractor feed/solvent pumps: at the 60 rpm test speed the 1 L feed
    # drains in ~5 s, so after 120 s the restarted extractor would legitimately have
    # no feed (DEVICE_FAILED).  2/5 rpm keeps feed + solvent for the restart check.
    Invoke-Rcon "data merge block 27 201 4 {speed_rpm:2}" | Out-Null
    Invoke-Rcon "data merge block 28 202 4 {speed_rpm:5}" | Out-Null
    Add-Check "extractor pumps slowed to keep feed for the restart check" "INFO" "feed pump 2 rpm, solvent pump 5 rpm"
    $commit = Invoke-Rcon "chemical flowsheet commit true"
    Add-Check "console commit true switches all 6 networks to COMMIT" $(if ($commit -match 'commit mode ON for 6 network') { "PASS" } else { "FAIL" }) (($commit -replace "`r?`n", " | "))
    Add-Check "flowsheet reports mode=COMMIT" $(if ((Invoke-Rcon "chemical flowsheet") -match 'mode=COMMIT') { "PASS" } else { "FAIL" }) "after commit"

    # ---------------------------------------------- initial state
    foreach ($rig in @("pfr", "extractor", "crystallizer", "dryer", "distillation")) {
        Add-Check ("{0} rig initial holdup" -f $rig) "INFO" ("{0:F2} g across its containers" -f $t0.totals[$rig])
    }

    # ---------------------------------------------- committed run + perf
    $serverPid = (Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess
    Add-Check "server java process identified for JVM metrics" $(if ($serverPid) { "PASS" } else { "FAIL" }) ("pid=" + $serverPid)
    if ($serverPid) {
        $gcBefore = Get-JvmSnapshot $serverPid
        $cpuBefore = (Get-Process -Id $serverPid).TotalProcessorTime.TotalMilliseconds
        $wallBefore = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    }
    $gameTimeStart = Invoke-Rcon "time query gametime"
    $solveTimes = New-Object System.Collections.ArrayList
    $perfStart = Get-Date
    $perfEnd = $perfStart.AddSeconds([math]::Max(20, $HoldSeconds - 30))
    $columnTimes = New-Object System.Collections.ArrayList
    $lastReport = ""
    $reportCount = 0
    while ((Get-Date) -lt $perfEnd -and $reportCount -lt $PerfSamples) {
        $reportCount++
        $report = Invoke-Rcon "chemical flowsheet report" 20000
        $lastReport = $report
        foreach ($m in [regex]::Matches($report, 'last solve: \w+ iterations=\d+ residual=[^\s]+ time=([0-9.]+) ms')) {
            [void]$solveTimes.Add([double]$m.Groups[1].Value)
        }
        # the column network anchor is its bottoms tank @28,200,16; keep the
        # network header in each section so the anchor can be matched
        $sections = $report -split '(?=network network@)'
        foreach ($section in $sections) {
            if ($section -match 'network@28,200,16') {
                $m = [regex]::Match($section, 'last solve: \w+ iterations=\d+ residual=[^\s]+ time=([0-9.]+) ms')
                if ($m.Success) { [void]$columnTimes.Add([double]$m.Groups[1].Value) }
            }
        }
        Start-Sleep -Milliseconds 150
    }
    $perfSeconds = ((Get-Date) - $perfStart).TotalSeconds
    $gameTimeEnd = Invoke-Rcon "time query gametime"
    if ($serverPid) {
        $gcAfter = Get-JvmSnapshot $serverPid
        $cpuAfter = (Get-Process -Id $serverPid).TotalProcessorTime.TotalMilliseconds
        $wallAfter = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    }
    $sleepRemaining = $HoldSeconds - $perfSeconds
    if ($sleepRemaining -gt 0) { Start-Sleep -Seconds ([math]::Ceiling($sleepRemaining)) }
    $t120 = Get-LineState

    $perf.avg_ms = if ($solveTimes.Count) { [math]::Round((($solveTimes | Measure-Object -Average).Average), 4) } else { $null }
    $perf.p95_ms = Get-Percentile $solveTimes 0.95
    $perf.p99_ms = Get-Percentile $solveTimes 0.99
    $perf.samples = $solveTimes.Count
    $perf.column_samples = $columnTimes.Count
    $perf.column_avg_ms = if ($columnTimes.Count) { [math]::Round((($columnTimes | Measure-Object -Average).Average), 4) } else { $null }
    $perf.column_p95_ms = Get-Percentile $columnTimes 0.95
    $perf.column_p99_ms = Get-Percentile $columnTimes 0.99
    $perf.column_max_ms = if ($columnTimes.Count) { [math]::Round(($columnTimes | Measure-Object -Maximum).Maximum, 4) } else { $null }
    $perf.p95_budget_ms = 2.0
    Add-Check "10-stage distillation fixed-step solve P95 <= 2 ms" $(if ($perf.column_p95_ms -ne $null -and $perf.column_p95_ms -le 2.0) { "PASS" } else { "FAIL" }) ("n={0} avg={1} ms P95={2} ms P99={3} ms max={4} ms" -f $perf.column_samples, $perf.column_avg_ms, $perf.column_p95_ms, $perf.column_p99_ms, $perf.column_max_ms)
    Add-Check "fixed-step solve-time samples captured (all networks)" $(if ($solveTimes.Count -ge 20) { "PASS" } else { "INFO" }) ("n={0}, avg={1} ms, P95={2} ms, P99={3} ms" -f $solveTimes.Count, $perf.avg_ms, $perf.p95_ms, $perf.p99_ms)
    if ($serverPid) {
        $perf.cpu_ms = [math]::Round(($cpuAfter - $cpuBefore), 1)
        $perf.wall_ms = [math]::Round(($wallAfter - $wallBefore), 1)
        $perf.cpu_percent = if ($perf.wall_ms -gt 0) { [math]::Round(100.0 * $perf.cpu_ms / $perf.wall_ms, 1) } else { $null }
        $perf.gc_before = $gcBefore
        $perf.gc_after = $gcAfter
        $perf.tps_window_s = [math]::Round($perfSeconds, 1)
        $perf.game_time_before = $gameTimeStart
        $perf.game_time_after = $gameTimeEnd
        Add-Check "server java CPU/JVM/GC metrics captured" "INFO" ("pid={0}, CPU {1}% of one core, jstat/jcmd snapshots in results" -f $serverPid, $perf.cpu_percent)
    }

    # ---------------------------------------------- per-rig material checks
    $gained = @{
        pfr = $t120.containers["pfr/product"].total
        extractor = $t120.containers["extractor/extract"].total + $t120.containers["extractor/raffinate"].total
        crystallizer = $t120.containers["crystallizer/solid"].total + $t120.containers["crystallizer/mother"].total
        dryer = $t120.containers["dryer/product"].total
        distillation = $t120.containers["distillation/distillate"].total + $t120.containers["distillation/bottoms"].total
    }
    $feedDrop = @{}
    foreach ($rig in @("pfr", "extractor", "crystallizer", "dryer", "distillation")) {
        $feedDrop[$rig] = $t0.containers[$rig + "/feed"].total - $t120.containers[$rig + "/feed"].total
    }
    foreach ($rig in @("pfr", "extractor", "crystallizer", "dryer", "distillation")) {
        Add-Check ("{0}: feed drained and product tanks gained" -f $rig) $(if ($feedDrop[$rig] -gt 5.0 -and $gained[$rig] -gt 1.0) { "PASS" } else { "FAIL" }) ("feed -{0:F2} g, products {1:F2} g" -f $feedDrop[$rig], $gained[$rig])
    }
    $pfrCons = Rig-Conservation $t0 $t120 "pfr" @("sulfuric_acid")
    $extCons = Rig-Conservation $t0 $t120 "extractor"
    $cryCons = Rig-Conservation $t0 $t120 "crystallizer"
    $colCons = Rig-Conservation $t0 $t120 "distillation"
    foreach ($cons in @($pfrCons, $extCons, $cryCons, $colCons)) {
        Add-Check ("{0} mass balance closes (non-catalyst)" -f $cons.rig) $(if ([math]::Abs($cons.drift) -lt 2.0) { "PASS" } else { "FAIL" }) ("{0:F3} -> {1:F3} g, drift {2:F4} g" -f $cons.before, $cons.after, $cons.drift)
    }
    $dryerLost = $t0.totals["dryer"] - $t120.totals["dryer"]
    Add-Check "dryer vents the evaporated water (open mass balance)" $(if ($dryerLost -gt 5.0 -and $gained["dryer"] -gt 5.0) { "INFO" } else { "FAIL" }) ("mass lost {0:F2} g, dried product {1:F2} g, water in product {2:F2} g" -f $dryerLost, $gained["dryer"], (Sum-Id $t120.containers["dryer/product"] "water"))
    $distEthanol = Sum-Id $t120.containers["distillation/distillate"] "ethanol"
    $botEthanol = Sum-Id $t120.containers["distillation/bottoms"] "ethanol"
    $distTotal = $t120.containers["distillation/distillate"].total
    $botTotal = $t120.containers["distillation/bottoms"].total
    $distFrac = if ($distTotal -gt 0) { $distEthanol / $distTotal } else { 0.0 }
    $botFrac = if ($botTotal -gt 0) { $botEthanol / $botTotal } else { 0.0 }
    Add-Check "distillation distillate is ethanol-enriched vs bottoms (mass fraction)" $(if ($distFrac -gt $botFrac + 0.1) { "PASS" } else { "FAIL" }) ("distillate ethanol {0:F2}/{1:F2} g = {2:P1}, bottoms {3:F2}/{4:F2} g = {5:P1}" -f $distEthanol, $distTotal, $distFrac, $botEthanol, $botTotal, $botFrac)
    $extractAcid = Sum-Id $t120.containers["extractor/extract"] "acetic_acid"
    $raffAcid = Sum-Id $t120.containers["extractor/raffinate"] "acetic_acid"
    Add-Check "extractor enriches acid in the extract" $(if ($extractAcid -gt $raffAcid + 1.0) { "PASS" } else { "FAIL" }) ("extract acid {0:F2} g, raffinate acid {1:F2} g" -f $extractAcid, $raffAcid)
    Add-Check "crystallizer produced KNO3 solids" $(if ((Sum-Id $t120.containers["crystallizer/solid"] "potassium_nitrate") -gt 1.0) { "PASS" } else { "FAIL" }) ("solid KNO3 {0:F2} g" -f (Sum-Id $t120.containers["crystallizer/solid"] "potassium_nitrate"))
    Add-Check "dryer product contains NaCl solid" $(if ((Sum-Id $t120.containers["dryer/product"] "sodium_chloride") -gt 1.0) { "PASS" } else { "FAIL" }) ("product NaCl {0:F2} g" -f (Sum-Id $t120.containers["dryer/product"] "sodium_chloride"))

    # ---------------------------------------------- save + restart
    # Leave commit mode before saving: otherwise the last few seconds of the
    # save/stop window can drain the extractor feed completely and the restarted
    # unit legitimately reports DEVICE_FAILED (no feed) instead of CONVERGED.
    $commitOff = Invoke-Rcon "chemical flowsheet commit false"
    Add-Check "commit mode switched off before the persistence save" $(if ($commitOff -match 'commit mode OFF') { "PASS" } else { "FAIL" }) (($commitOff -replace "`r?`n", " | "))
    Start-Sleep -Seconds 2
    Invoke-Rcon "save-all flush" | Out-Null
    Start-Sleep -Seconds 2
    $beforeRestart = Get-LineState
    Invoke-Rcon "stop" | Out-Null
    Disconnect-Rcon $script:rcon
    $script:rcon = $null
    $stopped = Wait-ProcessExit $process 120
    Add-Check "server stopped cleanly before restart" $(if ($stopped) { "PASS" } else { "FAIL" }) "leg A"
    if (-not $stopped) { throw "server did not stop within 120 s" }
    Start-Sleep -Seconds 2
    $null = Wait-GradleQuiet 300
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.restart.log") -Force
    $script:rcon = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Start-Sleep -Seconds 5
    $afterRestart = Get-LineState
    $restartOk = $true
    foreach ($entry in $CONTAINERS) {
        $key = $entry.rig + "/" + $entry.key
        if ([math]::Abs($afterRestart.containers[$key].total - $beforeRestart.containers[$key].total) -gt 0.5) { $restartOk = $false }
    }
    Add-Check "all P3.5 rig holdup/products survive full restart" $(if ($restartOk) { "PASS" } else { "FAIL" }) ("pfr {0:F2}->{1:F2}, column distillate {2:F2}->{3:F2} g" -f $beforeRestart.totals["pfr"], $afterRestart.totals["pfr"], $beforeRestart.containers["distillation/distillate"].total, $afterRestart.containers["distillation/distillate"].total)
    $flowsheetRestart = Invoke-Rcon "chemical flowsheet devices"
    if (@([regex]::Matches($flowsheetRestart, 'status=CONVERGED')).Count -lt 6) {
        Start-Sleep -Seconds 4
        $flowsheetRestart = Invoke-Rcon "chemical flowsheet devices"
    }
    Add-Check "flowsheet after restart: 6 CONVERGED networks" $(if ($flowsheetRestart -match 'flowsheet networks: 6' -and @([regex]::Matches($flowsheetRestart, 'status=CONVERGED')).Count -ge 6) { "PASS" } else { "FAIL" }) (($flowsheetRestart -replace "`r?`n", " | "))
    $slpPath = Join-Path $evidence "slp-pings.json"
    Remove-Item $slpPath -Force -ErrorAction SilentlyContinue
    $slpOk = $false; $slpDetail = ""
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot "ping-server.ps1") -Port $GamePort -Count 2 -IntervalSeconds 2 -OutFile $slpPath 2>&1 | ForEach-Object { Write-Host "  $_" }
            $parsed = Get-Content $slpPath -Raw | ConvertFrom-Json
            $pings = @($parsed)
            if ($pings.Count -eq 2 -and $pings[0].version) { $slpOk = $true; $slpDetail = "2/2 handshakes; version {0}, players {1}/{2}" -f $pings[0].version, $pings[0].online, $pings[0].max; break }
            $slpDetail = "attempt ${attempt}: empty/short status answer"
        } catch { $slpDetail = "attempt ${attempt}: $($_.Exception.Message)" }
        Start-Sleep -Seconds 2
    }
    Add-Check "two SLP simulated client handshakes (1.20.1)" $(if ($slpOk) { "PASS" } else { "FAIL" }) $slpDetail
    Invoke-Rcon "stop" | Out-Null
    Disconnect-Rcon $script:rcon
    $script:rcon = $null
    $stopped = Wait-ProcessExit $process 120
    Add-Check "restarted server stopped cleanly" $(if ($stopped) { "PASS" } else { "FAIL" }) "restart"

    # ---------------------------------------------- leg B: full self-test / perf
    if (-not $SkipSelfTest) {
        Write-Host "booting CHEMICAL_SELFTEST=1 for the full smoke + 20-reactor performance leg ..."
        Start-Sleep -Seconds 2
        $null = Wait-GradleQuiet 300
        $selftestLog = Join-Path $evidence "selftest-console.log"
        $selftestErr = Join-Path $evidence "selftest-console.err.log"
        Remove-Item $selftestLog -Force -ErrorAction SilentlyContinue
        Remove-Item $selftestErr -Force -ErrorAction SilentlyContinue
        $env:CHEMICAL_SELFTEST = "1"
        $selftest = Start-Process -FilePath (Join-Path $root "gradlew.bat") -ArgumentList "runServer", "--console=plain" `
            -WorkingDirectory $root -RedirectStandardOutput $selftestLog -RedirectStandardError $selftestErr -PassThru -WindowStyle Hidden
        Remove-Item Env:CHEMICAL_SELFTEST -ErrorAction SilentlyContinue
        $done = Wait-ProcessExit $selftest 900
        if (-not $done) { try { & (Join-Path $PSScriptRoot "rcon.ps1") -Port $RconPort -Password $RconPassword -Command "stop" | Out-Null } catch { }; $done = Wait-ProcessExit $selftest 90 }
        Add-Check "full self-test server finished" $(if ($done) { "PASS" } else { "FAIL" }) "CHEMICAL_SELFTEST=1"
        $st = ""
        if (Test-Path $selftestLog) { $st = Get-Content $selftestLog -Raw }
        $crash = $st -match 'NoClassDefFoundError|ClassNotFoundException'
        Add-Check "self-test did not crash on class loading" $(if ($crash) { "FAIL" } else { "PASS" }) $(if ($crash) { "class-loading error" } else { "clean" })
        $failLines = @([regex]::Matches($st, '\[FAIL\][^\r\n]*') | ForEach-Object { $_.Value })
        $passCount = @([regex]::Matches($st, '\[PASS\]')).Count
        $lineDone = [regex]::Match($st, 'production line tests done,\s*(\d+) failure')
        $perfLines = @([regex]::Matches($st, '\[PERF\][^\r\n]*') | ForEach-Object { $_.Value })
        Add-Check "self-test smoke suite ran (PASS lines captured)" $(if ($passCount -gt 500) { "PASS" } else { "FAIL" }) ("{0} [PASS] lines, {1} [FAIL] lines" -f $passCount, $failLines.Count)
        $knownUnload = @($failLines | Where-Object { $_ -match 'unloaded chunk pauses the whole network|paused report is PAUSED_UNLOADED|scheduler did not force-load the chunk|topology verified after the reload' })
        $unexpectedFail = @($failLines | Where-Object { $_ -notmatch 'unloaded chunk pauses the whole network|paused report is PAUSED_UNLOADED|scheduler did not force-load the chunk|topology verified after the reload' })
        Add-Check "self-test failures are only the 4 known forceload unload-chunk checks" $(if ($unexpectedFail.Count -eq 0) { "PASS" } else { "FAIL" }) ("known={0}, unexpected={1}; the scenario datapack forceloads the test area, so the unload-chunk case cannot unload (same as §15)" -f $knownUnload.Count, $unexpectedFail.Count)
        Add-Check "self-test production line 0 failures" $(if ($lineDone.Success -and $lineDone.Groups[1].Value -eq "0") { "PASS" } else { "FAIL" }) $(if ($lineDone.Success) { "failures=" + $lineDone.Groups[1].Value } else { "no marker" })
        $twenty = [regex]::Match($st, '20 reactors x 100 ticks: ([0-9.]+) us/tick/reactor')
        Add-Check "20 reactors x 100 ticks performance line captured" $(if ($twenty.Success) { "PASS" } else { "FAIL" }) $(if ($twenty.Success) { $twenty.Groups[1].Value + " us/tick/reactor" } else { "missing" })
        $selftestSummary = [ordered]@{
            log = "evidence/p35/server/selftest-console.log"
            pass_lines = $passCount
            fail_lines = $failLines
            production_line_failures = $(if ($lineDone.Success) { [int]$lineDone.Groups[1].Value } else { $null })
            perf_lines = $perfLines
            junit_note = "JUnit 465 is part of the code-delivery gate (task statement), not re-run here; this leg is the in-server SELFTEST suite."
        }
        Add-Check "all 20-reactor / network-scale [PERF] lines captured" $(if ($perfLines.Count -ge 3) { "PASS" } else { "FAIL" }) ($perfLines -join " | ")
    }
}
catch {
    $script:errorMessage = $_.Exception.Message
    Write-Host ("ERROR: " + $script:errorMessage)
}
finally {
    if ($script:rcon) { try { Invoke-Rcon "stop" | Out-Null } catch { }; try { Disconnect-Rcon $script:rcon } catch { }; $script:rcon = $null }
    if ($process -and -not $process.HasExited) { try { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } catch { } }
    $listeners = @(Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue)
    foreach ($listener in $listeners) { try { Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue } catch { } }
    if ($listeners.Count -gt 0) { Start-Sleep -Seconds 2 }
    $listenersAfter = @(Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue)
    Add-Check "test server port $GamePort is free after cleanup" $(if ($listenersAfter.Count -eq 0) { "PASS" } else { "FAIL" }) ("listeners: " + $listenersAfter.Count)
    foreach ($name in @("server.properties", "ops.json", "whitelist.json")) {
        $backup = Join-Path $root "run\$name.p3-gui-test.bak"
        if (Test-Path $backup) { Copy-Item $backup (Join-Path $root "run\$name") -Force -ErrorAction SilentlyContinue }
    }
    $leftover = @(Get-Process -Name java, javaw -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowTitle -match 'Minecraft' })
    Add-Check "no Minecraft client window left by this test" $(if ($leftover.Count -eq 0) { "PASS" } else { "FAIL" }) ("windows: " + $leftover.Count)
    $failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
    $results = [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-p35-server-test.ps1"
        mode = "dedicated server, no graphical client"
        level = $LevelName
        ports = [ordered]@{ game = $GamePort; rcon = $RconPort }
        hold_seconds = $HoldSeconds
        server = "gradlew runServer (Forge dev server 47.4.28, current checkout P3.5 build)"
        checks = $checks
        initial = $t0
        final = $t120
        balance = @{ pfr = $pfrCons; extractor = $extCons; crystallizer = $cryCons; distillation = $colCons; dryer_open = [pscustomobject]@{ lost_g = $dryerLost; product_g = $gained["dryer"] } }
        performance = $perf
        before_restart = $beforeRestart
        after_restart = $afterRestart
        selftest = $selftestSummary
        unverified = @(
            "Two real graphical clients / cross-client sync were not tested (SLP handshakes only).",
            "The dryer is an open unit (vapour vented up), so its world-container mass balance is intentionally open; the vented water is not captured by data get.",
            "Per-device transient metrics map is GUI-only (not saved in NBT); the server leg reads container compositions, flowsheet device summaries, stream edges and solve diagnostics instead.",
            "Java allocation rate / precise P99 of the 10-stage column are sampled from the solve report at ~10 Hz, not instrumented per step; GC/CPU/JVM come from jstat/jcmd/Get-Process snapshots.",
            "JUnit 465 is the code-delivery gate, not re-run in this task (in-server SELFTEST is run)."
        )
        failed = $failed
        error = $script:errorMessage
    }
    $json = $results | ConvertTo-Json -Depth 12
    [System.IO.File]::WriteAllText($resultsPath, $json, (New-Object System.Text.UTF8Encoding($false)))
    $transcript | Set-Content -Path $transcriptPath -Encoding utf8
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.err.log") (Join-Path $evidence "console.err.log") -Force -ErrorAction SilentlyContinue
    Write-Host ""
    Write-Host ("=== P3.5 server test: {0} checks, {1} failed ===" -f $checks.Count, $failed)
    Write-Host "evidence: $evidence"
    if ($script:errorMessage) { exit 1 }
    if ($failed -gt 0) { exit 1 }
}
exit 0
