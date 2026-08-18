# Captures a raw event stream from the emulator touchscreen, to be used as the
# reference a generated stream is compared against.
#
#   & ".\core\common\rootinput\tools\capture.ps1"            # 60 events
#   & ".\core\common\rootinput\tools\capture.ps1" -Count 200
#
# getevent runs in the foreground and prints straight here: redirecting it to a
# file and killing it loses whatever is still in its stdio buffer.
#
param(
    [int] $Count = 60,
    [string] $Device = "",
    [string] $Adb = "",
    [string] $Node = "/dev/input/event2"
)

$ErrorActionPreference = "Stop"

function Find-Adb {
    if ($Adb -ne "") { return $Adb }

    $candidates = @(
        "C:\LDPlayer\LDPlayer9\adb.exe",
        "C:\LDPlayer\LDPlayer64\adb.exe",
        "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    )
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) { return $candidate }
    }

    throw "adb.exe not found, pass it with -Adb"
}

function Find-Device {
    param([string] $AdbPath)

    if ($Device -ne "") { return $Device }

    $lines = & $AdbPath devices
    foreach ($line in $lines) {
        if ($line -match "^(\S+)\s+device$") { return $Matches[1] }
    }

    throw "No device attached, start the emulator first"
}

$adbPath = Find-Adb
$deviceId = Find-Device -AdbPath $adbPath

Write-Host "Capturing $Count events from $Node on $deviceId"
Write-Host "Interact with the emulator window now. Ctrl+C to stop early."
Write-Host ""

# -t forces a pty, without which getevent block buffers and prints nothing until
# it reaches the event count.
& $adbPath -s $deviceId shell -t "getevent -lt -c $Count $Node"
