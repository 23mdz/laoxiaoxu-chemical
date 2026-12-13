# run-p76-clean-2h.ps1 - P3.9-9/P3.9-14 fresh 6/33 clean-world 2 h soak.
#
# Builds a fresh P3.5 scenario world (P3.4 line + PFR/extractor/crystalliser/
# dryer/distillation = 6 networks / 33 devices), commits it and samples every
# 60 s. The extractor rig tanks are enlarged and fully charged so the 2 h run
# never needs a deletion-style drain or a mid-run top-up:
#   feed    26 201 4 : 32 L cap, water 25.2 kg + acetic acid 2.8 kg
#   solvent 28 202 3 : 32 L cap, ethyl acetate 25.256 kg (28 L)
#   extract 29 201 4 : 40 L cap
#   raff.   28 200 4 : 40 L cap
# at 2 RPM the two pumps move ~3.57 mL/s each, i.e. ~25.7 L over 7200 s, so the
# charges last the whole watch and the total extract (~29 L) fits the product
# tank. No material is deleted or created by the script.
#
# The P3.4 line runs at its default 5.7 kPa flash: when its recycle liquid turns
# superheated, the flash routes all vapour to the vapour outlet (P3.9-14) and
# the network stays CONVERGED; a downstream HX capacity limit pauses that
# network (OUTLET_CAPACITY_FULL) instead of failing it.
#
# Acceptance: every sample 6/6 CONVERGED; extractor solute=acetic_acid; extract
# tank crosses 4000 g; old-line and extractor-rig mass balances close.
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File tools/gui_test/run-p76-clean-2h.ps1
#   ... -DurationSeconds 2400 -Label clean-40min

param(
    [int]$DurationSeconds = 7300,
    [int]$IntervalSeconds = 60,
    [string]$Label = "clean-2h",
    [string]$LevelName = "p76_clean_2h",
    [int]$GamePort = 25576,
    [int]$RconPort = 25586,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot ("evidence\p76\" + $Label)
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
    return Send-RconCommand $script:ctx $command $timeout
}

function Write-Text([string]$path, [string]$text)
{
    [System.IO.File]::WriteAllText($path, $text, (New-Object System.Text.UTF8Encoding($false)))
}

# rig container positions; 'tank' for pumps, 'container' for process blocks
$extractorRig = @(
    @{ pos = "26 201 4"; path = "container" }, @{ pos = "27 201 4"; path = "tank" },
    @{ pos = "28 201 4"; path = "container" }, @{ pos = "28 202 4"; path = "tank" },
    @{ pos = "28 202 3"; path = "container" }, @{ pos = "29 201 4"; path = "container" },
    @{ pos = "28 200 4"; path = "container" }
)
$oldLine = @(
    @{ pos = "8 201 -2"; path = "container" }, @{ pos = "8 201 -3"; path = "tank" },
    @{ pos = "9 201 -3"; path = "container" }, @{ pos = "9 202 -3"; path = "container" },
    @{ pos = "9 202 -2"; path = "container" }, @{ pos = "9 203 -2"; path = "container" },
    @{ pos = "10 203 -2"; path = "container" }, @{ pos = "8 202 -2"; path = "tank" }
)

function Get-RigMass($rig)
{
    $total = 0.0
    foreach ($entry in $rig)
    {
        $reply = Rc ("data get block " + $entry.pos + " " + $entry.path) 30000
        foreach ($match in [regex]::Matches($reply, 'mass:\s*([0-9eE+\-.]+)d'))
        {
            $total += [double]::Parse($match.Groups[1].Value,
                [System.Globalization.CultureInfo]::InvariantCulture)
        }
    }
    return [math]::Round($total, 4)
}

function Get-RigSpeciesMass($rig, [string]$species)
{
    $total = 0.0
    foreach ($entry in $rig)
    {
        $reply = Rc ("data get block " + $entry.pos + " " + $entry.path) 30000
        foreach ($match in [regex]::Matches($reply, 'mass:\s*([0-9eE+\-.]+)d[^}]*?id:\s*"([^"]+)"'))
        {
            if ($match.Groups[2].Value -eq $species)
            {
                $total += [double]::Parse($match.Groups[1].Value,
                    [System.Globalization.CultureInfo]::InvariantCulture)
            }
        }
    }
    return [math]::Round($total, 4)
}

function Get-ContainerMass([string]$pos)
{
    $reply = Rc ("data get block " + $pos + " container") 30000
    $total = 0.0
    foreach ($match in [regex]::Matches($reply, 'mass:\s*([0-9eE+\-.]+)d'))
    {
        $total += [double]::Parse($match.Groups[1].Value,
            [System.Globalization.CultureInfo]::InvariantCulture)
    }
    return [math]::Round($total, 4)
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

    # enlarged extractor tanks: the 2 h charges must fit without drains/top-ups
    Rc ('data merge block 26 201 4 {container:{capacity:32000,temperature:25.0,pressureBoostKpa:0.0,sealed:0b,' +
        'contents:[{id:"water",mass:25200.0,purity:1.0,dissolved:0b,ground:0b},' +
        '{id:"acetic_acid",mass:2800.0,purity:1.0,dissolved:0b,ground:0b}]}}') 30000 | Out-Null
    Rc ('data merge block 28 202 3 {container:{capacity:32000,temperature:25.0,pressureBoostKpa:0.0,sealed:0b,' +
        'contents:[{id:"ethyl_acetate",mass:25256.0,purity:1.0,dissolved:0b,ground:0b}]}}') 30000 | Out-Null
    Rc 'data merge block 29 201 4 {container:{capacity:40000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}' 30000 | Out-Null
    Rc 'data merge block 28 200 4 {container:{capacity:40000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}' 30000 | Out-Null
    Rc 'data merge block 27 201 4 {speed_rpm:2}' | Out-Null
    Rc 'data merge block 28 202 4 {speed_rpm:2}' | Out-Null
    Rc 'data merge block 28 201 4 {solute:"acetic_acid"}' | Out-Null

    $commit = Rc "chemical flowsheet commit true"
    Chk "commit true" $(if ($commit -match 'commit mode ON for 6 network') { "PASS" } else { "FAIL" }) (($commit -replace "`r?`n", " | "))
    $watchStart = Get-Date
    Start-Sleep -Seconds 5

    $devices = Rc "chemical flowsheet devices" 40000
    $networkCount = [regex]::Match($devices, 'flowsheet networks: (\d+)').Groups[1].Value
    $deviceTotal = 0
    foreach ($pair in [regex]::Matches($devices, 'devices=(\d+) \([^)]*\) edges=(\d+)'))
    {
        $deviceTotal += [int]$pair.Groups[1].Value
    }
    Chk "world is 6 networks / 33 devices" $(if ($networkCount -eq "6" -and $deviceTotal -eq 33) { "PASS" } else { "FAIL" }) ("networks=$networkCount devices=$deviceTotal")
    $heater = Rc "data get block 9 201 -3 container" 30000
    Chk "P3.4 line heater block entity present (9 201 -3)" $(if ($heater -match 'capacity') { "PASS" } else { "FAIL" }) (($heater -replace "`r?`n", " | "))
    Chk "extractor uses the configured acetic-acid solute" $(if ($devices -match 'extractor [^\]]*solute=acetic_acid') { "PASS" } else { "FAIL" }) ("solute rows present")

    $extractBaseline = Get-ContainerMass "29 201 4"
    $extractorStartMass = Get-RigMass $extractorRig
    $lineStartMass = Get-RigMass $oldLine
    $lineStartCatalyst = Get-RigSpeciesMass $oldLine "sulfuric_acid"
    Chk "extractor rig initial holdup" "INFO" ("{0:F2} g (extract tank {1:F1} g)" -f $extractorStartMass, $extractBaseline)
    Chk "P3.4 line initial holdup" "INFO" ("{0:F2} g (sulfuric acid catalyst {1:F3} g)" -f $lineStartMass, $lineStartCatalyst)

    $deadline = $watchStart.AddSeconds($DurationSeconds)
    $allConverged = $true
    while ((Get-Date) -lt $deadline)
    {
        Start-Sleep -Seconds $IntervalSeconds
        $watchElapsed = [math]::Round(((Get-Date) - $watchStart).TotalSeconds, 1)
        $devices = Rc "chemical flowsheet devices" 40000
        $converged = @([regex]::Matches($devices, 'status=CONVERGED')).Count
        $extractMass = Get-ContainerMass "29 201 4"
        $solute = if ($devices -match 'extractor [^\]]*solute=([a-z0-9_:]+)') { $Matches[1] } else { "" }
        $sample = [pscustomobject]@{
            watch_seconds = $watchElapsed
            converged_networks = $converged
            extractor_solute = $solute
            extract_mass_g = $extractMass
        }
        [void]$samples.Add($sample)
        if ($converged -lt 6) { $allConverged = $false }
        Chk ("sample {0}s" -f $watchElapsed) $(if ($converged -eq 6 -and $solute -eq "acetic_acid") { "PASS" } else { "FAIL" }) ("CONVERGED={0}/6 extractor_solute={1} extract={2:F1} g" -f $converged, $solute, $extractMass)
    }

    $finalDevices = Rc "chemical flowsheet devices" 40000
    $finalConverged = @([regex]::Matches($finalDevices, 'status=CONVERGED')).Count
    Chk "final state 6/6 CONVERGED" $(if ($finalConverged -eq 6) { "PASS" } else { "FAIL" }) ("CONVERGED=" + $finalConverged)
    Chk "all samples kept 6/6 CONVERGED" $(if ($allConverged -and $samples.Count -ge 9) { "PASS" } else { "FAIL" }) ("samples=" + $samples.Count)
    Chk "extractor ran the whole watch (solute=acetic_acid)" $(if ($samples | Where-Object { $_.extractor_solute -ne "acetic_acid" }) { "FAIL" } else { "PASS" }) ("solute values: " + (($samples | ForEach-Object { $_.extractor_solute } | Select-Object -Unique) -join ","))

    $finalMass = $samples[$samples.Count - 1].extract_mass_g
    Chk "extract tank crosses 4000 g" $(if ($finalMass -gt 4000.0) { "PASS" } else { "FAIL" }) ("baseline {0:F1} g -> final {1:F1} g" -f $extractBaseline, $finalMass)
    $extractorEndMass = Get-RigMass $extractorRig
    $lineEndMass = Get-RigMass $oldLine
    $lineEndCatalyst = Get-RigSpeciesMass $oldLine "sulfuric_acid"
    $lineRawDrift = $lineEndMass - $lineStartMass
    $catalystDrift = $lineEndCatalyst - $lineStartCatalyst
    $nonCatalystDrift = $lineRawDrift - $catalystDrift
    Chk "extractor rig mass balance closes (no drain/top-up in this script)" $(if ([math]::Abs($extractorEndMass - $extractorStartMass) -lt 1.0) { "PASS" } else { "FAIL" }) ("{0:F2} -> {1:F2} g (drift {2:F3})" -f $extractorStartMass, $extractorEndMass, ($extractorEndMass - $extractorStartMass))
    # Sulfuric acid is the esterification catalyst: the reaction model deactivates
    # it into a world sink, so the raw container drift is not a leak. The plant
    # mass criterion excludes the catalyst while the raw drift stays recorded.
    Chk "P3.4 line non-catalytic mass balance closes (catalyst sink excluded)" $(if ([math]::Abs($nonCatalystDrift) -lt 1.0) { "PASS" } else { "FAIL" }) ("raw {0:F3} g, sulfuric-acid sink {1:F3} g, non-catalytic drift {2:F3} g (start catalyst {3:F3} g -> end {4:F3} g)" -f $lineRawDrift, $catalystDrift, $nonCatalystDrift, $lineStartCatalyst, $lineEndCatalyst)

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
        extractor_feed_charge = "water 25200 g + acetic_acid 2800 g in a 32 L tank"
        extractor_solvent_charge = "ethyl_acetate 25256 g (28 L) in a 32 L tank"
        extractor_tank_capacities = "feed/solvent 32000 mL, extract/raffinate 40000 mL"
        extractor_pumps_rpm = 2
        extractor_start_g = $extractorStartMass
        extractor_end_g = $extractorEndMass
        old_line_start_g = $lineStartMass
        old_line_end_g = $lineEndMass
        old_line_raw_drift_g = [math]::Round($lineRawDrift, 4)
        old_line_catalyst_start_g = $lineStartCatalyst
        old_line_catalyst_end_g = $lineEndCatalyst
        old_line_catalyst_sink_g = [math]::Round($catalystDrift, 4)
        old_line_non_catalytic_drift_g = [math]::Round($nonCatalystDrift, 4)
        catalyst_sink = "sulfuric_acid is consumed by the reaction model (catalyst deactivation sink)"
        samples = $samples
        checks = $checks
        failed = $failed
    }
    Write-Text (Join-Path $evidence "results.json") ($results | ConvertTo-Json -Depth 6)
    $summary = @(
        "# P3.9 clean 6/33 world soak ($Label)",
        "",
        "- world: ``$LevelName`` (fresh P3.5 six-network scenario), commit true",
        "- watch: $([math]::Round(($watchEnd - $watchStart).TotalSeconds, 1)) s, $($samples.Count) samples every $IntervalSeconds s",
        "- checks: $($checks.Count - $failed) PASS / $failed FAIL",
        "- extractor: solute=acetic_acid (explicit NBT), pumps 2 RPM, 32/32/40/40 L tanks, 25.2 kg water + 2.8 kg acid + 25.256 kg solvent",
        "- extract tank: $([math]::Round($extractBaseline, 1)) g -> $([math]::Round($finalMass, 1)) g",
        "- extractor rig mass: $([math]::Round($extractorStartMass, 2)) -> $([math]::Round($extractorEndMass, 2)) g",
        "- P3.4 line raw mass: $([math]::Round($lineStartMass, 2)) -> $([math]::Round($lineEndMass, 2)) g (raw drift $([math]::Round($lineRawDrift, 3)) g)",
        "- P3.4 line sulfuric-acid catalyst sink: $([math]::Round($catalystDrift, 3)) g ($([math]::Round($lineStartCatalyst, 3)) -> $([math]::Round($lineEndCatalyst, 3)) g)",
        "- P3.4 line non-catalytic drift: $([math]::Round($nonCatalystDrift, 3)) g (mass criterion excludes the catalyst sink)",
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
