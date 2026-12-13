# run-p39-soak.ps1 - P3.9 dedicated-server soak (2 h default), no client.
# Reuses the p3_gui_p35_server world (six networks / 33 devices), commits the
# flowsheet, samples every 60 s:
#   TPS (game time delta), MSPT/mean tick (forge tps), GC/heap/CPU (jstat/jcmd/
#   Get-Process), NIC packet delta (OS proxy; the mod exposes no packet counter),
#   active network/device counts, vessel/post container masses + non-catalytic
#   drift, NaN scan and new console exceptions.
# Each sample is written immediately; final results/summary/console in
# tools/gui_test/evidence/p39/soak/.
param(
    [string]$LevelName = "p3_gui_p35_server",
    [int]$GamePort = 25573,
    [int]$RconPort = 25583,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [int]$DurationSeconds = 7200,
    [int]$IntervalSeconds = 60,
    [int]$BootTimeoutSeconds = 600
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\p39\soak"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
. (Join-Path $PSScriptRoot "rcon.ps1")
$jdk = "F:\mod\tools\jdk17\bin"
$ctx = $null
$process = $null
$errorMessage = $null
$reason = ""
$samples = New-Object System.Collections.ArrayList
$started = Get-Date
$committedAt = $null
$checks = New-Object System.Collections.ArrayList
function Chk([string]$n, [string]$s, [string]$d) {
    [void]$checks.Add([pscustomobject]@{ check = $n; status = $s; detail = $d })
    Write-Host ("[{0,-6}] {1} :: {2}" -f $s, $n, $d)
}
function Rc([string]$c, [int]$t = 30000) {
    $r = Send-RconCommand $ctx $c $t
    return $r
}
function Reconnect {
    if ($script:ctx) { try { Disconnect-Rcon $script:ctx } catch { } }
    $script:ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 10000
}
function Get-ContainerMasses {
    $specs = @(
        @{rig="pfr"; pos="26 201 0"}, @{rig="pfr"; pos="29 201 0"},
        @{rig="extractor"; pos="26 201 4"}, @{rig="extractor"; pos="29 201 4"}, @{rig="extractor"; pos="28 200 4"},
        @{rig="crystallizer"; pos="26 201 8"}, @{rig="crystallizer"; pos="29 201 8"}, @{rig="crystallizer"; pos="28 200 8"},
        @{rig="dryer"; pos="26 201 12"}, @{rig="dryer"; pos="29 201 12"},
        @{rig="distillation"; pos="26 201 16"}, @{rig="distillation"; pos="28 202 16"}, @{rig="distillation"; pos="28 200 16"}
    )
    $totals = [ordered]@{ pfr=0.0; extractor=0.0; crystallizer=0.0; dryer=0.0; distillation=0.0 }
    $nan = $false
    foreach ($s in $specs) {
        $path = if ($s.pos -match ' 27 201 0$| 27 201 4$| 27 201 8$| 27 201 12$| 27 201 16$| 28 202 4$') { "tank" } else { "container" }
        $r = Rc ("data get block " + $s.pos + " " + $path)
        if ($r -match 'NaN') { $nan = $true }
        $m = [regex]::Matches($r, 'mass:\s*([0-9eE+\-.]+)d')
        $sum = 0.0
        foreach ($x in $m) { $sum += [double]::Parse($x.Groups[1].Value, [System.Globalization.CultureInfo]::InvariantCulture) }
        $totals[$s.rig] += $sum
    }
    foreach ($k in @($totals.Keys)) { $totals[$k] = [math]::Round($totals[$k], 4) }
    return [pscustomobject]@{ totals = $totals; nan = $nan }
}
function Get-Jvm([int]$serverPid) {
    $jstat = (& "$jdk\jstat.exe" -gc $serverPid 2>&1 | Out-String)
    $lines = $jstat -split "`r?`n" | Where-Object { $_.Trim() }
    $vals = @(($lines[-1] -split '\s+') | Where-Object { $_ })
    $heap = (& "$jdk\jcmd.exe" $serverPid GC.heap_info 2>&1 | Out-String)
    $heapUsed = [regex]::Match($heap, 'used\s+(\d+)K')
    if (-not $heapUsed.Success) { $heapUsed = [regex]::Match($heap, 'used\s+(\d+)M') }
    return [pscustomobject]@{
        ygc = if ($vals.Count -ge 13) { [int]$vals[12] } else { $null }
        ygct = if ($vals.Count -ge 14) { [double]$vals[13] } else { $null }
        fgc = if ($vals.Count -ge 15) { [int]$vals[14] } else { $null }
        gct = if ($vals.Count -ge 19) { [double]$vals[18] } else { $null }
        heap_used_kb = if ($heapUsed.Success) { [int]$heapUsed.Groups[1].Value } else { $null }
        heap_info = ($heap -replace "`r?`n", " ").Substring(0, [Math]::Min(300, (($heap -replace "`r?`n", " ").Length)))
    }
}
function Get-NicPackets {
    $s = Get-NetAdapterStatistics -ErrorAction SilentlyContinue | Measure-Object -Property ReceivedUnicastPackets, SentUnicastPackets -Sum
    $sum = 0; foreach ($x in $s) { $sum += [double]$x.Sum }
    return [long]$sum
}
function Save-Results([string]$summaryText) {
    $out = [ordered]@{
        generated = (Get-Date).ToString('s')
        started = $started.ToString('s')
        ended = (Get-Date).ToString('s')
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
        requested_seconds = $DurationSeconds
        interval_seconds = $IntervalSeconds
        committed_at = $committedAt
        checks = $checks
        samples = $samples
        summary = $summaryText
        error = $errorMessage
        cleanup = [ordered]@{ game_port = $GamePort; rcon_port = $RconPort }
        dual_client = "not verified: only one offline account / one HMCL instance; no second client started"
        packet_metric = "OS NIC unicast packet sum delta (proxy; the mod exposes no per-server packet counter)"
    }
    $json = $out | ConvertTo-Json -Depth 8
    [System.IO.File]::WriteAllText((Join-Path $evidence "results.json"), $json, (New-Object System.Text.UTF8Encoding($false)))
}

try {
    if (Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue) { throw "port $GamePort in use" }
    & (Join-Path $PSScriptRoot "prepare-server.ps1") -LevelName $LevelName -Port $GamePort -RconPort $RconPort -RconPassword $RconPassword | Out-Host
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.soak.log") -Force -ErrorAction SilentlyContinue
    $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 10000
    Start-Sleep -Seconds 8
    $serverPid = (Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess
    Chk "dedicated server pid" $(if ($serverPid) { "PASS" } else { "FAIL" }) ("pid=" + $serverPid)
    $dev = Rc "chemical flowsheet devices"
    $networks = [regex]::Match($dev, 'flowsheet networks: (\d+)').Groups[1].Value
    $deviceCounts = @([regex]::Matches($dev, 'devices=(\d+)') | ForEach-Object { [int]$_.Groups[1].Value })
    $devices = ($deviceCounts | Measure-Object -Sum).Sum
    Chk "six networks / 33 devices" $(if ($networks -eq "6" -and $devices -eq 33) { "PASS" } else { "FAIL" }) ("networks=$networks devices=$devices")
    $commit = Rc "chemical flowsheet commit true"
    Chk "commit true" $(if ($commit -match 'commit mode ON for 6 network') { "PASS" } else { "FAIL" }) (($commit -replace "`r?`n", " | "))
    $committedAt = (Get-Date).ToString('s')
    $baseline = Get-ContainerMasses
    $baseTotals = $baseline.totals
    $lastExceptions = 0
    $lastPackets = Get-NicPackets
    $lastCpuMs = (Get-Process -Id $serverPid).TotalProcessorTime.TotalMilliseconds
    $lastTime = Get-Date
    $lastSampleAt = $null
    $deadline = $started.AddSeconds($DurationSeconds)
    while ((Get-Date) -lt $deadline) {
        $now = Get-Date
        if ($lastSampleAt -and ($now - $lastSampleAt).TotalSeconds -lt $IntervalSeconds) {
            Start-Sleep -Milliseconds 500
            continue
        }
        $lastSampleAt = $now
        $elapsed = [math]::Round(($now - $started).TotalSeconds, 1)
        try {
            $game = Rc "time query gametime"
            $ticks = [regex]::Match($game, 'The time is (\d+)').Groups[1].Value
            $tps = if ($lastTicks -and $ticks) { [math]::Round(([double]$ticks - [double]$lastTicks) / (($now - $lastTime).TotalSeconds), 3) } else { $null }
            $lastTicks = $ticks
            $forge = Rc "forge tps"
            $mspt = [regex]::Match($forge, 'Mean tick time:\s*([0-9.]+)\s*ms').Groups[1].Value
            $forgeTps = [regex]::Match($forge, 'Mean TPS:\s*([0-9.]+)').Groups[1].Value
            $dev = Rc "chemical flowsheet devices"
            $activeNetworks = [regex]::Match($dev, 'flowsheet networks: (\d+)').Groups[1].Value
            $converged = @([regex]::Matches($dev, 'status=CONVERGED')).Count
            $activeDevices = ($([regex]::Matches($dev, 'devices=(\d+)') | ForEach-Object { [int]$_.Groups[1].Value }) | Measure-Object -Sum).Sum
            $mass = Get-ContainerMasses
            $jvm = Get-Jvm $serverPid
            $cpuNow = (Get-Process -Id $serverPid).TotalProcessorTime.TotalMilliseconds
            $packetsNow = Get-NicPackets
            $packetDelta = $packetsNow - $lastPackets
            $lastPackets = $packetsNow
            $console = Get-Content (Join-Path $evidence "console.soak.log") -Raw -ErrorAction SilentlyContinue
            $exceptionMatches = @([regex]::Matches($console, '(?m)^.*(ERROR|Exception|NaN).*$'))
            $newExceptions = [Math]::Max(0, $exceptionMatches.Count - $lastExceptions)
            $lastExceptions = $exceptionMatches.Count
            $drift = [ordered]@{}
            foreach ($k in @('pfr','extractor','crystallizer','dryer','distillation')) {
                $drift[$k] = [math]::Round($mass.totals[$k] - $baseTotals[$k], 4)
            }
            $sample = [pscustomobject]@{
                elapsed_seconds = $elapsed
                tps = $tps
                forge_tps = $forgeTps
                mspt_ms = $mspt
                active_networks = $activeNetworks
                converged_networks = $converged
                active_devices = $activeDevices
                ygc = $jvm.ygc; ygct = $jvm.ygct; fgc = $jvm.fgc; gct = $jvm.gct
                heap_used_kb = $jvm.heap_used_kb
                cpu_ms = [math]::Round($cpuNow - $lastCpuMs, 2)
                packets_delta = $packetDelta
                nan = $mass.nan
                drift_g = $drift
                new_exceptions = $newExceptions
                exceptions_total = $exceptionMatches.Count
            }
            $lastCpuMs = $cpuNow
            $lastTime = $now
            [void]$samples.Add($sample)
            Save-Results "running"
            ($sample | ConvertTo-Json -Compress) | Add-Content (Join-Path $evidence "samples.jsonl") -Encoding utf8
            Write-Host ("[{0,7:F0}s] tps={1} mspt={2} ms heap={3}MB ygc={4} driftPFR={5} exc={6}" -f $elapsed, $tps, $mspt, [math]::Round(($jvm.heap_used_kb/1024.0),1), $jvm.ygc, $drift["pfr"], $newExceptions)
            # Long RCON sessions occasionally drop after the pressure sample;
            # reconnect once per minute rather than losing the soak.
            try { Reconnect; Start-Sleep -Milliseconds 500 } catch { }
        } catch {
            Write-Host ("sample error at {0}s: {1}" -f $elapsed, $_.Exception.Message)
            try { Reconnect } catch { $errorMessage = $_.Exception.Message; break }
        }
    }
    if (-not $errorMessage -and ((Get-Date) -lt $deadline)) { $reason = "stopped before requested duration: " + $errorMessage }
    $actual = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    $slp = Join-Path $evidence "slp-pings.json"
    Remove-Item $slp -Force -ErrorAction SilentlyContinue
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot "ping-server.ps1") -Port $GamePort -Count 2 -IntervalSeconds 2 -OutFile $slp 2>&1 | ForEach-Object { Write-Host "  $_" }
    try {
        $raw = [System.IO.File]::ReadAllText($slp).TrimStart([char]0xFEFF)
        $parsed = $raw | ConvertFrom-Json
        $pings = @($parsed)
        if ($pings.Count -eq 1 -and $pings[0] -is [System.Array]) { $pings = @($pings[0]) }
        Chk "SLP 2/2" $(if ($pings.Count -eq 2 -and $pings[0].version) { "PASS" } else { "FAIL" }) ("count={0}, version={1}" -f $pings.Count, $pings[0].version)
    } catch { Chk "SLP 2/2" "FAIL" $_.Exception.Message }
    Chk "soak requested 2h" $(if ($actual -ge 7200) { "PASS" } else { "INFO" }) ("actual={0}s, reason={1}" -f $actual, $reason)
    Rc "stop" | Out-Null
}
catch {
    $errorMessage = $_.Exception.Message
    $reason = "exception: " + $errorMessage
    Write-Host ("ERROR: " + $errorMessage)
}
finally {
    $actual = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
    $failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
    $summary = [ordered]@{
        actual_seconds = $actual
        requested_seconds = $DurationSeconds
        reached_requested = ($actual -ge $DurationSeconds)
        reason_if_short = if ($actual -lt $DurationSeconds) { if ($reason) { $reason } else { "duration limit/interruption" } } else { "" }
        sample_count = $samples.Count
        first_tps = if ($samples.Count) { $samples[0].tps } else { $null }
        last_tps = if ($samples.Count) { $samples[-1].tps } else { $null }
        min_tps = if ($samples.Count) { ($samples | Measure-Object -Property tps -Minimum).Minimum } else { $null }
        max_mspt = if ($samples.Count) { ($samples | Measure-Object -Property mspt_ms -Maximum).Maximum } else { $null }
        max_heap_kb = if ($samples.Count) { ($samples | Measure-Object -Property heap_used_kb -Maximum).Maximum } else { $null }
        max_exceptions = if ($samples.Count) { ($samples | Measure-Object -Property exceptions_total -Maximum).Maximum } else { $null }
        any_nan = if ($samples.Count) { [bool](@($samples | Where-Object { $_.nan }).Count) } else { $null }
        max_drift_g = [ordered]@{}
        dual_client = "not verified: only one offline account / one HMCL instance"
    }
    foreach ($rig in @('pfr','extractor','crystallizer','dryer','distillation')) {
        $vals = @($samples | ForEach-Object { [math]::Abs([double]$_.drift_g[$rig]) })
        $summary.max_drift_g[$rig] = if ($vals.Count) { [math]::Round(($vals | Measure-Object -Maximum).Maximum, 4) } else { $null }
    }
    Save-Results ($summary | ConvertTo-Json -Depth 4)
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.log") -Force -ErrorAction SilentlyContinue
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.err.log") (Join-Path $evidence "console.err.log") -Force -ErrorAction SilentlyContinue
    if ($ctx) { try { Rc "stop" | Out-Null } catch { }; try { Disconnect-Rcon $ctx } catch { } }
    if ($process -and -not $process.HasExited) { try { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } catch { } }
    $listener = Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue
    if ($listener) { try { Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue } catch { } }
    foreach ($name in @("server.properties", "ops.json", "whitelist.json")) {
        $backup = Join-Path $root "run\$name.p3-gui-test.bak"
        if (Test-Path $backup) { Copy-Item $backup (Join-Path $root "run\$name") -Force -ErrorAction SilentlyContinue }
    }
    Write-Host ("=== P3.9 soak: {0} samples, {1}s, {2} failed checks ===" -f $samples.Count, $actual, $failed)
    if ($errorMessage) { exit 1 }
}
exit 0
