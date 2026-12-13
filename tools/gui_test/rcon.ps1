# rcon.ps1 - minimal Minecraft RCON client (Source RCON protocol) for the
# Chemical P3 dedicated-server tests. No external modules required.
#
# Dot-source to use the functions:
#     . tools/gui_test/rcon.ps1
#     $c = Connect-Rcon -Password $env:CHEM_RCON_PASSWORD
#     Send-RconCommand $c "list"
#     Disconnect-Rcon $c
#
# Or call as a script:
#     pwsh -File tools/gui_test/rcon.ps1 -Command "list,chemical reload"

param(
    [string]$Server = "127.0.0.1",
    [int]$Port = 25575,
    [string]$Password = $env:CHEM_RCON_PASSWORD,
    [string[]]$Command,
    [int]$TimeoutMs = 5000
)

$script:RconEncoding = [System.Text.Encoding]::UTF8

function Connect-Rcon {
    param(
        [string]$Server = "127.0.0.1",
        [int]$Port = 25575,
        [string]$Password = $env:CHEM_RCON_PASSWORD,
        [int]$TimeoutMs = 5000
    )
    $client = New-Object System.Net.Sockets.TcpClient
    $iar = $client.BeginConnect($Server, $Port, $null, $null)
    if (-not $iar.AsyncWaitHandle.WaitOne($TimeoutMs)) {
        $client.Close()
        throw "RCON connect timeout to ${Server}:${Port}"
    }
    $client.EndConnect($iar)
    $stream = $client.GetStream()
    $stream.ReadTimeout = $TimeoutMs
    $stream.WriteTimeout = $TimeoutMs
    $ctx = [pscustomobject]@{ Client = $client; Stream = $stream; NextId = 1 }

    $response = Invoke-RconPacket $ctx 3 $Password
    if ($response.Id -ne $ctx.NextId - 1) {
        Disconnect-Rcon $ctx
        throw "RCON auth rejected (response id $($response.Id))"
    }
    return $ctx
}

function Disconnect-Rcon {
    param($Ctx)
    if ($Ctx -and $Ctx.Client) {
        try { $Ctx.Client.Close() } catch { }
    }
}

function Write-RconPacket {
    param($Ctx, [int]$Type, [string]$Body)
    $payload = $script:RconEncoding.GetBytes($Body)
    $length = 4 + 4 + $payload.Length + 2
    $buffer = New-Object byte[] ($length + 4)
    # little-endian length / request id / type
    [System.BitConverter]::GetBytes([int32]$length).CopyTo($buffer, 0)
    [System.BitConverter]::GetBytes([int32]$Ctx.NextId).CopyTo($buffer, 4)
    [System.BitConverter]::GetBytes([int32]$Type).CopyTo($buffer, 8)
    $payload.CopyTo($buffer, 12)
    # two null bytes are already zero in a fresh buffer
    $Ctx.Stream.Write($buffer, 0, $buffer.Length)
    $Ctx.Stream.Flush()
    $sentId = $Ctx.NextId
    $Ctx.NextId = $Ctx.NextId + 1
    return $sentId
}

function Read-RconPacket {
    param($Ctx)
    $lengthBytes = Read-Exact $Ctx.Stream 4
    $length = [System.BitConverter]::ToInt32($lengthBytes, 0)
    if ($length -lt 10 -or $length -gt 1048576) {
        throw "RCON packet length out of range: $length"
    }
    $body = Read-Exact $Ctx.Stream $length
    $id = [System.BitConverter]::ToInt32($body, 0)
    $type = [System.BitConverter]::ToInt32($body, 4)
    $payloadLength = [Math]::Max(0, $length - 10)
    $text = $script:RconEncoding.GetString($body, 8, $payloadLength)
    return [pscustomobject]@{ Id = $id; Type = $type; Body = $text.TrimEnd([char]0) }
}

function Read-Exact {
    param($Stream, [int]$Count)
    $buffer = New-Object byte[] $Count
    $offset = 0
    while ($offset -lt $Count) {
        $read = $Stream.Read($buffer, $offset, $Count - $offset)
        if ($read -le 0) { throw "RCON connection closed while reading" }
        $offset += $read
    }
    return $buffer
}

function Invoke-RconPacket {
    param($Ctx, [int]$Type, [string]$Body)
    $id = Write-RconPacket $Ctx $Type $Body
    $deadline = (Get-Date).AddMilliseconds($Ctx.Stream.ReadTimeout)
    $response = $null
    while ((Get-Date) -lt $deadline) {
        $packet = Read-RconPacket $Ctx
        if ($packet.Id -eq $id -or $packet.Id -eq -1) { $response = $packet; break }
        # stale packet from a previous timed-out request: keep reading
    }
    if (-not $response) { throw "RCON response timeout" }
    return $response
}

function Send-RconCommand {
    param($Ctx, [string]$Command, [int]$TimeoutMs = 5000)
    $Ctx.Stream.ReadTimeout = [Math]::Max(1000, $TimeoutMs)
    $response = Invoke-RconPacket $Ctx 2 $Command
    return $response.Body
}

# CLI mode when the script is executed (not dot-sourced)
if ($MyInvocation.InvocationName -ne ".") {
    if (-not $Command -or $Command.Count -eq 0) {
        Write-Host "usage: rcon.ps1 -Command 'list' [-Server 127.0.0.1] [-Port 25575] [-Password $env:CHEM_RCON_PASSWORD]"
        exit 2
    }
    try {
        $ctx = Connect-Rcon -Server $Server -Port $Port -Password $Password -TimeoutMs $TimeoutMs
    } catch {
        Write-Error $_
        exit 1
    }
    $lines = @()
    foreach ($cmd in $Command) {
        $text = Send-RconCommand $ctx $cmd
        $lines += "> $cmd"
        if ($text) { $lines += $text }
    }
    Disconnect-Rcon $ctx
    $lines | ForEach-Object { Write-Output $_ }
}
