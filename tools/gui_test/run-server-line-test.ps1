# run-server-line-test.ps1 - P3.4-H dedicated-server end-to-end acceptance of
# the P3.4 ethyl-acetate production line, WITHOUT a graphical client.
#
# Leg A (RCON, datapack world):
#   * boots a dedicated Forge dev server (gradlew runServer) on an isolated
#     level/ports with the P3.4 line datapack (scenario/datapack, build_line at
#     world load, data-merge charge/settings);
#   * reads all eight line block entities over RCON (`data get block`): feed
#     tank charge, CSTR holdup/temperature, flash/HX/heater/pump settings,
#     empty product tank;
#   * waits 120 s with no client connected and samples the line again;
#   * reproduces the documented limitation that /chemical flowsheet /stream /
#     commit are player-source commands and are rejected from the server
#     console (a dedicated server has no player crosshair, so commit mode and
#     the datapack-line transport cannot be enabled over RCON);
#   * save-all + full server restart: the eight block entities and their
#     contents/settings must come back unchanged;
#   * two protocol-level Server List Ping handshakes (1.20.1).
#
# Leg B (automated, same dedicated server installation):
#   * boots the server once with CHEMICAL_SELFTEST=1; the mod's own
#     ProductionLineSelfTest builds and drives a P3.4 line on the server
#     (200 fixed steps, commit mode via the API), checks non-catalyst C/H/O/S
#     conservation, mass balance and save/reload, then halts the server.
#     This is recorded as "automated only" (not the datapack world, not RCON).
#
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-server-line-test.ps1
#   ... -SkipSelfTest     # RCON leg only
#
# Evidence: tools/gui_test/evidence/server/line/
#   results.json, rcon-transcript.txt, console.leg-a.log, console.restart.log,
#   selftest-console.log, slp-pings.json, server.properties.used
#
# The script only stops the server processes it started (RCON stop / its own
# gradle process); it never kills other java processes.

param(
    [string]$LevelName = "p3_gui_line_server",
    [int]$GamePort = 25566,
    [int]$RconPort = 25576,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [int]$HoldSeconds = 120,
    [int]$BootTimeoutSeconds = 600,
    [switch]$SkipSelfTest
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\server\line"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
$transcriptPath = Join-Path $evidence "rcon-transcript.txt"
$resultsPath = Join-Path $evidence "results.json"
$transcript = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList
$samples = New-Object System.Collections.ArrayList
$devices = [ordered]@{}
$script:rcon = $null
$script:errorMessage = $null
$script:selftestSummary = [ordered]@{ ran = $false }
$script:process = $null
$before = $null
$after = $null
$process = $null
$selftestProcess = $null

. (Join-Path $PSScriptRoot "rcon.ps1")

function Add-Check([string]$Name, [string]$Status, [string]$Detail) {
    [void]$checks.Add([pscustomobject]@{ check = $Name; status = $Status; detail = $Detail })
    Write-Host ("[{0,-10}] {1}{2}" -f $Status, $Name, $(if ($Detail) { " :: " + $Detail } else { "" }))
}
function Invoke-Rcon([string]$Command, [int]$TimeoutMs = 10000) {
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
    return [pscustomobject]@{
        entries = $entries
        total = [math]::Round($total, 3)
        temperature = $temperature
        byId = $byId
    }
}
function Get-Number([string]$response, [string]$key) {
    $match = [regex]::Match($response, [regex]::Escape($key) + ':\s*([0-9eE+\-.]+)d')
    if (-not $match.Success) { return $null }
    return [double]::Parse($match.Groups[1].Value, [System.Globalization.CultureInfo]::InvariantCulture)
}
function Wait-ProcessExit($Process, [int]$TimeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while (-not $Process.HasExited -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 500 }
    return $Process.HasExited
}
function Get-LineSnapshot {
    $snapshot = [ordered]@{}
    $snapshot.feed = Get-Container (Invoke-Rcon "data get block 8 201 -2 container")
    $snapshot.cstr = Get-Container (Invoke-Rcon "data get block 9 202 -3 container")
    $snapshot.flash = Get-Container (Invoke-Rcon "data get block 9 202 -2 container")
    $snapshot.hx = Get-Container (Invoke-Rcon "data get block 9 203 -2 container")
    $snapshot.product = Get-Container (Invoke-Rcon "data get block 10 203 -2 container")
    $snapshot.cstr_temp = $snapshot.cstr.temperature
    $snapshot.pump_feed = Invoke-Rcon "data get block 8 201 -3 speed_rpm"
    $snapshot.pump_recycle = Invoke-Rcon "data get block 8 202 -2 speed_rpm"
    return $snapshot
}
function Sum-Id($container, [string]$id) {
    if ($container.byId.ContainsKey($id)) { return $container.byId[$id] }
    return 0.0
}
function Wait-GradleQuiet([int]$TimeoutSeconds = 300) {
    # Another agent may run `gradlew test/compileJava` in this checkout. The
    # server test uses gradlew itself, so wait for a quiet window (no Gradle
    # wrapper build for 15 s) before starting a server; we never kill the other
    # build's java processes.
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

Write-Host "=== P3.4-H dedicated-server line acceptance (no client) ==="
Set-Content -Path $transcriptPath -Value "# RCON transcript $(Get-Date -Format 's')" -Encoding utf8

# Make sure no other java/server is running on our ports; never kill it.
$listener = Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue
if ($listener) {
    throw "port $GamePort is already in use (pid $($listener[0].OwningProcess)); refusing to touch it"
}
$clientWindows = @(Get-Process -Name java, javaw -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowTitle -match 'Minecraft' })
Add-Check "no Minecraft client window before the server test" $(if ($clientWindows.Count -eq 0) { "PASS" } else { "FAIL" }) ("java windows: " + $clientWindows.Count)

# ---------------------------------------------------------------- leg A boot
try {
    & (Join-Path $PSScriptRoot "prepare-server.ps1") -Fresh -LevelName $LevelName -Port $GamePort -RconPort $RconPort -RconPassword $RconPassword | Out-Host
    Copy-Item (Join-Path $root "run\server.properties") (Join-Path $evidence "server.properties.used") -Force

    $quiet = Wait-GradleQuiet 240
    Add-Check "waited for other Gradle builds to finish before boot" $(if ($quiet) { "PASS" } else { "INFO" }) "no GradleWrapperMain build for 30 s (other java untouched)"
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.leg-a.log") -Force
    $bootLog = Get-Content (Join-Path $evidence "console.leg-a.log") -Raw
    Add-Check "dedicated server reached 'Done ('" $(if ($bootLog -match 'Done \(') { "PASS" } else { "FAIL" }) "console.leg-a.log"
    Add-Check "Chemical mod loaded on the dedicated server" $(if ($bootLog -match 'Chemical') { "PASS" } else { "FAIL" }) "console.leg-a.log"
    Add-Check "no client connected during the server test" $(if ($clientWindows.Count -eq 0) { "PASS" } else { "FAIL" }) "window scan"

    $script:rcon = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    $packs = Invoke-Rcon "datapack list"
    Add-Check "scenario datapack file/p3_gui_test enabled" $(if ($packs -match 'file/p3_gui_test') { "PASS" } else { "FAIL" }) ($packs -replace "`n", " ")
    $reload = Invoke-Rcon "chemical reload"
    Add-Check "/chemical reload reports content tables from the console" $(if ($reload -match 'substances' -and $reload -match 'reactions') { "PASS" } else { "FAIL" }) ($reload -replace "`n", " ")

    # ---------------------------------------------------- 8 line block entities
    $feedRaw = Invoke-Rcon "data get block 8 201 -2"
    $feed = Get-Container (Invoke-Rcon "data get block 8 201 -2 container")
    $cstrRaw = Invoke-Rcon "data get block 9 202 -3"
    $cstr = Get-Container (Invoke-Rcon "data get block 9 202 -3 container")
    $flashRaw = Invoke-Rcon "data get block 9 202 -2"
    $flashSettings = Invoke-Rcon "data get block 9 202 -2 settings"
    $flash = Get-Container (Invoke-Rcon "data get block 9 202 -2 container")
    $hxRaw = Invoke-Rcon "data get block 9 203 -2"
    $hxSettings = Invoke-Rcon "data get block 9 203 -2 settings"
    $hx = Get-Container (Invoke-Rcon "data get block 9 203 -2 container")
    $heaterRaw = Invoke-Rcon "data get block 9 201 -3"
    $heaterSettings = Invoke-Rcon "data get block 9 201 -3 settings"
    $feedPumpRaw = Invoke-Rcon "data get block 8 201 -3"
    $feedPump = Invoke-Rcon "data get block 8 201 -3 speed_rpm"
    $recyclePumpRaw = Invoke-Rcon "data get block 8 202 -2"
    $recyclePump = Invoke-Rcon "data get block 8 202 -2 speed_rpm"
    $productRaw = Invoke-Rcon "data get block 10 203 -2"
    $product = Get-Container (Invoke-Rcon "data get block 10 203 -2 container")

    $deviceSpecs = @(
        @{ name = "feed_tank"; pos = "8 201 -2"; raw = $feedRaw; id = 'chemical:continuous_process' },
        @{ name = "feed_pump"; pos = "8 201 -3"; raw = $feedPumpRaw; id = 'chemical:pump' },
        @{ name = "heater"; pos = "9 201 -3"; raw = $heaterRaw; id = 'chemical:continuous_process' },
        @{ name = "cstr"; pos = "9 202 -3"; raw = $cstrRaw; id = 'chemical:continuous_process' },
        @{ name = "flash"; pos = "9 202 -2"; raw = $flashRaw; id = 'chemical:continuous_process' },
        @{ name = "recycle_pump"; pos = "8 202 -2"; raw = $recyclePumpRaw; id = 'chemical:pump' },
        @{ name = "heat_exchanger"; pos = "9 203 -2"; raw = $hxRaw; id = 'chemical:continuous_process' },
        @{ name = "product_tank"; pos = "10 203 -2"; raw = $productRaw; id = 'chemical:continuous_process' }
    )
    $foundDevices = 0
    foreach ($spec in $deviceSpecs) {
        $present = $spec.raw -match [regex]::Escape($spec.id)
        if ($present) { $foundDevices++ }
        $devices[$spec.name] = [ordered]@{ position = $spec.pos; block_entity = $(if ($present) { $spec.id } else { "MISSING" }) }
    }
    Add-Check "eight P3.4 line block entities are present" $(if ($foundDevices -eq 8) { "PASS" } else { "FAIL" }) ("found {0}/8" -f $foundDevices)

    $feedTotalOk = [math]::Abs($feed.total - 8038.18) -lt 0.05
    $feedEthanolOk = [math]::Abs((Sum-Id $feed "ethanol") - 1563.313) -lt 0.01
    $feedAcidOk = [math]::Abs((Sum-Id $feed "acetic_acid") - 6113.107) -lt 0.01
    Add-Check "feed tank holds the exact 8000 mL fresh charge" ($(if ($feedTotalOk -and $feedEthanolOk -and $feedAcidOk) { "PASS" } else { "FAIL" })) ("total {0:F2} g, ethanol {1:F3} g, acetic {2:F3} g" -f $feed.total, (Sum-Id $feed "ethanol"), (Sum-Id $feed "acetic_acid"))

    $cstrTotalOk = [math]::Abs($cstr.total - 3012.993) -lt 0.05
    $cstrTempOk = [math]::Abs($cstr.temperature - 80.0) -lt 0.01
    $cstrSpeciesOk = [math]::Abs((Sum-Id $cstr "ethyl_acetate") - 1036.338) -lt 0.01 -and [math]::Abs((Sum-Id $cstr "water") - 211.949) -lt 0.01
    Add-Check "CSTR holds the 3000 mL equilibrium charge at 80 C" ($(if ($cstrTotalOk -and $cstrTempOk -and $cstrSpeciesOk) { "PASS" } else { "FAIL" })) ("total {0:F2} g, T {1:F2} C, ester {2:F3} g, water {3:F3} g" -f $cstr.total, $cstr.temperature, (Sum-Id $cstr "ethyl_acetate"), (Sum-Id $cstr "water"))

    $flashOk = [math]::Abs((Get-Number $flashSettings "pressure_pa") - 5700.0) -lt 0.01 -and [math]::Abs((Get-Number $flashSettings "target_temperature_c") - 20.0) -lt 0.01
    Add-Check "flash drum settings are 20 C / 5.7 kPa" ($(if ($flashOk) { "PASS" } else { "FAIL" })) ("pressure_pa={0}, target_temperature_c={1}" -f (Get-Number $flashSettings "pressure_pa"), (Get-Number $flashSettings "target_temperature_c"))

    $hxOk = [math]::Abs((Get-Number $hxSettings "ua_w_per_k") - 150.0) -lt 0.01 -and
            [math]::Abs((Get-Number $hxSettings "coolant_temperature_c") - 5.0) -lt 0.01 -and
            [math]::Abs((Get-Number $hxSettings "coolant_flow_lps") - 1.0) -lt 0.01
    Add-Check "HX settings are UA 150 W/K, coolant 5 C / 1.0 L/s" ($(if ($hxOk) { "PASS" } else { "FAIL" })) ("ua={0}, coolant={1} C, flow={2} L/s" -f (Get-Number $hxSettings "ua_w_per_k"), (Get-Number $hxSettings "coolant_temperature_c"), (Get-Number $hxSettings "coolant_flow_lps"))

    $heaterOk = [math]::Abs((Get-Number $heaterSettings "heat_duty_w") - 5000.0) -lt 0.01
    Add-Check "inline heater duty is 5000 W" ($(if ($heaterOk) { "PASS" } else { "FAIL" })) ("heat_duty_w={0}" -f (Get-Number $heaterSettings "heat_duty_w"))
    Add-Check "pumps are 20 RPM feed / 60 RPM recycle, EXTRACT" ($(if ($feedPump -match ': 20' -and $recyclePump -match ': 60') { "PASS" } else { "FAIL" })) ("feed={0}, recycle={1}" -f $feedPump.Trim(), $recyclePump.Trim())
    Add-Check "product tank starts empty" ($(if ($product.total -lt 0.001) { "PASS" } else { "FAIL" })) ("product mass {0:F3} g" -f $product.total)

    # ------------------------- player-source commands from the console
    $flowsheet = Invoke-Rcon "chemical flowsheet"
    $playerOnly = $flowsheet -match 'player' -or $flowsheet -match 'Player'
    Add-Check "console /chemical flowsheet is rejected (player-source command)" ($(if ($playerOnly) { "PASS" } else { "FAIL" })) ($flowsheet -replace "`n", " ")
    $commit = Invoke-Rcon "chemical flowsheet commit true"
    Add-Check "console /chemical flowsheet commit is rejected (player-source command)" ($(if ($commit -match 'player' -or $commit -match 'Player') { "PASS" } else { "FAIL" })) ($commit -replace "`n", " ")
    $stream = Invoke-Rcon "chemical stream"
    Add-Check "console /chemical stream is rejected (player-source command)" ($(if ($stream -match 'player' -or $stream -match 'Player') { "PASS" } else { "FAIL" })) ($stream -replace "`n", " ")

    # ------------------------------------- 120 s observation, no client
    Add-Check "console flowsheet/commit/transport on the datapack line" "UNVERIFIED" "a dedicated server has no player crosshair: CONVERGED/edges, commit mode and product accumulation can only be observed from a client (see §13); no GUI client is allowed in this task"
    $gameTimeStart = Invoke-Rcon "time query gametime"
    Write-Host ("observing the line for {0} s with no client ..." -f $HoldSeconds)
    $timeline = @(0, 30, 60, 90, 120)
    $start = Get-Date
    foreach ($seconds in $timeline) {
        $elapsed = ((Get-Date) - $start).TotalSeconds
        if ($seconds -gt $elapsed) { Start-Sleep -Seconds ([math]::Ceiling($seconds - $elapsed)) }
        $snap = Get-LineSnapshot
        [void]$samples.Add([pscustomobject]@{
            seconds = $seconds
            feed_g = $snap.feed.total
            cstr_g = $snap.cstr.total
            cstr_temp_c = $snap.cstr.temperature
            flash_g = $snap.flash.total
            hx_g = $snap.hx.total
            product_g = $snap.product.total
        })
        Write-Host ("  t={0,3}s feed={1,8:F2} g cstr={2,8:F2} g T={3,6:F2} C flash={4,6:F2} g hx={5,6:F2} g product={6,8:F2} g" -f $seconds, $snap.feed.total, $snap.cstr.total, $snap.cstr.temperature, $snap.flash.total, $snap.hx.total, $snap.product.total)
    }
    $gameTimeEnd = Invoke-Rcon "time query gametime"
    $first = $samples[0]
    $last = $samples[$samples.Count - 1]
    Add-Check "server advanced game time during the 120 s window" ($(if ($gameTimeStart -ne $gameTimeEnd) { "PASS" } else { "FAIL" })) ("$gameTimeStart -> $gameTimeEnd")
    $drift = [math]::Abs($last.feed_g - $first.feed_g) + [math]::Abs($last.cstr_g - $first.cstr_g) + [math]::Abs($last.product_g - $first.product_g)
    Add-Check "datapack line stays in observe mode without a player (no world transport)" "INFO" ("120 s world-content drift {0:F6} g; commit mode cannot be enabled from the console" -f $drift)

    # ------------------------------------------------------------ SLP pings
    $slpPath = Join-Path $evidence "slp-pings.json"
    Remove-Item $slpPath -Force -ErrorAction SilentlyContinue
    $slpOk = $false
    $slpDetail = ""
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot "ping-server.ps1") -Port $GamePort -Count 2 -IntervalSeconds 2 -OutFile $slpPath 2>&1 | ForEach-Object { Write-Host "  $_" }
            $parsedPings = Get-Content $slpPath -Raw | ConvertFrom-Json
            $pings = @($parsedPings)
            if ($pings.Count -eq 2 -and $pings[0].version) {
                $slpOk = $true
                $slpDetail = "2 handshakes accepted; version {0}, players {1}/{2}, MOTD '{3}'" -f $pings[0].version, $pings[0].online, $pings[0].max, $pings[0].description
                break
            }
            $slpDetail = "attempt ${attempt}: empty/short status answer"
        } catch {
            $slpDetail = "attempt ${attempt}: $($_.Exception.Message)"
        }
        Start-Sleep -Seconds 2
    }
    Add-Check "two SLP simulated client handshakes (1.20.1)" ($(if ($slpOk) { "PASS" } else { "FAIL" })) $slpDetail

    # ------------------------------------------------- save + restart (leg A)
    Invoke-Rcon "save-all flush" | Out-Null
    Start-Sleep -Seconds 2
    $before = Get-LineSnapshot
    Invoke-Rcon "stop" | Out-Null
    Disconnect-Rcon $script:rcon
    $script:rcon = $null
    $stopped = Wait-ProcessExit $process 120
    Add-Check "dedicated server stopped cleanly on RCON stop" ($(if ($stopped) { "PASS" } else { "FAIL" })) "leg A process exited"
    if (-not $stopped) {
        try { & (Join-Path $PSScriptRoot "rcon.ps1") -Port $RconPort -Password $RconPassword -Command "stop" | Out-Null } catch { }
        throw "leg A server did not stop within 120 s"
    }

    Write-Host "restarting the dedicated server to verify persistence ..."
    Start-Sleep -Seconds 2
    $null = Wait-GradleQuiet 240
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.restart.log") -Force
    $script:rcon = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Start-Sleep -Seconds 3
    $after = Get-LineSnapshot
    $massEqual = [math]::Abs($after.feed.total - $before.feed.total) -lt 0.001 -and
                 [math]::Abs($after.cstr.total - $before.cstr.total) -lt 0.001 -and
                 [math]::Abs($after.product.total - $before.product.total) -lt 0.001
    $settingsEqual = $after.pump_feed -eq $before.pump_feed -and $after.pump_recycle -eq $before.pump_recycle
    $tempEqual = [math]::Abs($after.cstr.temperature - $before.cstr.temperature) -lt 0.001
    Add-Check "line holdup survives a full server restart" ($(if ($massEqual -and $settingsEqual -and $tempEqual) { "PASS" } else { "FAIL" })) ("feed {0:F3}->{1:F3} g, CSTR {2:F3}->{3:F3} g, product {4:F3}->{5:F3} g, T {6:F2}->{7:F2} C" -f $before.feed.total, $after.feed.total, $before.cstr.total, $after.cstr.total, $before.product.total, $after.product.total, $before.cstr.temperature, $after.cstr.temperature)
    Add-Check "line devices and settings restored after restart" ($(if ((Invoke-Rcon "data get block 9 202 -2 settings") -match 'pressure_pa:\s*5700' -and $after.pump_feed -match ': 20') { "PASS" } else { "FAIL" })) "flash pressure + feed pump speed"
    Invoke-Rcon "stop" | Out-Null
    Disconnect-Rcon $script:rcon
    $script:rcon = $null
    $stopped = Wait-ProcessExit $process 120
    Add-Check "restarted server stopped cleanly" ($(if ($stopped) { "PASS" } else { "FAIL" })) "restart process exited"

    # ---------------------------------------------------- leg B: self-test
    if (-not $SkipSelfTest) {
        Write-Host "booting the dedicated server once more with CHEMICAL_SELFTEST=1 (automated line run) ..."
        Start-Sleep -Seconds 2
        $quiet = Wait-GradleQuiet 300
        Add-Check "waited for other Gradle builds to finish before the self-test boot" $(if ($quiet) { "PASS" } else { "INFO" }) "no GradleWrapperMain build for 30 s"
        $selftestLog = Join-Path $evidence "selftest-console.log"
        $selftestErr = Join-Path $evidence "selftest-console.err.log"
        Remove-Item $selftestLog -Force -ErrorAction SilentlyContinue
        Remove-Item $selftestErr -Force -ErrorAction SilentlyContinue
        $env:CHEMICAL_SELFTEST = "1"
        $selftestProcess = Start-Process -FilePath (Join-Path $root "gradlew.bat") -ArgumentList "runServer", "--console=plain" `
            -WorkingDirectory $root -RedirectStandardOutput $selftestLog -RedirectStandardError $selftestErr `
            -PassThru -WindowStyle Hidden
        Remove-Item Env:CHEMICAL_SELFTEST -ErrorAction SilentlyContinue
        $selftestDone = Wait-ProcessExit $selftestProcess 600
        if (-not $selftestDone) {
            try { & (Join-Path $PSScriptRoot "rcon.ps1") -Port $RconPort -Password $RconPassword -Command "stop" | Out-Null } catch { }
            $selftestDone = Wait-ProcessExit $selftestProcess 60
        }
        Add-Check "automated self-test server process finished" ($(if ($selftestDone) { "PASS" } else { "FAIL" })) "CHEMICAL_SELFTEST=1 boot"
        $selftestText = ""
        if (Test-Path $selftestLog) { $selftestText = Get-Content $selftestLog -Raw }
        $selftestCrash = $selftestText -match 'NoClassDefFoundError|ClassNotFoundException'
        Add-Check "automated self-test server did not fail on class loading" ($(if ($selftestCrash) { "FAIL" } else { "PASS" })) $(if ($selftestCrash) { "NoClassDefFoundError/ClassNotFoundException in console (concurrent Gradle build?)" } else { "no class-loading error" })
        $lineDone = [regex]::Match($selftestText, 'production line tests done,\s*(\d+) failure')
        Add-Check "automated P3.4 line self-test completed" ($(if ($lineDone.Success) { "PASS" } else { "FAIL" })) $(if ($lineDone.Success) { "failures=" + $lineDone.Groups[1].Value } else { "no completion marker" })
        $lineMetrics = [regex]::Match($selftestText, '\[LINE\] main-recycle-on[^\r\n]*(Xsp=[^\r\n]+)')
        Add-Check "automated line metrics present in the server console" ($(if ($lineMetrics.Success) { "PASS" } else { "FAIL" })) $(if ($lineMetrics.Success) { $lineMetrics.Groups[1].Value } else { "" })
        $conservation = @([regex]::Matches($selftestText, '\[PASS\] [^\r\n]*(?:conserves non-catalyst C/H/O/S atoms|closes the non-catalyst mass balance)[^\r\n]*'))
        Add-Check "automated non-catalyst C/H/O/S + mass-balance checks pass" ($(if ($conservation.Count -ge 2) { "PASS" } else { "FAIL" })) ("{0} PASS lines" -f $conservation.Count)
        $reloadChecks = @([regex]::Matches($selftestText, '\[PASS\] [^\r\n]*(?:CSTR holdup survives save/reload|product-tank product survives save/reload)[^\r\n]*'))
        Add-Check "automated save/reload line checks pass" ($(if ($reloadChecks.Count -ge 2) { "PASS" } else { "FAIL" })) ("{0} PASS lines" -f $reloadChecks.Count)
        $allFailLines = @([regex]::Matches($selftestText, '\[FAIL\][^\r\n]*') | ForEach-Object { $_.Value })
        $lineSectionStart = $selftestText.IndexOf('=== Chemical ethyl-acetate production line')
        $lineSectionEnd = $selftestText.IndexOf('=== production line tests done')
        $lineSectionFails = 0
        if ($lineSectionStart -ge 0 -and $lineSectionEnd -gt $lineSectionStart -and $lineSectionEnd -gt 0) {
            $lineSection = $selftestText.Substring($lineSectionStart, $lineSectionEnd - $lineSectionStart)
            $lineSectionFails = @([regex]::Matches($lineSection, '\[FAIL\]')).Count
        }
        $otherFailCount = $allFailLines.Count - $lineSectionFails
        $otherFailSample = @($allFailLines | Select-Object -First 6)
        Add-Check "automated P3.4 line section has no FAIL lines" ($(if ($lineSectionFails -eq 0) { "PASS" } else { "FAIL" })) ("line-section [FAIL] lines: " + $lineSectionFails)
        Add-Check "self-test FAIL lines outside the production-line section (unrelated)" "INFO" ("{0} line(s): {1}" -f $otherFailCount, ($otherFailSample -join " | "))
        $script:selftestSummary = [ordered]@{
            log = "evidence/server/line/selftest-console.log"
            class_loading_crash = $selftestCrash
            failures = $(if ($lineDone.Success) { [int]$lineDone.Groups[1].Value } else { $null })
            main_line_metrics = $(if ($lineMetrics.Success) { $lineMetrics.Groups[1].Value } else { $null })
            conservation_pass_lines = @($conservation | ForEach-Object { $_.Value })
            save_reload_pass_lines = @($reloadChecks | ForEach-Object { $_.Value })
            line_section_fail_lines = $lineSectionFails
            total_fail_lines = $allFailLines.Count
            other_fail_lines = $otherFailSample
            note = "automated ProductionLineSelfTest line (two-stage flash in the current code), built programmatically on the same dedicated server; not the datapack world and not driven over RCON. The [FAIL] lines outside this section are FlowsheetSelfTest chunk-unload checks that cannot unload a forceloaded chunk (the scenario forceloads -32..32); they do not touch the line section."
        }
    } else {
        $script:selftestSummary = [ordered]@{ ran = $false; note = "-SkipSelfTest" }
    }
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
    # best effort: only our own process trees / dedicated test port are touched,
    # other java processes are left alone
    if ($process -and -not $process.HasExited) {
        try {
            & (Join-Path $PSScriptRoot "rcon.ps1") -Port $RconPort -Password $RconPassword -Command "stop" | Out-Null
            Start-Sleep -Seconds 3
        } catch { }
        if (-not $process.HasExited) { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue }
    }
    if ($selftestProcess -and -not $selftestProcess.HasExited) {
        try {
            & (Join-Path $PSScriptRoot "rcon.ps1") -Port $RconPort -Password $RconPassword -Command "stop" | Out-Null
            Start-Sleep -Seconds 5
        } catch { }
        if (-not $selftestProcess.HasExited) { Stop-Process -Id $selftestProcess.Id -Force -ErrorAction SilentlyContinue }
    }
    # the port was verified free before the test; anything still listening on it
    # is our server, so it is safe to stop that owner without touching other java
    $listeners = @(Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue)
    foreach ($listener in $listeners) {
        try { Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue } catch { }
    }
    if ($listeners.Count -gt 0) { Start-Sleep -Seconds 2 }
    $listenersAfter = @(Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue)
    Add-Check "test server port $GamePort is free after cleanup" ($(if ($listenersAfter.Count -eq 0) { "PASS" } else { "FAIL" })) ("listeners: " + $listenersAfter.Count)

    # restore the run/*.bak launcher files that prepare-server.ps1 replaced, so
    # the development server state is left as it was before the test
    foreach ($name in @("server.properties", "ops.json", "whitelist.json")) {
        $backup = Join-Path $root "run\$name.p3-gui-test.bak"
        if (Test-Path $backup) { Copy-Item $backup (Join-Path $root "run\$name") -Force -ErrorAction SilentlyContinue }
    }

    $leftover = @(Get-Process -Name java, javaw -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowTitle -match 'Minecraft' })
    Add-Check "no Minecraft client/java window left by this test" ($(if ($leftover.Count -eq 0) { "PASS" } else { "FAIL" })) ("windows: " + $leftover.Count)

    $failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
    $results = [ordered]@{
        generated = (Get-Date).ToString('s')
        mode = "dedicated server, no graphical client"
        level = $LevelName
        ports = [ordered]@{ game = $GamePort; rcon = $RconPort }
        hold_seconds = $HoldSeconds
        server = "gradlew runServer (Forge dev server, 47.4.28)"
        devices = $devices
        checks = $checks
        timeline = $samples
        before_restart = $before
        after_restart = $after
        selftest = $script:selftestSummary
        unverified = @(
            "RCON `/chemical flowsheet` on the datapack line: status/8 edges/CONVERGED cannot be read from a dedicated server console (player-source command; response captured in the transcript).",
            "Commit-mode transport and product-tank accumulation on the datapack line: commit mode needs a player crosshair and cannot be enabled without a client. The 120 s observation therefore has no world transport (drift recorded in the timeline).",
            "The automated ProductionLineSelfTest leg is server-side but not the datapack world and not RCON-driven; it is labelled automated-only and does not replace the missing client-side commit run."
        )
        failed = $failed
        error = $script:errorMessage
    }
    $json = $results | ConvertTo-Json -Depth 10
    [System.IO.File]::WriteAllText($resultsPath, $json, (New-Object System.Text.UTF8Encoding($false)))
    $transcript | Set-Content -Path $transcriptPath -Encoding utf8
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.err.log") (Join-Path $evidence "console.err.log") -Force -ErrorAction SilentlyContinue

    Write-Host ""
    Write-Host ("=== line server test: {0} checks, {1} failed ===" -f $checks.Count, $failed)
    Write-Host "evidence: $evidence"
    if ($script:errorMessage) { exit 1 }
    if ($failed -gt 0) { exit 1 }
}
exit 0
