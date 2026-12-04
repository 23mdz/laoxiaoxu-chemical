# ping-server.ps1 - simulated client connection for the P3 two-client check.
#
# A full second graphical client cannot be automated in this environment (one
# offline account, one HMCL instance, one desktop), so the second "client" is
# simulated at the protocol level: the vanilla Server List Ping handshake
# (protocol 763 = Minecraft 1.20.1, next state = status) proves that the
# dedicated server accepts additional connections and reports its authoritative
# player count / MOTD. Real two-player verification steps are in
# tools/gui_test/manual-two-clients.md.
#
# Usage:
#   pwsh -File tools/gui_test/ping-server.ps1 [-Port 25565] [-Count 2] [-IntervalSeconds 5]

param(
    [string]$Server = "127.0.0.1",
    [int]$Port = 25565,
    [int]$Protocol = 763,
    [int]$Count = 2,
    [int]$IntervalSeconds = 5,
    [string]$OutFile = ""
)

$ErrorActionPreference = "Stop"
if (-not $OutFile) {
    $OutFile = Join-Path $PSScriptRoot "evidence\server\slp-pings.json"
}
$results = New-Object System.Collections.ArrayList

function Write-VarInt([int]$Value, [System.IO.Stream]$Stream) {
    $bytes = New-Object System.Collections.Generic.List[byte]
    $value = $Value
    do {
        $current = $value -band 0x7F
        $value = [int][math]::Floor($value / 128)
        if ($value -ne 0) { $current = $current -bor 0x80 }
        $bytes.Add([byte]$current)
    } while ($value -ne 0)
    $Stream.Write($bytes.ToArray(), 0, $bytes.Count)
}

function Write-String([string]$Text, [System.IO.Stream]$Stream) {
    $payload = [System.Text.Encoding]::UTF8.GetBytes($Text)
    Write-VarInt $payload.Length $Stream
    $Stream.Write($payload, 0, $payload.Length)
}

function Read-VarInt([System.IO.Stream]$Stream) {
    $value = 0
    $position = 0
    while ($true) {
        $byte = $Stream.ReadByte()
        if ($byte -lt 0) { throw "connection closed while reading VarInt" }
        $value = $value -bor (($byte -band 0x7F) -shl $position)
        if (($byte -band 0x80) -eq 0) { break }
        $position += 7
        if ($position -gt 35) { throw "VarInt too long" }
    }
    return $value
}

function Read-Exact([System.IO.Stream]$Stream, [int]$Length) {
    $buffer = New-Object byte[] $Length
    $offset = 0
    while ($offset -lt $Length) {
        $read = $Stream.Read($buffer, $offset, $Length - $offset)
        if ($read -le 0) { throw "connection closed while reading" }
        $offset += $read
    }
    return $buffer
}

function Invoke-ServerListPing {
    param([string]$Server, [int]$Port, [int]$Protocol)
    $client = New-Object System.Net.Sockets.TcpClient
    $client.Connect($Server, $Port)
    $stream = $client.GetStream()
    $stream.ReadTimeout = 5000
    $stream.WriteTimeout = 5000

    $packet = New-Object System.IO.MemoryStream
    Write-VarInt 0 $packet              # packet id: handshake
    Write-VarInt $Protocol $packet      # protocol version
    Write-String $Server $packet        # server address
    $portBytes = [System.BitConverter]::GetBytes([uint16]$Port)
    if ([System.BitConverter]::IsLittleEndian) { [array]::Reverse($portBytes) }
    $packet.Write($portBytes, 0, 2)     # server port (big endian)
    Write-VarInt 1 $packet              # next state: status
    $payload = $packet.ToArray()
    Write-VarInt $payload.Length $stream
    $stream.Write($payload, 0, $payload.Length)
    $stream.Flush()

    # status request: empty packet 0x00
    Write-VarInt 1 $stream
    Write-VarInt 0 $stream
    $stream.Flush()

    $length = Read-VarInt $stream
    $response = Read-Exact $stream $length
    # packet payload = VarInt packet id (0x00) + VarInt string length + JSON
    $offset = 0
    $packetId = 0
    $position = 0
    while ($true) {
        $byte = $response[$offset]
        $offset++
        $packetId = $packetId -bor (($byte -band 0x7F) -shl $position)
        if (($byte -band 0x80) -eq 0) { break }
        $position += 7
    }
    if ($packetId -ne 0) { throw "unexpected status packet id $packetId" }
    $jsonLength = 0
    $position = 0
    while ($true) {
        $byte = $response[$offset]
        $offset++
        $jsonLength = $jsonLength -bor (($byte -band 0x7F) -shl $position)
        if (($byte -band 0x80) -eq 0) { break }
        $position += 7
    }
    $json = [System.Text.Encoding]::UTF8.GetString($response, $offset, $jsonLength)
    $client.Close()
    return $json | ConvertFrom-Json
}

for ($i = 1; $i -le $Count; $i++) {
    $ping = Invoke-ServerListPing -Server $Server -Port $Port -Protocol $Protocol
    $entry = [pscustomobject]@{
        simulated_client = $i
        time = (Get-Date).ToString('s')
        version = $ping.version.name
        protocol = $ping.version.protocol
        online = $ping.players.online
        max = $ping.players.max
        description = "$($ping.description)"
        sample = @($ping.players.sample | ForEach-Object { $_.name })
    }
    [void]$results.Add($entry)
    Write-Host ("  simulated client {0}: {1} players online of {2}, version {3}, motd '{4}'" -f `
        $i, $entry.online, $entry.max, $entry.version, $entry.description)
    if ($i -lt $Count) { Start-Sleep -Seconds $IntervalSeconds }
}

New-Item -ItemType Directory -Force -Path (Split-Path -Parent $OutFile) | Out-Null
$results | ConvertTo-Json -Depth 6 | Set-Content -Path $OutFile -Encoding utf8
Write-Host "wrote $OutFile"
