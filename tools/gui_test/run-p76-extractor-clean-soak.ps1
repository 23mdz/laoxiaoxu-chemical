# run-p76-extractor-clean-soak.ps1 - P3.9-7 clean 6/33 world short soak.
#
# Environment: P3.5 dedicated-server scenario (P3.4 line + PFR/extractor/
# crystalliser/dryer/distillation = 6 networks / 33 devices). The world is
# rebuilt fresh from the repository datapack, so reset_p35.mcfunction installs
# the extractor's own `solute:"acetic_acid"` parameter.
#
# The extractor feed and solvent pumps are slowed to 2 RPM and the feed tank is
# charged with a 10 L water/acetic-acid mixture so the extractor keeps
# extracting for the whole run (the default 60 RPM drains the 1 L charge in ~5 s).
#
# Acceptance: every 60 s sample reports 6/6 networks CONVERGED, the extractor
# summary keeps solute=acetic_acid, and the extract tank gains mass.
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File tools/gui_test/run-p76-extractor-clean-soak.ps1
#   ... -DurationSeconds 620 -IntervalSeconds 60

param(
    [int]$DurationSeconds = 620,
    [int]$IntervalSeconds = 60,
    [string]$LevelName = "p76_clean_soak",
    [int]$GamePort = 25576,
    [int]$RconPort = 25586,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\p76\clean-soak"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
. (Join-Path $PSScriptRoot "rcon.ps1")

$ctx = $null
$process = $null
$samples = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList

function Chk([string]$name, [string]$status, [string]$detail)
{
    [void]$checks.Add([pscustomobject]@{ check = $name; status = $status; detail = $detail })
    Write-Host ("[{0,-6}] {1} :: {2}" -f $status, $name, $detail)
}

function Rc([string]$command, [int]$timeout = 30000)
{
    $reply = Send-RconCommand $script:ctx $command $timeout
    return $reply
}

function Write-Text([string]$path, [string]$text)
{
    [System.IO.File]::WriteAllText($path, $text, (New-Object System.Text.UTF8Encoding($false)))
}

$started = Get-Date
$errorMessage = $null
try
{
    $listener = Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue
    if ($listener) { throw "port $GamePort is already in use; refusing to touch it" }

    & (Join-Path $PSScriptRoot "prepare-server.ps1") -Fresh -LevelName $LevelName `
        -Port $GamePort -RconPort $RconPort -RconPassword $RconPassword | Out-Host
    Copy-Item (Join-Path $root "run\server.properties") (Join-Path $evidence "server.properties.used") -Force
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword `
        -RconPort $RconPort -Port $GamePort -TimeoutSeconds 300
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.log") -Force
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.err.log") (Join-Path $evidence "console.err.log") -Force -ErrorAction SilentlyContinue
    $script:ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Start-Sleep -Seconds 8

    $packs = Rc "datapack list"
    Chk "scenario datapack file/p3_gui_test enabled" $(if ($packs -match 'file/p3_gui_test') { "PASS" } else { "FAIL" }) (($packs -replace "`r?`n", " | "))

    # slow the extractor pumps and enlarge the feed charge so extraction lasts
    # the whole watch; the solute parameter comes from reset_p35 (explicit NBT)
    $feedCharge = 'data merge block 26 201 4 {container:{capacity:10000,temperature:25.0,pressureBoostKpa:0.0,sealed:0b,' +
        'contents:[{id:"water",mass:9000.0,purity:1.0,dissolved:0b,ground:0b},' +
        '{id:"acetic_acid",mass:1000.0,purity:1.0,dissolved:0b,ground:0b}]}}'
    $solventCharge = 'data merge block 28 202 3 {container:{capacity:4000,temperature:25.0,pressureBoostKpa:0.0,sealed:0b,' +
        'contents:[{id:"ethyl_acetate",mass:4000.0,purity:1.0,dissolved:0b,ground:0b}]}}'
    Rc $feedCharge | Out-Null
    Rc $solventCharge | Out-Null
    Rc 'data merge block 27 201 4 {speed_rpm:2}' | Out-Null
    Rc 'data merge block 28 202 4 {speed_rpm:2}' | Out-Null
    Rc 'data merge block 28 201 4 {solute:"acetic_acid"}' | Out-Null

    $commit = Rc "chemical flowsheet commit true"
    Chk "commit true" $(if ($commit -match 'commit mode ON for 6 network') { "PASS" } else { "FAIL" }) (($commit -replace "`r?`n", " | "))
    $watchStart = Get-Date

    Start-Sleep -Seconds 5
    $devices = Rc "chemical flowsheet devices"
    $networkCount = [regex]::Match($devices, 'flowsheet networks: (\d+)').Groups[1].Value
    $devicePairs = @([regex]::Matches($devices, 'devices=(\d+) \([^)]*\) edges=(\d+)'))
    $deviceTotal = 0
    foreach ($pair in $devicePairs) { $deviceTotal += [int]$pair.Groups[1].Value }
    Chk "world is 6 networks / 33 devices" $(if ($networkCount -eq "6" -and $deviceTotal -eq 33) { "PASS" } else { "FAIL" }) ("networks=$networkCount devices=$deviceTotal")
    Chk "extractor uses the configured acetic-acid solute" $(if ($devices -match 'extractor [^\]]*solute=acetic_acid') { "PASS" } else { "FAIL" }) (($devices -replace "`r?`n", " | "))

    $extractBaseline = Rc "data get block 29 201 4 container"
    $baselineMatch = [regex]::Match($extractBaseline, 'mass:\s*([0-9eE+\-.]+)d')
    $baselineMass = if ($baselineMatch.Success) { [double]::Parse($baselineMatch.Groups[1].Value, [System.Globalization.CultureInfo]::InvariantCulture) } else { 0.0 }

    $deadline = $watchStart.AddSeconds($DurationSeconds)
    $allConverged = $true
    while ((Get-Date) -lt $deadline)
    {
        Start-Sleep -Seconds $IntervalSeconds
        $watchElapsed = [math]::Round(((Get-Date) - $watchStart).TotalSeconds, 1)
        $elapsed = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
        # P3.9-9: keep the product tank below its 4 L capacity for the 2 h run.
        # This is an explicit product sink, recorded as a drain (not a mass-loss bug).
        if (([math]::Floor($watchElapsed / 120.0)) -gt ([math]::Floor(($watchElapsed - $IntervalSeconds) / 120.0)))
        {
            Rc 'data merge block 29 201 4 {container:{contents:[],ground:{},sealed:0b}}' 30000 | Out-Null
        }
        # P3.9: the 2 h rig also replenishes feed/solvent (a real plant feed
        # make-up stream); otherwise the 4 L solvent tank is exhausted after
        # ~18 min at 2 RPM and the extractor correctly reports SEP_EXTRACTOR_NO_SOLVENT.
        if (([math]::Floor($watchElapsed / 600.0)) -gt ([math]::Floor(($watchElapsed - $IntervalSeconds) / 600.0)))
        {
            Rc $feedCharge 30000 | Out-Null
            Rc $solventCharge 30000 | Out-Null
        }
        $devices = Rc "chemical flowsheet devices" 40000
        $converged = @([regex]::Matches($devices, 'status=CONVERGED')).Count
        $extractReply = Rc "data get block 29 201 4 container"
        $massMatch = [regex]::Match($extractReply, 'mass:\s*([0-9eE+\-.]+)d')
        $extractMass = if ($massMatch.Success) { [double]::Parse($massMatch.Groups[1].Value, [System.Globalization.CultureInfo]::InvariantCulture) } else { 0.0 }
        $solute = if ($devices -match 'extractor [^\]]*solute=([a-z0-9_:]+)') { $Matches[1] } else { "" }
        $sample = [pscustomobject]@{
            watch_seconds = $watchElapsed
            elapsed_seconds = $elapsed
            converged_networks = $converged
            extractor_solute = $solute
            extract_mass_g = [math]::Round($extractMass, 4)
        }
        [void]$samples.Add($sample)
        if ($converged -lt 6) { $allConverged = $false }
        Chk ("sample {0}s" -f $watchElapsed) $(if ($converged -eq 6 -and $solute -eq "acetic_acid") { "PASS" } else { "FAIL" }) ("CONVERGED={0}/6 extractor_solute={1} extract={2:F1} g" -f $converged, $solute, $extractMass)
    }

    $finalDevices = Rc "chemical flowsheet devices"
    $finalConverged = @([regex]::Matches($finalDevices, 'status=CONVERGED')).Count
    Chk "final state 6/6 CONVERGED" $(if ($finalConverged -eq 6) { "PASS" } else { "FAIL" }) ("CONVERGED=" + $finalConverged)
    Chk "all samples kept 6/6 CONVERGED" $(if ($allConverged -and $samples.Count -ge 9) { "PASS" } else { "FAIL" }) ("samples=" + $samples.Count)
    Chk "extractor ran the whole watch (solute=acetic_acid)" $(if ($samples | Where-Object { $_.extractor_solute -ne "acetic_acid" }) { "FAIL" } else { "PASS" }) ("solute values: " + (($samples | ForEach-Object { $_.extractor_solute } | Select-Object -Unique) -join ","))
    $finalMass = $samples[$samples.Count - 1].extract_mass_g
    Chk "extract tank gained mass" $(if ($finalMass -gt $baselineMass + 100.0) { "PASS" } else { "FAIL" }) ("baseline {0:F1} g -> final {1:F1} g" -f $baselineMass, $finalMass)

    $failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
    $watchEnd = Get-Date
    $results = [ordered]@{
        started = $started.ToString('s')
        ended = (Get-Date).ToString('s')
        duration_seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
        watch_seconds = [math]::Round(($watchEnd - $watchStart).TotalSeconds, 1)
        world = $LevelName
        networks = 6
        devices = 33
        extractor_feed_charge = "water 9000 g + acetic_acid 1000 g in a 10 L tank"
        extractor_solute = "acetic_acid (explicit NBT)"
        extractor_pumps_rpm = 2
        samples = $samples
        checks = $checks
        failed = $failed
    }
    Write-Text (Join-Path $evidence "results.json") ($results | ConvertTo-Json -Depth 6)
    $summary = @(
        "# P3.9-7 extractor clean 6/33 short soak",
        "",
        "- world: ``$LevelName`` (fresh P3.5 six-network scenario), commit true",
        "- watch: $([math]::Round(($watchEnd - $watchStart).TotalSeconds, 1)) s, $($samples.Count) samples every $IntervalSeconds s",
        "- total with server boot: $([math]::Round(((Get-Date) - $started).TotalSeconds, 1)) s",
        "- checks: $($checks.Count - $failed) PASS / $failed FAIL",
        "- extractor: solute=acetic_acid (explicit NBT), feed 9000 g water + 1000 g acetic acid, pumps 2 RPM",
        "- extract tank: $([math]::Round($baselineMass, 1)) g -> $([math]::Round($finalMass, 1)) g",
        "",
        "| watch s | CONVERGED | extractor solute | extract g |",
        "| --- | --- | --- | --- |"
    ) + ($samples | ForEach-Object { "| $($_.watch_seconds) | $($_.converged_networks)/6 | $($_.extractor_solute) | $([math]::Round($_.extract_mass_g, 1)) |" })
    Write-Text (Join-Path $evidence "summary.md") ($summary -join "`r`n")
    Write-Text (Join-Path $evidence "samples.jsonl") (($samples | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`r`n")

    if ($failed -ne 0) { throw "$failed check(s) failed; see $evidence\results.json" }
}
catch
{
    $errorMessage = $_.Exception.Message
    Write-Host "[ERROR] $errorMessage"
}
finally
{
    if ($script:ctx)
    {
        try { Rc "stop" 10000 | Out-Null } catch { }
        try { Disconnect-Rcon $script:ctx } catch { }
    }
    if ($process -and -not $process.HasExited)
    {
        try { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } catch { }
    }
    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue) -and (Get-Date) -lt $deadline)
    {
        Start-Sleep -Seconds 1
    }
    $listeners = @(Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue).Count
    Write-Host ("[{0,-6}] test server port {1} free after cleanup :: listeners {2}" -f $(if ($listeners -eq 0) { "PASS" } else { "FAIL" }), $GamePort, $listeners)
    if ($errorMessage)
    {
        Write-Text (Join-Path $evidence "failure.json") ([ordered]@{ failed = 1; error = $errorMessage } | ConvertTo-Json)
        exit 1
    }
}
