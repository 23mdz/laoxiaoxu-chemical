# block-sync-helper.ps1 - window/input helpers for the P3.9-28 dual-client
# block-sync test (task-98). Load with:
#   . tools/gui_test/block-sync-helper.ps1
# Driver: laoxiaoxu window at (0,0), p3client2 window at (1280,0), 1280x776.

Add-Type -AssemblyName System.Drawing

Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public class BSH {
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern int GetSystemMetrics(int i);
  [DllImport("user32.dll")] public static extern bool MoveWindow(IntPtr h,int x,int y,int w,int ht,bool repaint);
  [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr h,IntPtr after,int x,int y,int w,int ht,uint flags);
  [DllImport("user32.dll")] public static extern bool ClipCursor(IntPtr rect);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, int data, UIntPtr extra);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern IntPtr SendMessageW(IntPtr h, uint msg, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] public static extern bool GetCursorPos(out POINT p);
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int Left, Top, Right, Bottom; }
  [StructLayout(LayoutKind.Sequential)] public struct POINT { public int X, Y; }
}
'@ -ErrorAction SilentlyContinue
[void][BSH]::SetProcessDPIAware()

$script:LeftWindow  = @{ X = 0;    Y = 0; W = 1280; H = 1300 }
$script:RightWindow = @{ X = 1280; Y = 0; W = 1280; H = 1300 }

Add-Type -TypeDefinition @'
using System;
using System.Text;
using System.Collections.Generic;
using System.Runtime.InteropServices;
public class BSHWin {
  public delegate bool EnumProc(IntPtr hWnd, IntPtr lParam);
  [DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr p);
  [DllImport("user32.dll", CharSet=CharSet.Ansi)] public static extern int GetClassNameA(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  public static IntPtr FindGlfw(int targetPid){
    IntPtr found = IntPtr.Zero;
    EnumWindows(delegate(IntPtr h, IntPtr p){
      uint pid; GetWindowThreadProcessId(h, out pid);
      if (pid != (uint)targetPid) return true;
      if (!IsWindowVisible(h)) return true;
      var c = new StringBuilder(256); GetClassNameA(h, c, 256);
      if (c.ToString().StartsWith("GLFW")) { found = h; return false; }
      return true;
    }, IntPtr.Zero);
    return found;
  }
}
'@ -ErrorAction SilentlyContinue

function Get-ClientProcess([string]$user) {
    $p = Get-CimInstance Win32_Process -Filter "Name='javaw.exe'" |
        Where-Object { $_.CommandLine -match "--username\s+$([regex]::Escape($user))\b" } |
        Select-Object -First 1
    if (-not $p) { throw "client process for $user not found" }
    $h = [BSHWin]::FindGlfw([int]$p.ProcessId)
    if ($h -eq [IntPtr]::Zero) { throw "GLFW window for $user (pid $($p.ProcessId)) not found" }
    return [pscustomobject]@{ Id = [int]$p.ProcessId; MainWindowHandle = $h; MainWindowTitle = "Minecraft GLFW $($p.ProcessId)" }
}

function Set-BlockSyncLayout {
    $lx = Get-ClientProcess 'laoxiaoxu'
    $p3 = Get-ClientProcess 'p3client2'
    foreach ($pair in @(@($lx, $script:LeftWindow), @($p3, $script:RightWindow))) {
        $proc = $pair[0]; $r = $pair[1]
        [void][BSH]::MoveWindow($proc.MainWindowHandle, $r.X, $r.Y, $r.W, $r.H, $true)
        [void][BSH]::SetWindowPos($proc.MainWindowHandle, [IntPtr](-1), $r.X, $r.Y, $r.W, $r.H, 0x0010 -bor 0x0040)
    }
    Start-Sleep -Milliseconds 400
    return @{ laoxiaoxu = $lx; p3client2 = $p3 }
}

function Get-WindowRectInfo($proc) {
    $r = New-Object BSH+RECT
    [void][BSH]::GetWindowRect($proc.MainWindowHandle, [ref]$r)
    return @{ Left = $r.Left; Top = $r.Top; Width = ($r.Right - $r.Left); Height = ($r.Bottom - $r.Top) }
}

function Save-DesktopCapture([string]$path, [int]$width = 2560, [int]$height = 776, [int]$left = 0, [int]$top = 0) {
    $bmp = New-Object System.Drawing.Bitmap $width, $height
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.CopyFromScreen($left, $top, 0, 0, $bmp.Size)
    $g.Dispose()
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
}

function Test-MenuOpen([int]$windowX, [int]$windowY) {
    # The in-game pause menu paints wide neutral light-gray buttons. Scan the
    # window for a row band with many such pixels in the upper half of the view.
    $bmp = New-Object System.Drawing.Bitmap 1280, 776
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.CopyFromScreen($windowX, $windowY, 0, 0, $bmp.Size)
    $g.Dispose()
    $open = $false
    for ($y = 60; $y -lt 500 -and -not $open; $y += 2) {
        $count = 0
        for ($x = 300; $x -lt 980; $x += 2) {
            $c = $bmp.GetPixel($x, $y)
            if ($c.R -ge 165 -and $c.R -le 230 -and
                [Math]::Abs($c.R - $c.G) -le 12 -and [Math]::Abs($c.G - $c.B) -le 12) { $count++ }
        }
        if ($count -gt 100) { $open = $true }
    }
    $buttonRow = -1
    if ($open) {
        # first light-gray band gives the "Back to Game" button row
        for ($y = 60; $y -lt 500; $y += 2) {
            $count = 0
            for ($x = 300; $x -lt 980; $x += 2) {
                $c = $bmp.GetPixel($x, $y)
                if ($c.R -ge 165 -and $c.R -le 230 -and
                    [Math]::Abs($c.R - $c.G) -le 12 -and [Math]::Abs($c.G - $c.B) -le 12) { $count++ }
            }
            if ($count -gt 100) { $buttonRow = $y; break }
        }
    }
    $bmp.Dispose()
    $script:MenuButtonRow = $buttonRow
    return $open
}

function Invoke-Click([int]$x, [int]$y, [int]$waitMs = 300) {
    [void][BSH]::ClipCursor([IntPtr]::Zero)
    Start-Sleep -Milliseconds 120
    [void][BSH]::SetCursorPos($x, $y)
    Start-Sleep -Milliseconds $waitMs
    [BSH]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 80
    [BSH]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 350
}

function Invoke-RightClick([int]$x, [int]$y) {
    [void][BSH]::ClipCursor([IntPtr]::Zero)
    Start-Sleep -Milliseconds 120
    [void][BSH]::SetCursorPos($x, $y)
    Start-Sleep -Milliseconds 250
    [BSH]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)   # RIGHTDOWN
    Start-Sleep -Milliseconds 90
    [BSH]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)   # RIGHTUP
    Start-Sleep -Milliseconds 350
}

function Invoke-Wheel([int]$notches) {
    [BSH]::mouse_event(0x0800, 0, 0, [int]($notches * 120), [UIntPtr]::Zero)  # MOUSEEVENTF_WHEEL
    Start-Sleep -Milliseconds 250
}

function Focus-ClientWindow($proc) {
    # Activate by clicking inside the client area, never the title bar: when the
    # game grabs the mouse on activation the cursor jumps to the window centre,
    # and a title-bar click would be seen by Windows as a window drag.
    $r = Get-WindowRectInfo $proc
    $x = [int]($r.Left + 60)
    $y = [int]($r.Top + 80)
    Invoke-Click $x $y
    Start-Sleep -Milliseconds 250
    return ([BSH]::GetForegroundWindow() -eq $proc.MainWindowHandle)
}

function Close-ClientMenu($proc) {
    $r = Get-WindowRectInfo $proc
    if (-not (Test-MenuOpen $r.Left $r.Top)) { return $false }
    $row = $script:MenuButtonRow
    if ($row -lt 0) { $row = 160 }
    $x = [int]($r.Left + $r.Width / 2)
    $y = [int]($r.Top + $row + 20)
    Invoke-Click $x $y
    Start-Sleep -Milliseconds 400
    return (-not (Test-MenuOpen $r.Left $r.Top))
}

function Get-GoldPixelCount([int]$left, [int]$top, [int]$width, [int]$height, [int]$step = 2) {
    $bmp = New-Object System.Drawing.Bitmap $width, $height
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.CopyFromScreen($left, $top, 0, 0, $bmp.Size)
    $g.Dispose()
    $count = 0
    for ($x = 0; $x -lt $bmp.Width; $x += $step) {
        for ($y = 0; $y -lt $bmp.Height; $y += $step) {
            $c = $bmp.GetPixel($x, $y)
            # gold block: bright yellow, R and G high, B clearly lower
            if ($c.R -ge 180 -and $c.G -ge 140 -and $c.B -le 110 -and ($c.R - $c.B) -ge 90 -and ($c.G - $c.B) -ge 50) { $count++ }
        }
    }
    $bmp.Dispose()
    return $count
}

function Get-GoldPixelCountLoose([int]$left, [int]$top, [int]$width, [int]$height, [int]$step = 2) {
    # Same as Get-GoldPixelCount but tolerates the -50% world darkening that the
    # client applies while the ESC menu is open.
    $bmp = New-Object System.Drawing.Bitmap $width, $height
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.CopyFromScreen($left, $top, 0, 0, $bmp.Size)
    $g.Dispose()
    $count = 0
    for ($x = 0; $x -lt $bmp.Width; $x += $step) {
        for ($y = 0; $y -lt $bmp.Height; $y += $step) {
            $c = $bmp.GetPixel($x, $y)
            if ($c.R -ge 95 -and $c.G -ge 80 -and $c.B -le 80 -and ($c.R - $c.B) -ge 45 -and ($c.G - $c.B) -ge 25) { $count++ }
        }
    }
    $bmp.Dispose()
    return $count
}

function Save-WindowCapture($proc, [string]$path) {
    $r = Get-WindowRectInfo $proc
    $bmp = New-Object System.Drawing.Bitmap $r.Width, $r.Height
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.CopyFromScreen($r.Left, $r.Top, 0, 0, $bmp.Size)
    $g.Dispose()
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    return $r
}

function Invoke-RightClickNoMove {
    # The client window keeps the mouse grabbed (cursor locked at window centre),
    # so a right-button event without moving the cursor is enough to place a block.
    [BSH]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 90
    [BSH]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 300
}

function Dismiss-SystemMenu($proc) {
    # A stray right-click on a title bar opens the Win32 window system menu; it
    # would swallow the next click, so close it explicitly.
    [void][BSH]::SendMessageW($proc.MainWindowHandle, 0x001F, [IntPtr]::Zero, [IntPtr]::Zero)
    Start-Sleep -Milliseconds 200
}

function Invoke-RightClickCenter($proc) {
    # Move the pointer to the centre of the game window (a no-op delta while the
    # client has the mouse grabbed) and send a real right-button click there.
    $r = Get-WindowRectInfo $proc
    $cx = [int]($r.Left + $r.Width / 2)
    $cy = [int]($r.Top + $r.Height / 2)
    [void][BSH]::SetCursorPos($cx, $cy)
    Start-Sleep -Milliseconds 200
    [BSH]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 90
    [BSH]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 300
    return @{ X = $cx; Y = $cy }
}

function Invoke-WheelNoMove([int]$notches) {
    [BSH]::mouse_event(0x0800, 0, 0, [int]($notches * 120), [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 250
}

function Enter-ClientInGame($proc, [int]$windowX, [int]$windowY) {
    # Focus the window and, if its ESC menu is open, click "Back to Game".
    $focused = Focus-ClientWindow $proc
    Start-Sleep -Milliseconds 250
    $menu = Test-MenuOpen $windowX $windowY
    if ($menu) {
        $row = $script:MenuButtonRow
        if ($row -lt 0) { $row = 160 }
        Invoke-Click ($windowX + 640) ($windowY + $row + 20)
        Start-Sleep -Milliseconds 450
        $menu = Test-MenuOpen $windowX $windowY
    }
    return @{ Focused = $focused; MenuOpen = $menu }
}
