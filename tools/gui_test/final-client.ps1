param(
    [Parameter(Mandatory=$true)][string]$Action,
    [string]$Name = "",
    [int]$X = 0, [int]$Y = 0,
    [switch]$Right,
    [switch]$Double,
    [string]$Text = "",
    [int]$Key = 0,
    [int]$Ms = 300,
    [int]$WaitMs = 500
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
. (Join-Path $PSScriptRoot "gui-driver.ps1")
Initialize-GuiDriver
$log = Join-Path $root "tools\logs\final-client-actions.log"
function Note([string]$m) {
    ("[{0}] {1}" -f (Get-Date).ToString('HH:mm:ss.fff'), $m) | Add-Content -Path $log -Encoding utf8
}
$w = Find-GameWindow -TimeoutSeconds 30
switch ($Action) {
    "shot" {
        $p = Join-Path $root ("tools\logs\" + $Name)
        Save-WindowScreenshot $w.Hwnd $p | Out-Null
        Note "shot $Name"
        Write-Output $p
    }
    "click" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-GuiClick $w.Hwnd $X $Y -Right:$Right -Double:$Double
        Start-Sleep -Milliseconds $WaitMs
        Note ("click {0},{1} right={2} double={3}" -f $X, $Y, $Right.IsPresent, $Double.IsPresent)
        Write-Output "ok"
    }
    "rclick" {
        Focus-GameWindow $w.Hwnd -TopMost
        [P3GuiNative]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 60
        [P3GuiNative]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Note "rclick"
        Write-Output "ok"
    }
    "sneakrclick" {
        Focus-GameWindow $w.Hwnd -TopMost
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 150
        [P3GuiNative]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 60
        [P3GuiNative]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 150
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 2, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Note "sneakrclick"
        Write-Output "ok"
    }
    "key" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-PressKey $Key
        Start-Sleep -Milliseconds $WaitMs
        Note "key $Key"
        Write-Output "ok"
    }
    "holdkey" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-KeyDown $Key
        Start-Sleep -Milliseconds $Ms
        Invoke-KeyUp $Key
        Start-Sleep -Milliseconds $WaitMs
        Note ("holdkey {0} {1}ms" -f $Key, $Ms)
        Write-Output "ok"
    }
    "type" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-TypeText $Text
        Start-Sleep -Milliseconds $WaitMs
        Note "type"
        Write-Output "ok"
    }
    "cmd" {
        Send-GameCommand $w.Hwnd $Text $Ms
        Note ("cmd {0}" -f $Text)
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "ok"
    }
    "chat" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-PressKey 0x54
        Start-Sleep -Milliseconds 300
        Invoke-TypeText $Text
        Start-Sleep -Milliseconds 150
        Invoke-PressKey 0x0D
        Start-Sleep -Milliseconds $WaitMs
        Note "chat"
        Write-Output "ok"
    }
    "wait" {
        Start-Sleep -Milliseconds $Ms
        Note "wait $Ms"
        Write-Output "ok"
    }
    default { throw "unknown action: $Action" }
}
