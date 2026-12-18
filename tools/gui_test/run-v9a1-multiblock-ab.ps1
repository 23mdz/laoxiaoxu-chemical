# run-v9a1-multiblock-ab.ps1 - V9-a.1 basline vs 3-formed-reactor A/B run.
#
# One dedicated-server session, one world, one structure layout:
#   phase "baseline": 3 large_reactor shells + 3 IDLE controllers (no scans),
#   phase "formed":   the same 3 controllers assembled (periodic structure
#                      validation every 20 ticks),
# both phases sample `forge tps` (MSPT/Mean TPS), `time query gametime`
# (tick delta) and the controller states every IntervalSeconds for the same
# DurationSeconds. Evidence: tools/gui_test/evidence/v9a1-perf/ab-*.
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-v9a1-multiblock-ab.ps1
param(
    [int]$PhaseSeconds = 120,
    [int]$IntervalSeconds = 10,
    [string]$LevelName = "v9a1_multiblock_ab",
    [int]$GamePort = 25593,
    [int]$RconPort = 25594,
    [string]$RconPassword = "v9a1ab"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\v9a1-perf"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
. (Join-Path $PSScriptRoot "rcon.ps1")

$run = Join-Path $root "run"
$propsPath = Join-Path $run "server.properties"
$backupPath = "$propsPath.v9a1-ab.bak"
$ctx = $null
$process = $null
$bases = @(@(0, 100, 0), @(0, 100, 32), @(0, 100, 64))

function Write-Text([string]$path, [string]$text)
{
    [System.IO.File]::WriteAllText($path, $text, (New-Object System.Text.UTF8Encoding($false)))
}

function Rc([string]$command, [int]$timeout = 30000)
{
    return (Send-RconCommand $script:ctx $command $timeout) -join "`n"
}

function Stats($values)
{
    $list = @($values | Where-Object { $null -ne $_ } | ForEach-Object { [double]$_ } | Sort-Object)
    if ($list.Count -eq 0) { return [pscustomobject]@{ count = 0; mean = $null; p95 = $null; max = $null; min = $null } }
    $sum = 0.0
    foreach ($v in $list) { $sum += $v }
    $p95Index = [Math]::Min($list.Count - 1, [Math]::Max(0, [Math]::Ceiling(0.95 * $list.Count) - 1))
    return [pscustomobject]@{
        count = $list.Count
        mean = [Math]::Round($sum / $list.Count, 4)
        p95 = [Math]::Round($list[$p95Index], 4)
        max = [Math]::Round($list[$list.Count - 1], 4)
        min = [Math]::Round($list[0], 4)
    }
}

function Read-Sample {
    $now = Get-Date
    $forge = Rc "forge tps" 20000
    $line = ($forge -split "`n" | Where-Object { $_ -match 'overworld' } | Select-Object -First 1)
    if (-not $line) { $line = ($forge -split "`n" | Where-Object { $_ -match 'Mean tick time' } | Select-Object -First 1) }
    $m = [regex]::Match([string]$line, 'Mean tick time:\s*([0-9.]+)\s*ms.*?Mean TPS:\s*([0-9.]+)')
    $mspt = if ($m.Success) { [double]$m.Groups[1].Value } else { $null }
    $forgeTps = if ($m.Success) { [double]$m.Groups[2].Value } else { $null }
    $gameReply = Rc "time query gametime" 20000
    $gm = [regex]::Match($gameReply, 'time is (\d+)')
    $gameTime = if ($gm.Success) { [long]$gm.Groups[1].Value } else { $null }
    $formedNow = 0
    $idleNow = 0
    foreach ($base in $bases)
    {
        $status = Rc ("chemical multiblock status {0} {1} {2}" -f $base[0], $base[1], $base[2]) 20000
        if ($status -match 'state: formed') { $formedNow++ }
        if ($status -match 'state: idle') { $idleNow++ }
    }
    return [pscustomobject]@{
        sampled_at = $now
        mspt_ms = $mspt
        forge_tps = $forgeTps
        game_time = $gameTime
        formed_reactors = $formedNow
        idle_controllers = $idleNow
    }
}

function Sample-Phase([string]$phase, [int]$seconds)
{
    $samples = New-Object System.Collections.ArrayList
    $started = Get-Date
    $previousTime = $null
    $previousGame = $null
    $deadline = $started.AddSeconds($seconds)
    while ((Get-Date) -lt $deadline)
    {
        Start-Sleep -Seconds $IntervalSeconds
        $sample = Read-Sample
        $now = $sample.sampled_at
        $elapsed = ($now - $started).TotalSeconds
        $deltaTicks = $null
        $gameTps = $null
        $gameTpsRaw = $null
        if ($null -ne $previousGame -and $null -ne $sample.game_time -and $previousTime)
        {
            $deltaTicks = $sample.game_time - $previousGame
            $dt = ($now - $previousTime).TotalSeconds
            if ($dt -gt 0)
            {
                $gameTpsRaw = [Math]::Round($deltaTicks / $dt, 4)
                $gameTps = [Math]::Min(20.0, $gameTpsRaw)
            }
        }
        [void]$samples.Add([pscustomobject]@{
            phase = $phase
            elapsed_seconds = [Math]::Round($elapsed, 1)
            mspt_ms = $sample.mspt_ms
            forge_tps = $sample.forge_tps
            game_time = $sample.game_time
            delta_ticks = $deltaTicks
            game_ticks_per_second = $gameTps
            game_ticks_per_second_raw = $gameTpsRaw
            formed_reactors = $sample.formed_reactors
            idle_controllers = $sample.idle_controllers
        })
        Write-Host ("[{0} {1,6:F0}s] mspt={2} forge_tps={3} game_tps={4} delta_ticks={5} formed={6} idle={7}" -f `
            $phase, $elapsed, $sample.mspt_ms, $sample.forge_tps, $gameTps, $deltaTicks, $sample.formed_reactors, $sample.idle_controllers)
        $previousTime = $now
        $previousGame = $sample.game_time
    }
    return $samples
}

function Phase-Summary($rows)
{
    $mspt = Stats ($rows | ForEach-Object { $_.mspt_ms })
    $forge = Stats ($rows | ForEach-Object { $_.forge_tps })
    $game = Stats ($rows | ForEach-Object { $_.game_ticks_per_second })
    $deltas = @($rows | Where-Object { $null -ne $_.delta_ticks } | ForEach-Object { [long]$_.delta_ticks })
    $minDelta = $null
    $maxDelta = $null
    if ($deltas.Count -gt 0)
    {
        $minDelta = ($deltas | Measure-Object -Minimum).Minimum
        $maxDelta = ($deltas | Measure-Object -Maximum).Maximum
    }
    return [ordered]@{
        duration_seconds = $PhaseSeconds
        samples = $rows.Count
        mspt_ms = $mspt
        forge_tps = $forge
        game_tps = $game
        delta_ticks = [ordered]@{
            count = $deltas.Count
            min = $minDelta
            max = $maxDelta
            distinct = @($deltas | Sort-Object -Unique)
        }
        formed_reactors_every_sample = (@($rows | Where-Object { $_.formed_reactors -ne 3 }).Count -eq 0)
        idle_controllers_every_sample = (@($rows | Where-Object { $_.idle_controllers -ne 3 }).Count -eq 0)
    }
}

$allSamples = New-Object System.Collections.ArrayList
$results = [ordered]@{}

try
{
    if (Test-Path $propsPath)
    {
        if (-not (Test-Path $backupPath)) { Copy-Item $propsPath $backupPath -Force }
    }
    $world = Join-Path $run $LevelName
    if (Test-Path $world) { Remove-Item -Recurse -Force $world }
    New-Item -ItemType Directory -Force -Path $run | Out-Null
    $properties = @(
        "allow-flight=true",
        "difficulty=peaceful",
        "enable-command-block=true",
        "enable-rcon=true",
        "enforce-whitelist=false",
        "force-gamemode=true",
        "gamemode=creative",
        "generate-structures=false",
        "level-name=$LevelName",
        "level-seed=4242",
        "level-type=minecraft\:normal",
        "max-tick-time=120000",
        "online-mode=false",
        "op-permission-level=4",
        "pause-when-empty-seconds=0",
        "pvp=false",
        "rcon.password=$RconPassword",
        "rcon.port=$RconPort",
        "server-ip=",
        "server-port=$GamePort",
        "simulation-distance=6",
        "spawn-animals=false",
        "spawn-monsters=false",
        "spawn-npcs=false",
        "spawn-protection=0",
        "sync-chunk-writes=true",
        "view-distance=6",
        "white-list=false"
    )
    Write-Text $propsPath (($properties -join "`r`n") + "`r`n")
    if (-not (Test-Path (Join-Path $run "eula.txt"))) { Write-Text (Join-Path $run "eula.txt") "eula=true`r`n" }

    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword `
        -RconPort $RconPort -Port $GamePort -TimeoutSeconds 300
    $script:ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 10000
    Write-Host "server ready"

    # Build the three reactor shells + IDLE controllers once (same world for both phases).
    $pattern = Get-Content (Join-Path $root "src\main\resources\data\chemical\multiblocks\large_reactor.json") -Raw | ConvertFrom-Json
    $min = $pattern.bounds.min
    $cells = @{}
    foreach ($layer in $pattern.layers)
    {
        $ly = [int]$layer.y
        for ($r = 0; $r -lt $layer.rows.Count; $r++)
        {
            $row = [string]$layer.rows[$r]
            $lz = [int]$min[2] + $r
            for ($c = 0; $c -lt $row.Length; $c++)
            {
                $lx = [int]$min[0] + $c
                $cells["$lx,$ly,$lz"] = $row.Substring($c, 1)
            }
        }
    }
    Rc "forceload add -16 -16 16 80" | Out-Null
    Start-Sleep -Seconds 2
    foreach ($base in $bases)
    {
        $bx = [int]$base[0]; $by = [int]$base[1]; $bz = [int]$base[2]
        foreach ($key in $cells.Keys)
        {
            $parts = $key.Split(',')
            $lx = [int]$parts[0]; $ly = [int]$parts[1]; $lz = [int]$parts[2]
            $wx = $bx - $lx; $wy = $by + $ly; $wz = $bz - $lz
            $symbol = $cells[$key]
            if ($symbol -eq 'S') { $block = 'minecraft:iron_block' }
            elseif ($symbol -eq 'G') { $block = 'minecraft:glass' }
            elseif ($symbol -eq 'C') { $block = 'chemical:multiblock_controller[facing=north,formed=false]' }
            else { $block = 'minecraft:air' }
            Rc "setblock $wx $wy $wz $block" 10000 | Out-Null
        }
        Rc "setblock $bx $by $($bz - 1) minecraft:air" 10000 | Out-Null
    }
    Start-Sleep -Seconds 5
    $results["baseline_status"] = (Rc "chemical multiblock status 0 100 0" 30000)

    # ---- phase A: controllers IDLE (no periodic scans) ----
    $baseline = Sample-Phase "baseline" $PhaseSeconds
    foreach ($s in $baseline) { [void]$allSamples.Add($s) }

    # ---- assemble the same three structures ----
    $formed = 0
    foreach ($base in $bases)
    {
        $reply = Rc ("chemical multiblock assemble {0} {1} {2}" -f $base[0], $base[1], $base[2]) 30000
        if ($reply -match 'state: formed') { $formed++ }
        else { Write-Host ("assembly failed at {0} {1} {2}: {3}" -f $base[0], $base[1], $base[2], $reply) }
    }
    Write-Host ("formed {0}/{1} reactors" -f $formed, $bases.Count)
    Start-Sleep -Seconds 5
    $results["formed_for_phase_b"] = $formed

    # ---- phase B: the same three controllers FORMED (periodic validation) ----
    $withFormed = Sample-Phase "formed" $PhaseSeconds
    foreach ($s in $withFormed) { [void]$allSamples.Add($s) }

    $summaryBaseline = Phase-Summary $baseline
    $summaryFormed = Phase-Summary $withFormed
    $results["baseline_idle"] = $summaryBaseline
    $results["formed_three"] = $summaryFormed
    $results["comparison"] = [ordered]@{
        mspt_mean_delta_ms = [Math]::Round($summaryFormed.mspt_ms.mean - $summaryBaseline.mspt_ms.mean, 4)
        mspt_p95_delta_ms = [Math]::Round($summaryFormed.mspt_ms.p95 - $summaryBaseline.mspt_ms.p95, 4)
        mspt_max_delta_ms = [Math]::Round($summaryFormed.mspt_ms.max - $summaryBaseline.mspt_ms.max, 4)
        forge_tps_baseline = $summaryBaseline.forge_tps.mean
        forge_tps_formed = $summaryFormed.forge_tps.mean
        mspt_p95_le_1ms_both_phases = ($summaryBaseline.mspt_ms.p95 -le 1.0 -and $summaryFormed.mspt_ms.p95 -le 1.0)
    }
    $results["phase_seconds"] = $PhaseSeconds
    $results["interval_seconds"] = $IntervalSeconds
    $results["reactors"] = $bases.Count
    $results["completed_at"] = (Get-Date).ToString("o")

    $json = ($allSamples | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n"
    Write-Text (Join-Path $evidence "ab-samples.jsonl") ($json + "`n")
    Write-Text (Join-Path $evidence "ab-results.json") ($results | ConvertTo-Json -Depth 8)
    if (Test-Path (Join-Path $PSScriptRoot "evidence\server\console.log"))
    {
        Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "ab-console.log") -Force
    }
    Write-Host "=== V9-a.1 multiblock A/B results ==="
    Write-Host ($results | ConvertTo-Json -Depth 8)
}
finally
{
    try { if ($script:ctx) { Rc "stop" 15000 | Out-Null } } catch { }
    try
    {
        if ($process -and -not $process.HasExited)
        {
            $deadline = (Get-Date).AddSeconds(90)
            while (-not $process.HasExited -and (Get-Date) -lt $deadline) { Start-Sleep -Seconds 2 }
            if (-not $process.HasExited) { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue }
        }
    }
    catch { }
    try { if ($script:ctx) { Disconnect-Rcon $script:ctx } } catch { }
    if (Test-Path $backupPath)
    {
        Copy-Item $backupPath $propsPath -Force
        Remove-Item $backupPath -Force -ErrorAction SilentlyContinue
    }
}
