param(
    [int]$DurationSeconds = 6900,
    [int]$IntervalSeconds = 60,
    [int]$GamePort = 25576,
    [int]$RconPort = 25586,
    [string]$RconPassword = "p3guittest"
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
. (Join-Path $PSScriptRoot "rcon.ps1")
$evidence = Join-Path $PSScriptRoot "evidence\p76\clean-soak\takeover"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
$jdk = "F:\mod\tools\jdk17\bin"
$started = Get-Date
$deadline = $started.AddSeconds($DurationSeconds)
$samples = New-Object System.Collections.ArrayList
$lastPackets = $null
$lastTicks = $null
$lastTime = Get-Date
$pid0 = (Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds $IntervalSeconds
    try {
        $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 10000
        try {
            $dev = Send-RconCommand $ctx "chemical flowsheet devices"
            $forge = Send-RconCommand $ctx "forge tps"
            $game = Send-RconCommand $ctx "time query gametime"
            $extract = Send-RconCommand $ctx "data get block 29 201 4 container"
        } finally { try { Disconnect-Rcon $ctx } catch { } }
        $now = Get-Date
        $proc = Get-Process -Id $pid0 -ErrorAction SilentlyContinue
        $jstat = if ($pid0) { (& "$jdk\jstat.exe" -gc $pid0 2>&1 | Out-String) } else { "" }
        $lines = $jstat -split "`r?`n" | Where-Object { $_.Trim() }
        $vals = if ($lines.Count) { @(($lines[-1] -split '\s+') | Where-Object { $_ }) } else { @() }
        $nic = (Get-NetAdapterStatistics -ErrorAction SilentlyContinue | Measure-Object -Property ReceivedUnicastPackets, SentUnicastPackets -Sum)
        $packets = 0; foreach ($x in $nic) { $packets += [double]$x.Sum }
        $delta = if ($null -ne $lastPackets) { [long]$packets - [long]$lastPackets } else { $null }
        $lastPackets = $packets
        $ticks = [regex]::Match($game, 'The time is (\d+)').Groups[1].Value
        $tps = if ($lastTicks -and $ticks) { [math]::Round(([double]$ticks - [double]$lastTicks) / (($now - $lastTime).TotalSeconds), 3) } else { $null }
        $lastTicks = $ticks; $lastTime = $now
        $mass = if ($extract -match 'mass:\s*([0-9eE+\-.]+)d') { [math]::Round([double]::Parse($Matches[1], [System.Globalization.CultureInfo]::InvariantCulture), 4) } else { $null }
        $solute = if ($dev -match 'extractor [^\]]*solute=([a-z0-9_:]+)') { $Matches[1] } else { "" }
        $sample = [pscustomobject]@{
            elapsed_seconds = [math]::Round(($now - $started).TotalSeconds, 1)
            tps = $tps
            forge_tps = [regex]::Match($forge, 'Mean TPS:\s*([0-9.]+)').Groups[1].Value
            mspt_ms = [regex]::Match($forge, 'Mean tick time:\s*([0-9.]+)\s*ms').Groups[1].Value
            converged = ([regex]::Matches($dev, 'status=CONVERGED')).Count
            networks = [regex]::Match($dev, 'flowsheet networks: (\d+)').Groups[1].Value
            extractor_solute = $solute
            extract_mass_g = $mass
            nan = ($dev -match 'NaN')
            heap_used_kb = if ($vals.Count -ge 8) { [int]$vals[2] + [int]$vals[3] + [int]$vals[5] + [int]$vals[7] } else { $null }
            ygc = if ($vals.Count -ge 13) { [int]$vals[12] } else { $null }
            ygct = if ($vals.Count -ge 14) { [double]$vals[13] } else { $null }
            fgc = if ($vals.Count -ge 15) { [int]$vals[14] } else { $null }
            gct = if ($vals.Count -ge 19) { [double]$vals[18] } else { $null }
            cpu_ms = if ($proc) { [math]::Round($proc.TotalProcessorTime.TotalMilliseconds, 1) } else { $null }
            packets_delta = $delta
        }
        [void]$samples.Add($sample)
        [System.IO.File]::WriteAllText((Join-Path $evidence "samples.jsonl"), (($samples | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n"), (New-Object System.Text.UTF8Encoding($false)))
    } catch {
        # keep monitoring unless the server disappears
        if (-not (Get-Process -Id $pid0 -ErrorAction SilentlyContinue)) { break }
    }
}
$duration = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
$out = [ordered]@{
    started = $started.ToString('s'); ended = (Get-Date).ToString('s'); duration_seconds = $duration
    requested = $DurationSeconds; networks = 6; devices = 33; samples = $samples
}
[System.IO.File]::WriteAllText((Join-Path $evidence "results.json"), ($out | ConvertTo-Json -Depth 8), (New-Object System.Text.UTF8Encoding($false)))
