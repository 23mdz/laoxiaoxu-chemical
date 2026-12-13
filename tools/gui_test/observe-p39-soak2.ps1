param(
    [int]$DurationSeconds = 7200,
    [int]$IntervalSeconds = 600,
    [int]$RconPort = 25584,
    [int]$GamePort = 25574,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\p39\soak2"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
$jdk = "F:\mod\tools\jdk17\bin"
. "F:\mod\Chemical\tools\gui_test\rcon.ps1"
$started = Get-Date
$deadline = $started.AddSeconds($DurationSeconds)
$samples = New-Object System.Collections.ArrayList
$script:lastPackets = $null
function OneSample {
    $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 10000
    try {
        $dev = Send-RconCommand $ctx "chemical flowsheet devices"
        $forge = Send-RconCommand $ctx "forge tps"
        $game = Send-RconCommand $ctx "time query gametime"
        $extract = Send-RconCommand $ctx "data get block 29 201 4 container"
        $now = Get-Date
        $pid0 = (Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess
        $proc = if ($pid0) { Get-Process -Id $pid0 -ErrorAction SilentlyContinue } else { $null }
        $jstat = if ($pid0) { (& "$jdk\jstat.exe" -gc $pid0 2>&1 | Out-String) } else { "" }
        $lines = $jstat -split "`r?`n" | Where-Object { $_.Trim() }
        $vals = if ($lines.Count) { @(($lines[-1] -split '\s+') | Where-Object { $_ }) } else { @() }
        $nic = (Get-NetAdapterStatistics -ErrorAction SilentlyContinue | Measure-Object -Property ReceivedUnicastPackets, SentUnicastPackets -Sum)
        $packets = 0; foreach ($x in $nic) { $packets += [double]$x.Sum }
        $delta = if ($null -ne $script:lastPackets) { [long]$packets - [long]$script:lastPackets } else { $null }
        $script:lastPackets = $packets
        $ticks = [regex]::Match($game, 'The time is (\d+)').Groups[1].Value
        $tps = if ($script:lastTicks -and $ticks) { [math]::Round(([double]$ticks - [double]$script:lastTicks) / (($now - $script:lastTime).TotalSeconds), 3) } else { $null }
        $script:lastTicks = $ticks; $script:lastTime = $now
        return [pscustomobject]@{
            time = $now.ToString('s')
            elapsed_seconds = [math]::Round(($now - $started).TotalSeconds, 1)
            tps = $tps
            forge_tps = [regex]::Match($forge, 'Mean TPS:\s*([0-9.]+)').Groups[1].Value
            mspt_ms = [regex]::Match($forge, 'Mean tick time:\s*([0-9.]+)\s*ms').Groups[1].Value
            converged = ([regex]::Matches($dev, 'status=CONVERGED')).Count
            networks = [regex]::Match($dev, 'flowsheet networks: (\d+)').Groups[1].Value
            nan = ($dev -match 'NaN')
            heap_used_kb = if ($vals.Count -ge 8) { [int]$vals[2] + [int]$vals[3] + [int]$vals[5] + [int]$vals[7] } else { $null }
            extract_mass_g = if ($extract -match 'mass:\s*([0-9eE+\-.]+)d') { [math]::Round([double]::Parse($Matches[1], [System.Globalization.CultureInfo]::InvariantCulture), 4) } else { $null }
            ygc = if ($vals.Count -ge 13) { [int]$vals[12] } else { $null }
            ygct = if ($vals.Count -ge 14) { [double]$vals[13] } else { $null }
            fgc = if ($vals.Count -ge 15) { [int]$vals[14] } else { $null }
            gct = if ($vals.Count -ge 19) { [double]$vals[18] } else { $null }
            cpu_ms = if ($proc) { [math]::Round($proc.TotalProcessorTime.TotalMilliseconds, 1) } else { $null }
            packets_delta = $delta
        }
    } finally { try { Disconnect-Rcon $ctx } catch { } }
}
$script:lastTicks = $null; $script:lastTime = Get-Date
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds $IntervalSeconds
    try {
        $s = OneSample
        [void]$samples.Add($s)
        [System.IO.File]::WriteAllText((Join-Path $evidence "observer.jsonl"), (($samples | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n"), (New-Object System.Text.UTF8Encoding($false)))
        Write-Host ("[{0,6:F0}s] tps={1} mspt={2} converged={3} heap={4}KB ygc={5} pkt={6}" -f $s.elapsed_seconds, $s.tps, $s.mspt_ms, $s.converged, $s.heap_used_kb, $s.ygc, $s.packets_delta)
    } catch { Write-Host ("observer error: " + $_.Exception.Message) }
}
[ordered]@{ started = $started.ToString('s'); ended = (Get-Date).ToString('s'); duration_seconds = [math]::Round(((Get-Date)-$started).TotalSeconds,1); samples = $samples } | ConvertTo-Json -Depth 8 | Set-Content (Join-Path $evidence "observer-results.json") -Encoding utf8
