# prepare-client-world.ps1 - copies the prepared dedicated-server test world
# into the HMCL client instance so the real GUI client can open it in
# singleplayer (cheats enabled).
#
# The user's survival save (`新的世界`) is never touched. The test world is
# written as `saves/p3-gui-test`; run this again with -Force to refresh it.
#
# Prerequisite: run/test the world once on the dedicated server so it exists:
#     powershell -File tools/gui_test/prepare-server.ps1 -Fresh
#     powershell -File tools/gui_test/start-server.ps1     # wait for ready
#     ... then stop it (`rcon.ps1 -Command stop`)
#
# Usage:
#     powershell -File tools/gui_test/prepare-client-world.ps1 [-Force]

param(
    [string]$InstanceDir = "D:\hmcl\.minecraft\versions\ch-test",
    [string]$LevelName = "p3_gui_server",
    [string]$SaveName = "p3-gui-test",
    [switch]$Force
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$source = Join-Path $root "run\$LevelName"
$saves = Join-Path $InstanceDir "saves"
$target = Join-Path $saves $SaveName

if (-not (Test-Path (Join-Path $source "level.dat"))) {
    throw "test world not generated yet: $source (start the dedicated server once)"
}
if (-not (Test-Path $saves)) { throw "client instance has no saves directory: $saves" }
if ((Test-Path $target) -and -not $Force) {
    throw "$target already exists - pass -Force to refresh it"
}

if (Test-Path $target) { Remove-Item -Recurse -Force $target }
Write-Host "copying $source -> $target"
Copy-Item -Recurse $source $target
Remove-Item (Join-Path $target "session.lock") -ErrorAction SilentlyContinue
# the copy should not inherit the dedicated server's player data / logs
Remove-Item (Join-Path $target "playerdata") -Recurse -Force -ErrorAction SilentlyContinue
Remove-Item (Join-Path $target "stats") -Recurse -Force -ErrorAction SilentlyContinue

& python (Join-Path $PSScriptRoot "patch-world-cheats.py") --world $target
if ($LASTEXITCODE -ne 0) { throw "failed to enable cheats in the copied world" }

Write-Host "client world ready: $target"
Write-Host "open it with: tools/gui_test/run-gui-test.ps1"
