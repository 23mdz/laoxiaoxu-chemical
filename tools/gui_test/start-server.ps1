# start-server.ps1 - starts the Chemical P3 dedicated server through the Forge
# development run (`gradlew runServer`), redirects its console to evidence and
# waits until it is ready and RCON answers.
#
# Usage:
#   pwsh -File tools/gui_test/start-server.ps1 [-RconPassword $env:CHEM_RCON_PASSWORD] [-TimeoutSeconds 240]
#
# Returns the gradle process object; the server can then be driven by
# tools/gui_test/rcon.ps1. Stop it with `stop` over RCON (run-server-test.ps1
# does that for you).

param(
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [int]$RconPort = 25575,
    [int]$Port = 25565,
    [int]$TimeoutSeconds = 240,
    [switch]$KeepAlive
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$evidence = Join-Path $PSScriptRoot "evidence\server"
New-Item -ItemType Directory -Force -Path $evidence | Out-Null
$consoleLog = Join-Path $evidence "console.log"
$errorLog = Join-Path $evidence "console.err.log"

# A stray listener would make Forge fail with "address already in use".
$listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($listener) {
    throw "port $Port is already in use by process $($listener[0].OwningProcess); stop it first"
}
if (Test-Path $consoleLog) { Remove-Item $consoleLog -Force }

# the headless self-test must not fire; this is a real dedicated server
Remove-Item Env:CHEMICAL_SELFTEST -ErrorAction SilentlyContinue

Write-Host "starting dedicated server (gradlew runServer) ..."
$process = Start-Process -FilePath (Join-Path $root "gradlew.bat") `
    -ArgumentList "runServer", "--console=plain" `
    -WorkingDirectory $root `
    -RedirectStandardOutput $consoleLog `
    -RedirectStandardError $errorLog `
    -PassThru -WindowStyle Hidden
$process.Id | Set-Content (Join-Path $evidence "server-process.pid") -Encoding ascii

$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$ready = $false
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 2
    if ($process.HasExited) {
        throw "server process exited while starting (see $consoleLog)"
    }
    if (Test-Path $consoleLog) {
        if (Select-String -Path $consoleLog -Pattern 'Done \(' -Quiet -ErrorAction SilentlyContinue) {
            $ready = $true
            break
        }
    }
}
if (-not $ready) { throw "server did not reach 'Done (' within ${TimeoutSeconds}s (see $consoleLog)" }

# wait for RCON to answer (it starts just after the world load)
. (Join-Path $PSScriptRoot "rcon.ps1")
$ctx = $null
$rconDeadline = (Get-Date).AddSeconds(60)
while ((Get-Date) -lt $rconDeadline) {
    try {
        $ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 3000
        break
    } catch {
        Start-Sleep -Seconds 2
    }
}
if (-not $ctx) { throw "RCON did not accept a connection on port $RconPort" }
$motd = Send-RconCommand $ctx "list"
Disconnect-Rcon $ctx

Write-Host "server ready; RCON: $($motd -join ' ')"
Write-Host "console log: $consoleLog"
if ($KeepAlive) {
    # keep the server (and its gradle wrapper) alive for the caller; the script
    # returns when the server is stopped, e.g. with the RCON command "stop"
    Write-Host "SERVER_READY $((Get-Date).ToString('s'))"
    Wait-Process -Id $process.Id
    Write-Host "SERVER_STOPPED $((Get-Date).ToString('s'))"
}
return $process
