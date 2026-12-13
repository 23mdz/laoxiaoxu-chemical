# monitor-p39-soak10.ps1 - P3.9-23 10-minute dedicated-server heap/GC/NIC monitor.
#
# Runs beside tools/gui_test/run-p76-clean-2h.ps1 (short 6-network commit run):
#   * every 10 s: jstat -gc of the real forgeserver JVM (heap, YGC/FGC/GCT)
#   * every 10 s: OS NIC packet counters (all adapters, cumulative + delta)
#   * every 30 s: RCON `forge tps`, `chemical flowsheet devices` (6 networks) and
#     the server list, so TPS/MSPT and the 6/6 CONVERGED state are recorded
#   * process CPU time delta for the server JVM
#
# It waits until the server port accepts a connection, then samples until the
# soak script stops the server (or DurationSeconds elapses). The JSONL and the
# final summary.json are written into the soak evidence directory.
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File tools/gui_test/monitor-p39-soak10.ps1 `
#       -Port 25612 -RconPort 25622 -Evidence tools/gui_test/evidence/p76/p39-10min-6net

param(
    [int]$GamePort = 25612,
    [int]$RconPort = 25622,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [string]$Evidence = "tools/gui_test/evidence/p76/p39-10min-6net",
    [int]$IntervalSeconds = 10,
    [int]$DurationSeconds = 720,
    [string]$Jstat = "F:\mod\tools\jdk17\bin\jstat.exe"
)

$ErrorActionPreference = "Continue"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $root
$evidenceDir = Join-Path $root $Evidence
New-Item -ItemType Directory -Force -Path $evidenceDir | Out-Null
. (Join-Path $PSScriptRoot "rcon.ps1")

$jsonl = Join-Path $evidenceDir "jvm-gc-nic.jsonl"
$summaryPath = Join-Path $evidenceDir "jvm-gc-nic-summary.json"
$console = Join-Path $evidenceDir "monitor-console.log"
$samples = New-Object System.Collections.ArrayList
$tpsSamples = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList
$ctx = $null
$serverPid = 0
$errorText = $null

function Log([string]$line)
{
    $stamp = (Get-Date).ToString("s")
    Write-Host "[$stamp] $line"
    Add-Content -Path $console -Value "[$stamp] $line" -Encoding utf8
}

function Chk([string]$name, [bool]$ok, [string]$detail)
{
    [void]$checks.Add([pscustomobject]@{ check = $name; status = $(if ($ok) { "PASS" } else { "FAIL" }); detail = $detail })
    Log ("[{0}] {1} :: {2}" -f $(if ($ok) { "PASS" } else { "FAIL" }), $name, $detail)
}

function Find-ServerPid
{
    $candidates = @(Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue |
        Where-Object { $_.CommandLine -match 'forgeserver' -and $_.CommandLine -notmatch 'GradleDaemon' } |
        Sort-Object CreationDate -Descending)
    if ($candidates.Count -gt 0) { return [int]$candidates[0].ProcessId }
    return 0
}

function Get-NicTotals
{
    # Windows exposes unicast/broadcast/multicast counters separately; sum all
    # of them across every adapter for an OS-level packet counter.
    $rx = [int64]0
    $tx = [int64]0
    foreach ($adapter in @(Get-NetAdapterStatistics -ErrorAction SilentlyContinue))
    {
        $rx += [int64]$adapter.ReceivedUnicastPackets
        $rx += [int64]$adapter.ReceivedBroadcastPackets
        $rx += [int64]$adapter.ReceivedMulticastPackets
        $tx += [int64]$adapter.SentUnicastPackets
        $tx += [int64]$adapter.SentBroadcastPackets
        $tx += [int64]$adapter.SentMulticastPackets
    }
    return [pscustomobject]@{ rx = $rx; tx = $tx }
}

function Get-JstatRow([int]$targetPid)
{
    if (-not (Test-Path $Jstat)) { return $null }
    $lines = @(& $Jstat -gc $targetPid 2>$null)
    if ($lines.Count -lt 2) { return $null }
    $headers = @(($lines[0] -split '\s+') | Where-Object { $_ -ne '' })
    $values = @(($lines[1] -split '\s+') | Where-Object { $_ -ne '' })
    if ($headers.Count -ne $values.Count -or $headers.Count -lt 10) { return $null }
    $row = @{}
    for ($i = 0; $i -lt $headers.Count; $i++) { $row[$headers[$i]] = $values[$i] }
    return $row
}

function Num($row, [string]$name)
{
    if (-not $row.ContainsKey($name)) { return 0.0 }
    return [double]::Parse($row[$name], [System.Globalization.CultureInfo]::InvariantCulture)
}

# ---- wait for the dedicated server to start and RCON to accept
$waitStart = Get-Date
while (((Get-Date) - $waitStart).TotalSeconds -lt 300)
{
    if ($serverPid -eq 0) { $serverPid = Find-ServerPid }
    if ($serverPid -ne 0 -and -not $ctx)
    {
        try { $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 3000 } catch { }
    }
    if ($serverPid -ne 0 -and $ctx) { break }
    Start-Sleep -Seconds 2
}
if ($serverPid -eq 0 -or -not $ctx)
{
    $errorText = "server/Rcon did not become ready within 300 s (pid=$serverPid, rcon=$($null -ne $ctx))"
    Log "[FAIL] $errorText"
    [ordered]@{ failed = 1; error = $errorText } | ConvertTo-Json | Set-Content $summaryPath -Encoding utf8
    exit 1
}
Log "server pid=$serverPid, RCON port=$RconPort"

$start = Get-Date
$baselineNic = Get-NicTotals
$lastNic = $baselineNic
$prevCpu = (Get-Process -Id $serverPid -ErrorAction SilentlyContinue).CPU
$prevCpuTime = $start
$lastJstat = $null
$lastRcon = Get-Date "2000-01-01"
$lastTps = Get-Date "2000-01-01"

# first jstat sample establishes the counter baseline
$first = Get-JstatRow $serverPid
if (-not $first) { $errorText = "jstat -gc $serverPid produced no parseable row"; Log "[FAIL] $errorText" }
$baselineJstat = $first

while (((Get-Date) - $start).TotalSeconds -lt $DurationSeconds)
{
    $now = Get-Date
    $elapsed = ($now - $start).TotalSeconds
    try
    {
        $row = Get-JstatRow $serverPid
        $nic = Get-NicTotals
        $proc = Get-Process -Id $serverPid -ErrorAction SilentlyContinue
        $cpu = if ($proc) { $proc.CPU } else { $prevCpu }
        $cpuPct = $null
        $cpuSeconds = ($now - $prevCpuTime).TotalSeconds
        if ($proc -and $prevCpu -ne $null -and $cpuSeconds -gt 0)
        {
            $cpuPct = [math]::Round((($cpu - $prevCpu) / $cpuSeconds) * 100.0, 2)
        }
        $prevCpuTime = $now
        $heapUsed = $null
        $youngGc = $null
        $youngGcS = $null
        $fullGc = $null
        $fullGcS = $null
        $totalGcS = $null
        $concurrentGc = $null
        if ($row)
        {
            $s0u = [double](Num $row "S0U")
            $s1u = [double](Num $row "S1U")
            $eu = [double](Num $row "EU")
            $ou = [double](Num $row "OU")
            $heapUsed = [math]::Round(($s0u + $s1u + $eu + $ou) / 1024.0, 2)
            $youngGc = [int](Num $row "YGC")
            $youngGcS = [math]::Round([double](Num $row "YGCT"), 4)
            $fullGc = [int](Num $row "FGC")
            $fullGcS = [math]::Round([double](Num $row "FGCT"), 4)
            $totalGcS = [math]::Round([double](Num $row "GCT"), 4)
            if ($row.ContainsKey("CGC")) { $concurrentGc = [int](Num $row "CGC") }
        }
        $entry = [ordered]@{
            t = $now.ToString("s")
            elapsed_s = [math]::Round($elapsed, 1)
            heap_used_mb = $heapUsed
            young_gc = $youngGc
            young_gc_s = $youngGcS
            full_gc = $fullGc
            full_gc_s = $fullGcS
            total_gc_s = $totalGcS
            concurrent_gc = $concurrentGc
            nic_rx_total = $nic.rx
            nic_tx_total = $nic.tx
            nic_rx_delta = $nic.rx - $lastNic.rx
            nic_tx_delta = $nic.tx - $lastNic.tx
            server_cpu_pct = $cpuPct
        }
        $lastNic = $nic
        $prevCpu = $cpu
        $lastJstat = $row

        if (($now - $lastRcon).TotalSeconds -ge 30)
        {
            $lastRcon = $now
            try
            {
                $tpsReply = Send-RconCommand $ctx "forge tps" 15000
                $devices = Send-RconCommand $ctx "chemical flowsheet devices" 30000
                $mTps = [regex]::Match(($tpsReply -join "`n"), 'Mean tick time:\s*([\d.]+)\s*ms.*?Mean TPS:\s*([\d.]+)')
                $networkCount = [regex]::Match(($devices -join "`n"), 'flowsheet networks: (\d+)')
                $deviceTotal = 0
                foreach ($pair in [regex]::Matches(($devices -join "`n"), 'devices=(\d+) \([^)]*\) edges=(\d+)'))
                { $deviceTotal += [int]$pair.Groups[1].Value }
                $converged = @([regex]::Matches(($devices -join "`n"), 'status=CONVERGED')).Count
                $meanTick = $null
                $tps = $null
                $networks = $null
                if ($mTps.Success)
                {
                    $meanTick = [double]::Parse($mTps.Groups[1].Value,
                        [System.Globalization.CultureInfo]::InvariantCulture)
                    $tps = [double]::Parse($mTps.Groups[2].Value,
                        [System.Globalization.CultureInfo]::InvariantCulture)
                }
                if ($networkCount.Success) { $networks = [int]$networkCount.Groups[1].Value }
                $tpsEntry = [ordered]@{
                    t = $now.ToString("s")
                    elapsed_s = [math]::Round($elapsed, 1)
                    mean_tick_ms = $meanTick
                    tps = $tps
                    networks = $networks
                    devices = $deviceTotal
                    converged = $converged
                    raw_tps = ($tpsReply -join " | ")
                }
                [void]$tpsSamples.Add([pscustomobject]$tpsEntry)
                $entry["mean_tick_ms"] = $tpsEntry.mean_tick_ms
                $entry["tps"] = $tpsEntry.tps
                $entry["networks"] = $tpsEntry.networks
                $entry["devices"] = $tpsEntry.devices
                $entry["converged"] = $tpsEntry.converged
            }
            catch
            {
                $entry["rcon_error"] = $_.Exception.Message
            }
        }

        [void]$samples.Add([pscustomobject]$entry)
        Add-Content -Path $jsonl -Value ($entry | ConvertTo-Json -Compress) -Encoding utf8
        if ($samples.Count % 6 -eq 1)
        {
            Log ("sample {0,6:F1}s heap={1} MB YGC={2} FGC={3} GCT={4}s NIC +{5}/+{6} pkt" -f
                $elapsed, $entry.heap_used_mb, $entry.young_gc, $entry.full_gc, $entry.total_gc_s,
                $entry.nic_rx_delta, $entry.nic_tx_delta)
        }
    }
    catch
    {
        Log "[WARN] sample failed: $($_.Exception.Message)"
    }

    # stop when the dedicated server process exits (the soak script stops it)
    if (-not (Get-Process -Id $serverPid -ErrorAction SilentlyContinue))
    {
        Log "server process $serverPid exited - stopping monitor"
        break
    }
    Start-Sleep -Seconds $IntervalSeconds
}

$end = Get-Date
# the first minute contains world start-up/JIT growth; keep it in the JSONL but
# report the steady-state window separately so the heap number is meaningful
$steady = @($samples | Where-Object { $_.elapsed_s -ge 60 })
$steadyTps = @($tpsSamples | Where-Object { $_.elapsed_s -ge 60 })
$heapValues = @($steady | ForEach-Object { $_.heap_used_mb } | Where-Object { $null -ne $_ })
if ($heapValues.Count -eq 0) { $heapValues = @($samples | ForEach-Object { $_.heap_used_mb } | Where-Object { $null -ne $_ }) }
$tpsValues = @($steadyTps | ForEach-Object { $_.tps } | Where-Object { $null -ne $_ })
$tickValues = @($steadyTps | ForEach-Object { $_.mean_tick_ms } | Where-Object { $null -ne $_ })
$nicRx = if ($samples.Count) { [int64]$samples[-1].nic_rx_total - [int64]$baselineNic.rx } else { 0 }
$nicTx = if ($samples.Count) { [int64]$samples[-1].nic_tx_total - [int64]$baselineNic.tx } else { 0 }
# Use the recorded sample rows as the counter baseline: jstat can be
# unavailable for the first probe while the JVM starts, and a null baseline
# must not turn a real "0 full GC" into "unknown".
$firstSample = if ($samples.Count) { $samples[0] } else { $null }
$lastSample = if ($samples.Count) { $samples[-1] } else { $null }
$ygc = if ($firstSample -and $lastSample -and $null -ne $lastSample.young_gc) { [int]$lastSample.young_gc - [int]$firstSample.young_gc } else { $null }
$ygct = if ($firstSample -and $lastSample -and $null -ne $lastSample.young_gc_s) { [math]::Round([double]$lastSample.young_gc_s - [double]$firstSample.young_gc_s, 4) } else { $null }
$fgc = if ($firstSample -and $lastSample -and $null -ne $lastSample.full_gc) { [int]$lastSample.full_gc - [int]$firstSample.full_gc } else { $null }
$fgct = if ($firstSample -and $lastSample -and $null -ne $lastSample.full_gc_s) { [math]::Round([double]$lastSample.full_gc_s - [double]$firstSample.full_gc_s, 4) } else { $null }
$gct = if ($firstSample -and $lastSample -and $null -ne $lastSample.total_gc_s) { [math]::Round([double]$lastSample.total_gc_s - [double]$firstSample.total_gc_s, 4) } else { $null }
$lastYGC = if ($lastSample) { $lastSample.young_gc } else { $null }
$lastYGCT = if ($lastSample) { $lastSample.young_gc_s } else { $null }
$lastFGC = if ($lastSample) { $lastSample.full_gc } else { $null }
$lastGCT = if ($lastSample) { $lastSample.total_gc_s } else { $null }
$convergedMin = if ($tpsSamples.Count) { ($tpsSamples | Measure-Object -Property converged -Minimum).Minimum } else { 0 }
$networkMax = if ($tpsSamples.Count) { ($tpsSamples | Measure-Object -Property networks -Maximum).Maximum } else { 0 }
$deviceMax = if ($tpsSamples.Count) { ($tpsSamples | Measure-Object -Property devices -Maximum).Maximum } else { 0 }
$heapMin = if ($heapValues.Count) { ($heapValues | Measure-Object -Minimum).Minimum } else { $null }
$heapMax = if ($heapValues.Count) { ($heapValues | Measure-Object -Maximum).Maximum } else { $null }
$heapAvg = if ($heapValues.Count) { [math]::Round(($heapValues | Measure-Object -Average).Average, 2) } else { $null }
$tpsMin = if ($tpsValues.Count) { ($tpsValues | Measure-Object -Minimum).Minimum } else { $null }
$tpsAvg = if ($tpsValues.Count) { [math]::Round(($tpsValues | Measure-Object -Average).Average, 3) } else { $null }
$tickAvg = if ($tickValues.Count) { [math]::Round(($tickValues | Measure-Object -Average).Average, 3) } else { $null }
$tickMax = if ($tickValues.Count) { ($tickValues | Measure-Object -Maximum).Maximum } else { $null }

Chk "jstat samples collected" ($samples.Count -ge 50 -and $null -ne $heapAvg) "samples=$($samples.Count)"
Chk "six networks / 33 devices seen" ($networkMax -eq 6 -and $deviceMax -eq 33) "networks=$networkMax devices=$deviceMax"
Chk "6/6 CONVERGED at every RCON sample" ($convergedMin -eq 6) "min converged=$convergedMin"
Chk "no full GC during the run" ($null -ne $fgc -and $fgc -eq 0) "FGC=$fgc"
Chk "server kept 20 TPS" ($null -ne $tpsMin -and $tpsMin -ge 19.5) "min TPS=$tpsMin"
Chk "NIC counters captured" ($samples.Count -gt 0 -and ($samples[-1].nic_rx_total -gt 0)) "rx_total=$($samples[-1].nic_rx_total)"

$summary = [ordered]@{
    started = $start.ToString("s")
    ended = $end.ToString("s")
    duration_seconds = [math]::Round(($end - $start).TotalSeconds, 1)
    interval_seconds = $IntervalSeconds
    server_pid = $serverPid
    server_port = $GamePort
    rcon_port = $RconPort
    samples = $samples.Count
    rcon_samples = $tpsSamples.Count
    heap_used_mb = [ordered]@{ min = $heapMin; max = $heapMax; avg = $heapAvg
        last = ($(if ($heapValues.Count) { $heapValues[-1] } else { $null })) }
    gc_delta = [ordered]@{ young_count = $ygc; young_seconds = $ygct; full_count = $fgc; full_seconds = $fgct; total_seconds = $gct }
    gc_absolute_last = [ordered]@{ young_count = $lastYGC; young_seconds = $lastYGCT
        full_count = $lastFGC; total_seconds = $lastGCT }
    steady_window_seconds = 60
    nic = [ordered]@{ rx_total_last = ($(if ($samples.Count) { $samples[-1].nic_rx_total } else { $null })); tx_total_last = ($(if ($samples.Count) { $samples[-1].nic_tx_total } else { $null })); rx_delta_total = $nicRx; tx_delta_total = $nicTx }
    tps = [ordered]@{ min = $tpsMin; avg = $tpsAvg; mean_tick_ms_avg = $tickAvg; mean_tick_ms_max = $tickMax }
    workload = [ordered]@{ networks_max = $networkMax; devices_max = $deviceMax; converged_min = $convergedMin }
    checks = $checks
    evidence = $evidenceDir
    error = $errorText
}
$summary | ConvertTo-Json -Depth 6 | Set-Content $summaryPath -Encoding utf8
Log "summary written to $summaryPath"
if ($ctx) { try { Disconnect-Rcon $ctx } catch { } }
$failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
if ($errorText -or $failed -gt 0) { exit 1 }
exit 0
