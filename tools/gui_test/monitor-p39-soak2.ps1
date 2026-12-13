param(
    [int]$DurationSeconds = 7200,
    [int]$IntervalSeconds = 60,
    [int]$RconPort = 25584,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\p39\soak2"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
. (Join-Path $PSScriptRoot "rcon.ps1")
$started = Get-Date
$samples = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList
function Chk([string]$n, [string]$s, [string]$d) {
    [void]$checks.Add([pscustomobject]@{ check = $n; status = $s; detail = $d })
    Write-Host ("[{0,-6}] {1} :: {2}" -f $s, $n, $d)
}
function Rc([string]$c) {
    $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 10000
    try { return Send-RconCommand $ctx $c } finally { try { Disconnect-Rcon $ctx } catch { } }
}
$pid0 = (Get-NetTCPConnection -LocalPort 25574 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess
Chk "server listening" $(if ($pid0) { "PASS" } else { "FAIL" }) ("pid=" + $pid0)
$dev = Rc "chemical flowsheet devices"
$networks = [regex]::Match($dev, 'flowsheet networks: (\d+)').Groups[1].Value
$deviceCounts = @([regex]::Matches($dev, 'devices=(\d+)') | ForEach-Object { [int]$_.Groups[1].Value })
$devices = ($deviceCounts | Measure-Object -Sum).Sum
Chk "6 networks / 33 devices" $(if ($networks -eq "6" -and $devices -eq 33) { "PASS" } else { "FAIL" }) ("networks=$networks devices=$devices")
$commit = Rc "chemical flowsheet commit true"
Chk "commit true" $(if ($commit -match 'commit mode ON for 6 network') { "PASS" } else { "FAIL" }) (($commit -replace "`r?`n", " | "))
$lastTicks = $null; $lastTime = Get-Date; $lastPackets = $null; $lastCpuMs = $null
$deadline = $started.AddSeconds($DurationSeconds)
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds $IntervalSeconds
    if (-not (Get-Process -Id $pid0 -ErrorAction SilentlyContinue)) { Chk "server alive" "FAIL" "process exited"; break }
    try {
        $game = Rc "time query gametime"
        $ticks = [regex]::Match($game, 'The time is (\d+)').Groups[1].Value
        $forge = Rc "forge tps"
        $mspt = [regex]::Match($forge, 'Mean tick time:\s*([0-9.]+)\s*ms').Groups[1].Value
        $forgeTps = [regex]::Match($forge, 'Mean TPS:\s*([0-9.]+)').Groups[1].Value
        $dev = Rc "chemical flowsheet devices"
        $now = Get-Date
        $tps = if ($lastTicks -and $ticks) { [math]::Round(([double]$ticks - [double]$lastTicks) / (($now - $lastTime).TotalSeconds), 3) } else { $null }
        $lastTicks = $ticks; $lastTime = $now
        $proc = Get-Process -Id $pid0 -ErrorAction SilentlyContinue
        $heap = [math]::Round($proc.WorkingSet64 / 1024.0, 1)
        $cpuMs = [math]::Round($proc.TotalProcessorTime.TotalMilliseconds, 1)
        $nan = ($dev -match 'NaN')
        [void]$samples.Add([pscustomobject]@{
            elapsed_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
            tps = $tps; forge_tps = $forgeTps; mspt_ms = $mspt; heap_mb = $heap
            cpu_ms = $cpuMs; nan = $nan
            networks = $networks; devices = $devices
            converged = ([regex]::Matches($dev, 'status=CONVERGED')).Count
        })
        Write-Host ("[{0,6:F0}s] tps={1} mspt={2} heap={3}MB converged={4}" -f ((Get-Date)-$started).TotalSeconds, $tps, $mspt, $heap, ([regex]::Matches($dev,'status=CONVERGED')).Count)
        [System.IO.File]::WriteAllText((Join-Path $evidence "samples.jsonl"), (($samples | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n"), (New-Object System.Text.UTF8Encoding($false)))
    } catch {
        Write-Host ("sample error: " + $_.Exception.Message)
        Start-Sleep -Seconds 5
    }
}
$actual = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
Chk "duration >= 7200" $(if ($actual -ge 7200) { "PASS" } else { "FAIL" }) ("actual=" + $actual)
Chk "NaN free" $(if (($samples | Where-Object { $_.nan }).Count -eq 0) { "PASS" } else { "FAIL" }) "samples=$($samples.Count)"
try { Rc "stop" | Out-Null } catch { }
$out = [ordered]@{
    started = $started.ToString('s'); ended = (Get-Date).ToString('s'); duration_seconds = $actual
    requested = $DurationSeconds; networks = $networks; devices = $devices
    samples = $samples; checks = $checks; evidence = $evidence
}
[System.IO.File]::WriteAllText((Join-Path $evidence "results.json"), ($out | ConvertTo-Json -Depth 8), (New-Object System.Text.UTF8Encoding($false)))
