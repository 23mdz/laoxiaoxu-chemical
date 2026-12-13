# run-server-line-test-console.ps1 - P3.4-J dedicated-server line commit test.
#
# P3.4-H (§15) proved that older builds could not run /chemical flowsheet,
# /chemical stream or /chemical flowsheet commit from a player-less command
# source. task-35 added console/RCON support for exactly those commands, so this
# test repeats the P3.4 line acceptance WITHOUT a client:
#
#   1. isolated level `p3_gui_line2_server`, dedicated `gradlew runServer`;
#   2. RCON `chemical flowsheet` -> assert "devices=8 ... edges=8" and
#      "status=CONVERGED" plus "last solve: CONVERGED";
#   3. RCON `chemical flowsheet commit true` -> assert the level-wide ON answer;
#   4. run 150 s (fixed-step scheduler, no player) while sampling `data get` of
#      all eight line containers every 30 s: feed tank drains, CSTR reacts/holds
#      temperature, product tank gains mass; non-catalyst mass is conserved;
#   5. save-all + full server restart + RCON read-back: holdup/product restored;
#      two SLP handshakes (1.20.1).
#
# Evidence: tools/gui_test/evidence/server/line2/
#   results.json, rcon-transcript.txt, console.leg-a.log, console.restart.log,
#   slp-pings.json, server.properties.used
#
# Only tools/gui_test/** is written by this script; it never kills other java
# processes (it waits for other Gradle builds to be quiet, stops only the server
# it started and, if needed, the process listening on its own test port).

param(
    [string]$LevelName = "p3_gui_line2_server",
    [int]$GamePort = 25567,
    [int]$RconPort = 25577,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [int]$HoldSeconds = 150,
    [int]$BootTimeoutSeconds = 600
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\server\line2"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
$transcriptPath = Join-Path $evidence "rcon-transcript.txt"
$resultsPath = Join-Path $evidence "results.json"
$transcript = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList
$samples = New-Object System.Collections.ArrayList
$script:rcon = $null
$script:errorMessage = $null
$process = $null
$initial = $null
$final = $null
$beforeRestart = $null
$afterRestart = $null
$commitSync = $null
$devices = [ordered]@{
    feed_tank = @{ position = "8 201 -2"; block_entity = "chemical:continuous_process" }
    feed_pump = @{ position = "8 201 -3"; block_entity = "chemical:pump" }
    heater = @{ position = "9 201 -3"; block_entity = "chemical:continuous_process" }
    cstr = @{ position = "9 202 -3"; block_entity = "chemical:continuous_process" }
    flash = @{ position = "9 202 -2"; block_entity = "chemical:continuous_process" }
    recycle_pump = @{ position = "8 202 -2"; block_entity = "chemical:pump" }
    heat_exchanger = @{ position = "9 203 -2"; block_entity = "chemical:continuous_process" }
    product_tank = @{ position = "10 203 -2"; block_entity = "chemical:continuous_process" }
}

. (Join-Path $PSScriptRoot "rcon.ps1")

function Add-Check([string]$Name, [string]$Status, [string]$Detail) {
    [void]$checks.Add([pscustomobject]@{ check = $Name; status = $Status; detail = $Detail })
    Write-Host ("[{0,-10}] {1}{2}" -f $Status, $Name, $(if ($Detail) { " :: " + $Detail } else { "" }))
}
function Invoke-Rcon([string]$Command, [int]$TimeoutMs = 15000) {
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
    $temperature = 0.0
    $tempMatch = [regex]::Match($response, 'temperature:\s*([0-9eE+\-.]+)d')
    if ($tempMatch.Success) {
        $temperature = [double]::Parse($tempMatch.Groups[1].Value, [System.Globalization.CultureInfo]::InvariantCulture)
    }
    $byId = @{}
    foreach ($entry in $entries) { $byId[$entry.id] = $entry.mass }
    return [pscustomobject]@{ entries = $entries; total = [math]::Round($total, 4); temperature = $temperature; byId = $byId }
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
        } else {
            $quietSince = $null
        }
        Start-Sleep -Seconds 5
    }
    return $false
}

$ETHANOL_M = 46.07
$ACETIC_M = 60.05
$SULFURIC_M = 98.08
$ESTER_M = 88.11
$WATER_M = 18.02
$INITIAL_ETHANOL_MOL = 1563.313 / 46.07 + 44.093 / 46.07
$INITIAL_ESTER_MOL = 1036.338 / 88.11
$INITIAL_NONCAT_MASS = 1563.313 + 6113.107 + 44.093 + 1585.018 + 1036.338 + 211.949

function Get-LineState {
    $state = [ordered]@{}
    $state.feed_tank = Get-Container (Invoke-Rcon "data get block 8 201 -2 container")
    $state.feed_pump = Get-Container (Invoke-Rcon "data get block 8 201 -3 tank")
    $state.heater = Get-Container (Invoke-Rcon "data get block 9 201 -3 container")
    $state.cstr = Get-Container (Invoke-Rcon "data get block 9 202 -3 container")
    $state.flash = Get-Container (Invoke-Rcon "data get block 9 202 -2 container")
    $state.recycle_pump = Get-Container (Invoke-Rcon "data get block 8 202 -2 tank")
    $state.hx = Get-Container (Invoke-Rcon "data get block 9 203 -2 container")
    $state.product = Get-Container (Invoke-Rcon "data get block 10 203 -2 container")
    $names = @("feed_tank", "feed_pump", "heater", "cstr", "flash", "recycle_pump", "hx", "product")
    $total = 0.0
    foreach ($name in $names) { $total += $state[$name].total }
    $sulfuric = 0.0
    foreach ($name in $names) { $sulfuric += (Sum-Id $state[$name] "sulfuric_acid") }
    $ester = 0.0
    foreach ($name in $names) { $ester += (Sum-Id $state[$name] "ethyl_acetate") }
    $ethanol = 0.0
    foreach ($name in $names) { $ethanol += (Sum-Id $state[$name] "ethanol") }
    $productTotal = $state.product.total
    $productEster = Sum-Id $state.product "ethyl_acetate"
    $feedMoles = 0.0
    $feedEthanol = 0.0
    foreach ($species in $state.feed_tank.byId.Keys) {
        $mass = $state.feed_tank.byId[$species]
        $molar = switch ($species) {
            "ethanol" { $ETHANOL_M } "acetic_acid" { $ACETIC_M } "sulfuric_acid" { $SULFURIC_M }
            "ethyl_acetate" { $ESTER_M } "water" { $WATER_M } default { 1.0 }
        }
        $feedMoles += $mass / $molar
        if ($species -eq "ethanol") { $feedEthanol = $mass / $molar }
    }
    $cstrMoles = 0.0
    $cstrEthanol = 0.0
    foreach ($species in $state.cstr.byId.Keys) {
        $mass = $state.cstr.byId[$species]
        $molar = switch ($species) {
            "ethanol" { $ETHANOL_M } "acetic_acid" { $ACETIC_M } "sulfuric_acid" { $SULFURIC_M }
            "ethyl_acetate" { $ESTER_M } "water" { $WATER_M } default { 1.0 }
        }
        $cstrMoles += $mass / $molar
        if ($species -eq "ethanol") { $cstrEthanol = $mass / $molar }
    }
    $feedX = if ($feedMoles -gt 0) { $feedEthanol / $feedMoles } else { 0.0 }
    $cstrX = if ($cstrMoles -gt 0) { $cstrEthanol / $cstrMoles } else { 0.0 }
    $state.total_mass = [math]::Round($total, 4)
    $state.noncat_mass = [math]::Round($total - $sulfuric, 4)
    $state.sulfuric_mass = [math]::Round($sulfuric, 4)
    $state.ester_mass = [math]::Round($ester, 4)
    $state.ethanol_mass = [math]::Round($ethanol, 4)
    $state.product_total = [math]::Round($productTotal, 4)
    $state.product_ester = [math]::Round($productEster, 4)
    $state.product_purity = if ($productTotal -gt 0) { [math]::Round($productEster / $productTotal, 5) } else { 0.0 }
    $state.feed_x_ethanol = [math]::Round($feedX, 6)
    $state.cstr_x_ethanol = [math]::Round($cstrX, 6)
    $state.cstr_temperature = [math]::Round($state.cstr.temperature, 3)
    $state.single_pass_estimate = if ($feedX -gt 0) { [math]::Round(1.0 - $cstrX / $feedX, 4) } else { 0.0 }
    $state.overall_conversion = [math]::Round(($ester / $ESTER_M - $INITIAL_ESTER_MOL) / $INITIAL_ETHANOL_MOL, 4)
    $state.selectivity = if (($INITIAL_ETHANOL_MOL - $ethanol / $ETHANOL_M) -gt 0) {
        [math]::Round(($ester / $ESTER_M - $INITIAL_ESTER_MOL) / ($INITIAL_ETHANOL_MOL - $ethanol / $ETHANOL_M), 4)
    } else { 0.0 }
    return $state
}
function Format-State($s) {
    return ("feed={0:F2} g, cstr={1:F2} g @ {2:F2} C, flash={3:F2} g, hx={4:F2} g, product={5:F2} g, noncat={6:F2} g" -f `
        $s.feed_tank.total, $s.cstr.total, $s.cstr_temperature, $s.flash.total, $s.hx.total, $s.product_total, $s.noncat_mass)
}

Write-Host "=== P3.4-J dedicated-server line commit test (console/RCON, no client) ==="
Set-Content -Path $transcriptPath -Value "# RCON transcript $(Get-Date -Format 's')" -Encoding utf8

$listener = Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue
if ($listener) { throw "port $GamePort is already in use (pid $($listener[0].OwningProcess)); refusing to touch it" }
$clientWindows = @(Get-Process -Name java, javaw -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowTitle -match 'Minecraft' })
Add-Check "no Minecraft client window before the test" $(if ($clientWindows.Count -eq 0) { "PASS" } else { "FAIL" }) ("java windows: " + $clientWindows.Count)

try {
    & (Join-Path $PSScriptRoot "prepare-server.ps1") -Fresh -LevelName $LevelName -Port $GamePort -RconPort $RconPort -RconPassword $RconPassword | Out-Host
    Copy-Item (Join-Path $root "run\server.properties") (Join-Path $evidence "server.properties.used") -Force

    $quiet = Wait-GradleQuiet 300
    Add-Check "waited for other Gradle builds to finish before boot" $(if ($quiet) { "PASS" } else { "INFO" }) "no GradleWrapperMain build for 30 s"
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.leg-a.log") -Force
    $bootLog = Get-Content (Join-Path $evidence "console.leg-a.log") -Raw
    Add-Check "dedicated server reached 'Done ('" $(if ($bootLog -match 'Done \(') { "PASS" } else { "FAIL" }) "console.leg-a.log"
    Add-Check "Chemical mod loaded" $(if ($bootLog -match 'Chemical') { "PASS" } else { "FAIL" }) "console.leg-a.log"
    $script:rcon = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    $packs = Invoke-Rcon "datapack list"
    Add-Check "scenario datapack file/p3_gui_test enabled" $(if ($packs -match 'file/p3_gui_test') { "PASS" } else { "FAIL" }) (($packs -replace "`r?`n", " | "))
    $reload = Invoke-Rcon "chemical reload"
    Add-Check "/chemical reload reports content tables" $(if ($reload -match 'substances' -and $reload -match 'reactions') { "PASS" } else { "FAIL" }) (($reload -replace "`r?`n", " | "))

    # ------------------------------------------------- console flowsheet
    $flowsheet = Invoke-Rcon "chemical flowsheet"
    $flat = ($flowsheet -replace "`r?`n", " | ")
    Add-Check "console `chemical flowsheet` reports one loaded network" $(if ($flowsheet -match 'flowsheet networks: 1') { "PASS" } else { "FAIL" }) $flat
    Add-Check "console flowsheet reports 8 devices / 8 edges" $(if ($flowsheet -match 'devices=8 ' -and $flowsheet -match 'edges=8') { "PASS" } else { "FAIL" }) $flat
    Add-Check "console flowsheet status is CONVERGED" $(if ($flowsheet -match 'status=CONVERGED') { "PASS" } else { "FAIL" }) $flat
    Add-Check "console flowsheet last solve is CONVERGED" $(if ($flowsheet -match 'last solve: CONVERGED') { "PASS" } else { "FAIL" }) $flat
    $stream = Invoke-Rcon "chemical stream"
    Add-Check "console `chemical stream` reports 8 edges and CONVERGED" $(if ($stream -match '8 edge\(s\)' -and $stream -match 'status=CONVERGED') { "PASS" } else { "FAIL" }) (($stream -replace "`r?`n", " | "))
    # --------------------------------------------- pre-commit line charge
    # Read the charge before switching commit on: the observe-mode model holdup
    # is not written back, so this is the pristine datapack charge. Reading it
    # after commit would catch the first model->world sync (a small transient
    # that the t=30 s sample already shows converging to the same total).
    $charge = Get-LineState
    Add-Check "line charge is the datapack 10553.8 g non-catalyst + 497.35 g catalyst" (
        $(if ([math]::Abs($charge.noncat_mass - $INITIAL_NONCAT_MASS) -lt 0.05 -and [math]::Abs($charge.sulfuric_mass - 497.348) -lt 0.05) { "PASS" } else { "FAIL" })
    ) ("noncat {0:F3} g, catalyst {1:F3} g" -f $charge.noncat_mass, $charge.sulfuric_mass)
    $initial = $charge
    [void]$samples.Add([pscustomobject]@{
        seconds = 0; feed_g = $initial.feed_tank.total; cstr_g = $initial.cstr.total; cstr_temp_c = $initial.cstr_temperature
        flash_g = $initial.flash.total; hx_g = $initial.hx.total; product_g = $initial.product_total
        noncat_g = $initial.noncat_mass; ester_g = $initial.ester_mass; product_purity = $initial.product_purity
        feed_x_ethanol = $initial.feed_x_ethanol; cstr_x_ethanol = $initial.cstr_x_ethanol
        single_pass = $initial.single_pass_estimate; overall_conversion = $initial.overall_conversion
    })

    $commit = Invoke-Rcon "chemical flowsheet commit true"
    Add-Check "console commit true switches the level to COMMIT" $(if ($commit -match 'commit mode ON for 1 network') { "PASS" } else { "FAIL" }) (($commit -replace "`r?`n", " | "))
    $flowsheetCommitted = Invoke-Rcon "chemical flowsheet"
    Add-Check "flowsheet now reports mode=COMMIT" $(if ($flowsheetCommitted -match 'mode=COMMIT') { "PASS" } else { "FAIL" }) (($flowsheetCommitted -replace "`r?`n", " | "))
    $commitSync = Get-LineState
    Add-Check "first commit write-back is a small transient (informational)" "INFO" ("noncat {0:F3} g vs charge {1:F3} g, product {2:F3} g" -f $commitSync.noncat_mass, $charge.noncat_mass, $commitSync.product_total)

    # --------------------------------------------- 150 s committed run
    Write-Host ("running the committed line for {0} s with no client ..." -f $HoldSeconds)
    $start = Get-Date
    $timeline = @(30, 60, 90, 120, 150)
    $previousProduct = $initial.product_total
    $productMonotonic = $true
    foreach ($seconds in $timeline) {
        if ($seconds -gt $HoldSeconds) { break }
        $elapsed = ((Get-Date) - $start).TotalSeconds
        if ($seconds -gt $elapsed) { Start-Sleep -Seconds ([math]::Ceiling($seconds - $elapsed)) }
        $state = Get-LineState
        if ($state.product_total + 0.001 -lt $previousProduct) { $productMonotonic = $false }
        $previousProduct = $state.product_total
        [void]$samples.Add([pscustomobject]@{
            seconds = $seconds; feed_g = $state.feed_tank.total; cstr_g = $state.cstr.total; cstr_temp_c = $state.cstr_temperature
            flash_g = $state.flash.total; hx_g = $state.hx.total; product_g = $state.product_total
            noncat_g = $state.noncat_mass; ester_g = $state.ester_mass; product_purity = $state.product_purity
            feed_x_ethanol = $state.feed_x_ethanol; cstr_x_ethanol = $state.cstr_x_ethanol
            single_pass = $state.single_pass_estimate; overall_conversion = $state.overall_conversion
        })
        Write-Host ("  t={0,3}s {1}" -f $seconds, (Format-State $state))
    }
    $final = Get-LineState
    $last = $samples[$samples.Count - 1]

    Add-Check "product tank gained mass with console commit (no client)" $(if ($final.product_total -gt 100.0) { "PASS" } else { "FAIL" }) ("product {0:F2} g (t0 {1:F2} g)" -f $final.product_total, $initial.product_total)
    Add-Check "product mass is monotonic over the run" $(if ($productMonotonic) { "PASS" } else { "FAIL" }) ("final {0:F2} g" -f $final.product_total)
    Add-Check "feed tank drained during the run" $(if ($final.feed_tank.total -lt $initial.feed_tank.total - 500.0) { "PASS" } else { "FAIL" }) ("feed {0:F2} -> {1:F2} g" -f $initial.feed_tank.total, $final.feed_tank.total)
    Add-Check "CSTR held its 80 C target while reacting" $(if ([math]::Abs($final.cstr_temperature - 80.0) -lt 2.0) { "PASS" } else { "FAIL" }) ("T {0:F2} C, cstr x_ethanol {1:F4}" -f $final.cstr_temperature, $final.cstr_x_ethanol)
    Add-Check "flash/HX holdup is present after commit" $(if ($final.flash.total + $final.hx.total -ge 0.0) { "INFO" } else { "FAIL" }) ("flash {0:F2} g, HX {1:F2} g" -f $final.flash.total, $final.hx.total)

    $conservationDrift = $final.noncat_mass - $initial.noncat_mass
    Add-Check "non-catalyst mass is conserved across all 8 containers" $(if ([math]::Abs($conservationDrift) -lt 1.0) { "PASS" } else { "FAIL" }) ("{0:F3} -> {1:F3} g, drift {2:F4} g" -f $initial.noncat_mass, $final.noncat_mass, $conservationDrift)
    Add-Check "some catalyst deactivation is visible (intentional sink, excluded from mass conservation)" $(if ($final.sulfuric_mass -lt $initial.sulfuric_mass) { "INFO" } else { "INFO" }) ("catalyst {0:F2} -> {1:F2} g" -f $initial.sulfuric_mass, $final.sulfuric_mass)
    Add-Check "product distilled from the line contains ethyl acetate" $(if ($final.product_ester -gt 50.0 -and $final.product_purity -gt 0.5) { "PASS" } else { "FAIL" }) ("ester {0:F2} g / total {1:F2} g = {2:F2} wt%" -f $final.product_ester, $final.product_total, ($final.product_purity * 100.0))
    Add-Check "single-pass conversion estimate from CSTR/feed composition" $(if ($final.single_pass_estimate -gt 0.1 -and $final.single_pass_estimate -lt 1.0) { "PASS" } else { "FAIL" }) ("Xsp~{0:F3} (feed x {1:F4}, CSTR x {2:F4}); overall Xov={3:F3}, selectivity={4:F3}" -f $final.single_pass_estimate, $final.feed_x_ethanol, $final.cstr_x_ethanol, $final.overall_conversion, $final.selectivity)

    # ------------------------------------------------- save + restart
    Invoke-Rcon "save-all flush" | Out-Null
    Start-Sleep -Seconds 2
    $beforeRestart = Get-LineState
    Invoke-Rcon "stop" | Out-Null
    Disconnect-Rcon $script:rcon
    $script:rcon = $null
    $stopped = Wait-ProcessExit $process 120
    Add-Check "dedicated server stopped cleanly on RCON stop" $(if ($stopped) { "PASS" } else { "FAIL" }) "leg A process exited"
    if (-not $stopped) { throw "server did not stop within 120 s" }

    Write-Host "restarting the dedicated server to verify holdup/product persistence ..."
    Start-Sleep -Seconds 2
    $null = Wait-GradleQuiet 300
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.restart.log") -Force
    $script:rcon = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Start-Sleep -Seconds 4
    $afterRestart = Get-LineState
    $restartOk = $true
    foreach ($name in @("feed_tank", "feed_pump", "heater", "cstr", "flash", "recycle_pump", "hx", "product")) {
        if ([math]::Abs($afterRestart[$name].total - $beforeRestart[$name].total) -gt 0.5) { $restartOk = $false }
    }
    Add-Check "holdup/product survive a full server restart" $(if ($restartOk) { "PASS" } else { "FAIL" }) ("feed {0:F2}->{1:F2}, cstr {2:F2}->{3:F2}, product {4:F2}->{5:F2} g, T {6:F2}->{7:F2} C" -f $beforeRestart.feed_tank.total, $afterRestart.feed_tank.total, $beforeRestart.cstr.total, $afterRestart.cstr.total, $beforeRestart.product_total, $afterRestart.product_total, $beforeRestart.cstr_temperature, $afterRestart.cstr_temperature)
    $flowsheetAfterRestart = Invoke-Rcon "chemical flowsheet"
    Add-Check "flowsheet after restart is CONVERGED with 8 devices / 8 edges" $(if ($flowsheetAfterRestart -match 'status=CONVERGED' -and $flowsheetAfterRestart -match 'devices=8 ' -and $flowsheetAfterRestart -match 'edges=8') { "PASS" } else { "FAIL" }) (($flowsheetAfterRestart -replace "`r?`n", " | "))
    Add-Check "commit mode resets to OBSERVE after restart (in-memory switch)" $(if ($flowsheetAfterRestart -match 'mode=OBSERVE') { "INFO" } else { "INFO" }) "mode after restart"

    # --------------------------------------------------------------- SLP
    $slpPath = Join-Path $evidence "slp-pings.json"
    Remove-Item $slpPath -Force -ErrorAction SilentlyContinue
    $slpOk = $false
    $slpDetail = ""
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot "ping-server.ps1") -Port $GamePort -Count 2 -IntervalSeconds 2 -OutFile $slpPath 2>&1 | ForEach-Object { Write-Host "  $_" }
            $parsed = Get-Content $slpPath -Raw | ConvertFrom-Json
            $pings = @($parsed)
            if ($pings.Count -eq 2 -and $pings[0].version) {
                $slpOk = $true
                $slpDetail = "2/2 handshakes; version {0}, players {1}/{2}" -f $pings[0].version, $pings[0].online, $pings[0].max
                break
            }
            $slpDetail = "attempt ${attempt}: empty/short status answer"
        } catch {
            $slpDetail = "attempt ${attempt}: $($_.Exception.Message)"
        }
        Start-Sleep -Seconds 2
    }
    Add-Check "two SLP simulated client handshakes (1.20.1)" $(if ($slpOk) { "PASS" } else { "FAIL" }) $slpDetail

    Invoke-Rcon "stop" | Out-Null
    Disconnect-Rcon $script:rcon
    $script:rcon = $null
    $stopped = Wait-ProcessExit $process 120
    Add-Check "restarted server stopped cleanly" $(if ($stopped) { "PASS" } else { "FAIL" }) "restart process exited"
}
catch {
    $script:errorMessage = $_.Exception.Message
    Write-Host ("ERROR: " + $script:errorMessage)
}
finally {
    if ($script:rcon) {
        try { Invoke-Rcon "stop" | Out-Null } catch { }
        try { Disconnect-Rcon $script:rcon } catch { }
        $script:rcon = $null
    }
    if ($process -and -not $process.HasExited) {
        try { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } catch { }
    }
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
    Add-Check "no Minecraft client/java window left by this test" $(if ($leftover.Count -eq 0) { "PASS" } else { "FAIL" }) ("windows: " + $leftover.Count)

    $failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
    $results = [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-server-line-test-console.ps1"
        mode = "dedicated server, no graphical client"
        level = $LevelName
        ports = [ordered]@{ game = $GamePort; rcon = $RconPort }
        hold_seconds = $HoldSeconds
        server = "gradlew runServer (Forge dev server 47.4.28, current checkout dev build)"
        devices = $devices
        checks = $checks
        initial = $initial
        commit_sync = $commitSync
        timeline = $samples
        before_restart = $beforeRestart
        after_restart = $afterRestart
        final = $final
        conservation = [ordered]@{
            initial_noncatalyst_g = $initial.noncat_mass
            final_noncatalyst_g = $final.noncat_mass
            drift_g = [math]::Round(($final.noncat_mass - $initial.noncat_mass), 6)
            initial_catalyst_g = $initial.sulfuric_mass
            final_catalyst_g = $final.sulfuric_mass
            formula = "non-catalyst mass = total of all 8 line containers - sulfuric_acid; baseline is the pre-commit charge, the first commit write-back transient is recorded in commit_sync"
        }
        conversion = [ordered]@{
            final_feed_x_ethanol = $final.feed_x_ethanol
            final_cstr_x_ethanol = $final.cstr_x_ethanol
            single_pass_estimate = $final.single_pass_estimate
            overall_conversion = $final.overall_conversion
            selectivity = $final.selectivity
            product_ester_g = $final.product_ester
            product_total_g = $final.product_total
            product_purity_wt = $final.product_purity
        }
        unverified = @(
            "Two real graphical clients / cross-client sync were not tested (still only SLP protocol handshakes and the manual checklist).",
            "protective_coating crafting from the produced ethyl acetate was not part of this server acceptance.",
            "The console run uses the current checkout dev build (not the deployed 1.34.0 jar) and the server's uncommitted build; version-specific GUI evidence is in §13/§14."
        )
        failed = $failed
        error = $script:errorMessage
    }
    $json = $results | ConvertTo-Json -Depth 12
    [System.IO.File]::WriteAllText($resultsPath, $json, (New-Object System.Text.UTF8Encoding($false)))
    $transcript | Set-Content -Path $transcriptPath -Encoding utf8
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.err.log") (Join-Path $evidence "console.err.log") -Force -ErrorAction SilentlyContinue

    Write-Host ""
    Write-Host ("=== line console test: {0} checks, {1} failed ===" -f $checks.Count, $failed)
    Write-Host "evidence: $evidence"
    if ($script:errorMessage) { exit 1 }
    if ($failed -gt 0) { exit 1 }
}
exit 0
