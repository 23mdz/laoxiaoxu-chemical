# stop-client.ps1 - quits the Minecraft client started by launch-client.ps1.
#
# It first asks the window to close (WM_CLOSE: the same path as clicking the
# window X, Minecraft saves options and shuts down) and only force-kills the
# process if it is still alive after the timeout.
#
# Usage:
#   pwsh -File tools/gui_test/stop-client.ps1 [-TimeoutSeconds 60]

param(
    [int]$TimeoutSeconds = 60,
    [string]$TitlePattern = 'Minecraft'
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "gui-driver.ps1")
Initialize-GuiDriver

$window = Find-GameWindow -TimeoutSeconds 5 -TitlePattern $TitlePattern -Quiet
if (-not $window) {
    Write-Host "no game window found; nothing to stop"
    exit 0
}

Write-Host "asking '$($window.Title)' (pid $($window.ProcessId)) to close ..."
[P3GuiNative]::PostMessage($window.Hwnd, 0x0010, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null

$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 1
    $process = Get-Process -Id $window.ProcessId -ErrorAction SilentlyContinue
    if (-not $process) {
        Write-Host "client exited cleanly"
        exit 0
    }
}
Write-Host "client did not exit within ${TimeoutSeconds}s, stopping process $($window.ProcessId)"
Stop-Process -Id $window.ProcessId -Force -ErrorAction SilentlyContinue
exit 0
