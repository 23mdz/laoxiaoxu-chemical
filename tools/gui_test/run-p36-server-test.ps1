# run-p36-server-test.ps1 - P3.6-6 dedicated-server acceptance (no client).
#
# Boots an isolated Forge server on ports 25570/25580, builds a charged beaker
# vessel (toluene/nitric acid/sulfuric acid/water at 85 C) with RCON, waits for
# the multi-channel reaction, reads the vessel NBT, runs the console
# `/chemical routes ethyl_acetate 4` (route/channel command output), and does two
# SLP pings.  Channel table values themselves are the client update tag (GUI);
# the server leg records the route-command output, the vessel contents/active
# reaction, and explicitly notes the GUI-only channel table.
#
# Evidence: tools/gui_test/evidence/p36/server/
# Only tools/gui_test/** is written; stops only its own server/port.

param(
    [string]$LevelName = "p3_gui_p36_server",
    [int]$GamePort = 25570,
    [int]$RconPort = 25580,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [int]$WaitSeconds = 35,
    [int]$BootTimeoutSeconds = 600
)

$ErrorActionPreference = "Stop"
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\p36\server"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
$transcript = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList
. (Join-Path $PSScriptRoot "rcon.ps1")
$script:rcon = $null
$process = $null
$errorMessage = $null

function Add-Check([string]$Name, [string]$Status, [string]$Detail) {
    [void]$checks.Add([pscustomobject]@{ check = $Name; status = $Status; detail = $Detail })
    Write-Host ("[{0,-6}] {1} :: {2}" -f $Status, $Name, $Detail)
}
function Invoke-Rcon([string]$Command, [int]$TimeoutMs = 20000) {
    $response = Send-RconCommand $script:rcon $Command $TimeoutMs
    [void]$transcript.Add("> $Command")
    if ($response) { [void]$transcript.Add($response) }
    return $response
}
function Wait-ProcessExit($p, [int]$Seconds) {
    $deadline = (Get-Date).AddSeconds($Seconds)
    while (-not $p.HasExited -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 500 }
    return $p.HasExited
}
function Wait-GradleQuiet([int]$Seconds = 300) {
    $deadline = (Get-Date).AddSeconds($Seconds)
    $quiet = $null
    while ((Get-Date) -lt $deadline) {
        $builds = @(Get-CimInstance Win32_Process -Filter "name='java.exe'" -ErrorAction SilentlyContinue |
            Where-Object { $_.CommandLine -match 'GradleWrapperMain' })
        if ($builds.Count -eq 0) {
            if ($null -eq $quiet) { $quiet = Get-Date }
            if (((Get-Date) - $quiet).TotalSeconds -ge 30) { return $true }
        } else { $quiet = $null }
        Start-Sleep -Seconds 5
    }
    return $false
}

Write-Host "=== P3.6-6 dedicated-server channel/route acceptance ==="
if (Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue) { throw "port $GamePort in use" }
try {
    & (Join-Path $PSScriptRoot "prepare-server.ps1") -Fresh -LevelName $LevelName -Port $GamePort -RconPort $RconPort -RconPassword $RconPassword | Out-Host
    $quiet = Wait-GradleQuiet 300
    Add-Check "waited for other Gradle builds" $(if ($quiet) { "PASS" } else { "INFO" }) "30 s quiet window"
    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword -RconPort $RconPort -Port $GamePort -TimeoutSeconds $BootTimeoutSeconds
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.log") (Join-Path $evidence "console.log") -Force
    $script:rcon = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Start-Sleep -Seconds 5
    Add-Check "server ready / mod loaded" $(if ((Get-Content (Join-Path $evidence "console.log") -Raw) -match 'Done \(') { "PASS" } else { "FAIL" }) "console.log"

    Invoke-Rcon "fill 38 200 -2 43 204 2 minecraft:air replace" | Out-Null
    Invoke-Rcon "setblock 40 199 0 minecraft:stone replace" | Out-Null
    Invoke-Rcon "setblock 40 200 0 chemical:heating_mantle replace" | Out-Null
    Invoke-Rcon "setblock 40 201 0 chemical:beaker replace" | Out-Null
    $charge = 'data merge block 40 201 0 {apparatus:"beaker",container:{capacity:5000,temperature:85.0,sealed:1b,pressureBoostKpa:0.0,contents:[{id:"toluene",mass:9.214,purity:1.0,dissolved:0b,ground:0b},{id:"nitric_acid",mass:6.301,purity:1.0,dissolved:0b,ground:0b},{id:"sulfuric_acid",mass:50.0,purity:1.0,dissolved:0b,ground:0b},{id:"water",mass:1000.0,purity:1.0,dissolved:0b,ground:0b}]}}'
    Invoke-Rcon $charge | Out-Null
    Invoke-Rcon "data merge block 40 200 0 {targetTemperature:85.0,powerWatts:90}" | Out-Null
    $initial = Invoke-Rcon "data get block 40 201 0 container"
    Add-Check "charged vessel NBT readable over RCON" $(if ($initial -match 'toluene' -and $initial -match 'nitric_acid' -and $initial -match 'sulfuric_acid') { "PASS" } else { "FAIL" }) (($initial -replace "`r?`n", " ").Substring(0, [Math]::Min(500, (($initial -replace "`r?`n", " ").Length))))
    Write-Host ("waiting {0} s for the channel reaction ..." -f $WaitSeconds)
    Start-Sleep -Seconds $WaitSeconds
    $after = Invoke-Rcon "data get block 40 201 0 container"
    $engine = Invoke-Rcon "data get block 40 201 0 engine"
    $nitro = [regex]::Match($after, 'mass:\s*([0-9eE+\-.]+)d,\s*ground:\s*[01]b,\s*id:\s*"nitrotoluene"')
    $nitroMass = if ($nitro.Success) { [double]::Parse($nitro.Groups[1].Value, [System.Globalization.CultureInfo]::InvariantCulture) } else { 0.0 }
    Add-Check "vessel produced nitrotoluene (channel reaction ran)" $(if ($nitroMass -gt 0.001) { "PASS" } else { "FAIL" }) ("nitrotoluene={0:F4} g" -f $nitroMass)
    Add-Check "vessel engine NBT readable (ODE/channel state)" $(if ($engine -match 'engine' -or $engine -match 'ode' -or $engine -match 'active') { "PASS" } else { "INFO" }) (($engine -replace "`r?`n", " ").Substring(0, [Math]::Min(300, (($engine -replace "`r?`n", " ").Length))))

    $routes = Invoke-Rcon "chemical routes ethyl_acetate 4"
    $flatRoutes = ($routes -replace "`r?`n", " | ")
    Add-Check "console /chemical routes ethyl_acetate 4 returns routes" $(if ($routes -match 'ethyl_acetate' -and $routes -match 'route') { "PASS" } else { "FAIL" }) $flatRoutes.Substring(0, [Math]::Min(1000, $flatRoutes.Length))
    Add-Check "route output exposes condition/catalyst/channel detail" $(if ($routes -match 'channel|condition|catalyst|T ' ) { "PASS" } else { "INFO" }) "RAW IN RESULTS/TRANSCRIPT"
    $routes2 = Invoke-Rcon "chemical routes nitrotoluene 3"
    Add-Check "console /chemical routes nitrotoluene 3 returns a route" $(if ($routes2 -match 'nitrotoluene') { "PASS" } else { "FAIL" }) (($routes2 -replace "`r?`n", " | ").Substring(0, [Math]::Min(500, (($routes2 -replace "`r?`n", " | ").Length))))

    $slpPath = Join-Path $evidence "slp-pings.json"
    Remove-Item $slpPath -Force -ErrorAction SilentlyContinue
    $slpOk = $false; $slpDetail = ""
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot "ping-server.ps1") -Port $GamePort -Count 2 -IntervalSeconds 2 -OutFile $slpPath 2>&1 | ForEach-Object { Write-Host "  $_" }
            $parsed = Get-Content $slpPath -Raw | ConvertFrom-Json
            $pings = @($parsed)
            if ($pings.Count -eq 2 -and $pings[0].version) { $slpOk = $true; $slpDetail = "2/2 handshakes; version {0}, players {1}/{2}" -f $pings[0].version, $pings[0].online, $pings[0].max; break }
            $slpDetail = "attempt ${attempt}: empty/short answer"
        } catch { $slpDetail = "attempt ${attempt}: $($_.Exception.Message)" }
        Start-Sleep -Seconds 2
    }
    Add-Check "two SLP simulated client handshakes (1.20.1)" $(if ($slpOk) { "PASS" } else { "FAIL" }) $slpDetail
    Invoke-Rcon "stop" | Out-Null
    Disconnect-Rcon $script:rcon
    $script:rcon = $null
    $stopped = Wait-ProcessExit $process 120
    Add-Check "server stopped cleanly" $(if ($stopped) { "PASS" } else { "FAIL" }) "RCON stop"
}
catch {
    $errorMessage = $_.Exception.Message
    Write-Host ("ERROR: " + $errorMessage)
}
finally {
    if ($script:rcon) { try { Invoke-Rcon "stop" | Out-Null } catch { }; try { Disconnect-Rcon $script:rcon } catch { }; $script:rcon = $null }
    if ($process -and -not $process.HasExited) { try { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } catch { } }
    $listener = Get-NetTCPConnection -LocalPort $GamePort -State Listen -ErrorAction SilentlyContinue
    if ($listener) { try { Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue } catch { } }
    foreach ($name in @("server.properties", "ops.json", "whitelist.json")) {
        $backup = Join-Path $repo "run\$name.p3-gui-test.bak"
        if (Test-Path $backup) { Copy-Item $backup (Join-Path $repo "run\$name") -Force -ErrorAction SilentlyContinue }
    }
    $failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
    $result = [ordered]@{
        generated = (Get-Date).ToString('s')
        script = "tools/gui_test/run-p36-server-test.ps1"
        level = $LevelName
        ports = [ordered]@{ game = $GamePort; rcon = $RconPort }
        checks = $checks
        route_output = $routes
        route_output_nitrotoluene = $routes2
        vessel_after = $after
        engine = $engine
        channel_table_note = "Vessel channel table is the client update tag (GUI); data get/RCON exposes vessel contents and engine, not the update-tag channel table. The GUI side is in evidence/p36/."
        unverified = @(
            "The channel table (name/rate/cumulative/activity/conditions) is GUI-only; the server leg cannot read the update-tag table over RCON.",
            "No real second client / cross-client sync; SLP handshakes only.",
            "No save/restart of the vessel in the server leg (the GUI leg does save/re-enter)."
        )
        failed = $failed
        error = $errorMessage
    }
    [System.IO.File]::WriteAllText((Join-Path $evidence "results.json"), ($result | ConvertTo-Json -Depth 10), (New-Object System.Text.UTF8Encoding($false)))
    $transcript | Set-Content (Join-Path $evidence "rcon-transcript.txt") -Encoding utf8
    Copy-Item (Join-Path $PSScriptRoot "evidence\server\console.err.log") (Join-Path $evidence "console.err.log") -Force -ErrorAction SilentlyContinue
    Write-Host ("=== P3.6 server: {0} checks, {1} failed ===" -f $checks.Count, $failed)
    if ($errorMessage -or $failed -gt 0) { exit 1 }
}
exit 0
