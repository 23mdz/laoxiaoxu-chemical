# gui-driver.ps1 - synthetic GUI driver for the real Minecraft client used by
# the Chemical P3 GUI acceptance tests.
#
# It provides window discovery, focus, deterministic window placement,
# screenshots saved to PNG, absolute mouse clicks and keyboard text input
# (with the documented zh-CN IME workaround: switch the game window to the
# en-US keyboard layout before typing).
#
# Dot-source it:
#     . tools/gui_test/gui-driver.ps1
#     Initialize-GuiDriver
#     $win = Find-GameWindow -TimeoutSeconds 180
#     Focus-GameWindow $win.Hwnd
#     Set-GameWindowRect $win.Hwnd 0 0 1280 720
#     Save-WindowScreenshot $win.Hwnd "$PWD\tools\gui_test\evidence\client\shot.png"
#
# Known environment limits (see docs/07-testing-and-performance.md section 7.10):
#  - a zh-CN keyboard layout on the game window swallows typed characters;
#    Send-KeyboardLayoutEnUS posts WM_INPUTLANGCHANGEREQUEST to fix that
#  - window coordinates must be physical pixels: the driver calls
#    SetProcessDPIAware() before any rect query.

$script:GuiDriverLoaded = $false

function Initialize-GuiDriver {
    if ($script:GuiDriverLoaded) { return }
    Add-Type -AssemblyName System.Drawing
    Add-Type -AssemblyName System.Windows.Forms
    if (-not ("P3GuiNative" -as [type])) {
        Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;

public static class P3GuiNative
{
    [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
    [DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr hWnd, out RECT lpRect);
    [DllImport("user32.dll")] public static extern bool ClientToScreen(IntPtr hWnd, ref POINT lpPoint);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool BringWindowToTop(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
    [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr hWnd, IntPtr hWndInsertAfter,
        int X, int Y, int cx, int cy, uint uFlags);
    [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int X, int Y);
    [DllImport("user32.dll")] public static extern void mouse_event(uint dwFlags, uint dx, uint dy, uint dwData, UIntPtr dwExtraInfo);
    [DllImport("user32.dll")] public static extern void keybd_event(byte bVk, byte bScan, uint dwFlags, UIntPtr dwExtraInfo);
    [DllImport("user32.dll")] public static extern short VkKeyScan(char ch);
    [DllImport("user32.dll")] public static extern IntPtr PostMessage(IntPtr hWnd, uint Msg, IntPtr wParam, IntPtr lParam);
    [DllImport("user32.dll")] public static extern IntPtr LoadKeyboardLayout(string pwszKLID, uint flags);
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint processId);
    [DllImport("user32.dll")] public static extern IntPtr GetKeyboardLayout(uint idThread);

    [StructLayout(LayoutKind.Sequential)]
    public struct RECT { public int Left, Top, Right, Bottom; }

    [StructLayout(LayoutKind.Sequential)]
    public struct POINT { public int X, Y; }
}
"@
    }
    [P3GuiNative]::SetProcessDPIAware() | Out-Null
    $script:GuiDriverLoaded = $true
}

function Get-GuiWindowInfo {
    param([IntPtr]$Hwnd)
    $rect = New-Object P3GuiNative+RECT
    [P3GuiNative]::GetClientRect($Hwnd, [ref]$rect) | Out-Null
    $origin = New-Object P3GuiNative+POINT
    [P3GuiNative]::ClientToScreen($Hwnd, [ref]$origin) | Out-Null
    return [pscustomobject]@{
        Hwnd   = $Hwnd
        Left   = $origin.X
        Top    = $origin.Y
        Width  = $rect.Right - $rect.Left
        Height = $rect.Bottom - $rect.Top
    }
}

function Find-GameWindow {
    param(
        [int]$TimeoutSeconds = 180,
        [string]$TitlePattern = 'Minecraft',
        [switch]$Quiet
    )
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        foreach ($process in (Get-Process -Name java, javaw -ErrorAction SilentlyContinue)) {
            if ($process.MainWindowHandle -eq 0) { continue }
            if ($process.MainWindowTitle -notmatch $TitlePattern) { continue }
            return [pscustomobject]@{
                ProcessId = $process.Id
                Title     = $process.MainWindowTitle
                Hwnd      = $process.MainWindowHandle
            }
        }
        Start-Sleep -Seconds 2
    }
    if (-not $Quiet) { throw "no game window matching '$TitlePattern' appeared within ${TimeoutSeconds}s" }
    return $null
}

function Focus-GameWindow {
    param([IntPtr]$Hwnd, [switch]$TopMost)
    $insertAfter = [IntPtr]0
    if ($TopMost) { $insertAfter = [IntPtr](-1) }
    [P3GuiNative]::ShowWindow($Hwnd, 9) | Out-Null # SW_RESTORE
    [P3GuiNative]::BringWindowToTop($Hwnd) | Out-Null
    [P3GuiNative]::SetForegroundWindow($Hwnd) | Out-Null
    if ($TopMost) {
        [P3GuiNative]::SetWindowPos($Hwnd, $insertAfter, 0, 0, 0, 0, 0x0001 -bor 0x0002) | Out-Null
    }
    Start-Sleep -Milliseconds 400
}

function Set-GameWindowRect {
    param([IntPtr]$Hwnd, [int]$X = 0, [int]$Y = 0, [int]$Width = 1280, [int]$Height = 720)
    [P3GuiNative]::SetWindowPos($Hwnd, [IntPtr](-1), $X, $Y, $Width, $Height, 0x0040) | Out-Null # SWP_SHOWWINDOW
    [P3GuiNative]::SetForegroundWindow($Hwnd) | Out-Null
    Start-Sleep -Milliseconds 800
}

function Send-KeyboardLayoutEnUS {
    param([IntPtr]$Hwnd)
    $hkl = [P3GuiNative]::LoadKeyboardLayout('00000409', 0x00000001)
    [P3GuiNative]::PostMessage($Hwnd, 0x0050, [IntPtr]0, $hkl) | Out-Null # WM_INPUTLANGCHANGEREQUEST
    Start-Sleep -Milliseconds 500
    $processId = 0
    $threadId = [P3GuiNative]::GetWindowThreadProcessId($Hwnd, [ref]$processId)
    $current = [P3GuiNative]::GetKeyboardLayout($threadId)
    if (($current.ToInt64() -band 0xFFFF) -ne 0x0409) {
        throw ("failed to switch the game window keyboard layout to en-US (now 0x{0:X8})" -f $current.ToInt64())
    }
    return $current
}

function Save-WindowScreenshot {
    param([IntPtr]$Hwnd, [string]$Path)
    $info = Get-GuiWindowInfo $Hwnd
    $directory = Split-Path -Parent $Path
    if ($directory) { New-Item -ItemType Directory -Force -Path $directory | Out-Null }
    $bitmap = New-Object System.Drawing.Bitmap $info.Width, $info.Height
    $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
    try {
        $graphics.CopyFromScreen($info.Left, $info.Top, 0, 0, $bitmap.Size)
        $bitmap.Save($Path, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally {
        $graphics.Dispose()
        $bitmap.Dispose()
    }
    return $Path
}

function Invoke-KeyDown {
    param([int]$VirtualKey)
    [P3GuiNative]::keybd_event([byte]$VirtualKey, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 30
}

function Invoke-KeyUp {
    param([int]$VirtualKey)
    [P3GuiNative]::keybd_event([byte]$VirtualKey, 0, 2, [UIntPtr]::Zero) # KEYEVENTF_KEYUP
    Start-Sleep -Milliseconds 30
}

function Invoke-PressKey {
    param([int]$VirtualKey)
    Invoke-KeyDown $VirtualKey
    Invoke-KeyUp $VirtualKey
}

function Invoke-TypeText {
    param([string]$Text, [int]$PerCharDelayMs = 25)
    foreach ($character in $Text.ToCharArray()) {
        $scan = [P3GuiNative]::VkKeyScan($character)
        if ($scan -eq -1) { throw "cannot type character '$character'" }
        $virtualKey = $scan -band 0xFF
        $shiftState = ($scan -shr 8) -band 0xFF
        $shift = ($shiftState -band 1) -ne 0
        if ($shift) { Invoke-KeyDown 0x10 }
        Invoke-PressKey $virtualKey
        if ($shift) { Invoke-KeyUp 0x10 }
        Start-Sleep -Milliseconds $PerCharDelayMs
    }
}

function Move-MouseToClient {
    param([IntPtr]$Hwnd, [int]$ClientX, [int]$ClientY)
    $info = Get-GuiWindowInfo $Hwnd
    [P3GuiNative]::SetCursorPos($info.Left + $ClientX, $info.Top + $ClientY) | Out-Null
    Start-Sleep -Milliseconds 120
    return [pscustomobject]@{ ScreenX = $info.Left + $ClientX; ScreenY = $info.Top + $ClientY }
}

function Invoke-GuiClick {
    param(
        [IntPtr]$Hwnd,
        [int]$ClientX,
        [int]$ClientY,
        [switch]$Right,
        [switch]$Double,
        [int]$HoldMs = 60
    )
    [P3GuiNative]::SetForegroundWindow($Hwnd) | Out-Null
    Move-MouseToClient $Hwnd $ClientX $ClientY | Out-Null
    $flagDown = if ($Right) { 0x0008 } else { 0x0002 }   # RIGHTDOWN / LEFTDOWN
    $flagUp = if ($Right) { 0x0010 } else { 0x0004 }     # RIGHTUP   / LEFTUP
    $clicks = if ($Double) { 2 } else { 1 }
    for ($i = 0; $i -lt $clicks; $i++) {
        [P3GuiNative]::mouse_event($flagDown, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $HoldMs
        [P3GuiNative]::mouse_event($flagUp, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 120
    }
}

function Send-GameCommand {
    param([IntPtr]$Hwnd, [string]$Command, [int]$SettleMs = 900)
    # open chat with '/', type the command, execute with Enter
    Focus-GameWindow $Hwnd -TopMost
    Invoke-PressKey 0xBF # OEM_2 '/' - opens the chat screen with a slash
    Start-Sleep -Milliseconds 400
    Invoke-TypeText $Command
    Start-Sleep -Milliseconds 150
    Invoke-PressKey 0x0D # Enter
    Start-Sleep -Milliseconds $SettleMs
}

function Test-GameWindowForeground {
    param([IntPtr]$Hwnd)
    return ([P3GuiNative]::GetForegroundWindow() -eq $Hwnd)
}
