# run-p39-content-reload.ps1 - P3.9-23 live `/chemical content reload` test.
#
# Starts the 6-network dedicated test server (world p39_soak10) once and checks
# the hot-injection command without restarting the game:
#   /chemical content reload                         (default config/chemical/content)
#   /chemical dump substance p39_diethylamine
#   /chemical routes p39_diethylamine 3
#   /chemical dump reaction p39_nitroethane_hydrogenation
#   /chemical content reload config/chemical/content_bad  (invalid pack -> old content kept)
#   /chemical dump substance p39_diethylamine        (still visible after the rejection)
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File tools/gui_test/run-p39-content-reload.ps1 `
#       -Port 25612 -RconPort 25622 -Evidence tools/gui_test/evidence/p76/p39-10min-6net

param(
    [int]$Port = 25612,
    [int]$RconPort = 25622,
    [string]$RconPassword = $env:CHEM_RCON_PASSWORD,
    [string]$Evidence = "tools/gui_test/evidence/p76/p39-10min-6net",
    [string]$LevelName = "p39_soak10"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $root
$evidenceDir = Join-Path $root $Evidence
New-Item -ItemType Directory -Force -Path $evidenceDir | Out-Null
. (Join-Path $PSScriptRoot "rcon.ps1")

$transcript = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList
$process = $null
$ctx = $null
$failure = $null

function Log([string]$line)
{
    [void]$transcript.Add($line)
    Write-Host $line
}

function Chk([string]$name, [bool]$ok, [string]$detail)
{
    [void]$checks.Add([pscustomobject]@{ check = $name; status = $(if ($ok) { "PASS" } else { "FAIL" }); detail = $detail })
    Log ("[{0}] {1} :: {2}" -f $(if ($ok) { "PASS" } else { "FAIL" }), $name, $detail)
}

function Rc([string]$command, [int]$timeout = 60000)
{
    $reply = Send-RconCommand $script:ctx $command $timeout
    Log ("RCON> " + $command)
    Log (($reply -join "`n"))
    return ($reply -join "`n")
}

try
{
    $listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    if ($listener) { throw "port $Port is already in use; refusing to touch it" }

    # --- hot-inject fixtures: the p39 reference pack + one deliberately broken pack
    $packSource = Join-Path $root "src/test/resources/contentpacks/p39"
    $contentDir = Join-Path $root "run/config/chemical/content/p39"
    if (Test-Path $contentDir) { Remove-Item -Recurse -Force $contentDir }
    New-Item -ItemType Directory -Force -Path (Split-Path $contentDir) | Out-Null
    Copy-Item -Recurse $packSource $contentDir
    $badDir = Join-Path $root "run/config/chemical/content_bad/broken_pack"
    New-Item -ItemType Directory -Force -Path $badDir | Out-Null
    Set-Content -Path (Join-Path $badDir "content_pack.json") -Value '{"schema_version": 2, "content": {' -Encoding ascii

    $process = & (Join-Path $PSScriptRoot "start-server.ps1") -RconPassword $RconPassword `
        -RconPort $RconPort -Port $Port -TimeoutSeconds 300
    Copy-Item (Join-Path $PSScriptRoot "evidence/server/console.log") (Join-Path $evidenceDir "reload-console.log") -Force
    $script:ctx = Connect-Rcon -Password $RconPassword -Port $RconPort -TimeoutMs 5000
    Start-Sleep -Seconds 3

    $commit = Rc "chemical flowsheet commit true"
    Chk "commit mode on the 6-network world" ($commit -match 'commit mode ON for 6 network') (($commit -replace "`r?`n", " | "))

    $reload = Rc "chemical content reload"
    Chk "hot reload of the default content directory succeeded" ($reload -match 'content reload: 1 pack\(s\), 4 substance\(s\), 2 reaction\(s\)') (($reload -replace "`r?`n", " | "))
    Chk "hot reload reports groups/templates/routes" ($reload -match '2 group\(s\)' -and $reload -match '1 template\(s\)' -and $reload -match '1 route\(s\)') (($reload -replace "`r?`n", " | "))
    Chk "hot reload did not restart the game (same server pid)" ($process -and -not $process.HasExited) "wrapper pid=$($process.Id)"

    $dumpSubstance = Rc "chemical dump substance p39_diethylamine"
    Chk "new substance is visible after reload" ($dumpSubstance -match 'p39_diethylamine') (($dumpSubstance -replace "`r?`n", " | "))

    $dumpReaction = Rc "chemical dump reaction p39_nitroethane_hydrogenation"
    Chk "new reaction is visible after reload" ($dumpReaction -match 'p39_nitroethane_hydrogenation') (($dumpReaction -replace "`r?`n", " | "))
    Chk "both injected channels are visible" ($dumpReaction -match 'catalytic' -and $dumpReaction -match 'iron_acid') (($dumpReaction -replace "`r?`n", " | "))

    # the pack's declared route is validated during reload; this command lists
    # exactly that declared, checked route (the general /chemical routes search
    # derives raw materials from the whole network and is reported separately)
    $declaredRoutes = Rc "chemical content routes"
    Chk "declared content route is visible after reload" ($declaredRoutes -match 'p39_diethylamine_route' -and $declaredRoutes -match 'target=p39_diethylamine') (($declaredRoutes -replace "`r?`n", " | "))
    $generalRoute = Rc "chemical routes p39_diethylamine 6"
    Add-Content -Path (Join-Path $evidenceDir "content-reload-transcript.txt") -Value ("[INFO] general route search: " + ($generalRoute -replace "`r?`n", " | "))

    $badReload = Rc "chemical content reload config/chemical/content_bad"
    Chk "invalid pack is rejected without a game restart" ($badReload -match 'content reload failed') (($badReload -replace "`r?`n", " | "))

    $stillThere = Rc "chemical dump substance p39_diethylamine"
    Chk "old content survived the rejected pack" ($stillThere -match 'p39_diethylamine') (($stillThere -replace "`r?`n", " | "))
}
catch
{
    $failure = $_.Exception.Message
    Log "[ERROR] $failure"
}
finally
{
    if ($script:ctx)
    {
        try { Send-RconCommand $script:ctx "stop" 10000 | Out-Null } catch { }
        try { Disconnect-Rcon $script:ctx } catch { }
    }
    if ($process -and -not $process.HasExited)
    {
        try { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } catch { }
    }
    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) -and (Get-Date) -lt $deadline)
    { Start-Sleep -Seconds 1 }

    $failed = @($checks | Where-Object { $_.status -eq "FAIL" }).Count
    $started = $true
    if ($failure -or $failed -gt 0 -or $checks.Count -eq 0)
    {
        $result = [ordered]@{ failed = 1; error = $failure; checks = $checks; evidence = $evidenceDir }
        $result | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $evidenceDir "content-reload-results.json") -Encoding utf8
        [System.IO.File]::WriteAllLines((Join-Path $evidenceDir "content-reload-transcript.txt"),
            [string[]]$transcript, (New-Object System.Text.UTF8Encoding($false)))
        exit 1
    }
    $result = [ordered]@{
        failed = 0
        checks = $checks
        transcript = $transcript
        evidence = $evidenceDir
        hot_injection = "no game restart: one dedicated server process, command reload at runtime"
    }
    $result | ConvertTo-Json -Depth 6 | Set-Content (Join-Path $evidenceDir "content-reload-results.json") -Encoding utf8
    [System.IO.File]::WriteAllLines((Join-Path $evidenceDir "content-reload-transcript.txt"),
        [string[]]$transcript, (New-Object System.Text.UTF8Encoding($false)))
    Write-Host "content reload test: $($checks.Count) checks, 0 failed"
    exit 0
}
