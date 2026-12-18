# run-v9a1-multiblock-soak.ps1 - V9-a.1 short real-world multiblock run.
#
# Starts a dedicated Forge server on an isolated world, builds and forms three
# shipping `chemical:large_reactor` multiblocks with RCON, then samples
# `forge tps` (MSPT + TPS), game time (TPS) and the controllers' `formed` state
# every IntervalSeconds for DurationSeconds. Evidence lands in
# tools/gui_test/evidence/v9a1-perf/.
#
# This is a short acceptance run (default 4 minutes), not a soak replacement.
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-v9a1-multiblock-soak.ps1
#   ... -DurationSeconds 180 -IntervalSeconds 10
param(
    [int]$DurationSeconds = 240,
    [int]$IntervalSeconds = 10,
    [string]$LevelName = "v9a1_multiblock_soak",
    [int]$GamePort = 25591,
    [int]$RconPort = 25592,
    [string]$RconPassword = "v9a1soak"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\v9a1-perf"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
. (Join-Path $PSScriptRoot "rcon.ps1")

$run = Join-Path $root "run"
$propsPath = Join-Path $run "server.properties"
$backupPath = "$propsPath.v9a1-soak.bak"
$ctx = $null
$process = $null
$startedAt = Get-Date
$samples = New-Object System.Collections.ArrayList
$results = [ordered]@{}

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

try
{
    # ------------------------------------------------ server properties + world --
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
    if (-not (Test-Path (Join-Path $run "eula.txt")))
    {
        Write-Text (Join-Path $run "eula.txt") "eula=true`r`n"
    }

    # ------------------------------------------------------------ start server --
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword `
        -RconPort $RconPort -Port $GamePort -TimeoutSeconds 300
    $script:ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 10000
    Write-Host ("server ready after {0:F0}s" -f ((Get-Date) - $startedAt).TotalSeconds)

    # ------------------------------------------------------- build the structures
    $patternPath = Join-Path $root "src\main\resources\data\chemical\multiblocks\large_reactor.json"
    $pattern = Get-Content $patternPath -Raw | ConvertFrom-Json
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
    $bases = @(@(0, 100, 0), @(0, 100, 32), @(0, 100, 64))
    Rc "forceload add -16 -16 16 80" | Out-Null
    Start-Sleep -Seconds 2
    foreach ($base in $bases)
    {
        $bx = [int]$base[0]; $by = [int]$base[1]; $bz = [int]$base[2]
        foreach ($key in $cells.Keys)
        {
            $parts = $key.Split(',')
            $lx = [int]$parts[0]; $ly = [int]$parts[1]; $lz = [int]$parts[2]
            # facing=north: local (+x, +y, +z) -> world (-x, +y, -z)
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
    $formed = 0
    foreach ($base in $bases)
    {
        $bx = [int]$base[0]; $by = [int]$base[1]; $bz = [int]$base[2]
        $assembled = Rc "chemical multiblock assemble $bx $by $bz" 30000
        if ($assembled -match 'state: formed') { $formed++ }
        else { Write-Host ("assembly failed at {0} {1} {2}: {3}" -f $bx, $by, $bz, $assembled) }
    }
    Write-Host ("formed {0}/{1} reactors" -f $formed, $bases.Count)
    $results["formed_after_build"] = $formed
    $results["baseline_status"] = (Rc "chemical multiblock status 0 100 0" 30000)

    # ---------------------------------------------------------------- sampling ---
    $previousTime = $null
    $previousGame = $null
    $sampleDeadline = (Get-Date).AddSeconds($DurationSeconds)
    while ((Get-Date) -lt $sampleDeadline)
    {
        Start-Sleep -Seconds $IntervalSeconds
    $now = Get-Date
    $elapsed = ($now - $startedAt).TotalSeconds
        $forge = Rc "forge tps" 20000
        $line = ($forge -split "`n" | Where-Object { $_ -match 'overworld' } | Select-Object -First 1)
        if (-not $line) { $line = ($forge -split "`n" | Where-Object { $_ -match 'Mean tick time' } | Select-Object -First 1) }
        $m = [regex]::Match([string]$line, 'Mean tick time:\s*([0-9.]+)\s*ms.*?Mean TPS:\s*([0-9.]+)')
        $mspt = if ($m.Success) { [double]$m.Groups[1].Value } else { $null }
        $forgeTps = if ($m.Success) { [double]$m.Groups[2].Value } else { $null }
        $gameReply = Rc "time query gametime" 20000
        $gm = [regex]::Match($gameReply, 'time is (\d+)')
        $gameTime = if ($gm.Success) { [long]$gm.Groups[1].Value } else { $null }
        $gameTps = $null
        $gameTpsRaw = $null
        if ($null -ne $previousGame -and $null -ne $gameTime -and $previousTime)
        {
            $dt = ($now - $previousTime).TotalSeconds
            if ($dt -gt 0)
            {
                $gameTpsRaw = [Math]::Round(($gameTime - $previousGame) / $dt, 4)
                $gameTps = [Math]::Min(20.0, $gameTpsRaw)
            }
        }
        $formedNow = 0
        foreach ($base in $bases)
        {
            $status = Rc ("chemical multiblock status {0} {1} {2}" -f $base[0], $base[1], $base[2]) 20000
            if ($status -match 'state: formed') { $formedNow++ }
        }
        [void]$samples.Add([pscustomobject]@{
            elapsed_seconds = [Math]::Round($elapsed, 1)
            mspt_ms = $mspt
            forge_tps = $forgeTps
            game_ticks_per_second = $gameTps
            game_ticks_per_second_raw = $gameTpsRaw
            game_time = $gameTime
            formed_reactors = $formedNow
        })
        Write-Host ("[{0,6:F0}s] mspt={1} forge_tps={2} game_tps={3} formed={4}" -f $elapsed, $mspt, $forgeTps, $gameTps, $formedNow)
        $previousTime = $now
        $previousGame = $gameTime
        $json = ($samples | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n"
        Write-Text (Join-Path $evidence "samples.jsonl") ($json + "`n")
    }

    # ------------------------------------------------------------------ summary --
    $msptStats = Stats ($samples | ForEach-Object { $_.mspt_ms })
    $forgeTpsStats = Stats ($samples | ForEach-Object { $_.forge_tps })
    $gameTpsStats = Stats ($samples | ForEach-Object { $_.game_ticks_per_second })
    $formedStats = Stats ($samples | ForEach-Object { $_.formed_reactors })
    $results["duration_seconds"] = $DurationSeconds
    $results["interval_seconds"] = $IntervalSeconds
    $results["reactors"] = $bases.Count
    $results["samples"] = $samples.Count
    $results["mspt_ms"] = $msptStats
    $results["forge_tps"] = $forgeTpsStats
    $results["game_tps"] = $gameTpsStats
    $results["formed_reactors"] = $formedStats
    $results["all_formed_every_sample"] = ($samples | Where-Object { $_.formed_reactors -ne $bases.Count }).Count -eq 0
    $results["budget"] = [ordered]@{
        stop_line_mspt_p95_le_1ms = ($null -ne $msptStats.p95 -and $msptStats.p95 -le 1.0)
        stop_line_tps_ge_20 = ($null -ne $gameTpsStats.mean -and $gameTpsStats.mean -ge 19.99)
    }
    $results["completed_at"] = (Get-Date).ToString("o")
    $results["server_port"] = $GamePort
    $results["rcon_port"] = $RconPort
    Write-Text (Join-Path $evidence "results.json") ($results | ConvertTo-Json -Depth 6)
    Write-Host "=== V9-a.1 multiblock soak results ==="
    Write-Host ($results | ConvertTo-Json -Depth 6)
    if (Test-Path (Join-Path $PSScriptRoot "evidence\server\console.log"))
    {
        Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.log") -Force
    }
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
