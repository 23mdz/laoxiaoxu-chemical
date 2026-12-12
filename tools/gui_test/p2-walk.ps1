param(
    [Parameter(Mandatory=$true)][string]$Action,
    [string]$Name = "",
    [int]$X = 0, [int]$Y = 0,
    [switch]$Right,
    [string]$Text = "",
    [int]$Key = 0,
    [int]$Ms = 300,
    [int]$WaitMs = 500
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
. (Join-Path $PSScriptRoot "gui-driver.ps1")
Initialize-GuiDriver
$w = Find-GameWindow -TimeoutSeconds 30
switch ($Action) {
    "shot" {
        $p = Join-Path $root ("tools\logs\" + $Name)
        Save-WindowScreenshot $w.Hwnd $p
        Write-Output $p
    }
    "click" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-GuiClick $w.Hwnd $X $Y -Right:$Right
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "clicked $X,$Y right=$($Right.IsPresent)"
    }
    "key" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-PressKey $Key
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "key $Key"
    }
    "holdkey" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-KeyDown $Key
        Start-Sleep -Milliseconds $Ms
        Invoke-KeyUp $Key
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "held key $Key for $Ms ms"
    }
    "type" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-TypeText $Text
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "typed $Text"
    }
    "selectall" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-KeyDown 0x11
        Invoke-PressKey 0x41
        Invoke-KeyUp 0x11
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "ctrl+a"
    }
    "wait" {
        Start-Sleep -Milliseconds $Ms
        Write-Output "waited $Ms ms"
    }
    "chat" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-PressKey 0x54 # T opens chat with no slash
        Start-Sleep -Milliseconds 300
        Invoke-TypeText $Text
        Start-Sleep -Milliseconds 150
        Invoke-PressKey 0x0D
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "chat: $Text"
    }
    "command" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-PressKey 0xBF # / opens command chat
        Start-Sleep -Milliseconds 300
        Invoke-TypeText $Text
        Start-Sleep -Milliseconds 150
        Invoke-PressKey 0x0D
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "command: $Text"
    }
    "move" {
        # relative mouse motion while the game grabs the cursor (values wrap to uint)
        Focus-GameWindow $w.Hwnd -TopMost
        $ux = [uint32]([int64]$X -band 0xFFFFFFFFL)
        $uy = [uint32]([int64]$Y -band 0xFFFFFFFFL)
        [P3GuiNative]::mouse_event(0x0001, $ux, $uy, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "moved $X,$Y"
    }
    "lclick" {
        Focus-GameWindow $w.Hwnd -TopMost
        [P3GuiNative]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 60
        [P3GuiNative]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "left click"
    }
    "rclick" {
        Focus-GameWindow $w.Hwnd -TopMost
        [P3GuiNative]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 60
        [P3GuiNative]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "right click"
    }
    "sneakrclick" {
        Focus-GameWindow $w.Hwnd -TopMost
        # left shift with its scan code, otherwise GLFW may not map it to sneak
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 250
        [P3GuiNative]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 100
        [P3GuiNative]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 250
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 2, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "sneak right click"
    }
    "shifthold" {
        Focus-GameWindow $w.Hwnd -TopMost
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 800
        if ($Name) {
            $p = Join-Path $root ("tools\logs\" + $Name)
            Save-WindowScreenshot $w.Hwnd $p
            Write-Output $p
        }
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 2, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 300
        Write-Output "shift held and released"
    }
    "sneakseal" {
        Focus-GameWindow $w.Hwnd -TopMost
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 350
        # the sneak camera drops ~0.35 blocks, so raise the aim the same amount
        $ux = [uint32](0 -band 0xFFFFFFFFL)
        $uy = [uint32]([int64](-$Ms) -band 0xFFFFFFFFL)
        [P3GuiNative]::mouse_event(0x0001, $ux, $uy, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 350
        [P3GuiNative]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 100
        [P3GuiNative]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 250
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 2, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "sneak seal attempt (raised $Ms px)"
    }
    "sneakquick" {
        Focus-GameWindow $w.Hwnd -TopMost
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 350
        [P3GuiNative]::mouse_event(0x0008, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 15
        [P3GuiNative]::mouse_event(0x0010, 0, 0, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 200
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 2, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "sneak quick click"
    }
    "sneakuse" {
        Focus-GameWindow $w.Hwnd -TopMost
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 0, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds 350
        Invoke-PressKey $Key
        Start-Sleep -Milliseconds 250
        [P3GuiNative]::keybd_event(0xA0, 0x2A, 2, [UIntPtr]::Zero)
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "sneak use key $Key"
    }
    "dropwalk" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-KeyDown 0x53 # S: back away so the dropped item is not re-collected
        Start-Sleep -Milliseconds 150
        Invoke-PressKey 0x51 # Q: drop the selected stack
        Start-Sleep -Milliseconds $Ms
        Invoke-KeyUp 0x53
        Start-Sleep -Milliseconds 400
        Write-Output "dropped while backing away for $Ms ms"
    }
    "focus" {
        Focus-GameWindow $w.Hwnd -TopMost
        Write-Output "focused"
    }
    "closechat" {
        Focus-GameWindow $w.Hwnd -TopMost
        Invoke-PressKey 0x1B
        Start-Sleep -Milliseconds $WaitMs
        Write-Output "escape"
    }
    default { throw "unknown action: $Action" }
}
